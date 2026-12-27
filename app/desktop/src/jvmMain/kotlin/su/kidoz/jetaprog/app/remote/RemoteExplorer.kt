package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.text.Normalizer

internal const val FOLDER_PAGE_SIZE = 200

@Serializable
internal data class FolderQuery(
    val folder: String,
    val offset: Int,
    val limit: Int,
    val trash: Boolean = false,
)

@Serializable
internal data class FolderEntry(
    val name: String,
    val folder: Boolean,
    val bytes: Int,
    val version: String = "",
    val slot: String = "",
)

@Serializable
internal data class FolderPage(
    val entries: List<FolderEntry>,
    val total: Int,
) {
    fun validate(
        offset: Int,
        trash: Boolean = false,
    ) {
        check(total >= 0 && entries.size == (total - offset).coerceIn(0, FOLDER_PAGE_SIZE)) {
            "Unexpected directory listing."
        }
        val names = mutableSetOf<String>()
        entries.forEach {
            val name = Normalizer.normalize(it.name, Normalizer.Form.NFC).lowercase()
            val unique =
                if (trash) trashSlot.matches(it.slot) && names.add(it.slot) else it.slot.isEmpty() && names.add(name)
            check(allowedSegment(it.name) && unique && it.bytes in 0..MAX_FILE_BYTES) {
                "Remote filenames are unsupported or overlap. Choose another directory."
            }
        }
    }
}

@Immutable
internal data class ExplorerState(
    val resolved: String? = null,
    val folder: String = "",
    val offset: Int = 0,
    val page: FolderPage? = null,
    val skipped: Int = 0,
    val selected: Map<String, Int> = emptyMap(),
    val previews: Map<String, String> = emptyMap(),
    val preview: RemoteText? = null,
    val comparison: RemoteText? = null,
    val monitor: MonitorState = MonitorState(),
    val edit: RemoteEdit? = null,
    val management: ManagementState? = null,
    val search: RemoteSearchState? = null,
    val git: RemoteGitState? = null,
    val gitSnapshot: GitStatus? = null,
    val switchTarget: SshEndpoint? = null,
    val replacing: ReplaceState? = null,
    val history: List<RemoteEditBackup>? = null,
    val reviewing: Boolean = false,
    val review: RemotePlan? = null,
    val unsaved: Set<String> = emptySet(),
    val stale: Set<String> = emptySet(),
    val downloaded: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val busy: String? = null,
) {
    fun relative(name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    val eligible get() =
        review
            ?.downloads
            .orEmpty()
            .map { it.path }
            .toSet()
            .intersect(selected.keys) - unsaved - stale
}

internal suspend fun ExplorerState.refreshed(file: RemoteText): ExplorerState =
    withContext(Dispatchers.Default) {
        val size = file.text.encodeToByteArray().size
        val entries =
            page?.entries?.map {
                if (relative(it.name) == file.path) it.copy(bytes = size, version = file.version) else it
            }
        copy(
            preview = file,
            monitor = MonitorState(enabled = monitor.enabled),
            search = search?.refreshed(file),
            previews = previews + (file.path to file.hash),
            page = if (entries == null) page else page.copy(entries = entries),
            selected = if (file.path in selected) selected + (file.path to size) else selected,
            edit = null,
            error = null,
            message = null,
        )
    }

internal sealed interface ExplorerIntent : RemoteIntent {
    data object Open : ExplorerIntent

    data class Enter(
        val name: String,
    ) : ExplorerIntent

    data object Up : ExplorerIntent

    data object Root : ExplorerIntent

    data object Refresh : ExplorerIntent

    data class Page(
        val next: Boolean,
    ) : ExplorerIntent

    data class Preview(
        val name: String,
    ) : ExplorerIntent

    data class Pick(
        val path: String,
        val include: Boolean,
    ) : ExplorerIntent

    data object Clear : ExplorerIntent

    data object Review : ExplorerIntent

    data object Download : ExplorerIntent

    data object OpenCopy : ExplorerIntent

    data object Back : ExplorerIntent

    data object Cancel : ExplorerIntent
}

/** Navigation reads directory metadata one page at a time. */
internal class RemoteExplorer(
    private val state: MutableStateFlow<RemoteState>,
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dirty: (File) -> Boolean,
    private val reload: (File, List<File>) -> Unit,
    private val onOpen: (File, List<File>) -> Unit,
    inUse: (File) -> Boolean,
) {
    private var worker: Job? = null
    private val monitor = RemoteMonitor(state, copies, scope, ::publish, ::request)
    private val replacer = RemoteReplace(copies, ::refreshWorkspace, ::publish, ::request)
    private val worktrees = RemoteWorktrees(copies, scope, state, inUse, ::publish, ::request)
    private val git = RemoteGit(copies, ::publish, ::request)
    private val search = RemoteSearch(copies, ::publish, ::request)
    private val manager = RemoteManagement(copies, ::refreshWorkspace, ::publish, ::request)
    private val editor = RemoteEditor(::refreshWorkspace, copies, ::publish, ::request)

    private fun publish(explorer: ExplorerState?) {
        val next = monitor.transition(state.value.explorer, explorer)
        val visible =
            if (next != null && (next.management != null || next.edit != null || next.replacing != null)) {
                next.copy(gitSnapshot = null)
            } else {
                next
            }
        state.update {
            val action = visible?.git?.branchAction
            if (visible?.switchTarget != null) {
                RemoteState(
                    target = visible.switchTarget,
                    saved = it.saved,
                    explorer = visible.copy(switchTarget = null),
                )
            } else if (action?.changesFiles == true) {
                it.copy(explorer = visible, plan = null, excluded = emptySet())
            } else {
                it.copy(explorer = visible)
            }
        }
    }

    private fun request(
        before: ExplorerState,
        activity: String,
        action: suspend () -> ExplorerState,
    ) {
        val waiting = before.copy(busy = activity, error = null, message = null)
        publish(waiting)
        worker =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val result =
                    try {
                        action()
                    } catch (cancelled: CancellationException) {
                        val message =
                            when {
                                before.git?.branchAction?.isWorktree == true -> {
                                    "Worktree change interrupted. Reopen Worktrees before retrying."
                                }

                                before.git?.branchAction?.isIntegrationWrite == true -> {
                                    "Interrupted. Check Git status and history before retrying."
                                }

                                before.git?.branchAction == GitAction.RESOLVE -> {
                                    "Resolution interrupted. Check the working file and Git status on the host."
                                }

                                before.git?.branchAction?.isStashWrite == true -> {
                                    "Stash operation interrupted. Check Stashes and Git status before retrying."
                                }

                                before.git?.branchAction == GitAction.COMMIT -> {
                                    "Commit interrupted. Check Git history before retrying."
                                }

                                before.git?.branchAction?.isSync == true -> {
                                    "Sync interrupted. Fetch and check both branches before retrying."
                                }

                                before.git?.branchAction != null -> {
                                    "Branch operation interrupted. Reopen Branches to check the host before retrying."
                                }

                                before.git?.applying == true -> {
                                    "Index update interrupted. Refresh Git status before retrying."
                                }

                                before.management?.change != null -> {
                                    "Check the folder and Trash before retrying."
                                }

                                before.replacing?.confirming == true -> {
                                    "Replacement interrupted. Check the host and Edit history before retrying."
                                }

                                before.edit != null -> {
                                    "Cancelled. Review the remote file before saving again."
                                }

                                before.review != null -> {
                                    "Download cancelled. Check Pending sync for interrupted files."
                                }

                                else -> {
                                    "Cancelled."
                                }
                            }
                        val replacing = waiting.replacing?.takeUnless { it.confirming }
                        val gitState = waiting.git?.copy(applying = false, branchAction = null)
                        publish(
                            waiting
                                .copy(
                                    busy = null,
                                    management = null,
                                    replacing = replacing,
                                    git = gitState,
                                    error = message,
                                ),
                        )
                        throw cancelled
                    } catch (failure: Exception) {
                        val reason =
                            (failure as? IllegalStateException)?.message
                                ?: "Unable to browse files. Check the connection."
                        if (before.git?.branchAction?.isWorktree == true) {
                            waiting
                                .copy(
                                    busy = null,
                                    git = RemoteGitState(),
                                    error = "$reason Reopen Worktrees before retrying.",
                                )
                        } else if (before.git?.branchAction?.isIntegrationWrite == true) {
                            waiting.copy(
                                busy = null,
                                git = RemoteGitState(),
                                error = "$reason Check Git status and history before retrying.",
                            )
                        } else if (before.git?.branchAction == GitAction.RESOLVE) {
                            waiting.copy(
                                busy = null,
                                git = before.git.copy(branchAction = null),
                                error = "$reason Check the working file and Git status before retrying.",
                            )
                        } else if (before.git?.branchAction?.isStashWrite == true) {
                            waiting.copy(
                                busy = null,
                                git = RemoteGitState(),
                                error = "$reason Check Stashes and Git status before retrying.",
                            )
                        } else if (before.git?.branchAction == GitAction.COMMIT) {
                            waiting.copy(
                                busy = null,
                                git = before.git.copy(branchAction = null),
                                error = "$reason Check Git history before retrying.",
                            )
                        } else if (before.git?.branchAction?.isSync == true) {
                            waiting.copy(
                                busy = null,
                                git = RemoteGitState(),
                                error = "$reason Reopen Sync and fetch before retrying.",
                            )
                        } else if (before.git?.branchAction != null) {
                            waiting.copy(
                                busy = null,
                                git = RemoteGitState(),
                                error = "$reason Reopen Branches to check the host before retrying.",
                            )
                        } else if (before.git?.applying == true) {
                            waiting
                                .copy(
                                    busy = null,
                                    git = RemoteGitState(),
                                    error = "$reason Refresh Git status before retrying.",
                                )
                        } else if (before.management?.change != null && failure !is FolderChangeRejected) {
                            waiting.copy(
                                busy = null,
                                management = null,
                                error = "Change unconfirmed. Refresh the folder and check Trash before retrying.",
                            )
                        } else {
                            val message = if (before.edit == null) reason else "$reason Your draft is still open."
                            waiting.copy(busy = null, error = message)
                        }
                    }
                publish(result)
            }
    }

    private fun browse(
        target: SshEndpoint,
        before: ExplorerState,
        folder: String,
        offset: Int = 0,
    ) {
        request(before, "Reading folder…") {
            val query = FolderQuery(folder, offset, FOLDER_PAGE_SIZE)
            val snapshot = copies.browse(target, query, before.resolved)
            before.copy(
                resolved = snapshot.resolved,
                folder = folder,
                offset = offset,
                page = snapshot.page,
                monitor = MonitorState(enabled = before.monitor.enabled),
                skipped = snapshot.skipped,
                preview = null,
                error = null,
                message = null,
            )
        }
    }

    private fun pick(
        before: ExplorerState,
        intent: ExplorerIntent.Pick,
    ) {
        val path = intent.path
        if (!intent.include) {
            val remaining = before.selected - path
            publish(
                before.copy(
                    selected = remaining,
                    reviewing = before.reviewing && remaining.isNotEmpty(),
                    review = before.review.takeIf { remaining.isNotEmpty() },
                    error = null,
                ),
            )
            return
        }
        val bytes =
            before.preview
                ?.takeIf { it.path == path }
                ?.text
                ?.encodeToByteArray()
                ?.size
                ?: before.page
                    ?.entries
                    ?.find { !it.folder && before.relative(it.name) == path }
                    ?.bytes
                ?: return
        val selected = before.selected + (path to bytes)
        val problem =
            if (selected.size > MAX_FILES || selected.values.sum() > MAX_TOTAL_BYTES) {
                "Select up to 1,500 files and 12 MiB."
            } else {
                null
            }
        publish(
            before.copy(selected = if (problem == null) selected else before.selected, error = problem, message = null),
        )
    }

    private fun review(
        target: SshEndpoint,
        before: ExplorerState,
    ) {
        if (before.selected.isEmpty()) return
        val selecting =
            before.copy(reviewing = true, preview = null, review = null, unsaved = emptySet(), stale = emptySet())
        request(selecting, "Checking selected files…") {
            val plan = copies.selection(target, checkNotNull(before.resolved), before.selected.keys.sorted())
            val stale =
                withContext(Dispatchers.Default) {
                    plan.snapshot.files
                        .filter { file ->
                            val hash = before.previews[file.path]
                            hash != null && hash != file.hash
                        }.map { it.path }
                        .toSet()
                }
            val warning = if (stale.isEmpty()) null else "Preview changed files again to include them."
            val unsaved =
                before.selected.keys
                    .filter { dirty(plan.directory.resolve(it)) }
                    .toSet()
            selecting.copy(review = plan, unsaved = unsaved, stale = stale, error = warning, message = null)
        }
    }

    // A transfer can create a recovery entry even if interrupted before the first write.
    private suspend fun refreshWorkspace(
        target: SshEndpoint,
        invalidatePlan: Boolean,
    ) {
        val saved = state.value.saved
        val updated = if (target in saved) saved else withContext(NonCancellable) { copies.saved() }
        state.update {
            if (invalidatePlan) {
                it.copy(plan = null, saved = updated, excluded = emptySet())
            } else {
                it.copy(saved = updated)
            }
        }
    }

    private fun download(
        target: SshEndpoint,
        before: ExplorerState,
    ) {
        val plan = before.review ?: return
        val paths = before.eligible
        if (paths.isEmpty()) return
        request(before, "Downloading selected files…") {
            val files =
                try {
                    copies.download(plan, paths, dirty)
                } finally {
                    refreshWorkspace(target, invalidatePlan = true)
                }
            reload(plan.directory, files.filterNot(dirty))
            val label = if (files.size == 1) "Downloaded 1 file" else "Downloaded ${files.size} files"
            before.copy(
                downloaded = true,
                selected = before.selected - paths,
                reviewing = false,
                review = null,
                previews = before.previews - paths,
                unsaved = emptySet(),
                error = null,
                message = label,
            )
        }
    }

    fun dispatch(intent: ExplorerIntent) {
        val remote = state.value
        val target = remote.target
        val before = remote.explorer
        if (before == null) {
            if (intent == ExplorerIntent.Open && target.problem == null && remote.review == null &&
                remote.pending == null && remote.recovery == null
            ) {
                browse(target, ExplorerState(), "")
            }
            return
        }
        if (before.busy != null) {
            if (intent == ExplorerIntent.Cancel) worker?.cancel()
            return
        }
        if (before.git != null) {
            val view = before.git
            if (view.worktrees != null || intent is WorktreeIntent) {
                worktrees.dispatch(before, target, intent)
                return
            }
            if (intent == ExplorerIntent.Back && before.page == null && view.log == null &&
                view.branches == null && view.sync == null && view.commit == null &&
                view.integration == null && view.stash == null && view.conflict == null && view.status?.diff == null
            ) {
                // A failed or interrupted working tree change invalidated the folder even if no reply arrived.
                browse(target, before.copy(git = null), "")
            } else {
                git.dispatch(before, target, intent)
            }
            return
        }
        if (before.comparison != null) {
            monitor.dispatch(before, target, intent)
            return
        }
        if (intent is MonitorIntent) {
            monitor.dispatch(before, target, intent)
            return
        }
        if (before.edit != null || before.history != null) {
            editor.dispatch(before, target, intent)
            return
        }
        if (before.management != null) {
            manager.dispatch(before, target, intent)
            return
        }
        if (before.replacing != null) {
            replacer.dispatch(before, target, intent)
            return
        }
        if (before.search != null && before.preview == null && intent !is ReplaceIntent) {
            search.dispatch(before, target, intent)
            return
        }
        when (intent) {
            is GitIntent -> {
                git.dispatch(before, target, intent)
            }

            is ReplaceIntent -> {
                replacer.dispatch(before, target, intent)
            }

            is SearchIntent -> {
                search.dispatch(before, target, intent)
            }

            is ManagementIntent -> {
                manager.dispatch(before, target, intent)
            }

            is RemoteEditIntent -> {
                editor.dispatch(before, target, intent)
            }

            ExplorerIntent.Back -> {
                when {
                    before.preview != null -> {
                        publish(
                            before.copy(
                                preview = null,
                                search = before.search?.copy(opened = null),
                                error = null,
                                message = null,
                            ),
                        )
                    }

                    before.reviewing -> {
                        publish(before.copy(reviewing = false, review = null, error = null))
                    }

                    else -> {
                        publish(null)
                    }
                }
            }

            ExplorerIntent.Root -> {
                browse(target, before, "")
            }

            ExplorerIntent.Refresh -> {
                browse(target, before, before.folder, before.offset)
            }

            ExplorerIntent.Up -> {
                browse(target, before, before.folder.substringBeforeLast('/', ""))
            }

            is ExplorerIntent.Page -> {
                val offset = before.offset + if (intent.next) FOLDER_PAGE_SIZE else -FOLDER_PAGE_SIZE
                if (offset >= 0 && (offset < (before.page?.total ?: 0) || !intent.next)) {
                    browse(target, before, before.folder, offset)
                }
            }

            is ExplorerIntent.Enter -> {
                if (before.page?.entries?.any { it.name == intent.name && it.folder } == true) {
                    browse(target, before, before.relative(intent.name))
                }
            }

            is ExplorerIntent.Preview -> {
                if (before.page?.entries?.none { it.name == intent.name && !it.folder } != false) return
                val path = before.relative(intent.name)
                request(before, "Reading preview…") {
                    val text = copies.preview(target, checkNotNull(before.resolved), path)
                    before.refreshed(text)
                }
            }

            is ExplorerIntent.Pick -> {
                pick(before, intent)
            }

            ExplorerIntent.Clear -> {
                publish(before.copy(selected = emptyMap(), error = null))
            }

            ExplorerIntent.Review -> {
                review(target, before)
            }

            ExplorerIntent.Download -> {
                download(target, before)
            }

            ExplorerIntent.OpenCopy -> {
                if (before.downloaded) onOpen(copies.directory(target), emptyList())
            }

            is MonitorIntent, ExplorerIntent.Open, ExplorerIntent.Cancel -> {
                return
            }
        }
    }
}
