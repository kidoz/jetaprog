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
    val edit: RemoteEdit? = null,
    val management: ManagementState? = null,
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
) {
    private var worker: Job? = null
    private val manager = RemoteManagement(copies, ::refreshWorkspace, ::publish, ::request)
    private val editor = RemoteEditor(::refreshWorkspace, copies, ::publish, ::request)

    private fun publish(explorer: ExplorerState?) {
        state.update { it.copy(explorer = explorer) }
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
                                before.management?.change != null -> "Check the folder and Trash before retrying."
                                before.edit != null -> "Cancelled. Review the remote file before saving again."
                                before.review != null -> "Download cancelled. Check Pending sync for interrupted files."
                                else -> "Cancelled."
                            }
                        publish(waiting.copy(busy = null, management = null, error = message))
                        throw cancelled
                    } catch (failure: Exception) {
                        val reason =
                            (failure as? IllegalStateException)?.message
                                ?: "Unable to browse files. Check the connection."
                        if (before.management?.change != null && failure !is FolderChangeRejected) {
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
        val item = before.page?.entries?.find { !it.folder && before.relative(it.name) == path } ?: return
        val selected = before.selected + (path to item.bytes)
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
        if (before.edit != null || before.history != null) {
            editor.dispatch(before, target, intent)
            return
        }
        if (before.management != null) {
            manager.dispatch(before, target, intent)
            return
        }
        when (intent) {
            is ManagementIntent -> {
                manager.dispatch(before, target, intent)
            }

            is RemoteEditIntent -> {
                editor.dispatch(before, target, intent)
            }

            ExplorerIntent.Back -> {
                when {
                    before.preview != null -> publish(before.copy(preview = null, error = null))
                    before.reviewing -> publish(before.copy(reviewing = false, review = null, error = null))
                    else -> publish(null)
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
                    val hash = withContext(Dispatchers.Default) { text.hash }
                    before
                        .copy(
                            preview = text,
                            page =
                                before.page.copy(
                                    entries =
                                        before.page.entries.map {
                                            if (it.name == intent.name) it.copy(version = text.version) else it
                                        },
                                ),
                            previews = before.previews + (path to hash),
                            error = null,
                            message = null,
                        )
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

            ExplorerIntent.Open, ExplorerIntent.Cancel -> {
                return
            }
        }
    }
}
