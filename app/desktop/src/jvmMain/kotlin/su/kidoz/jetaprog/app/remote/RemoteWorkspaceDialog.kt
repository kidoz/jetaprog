package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.EditorIntent
import java.io.File

@Immutable
internal data class RemoteState(
    val target: SshEndpoint = SshEndpoint("", ""),
    val saved: List<SshEndpoint> = emptyList(),
    val plan: RemotePlan? = null,
    val excluded: Set<String> = emptySet(),
    val queue: QueueState? = null,
    val explorer: ExplorerState? = null,
    val review: FileReview? = null,
    val recovery: List<Recovery>? = null,
    val pending: List<PendingSync>? = null,
    val resumeDraft: Boolean = false,
    val draftStatus: String? = null,
    val draftSaved: Boolean = false,
    val activeDraft: MergeDraft? = null,
    val busy: String? = null,
    val notice: String? = null,
    val error: String? = null,
)

internal sealed interface RemoteIntent {
    data class Edit(
        val target: SshEndpoint,
    ) : RemoteIntent

    data class Select(
        val path: String?,
        val included: Boolean,
    ) : RemoteIntent

    data class Review(
        val change: RemoteChange,
    ) : RemoteIntent

    data object Back : RemoteIntent

    data class Resolve(
        val review: FileReview,
        val source: SyncSource,
    ) : RemoteIntent

    data class Merge(
        val review: FileReview,
        val result: String,
    ) : RemoteIntent

    data class Draft(
        val review: FileReview,
        val content: MergeDraft,
    ) : RemoteIntent

    data object Pending : RemoteIntent

    data class Resume(
        val entry: PendingSync,
    ) : RemoteIntent

    data class Retry(
        val entry: PendingSync,
    ) : RemoteIntent

    data class Discard(
        val entry: PendingSync,
    ) : RemoteIntent

    data object Backups : RemoteIntent

    data class Restore(
        val entry: Recovery,
        val source: SyncSource,
    ) : RemoteIntent

    data object Compare : RemoteIntent

    data object Download : RemoteIntent

    data class Push(
        val change: RemoteChange,
    ) : RemoteIntent
}

/** The dialog owns its scope. Closing it cancels any in-flight OpenSSH command. */
internal class RemoteModel(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dirty: (File) -> Boolean,
    private val reload: (File, List<File>) -> Unit = { _, _ -> },
    inUse: (File) -> Boolean = { false },
    private val onOpen: (File, List<File>) -> Unit,
) {
    val state = MutableStateFlow(RemoteState())

    private val explorer = RemoteExplorer(state, copies, scope, dirty, reload, onOpen, inUse)
    private val transfers = RemoteQueue(state, copies, scope, dirty, reload) { dispatch(RemoteIntent.Compare) }
    private var draftJob: Job? = null
    private var latestDraft: PendingSync? = null
    private var revision = 0L

    // Serialize writes and finish the latest edit even if the dialog closes during a save.
    private fun saveDraft(
        before: RemoteState,
        intent: RemoteIntent.Draft,
    ) {
        if (before.review !== intent.review || before.plan == null) return
        val previous = draftJob
        val sequence = ++revision
        state.update { it.copy(draftStatus = "Saving draft…", activeDraft = intent.content, draftSaved = false) }
        draftJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    previous?.join()
                    if (sequence != revision) return@withContext
                    var saved = false
                    val message =
                        try {
                            latestDraft = copies.saveDraft(before.plan, intent.review, intent.content, latestDraft)
                            saved = true
                            "Draft saved locally"
                        } catch (failure: Exception) {
                            (failure as? IllegalStateException)?.message
                                ?: "Draft could not be saved. Keep this editor open."
                        }
                    state.update {
                        if (it.review === intent.review &&
                            sequence == revision
                        ) {
                            it.copy(draftStatus = message, draftSaved = saved)
                        } else {
                            it
                        }
                    }
                }
            }
    }

    suspend fun load(current: String?) {
        val saved = copies.saved()
        val target = saved.find { copies.directory(it).path == current }
        state.update { before ->
            val initial = target?.takeIf { before.target == SshEndpoint("", "") }
            before.copy(saved = saved, target = initial ?: before.target)
        }
    }

    private suspend fun saveMerge(
        preview: RemotePlan,
        intent: RemoteIntent.Merge,
    ) {
        val change = intent.review.change
        var written: File? = null
        try {
            copies.merge(preview, change, intent.result, { written = it }, latestDraft, dirty)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            val entries = copies.pending(preview.endpoint)
            val resultHash = intent.result.digest()
            if (written == null && (
                    resultHash != change.local ||
                        entries.none {
                            !it.downloading && it.draft == null && it.path == change.path &&
                                it.local == resultHash
                        }
                )
            ) {
                throw failure
            }
            state.update {
                it.copy(
                    review = null,
                    plan = null,
                    draftStatus = null,
                    activeDraft = null,
                    resumeDraft = false,
                    draftSaved = false,
                    pending = entries,
                )
            }
            error("Local merge saved. Verify the upload before continuing.")
        } finally {
            written?.let { reload(preview.directory, listOf(it)) }
        }
    }

    fun dispatch(intent: RemoteIntent) {
        val before = state.value
        if (before.busy != null) return
        if (before.queue != null && intent !is QueueIntent) return
        if (before.explorer != null && intent !is ExplorerIntent) return
        val target = before.target
        val plan = before.plan
        val activity =
            when (intent) {
                is ExplorerIntent -> {
                    explorer.dispatch(intent)
                    return
                }

                is QueueIntent -> {
                    transfers.dispatch(intent)
                    return
                }

                is RemoteIntent.Edit -> {
                    state.value = RemoteState(intent.target, before.saved)
                    return
                }

                is RemoteIntent.Select -> {
                    val paths =
                        plan
                            ?.downloads
                            .orEmpty()
                            .filter { intent.path == null || it.path == intent.path }
                            .map { it.path }
                            .toSet()
                    val excluded = if (intent.included) before.excluded - paths else before.excluded + paths
                    state.value = before.copy(excluded = excluded)
                    return
                }

                RemoteIntent.Back -> {
                    state.value =
                        before.copy(
                            review = null,
                            recovery = null,
                            pending = null,
                            resumeDraft = false,
                            draftStatus = null,
                            activeDraft = null,
                            error = null,
                        )
                    return
                }

                is RemoteIntent.Draft -> {
                    saveDraft(before, intent)
                    return
                }

                RemoteIntent.Pending -> {
                    "Reading pending sync…"
                }

                is RemoteIntent.Resume -> {
                    "Checking the draft against both files…"
                }

                is RemoteIntent.Retry -> {
                    "Verifying the transfer…"
                }

                is RemoteIntent.Discard -> {
                    "Discarding pending item…"
                }

                is RemoteIntent.Review -> {
                    "Reading saved file…"
                }

                is RemoteIntent.Resolve -> {
                    if (before.review !== intent.review) return
                    "Resolving ${intent.review.change.path}…"
                }

                is RemoteIntent.Merge -> {
                    if (before.review !== intent.review) return
                    "Saving and uploading the merge…"
                }

                RemoteIntent.Backups -> {
                    "Reading backups…"
                }

                is RemoteIntent.Restore -> {
                    if (intent.entry !in before.recovery.orEmpty()) return
                    "Restoring local file…"
                }

                RemoteIntent.Compare -> {
                    "Comparing…"
                }

                RemoteIntent.Download -> {
                    "Saving local copy…"
                }

                is RemoteIntent.Push -> {
                    "Uploading ${intent.change.path}…"
                }
            }
        state.value = before.copy(busy = activity, error = null, notice = null)
        scope.launch {
            try {
                draftJob?.join()
                when (intent) {
                    is RemoteIntent.Draft -> {
                        return@launch
                    }

                    RemoteIntent.Pending -> {
                        val entries = copies.pending(target)
                        state.update { it.copy(pending = entries) }
                    }

                    is RemoteIntent.Discard -> {
                        copies.discard(target, intent.entry)
                        val entries = copies.pending(target)
                        state.update { it.copy(pending = entries, notice = "Discarded pending item. Files unchanged.") }
                    }

                    is RemoteIntent.Retry -> {
                        val message =
                            if (intent.entry.downloading) {
                                val files = copies.retryDownload(target, intent.entry, dirty)
                                if (files.isNotEmpty()) reload(copies.directory(target), files)
                                if (files.isEmpty()) "Already downloaded" else "Downloaded"
                            } else {
                                val accepted = copies.retry(target, intent.entry, dirty)
                                if (accepted) "Already uploaded" else "Uploaded"
                            }
                        val entries = copies.pending(target)
                        state.update {
                            it.copy(pending = entries, plan = null, notice = "$message ${intent.entry.label}")
                        }
                    }

                    is RemoteIntent.Resume -> {
                        val fresh = copies.compare(target)
                        val change = fresh.changes.find { it.path == intent.entry.path && it.reviewable }
                        val review = change?.let { copies.review(fresh, it) }
                        check(review != null && review.pending == intent.entry) {
                            "The files or draft changed. Preview the draft and compare again."
                        }
                        latestDraft = review.pending
                        state.update {
                            it
                                .copy(
                                    plan = fresh,
                                    review = review,
                                    pending = null,
                                    resumeDraft = true,
                                    activeDraft = intent.entry.draft,
                                    draftStatus = "Draft restored",
                                    draftSaved = true,
                                )
                        }
                    }

                    RemoteIntent.Compare -> {
                        state.updateAfterCompare(copies.compare(target), null)
                    }

                    RemoteIntent.Download -> {
                        val preview = checkNotNull(plan)
                        val selected = preview.downloads.map { it.path }.toSet() - before.excluded
                        val updated = copies.download(preview, selected, dirty)
                        reload(preview.directory, updated)
                        onOpen(preview.directory, updated)
                    }

                    is RemoteIntent.Push -> {
                        copies.upload(checkNotNull(plan), intent.change, dirty)
                        val message = "Uploaded ${intent.change.path}"
                        state.update { it.copy(notice = message, plan = null) }
                        state.updateAfterCompare(copies.compare(target), message)
                    }

                    is RemoteIntent.Review -> {
                        val review = copies.review(checkNotNull(plan), intent.change)
                        latestDraft = review.pending
                        val status = if (review.pending != null) "Draft restored" else null
                        state.update {
                            it
                                .copy(
                                    review = review,
                                    draftStatus = status,
                                    activeDraft = review.pending?.draft,
                                    draftSaved = review.pending != null,
                                )
                        }
                    }

                    is RemoteIntent.Resolve -> {
                        val change = intent.review.change
                        val preview = checkNotNull(plan)
                        val updated = copies.resolve(preview, change, intent.source, dirty)
                        if (updated.isNotEmpty()) reload(preview.directory, updated)
                        val message = "Resolved ${change.path}"
                        state.update {
                            it
                                .copy(
                                    notice = message,
                                    plan = null,
                                    review = null,
                                    resumeDraft = false,
                                    draftStatus = null,
                                    activeDraft = null,
                                )
                        }
                        state.updateAfterCompare(copies.compare(target), message)
                    }

                    is RemoteIntent.Merge -> {
                        val preview = checkNotNull(plan)
                        val change = intent.review.change
                        saveMerge(preview, intent)
                        val message = "Merged ${change.path}"
                        state.update {
                            it
                                .copy(
                                    notice = message,
                                    plan = null,
                                    review = null,
                                    resumeDraft = false,
                                    draftStatus = null,
                                    activeDraft = null,
                                )
                        }
                        state.updateAfterCompare(copies.compare(target), message)
                    }

                    RemoteIntent.Backups -> {
                        val recovery = copies.recovery(target)
                        state.update { it.copy(recovery = recovery, pending = null) }
                    }

                    is RemoteIntent.Restore -> {
                        val file = copies.restore(target, intent.entry, intent.source, dirty)
                        reload(copies.directory(target), listOf(file))
                        val message = "Restored ${intent.entry.backup.path} locally. Compare again before uploading."
                        state.update { it.copy(plan = null, recovery = null, notice = message) }
                    }

                    is ExplorerIntent, is QueueIntent -> {
                        return@launch
                    }

                    is RemoteIntent.Edit, is RemoteIntent.Select, RemoteIntent.Back -> {
                        return@launch
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = if (failure is IllegalStateException) failure.message else null
                state.update {
                    val message = reason ?: "Could not sync files. Check permissions and compare again."
                    if ((intent is RemoteIntent.Merge && it.review != null) || it.pending != null) {
                        it.copy(error = message)
                    } else {
                        it.copy(
                            plan = null,
                            review = null,
                            recovery = null,
                            error = message,
                            draftStatus = null,
                            activeDraft = null,
                            resumeDraft = false,
                            draftSaved = false,
                        )
                    }
                }
            } finally {
                state.update { it.copy(busy = null) }
            }
        }
    }

    private fun MutableStateFlow<RemoteState>.updateAfterCompare(
        plan: RemotePlan,
        message: String?,
    ) {
        val paths = plan.downloads.map { it.path }.toSet()
        update { it.copy(plan = plan, notice = message, excluded = it.excluded.intersect(paths)) }
    }
}

@Composable
internal fun RemoteWorkspaceDialog(
    window: ProjectWindow,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
    onTerminal: ((SshEndpoint) -> Unit)? = null,
    onRunRemote: (() -> Unit)? = null,
    startDashboard: Boolean = false,
) {
    var dashboard by remember { mutableStateOf(startDashboard) }
    val scope = rememberCoroutineScope()
    val current =
        window.app.session.value
            ?.projectPath
    val copies = window.app.remoteCopies
    val model =
        remember(window) {
            RemoteModel(copies, scope, dirty = { file ->
                window.workspaceWindows.any { owner ->
                    owner.app.session.value?.editorViewModel?.state?.value?.tabs.orEmpty().any { tab ->
                        (tab.isDirty || tab.replacementPreview != null) && File(tab.uri.value.filePath()) == file
                    }
                }
            }, reload = { root, changed ->
                window.workspaceWindows.forEach { owner ->
                    val project = owner.app.session.value
                    if (project != null && project.projectPath == root.path) {
                        val editor = project.editorViewModel
                        val open =
                            editor.state.value.tabs
                                .map { File(it.uri.value.filePath()) }
                                .toSet()
                        changed.filter { it in open }.forEach { editor.dispatch(EditorIntent.ReloadFile(it.path)) }
                    }
                }
            }, inUse = { root ->
                window.workspaceWindows.any { owner ->
                    owner.app.session.value
                        ?.projectPath == root.path
                }
            }) { root, _ -> onOpen(root.path) }
        }
    val state by model.state.collectAsState()
    val matched = state.target in state.saved && current != null && copies.directory(state.target).path == current
    if (dashboard) {
        RemoteDashboard(window, onOpen, onDismiss, { target ->
            dashboard = false
            model.dispatch(RemoteIntent.Edit(target))
            model.dispatch(RemoteIntent.Pending)
        }, { target ->
            dashboard = false
            model.dispatch(RemoteIntent.Edit(target))
            model.dispatch(ExplorerIntent.Open)
        }) { target ->
            dashboard = false
            if (target != null) {
                model.dispatch(RemoteIntent.Edit(target))
                if (target.problem == null) model.dispatch(RemoteIntent.Compare)
            }
        }
    } else {
        LaunchedEffect(model) { model.load(current) }
        RemotePanel(
            state,
            model::dispatch,
            onDismiss,
            onTerminal?.takeIf { matched },
            onRunRemote?.takeIf { matched },
        ) {
            dashboard = true
        }
    }
}

private fun RemotePlan.summary(): String {
    val files = if (snapshot.files.size == 1) "1 remote file" else "${snapshot.files.size} remote files"
    val count =
        when (changes.size) {
            0 -> "No differences"
            1 -> "1 difference"
            else -> "${changes.size} differences"
        }
    return "$files · ${snapshot.skipped} skipped · $count"
}

@Composable
internal fun RemotePanel(
    state: RemoteState,
    dispatch: (RemoteIntent) -> Unit,
    onDismiss: () -> Unit,
    onTerminal: ((SshEndpoint) -> Unit)? = null,
    onRunRemote: (() -> Unit)? = null,
    onDashboard: (() -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val idle = state.busy == null
    val target = state.target
    val plan = state.plan

    val list = rememberLazyListState()
    if (state.explorer != null) {
        RemoteExplorerPanel(target, state.explorer, dispatch)
        return
    }
    if (state.queue != null) {
        RemoteQueuePanel(target, state.queue, dispatch, onDismiss)
        return
    }
    if (state.pending != null) {
        PendingSyncPanel(state, dispatch)
        return
    }
    if (state.recovery != null) {
        RecoveryPanel(state, dispatch)
        return
    }
    if (state.review != null) {
        RemoteFileReview(state, dispatch, onDismiss)
        return
    }

    fun edit(value: SshEndpoint) = dispatch(RemoteIntent.Edit(value))
    DialogOverlay(true, onDismiss) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                Text(
                    "Remote Workspaces",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                onDashboard?.let { IntelliJButton("Dashboard", it, enabled = idle) }
                IntelliJButton(if (idle) "Close" else "Cancel", onDismiss)
            }
            LazyColumn(
                Modifier.weight(1f, fill = false),
                state = list,
                verticalArrangement = space,
            ) {
                item {
                    Column(verticalArrangement = space) {
                        if (state.saved.isNotEmpty()) {
                            IntelliJDropdown(
                                state.saved.find { it == target },
                                listOf(null) + state.saved,
                                { edit(it ?: SshEndpoint("", "")) },
                                Modifier.fillMaxWidth(),
                                label = "Saved workspaces",
                                itemToString = { it?.label ?: "New connection" },
                                enabled = idle,
                            )
                        }
                        Row(horizontalArrangement = space) {
                            IntelliJTextField(
                                target.host,
                                { edit(target.copy(host = it)) },
                                Modifier.weight(3f),
                                label = "SSH host",
                                placeholder = "user@host or SSH alias",
                                enabled = idle,
                            )
                            IntelliJTextField(
                                target.port,
                                { edit(target.copy(port = it)) },
                                Modifier.weight(1f),
                                label = "Port",
                                placeholder = "Config",
                                enabled = idle,
                            )
                        }
                        IntelliJTextField(
                            target.folder,
                            { edit(target.copy(folder = it)) },
                            label = "Remote folder",
                            placeholder = "/home/user/project",
                            enabled = idle,
                        )
                        Text(
                            "Uses OpenSSH keys and verified hosts. The remote shell needs Python 3.",
                            color = colors.textSecondary,
                        )
                        Text(
                            "Compare reads UTF-8 files into memory. It skips hidden files, links and common build folders.",
                            color = colors.textSecondary,
                        )
                        if (target.host.isNotEmpty() && target.folder.isNotEmpty()) {
                            target.problem?.let { Text(it, color = colors.warning) }
                        }
                        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                            IntelliJButton(
                                if (plan == null) "Connect and compare" else "Compare again",
                                { dispatch(RemoteIntent.Compare) },
                                enabled = idle && target.problem == null,
                                style = if (plan == null) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                            )
                            IntelliJButton(
                                "Browse files…",
                                { dispatch(ExplorerIntent.Open) },
                                enabled = idle && target.problem == null,
                            )
                            if (onTerminal !=
                                null
                            ) {
                                IntelliJButton("Open SSH terminal", { onTerminal(target) }, enabled = idle)
                            }
                            if (target in state.saved || plan != null) {
                                IntelliJButton("Pending sync…", { dispatch(RemoteIntent.Pending) }, enabled = idle)
                                IntelliJButton("Backups…", { dispatch(RemoteIntent.Backups) }, enabled = idle)
                            }
                            if (onRunRemote != null) IntelliJButton("Run over SSH…", onRunRemote, enabled = idle)
                        }
                        state.busy?.let { Text(it, color = colors.textSecondary) }
                        state.notice?.let { Text(it, color = colors.success) }
                        state.error?.let { Text(it, color = colors.error) }
                        if (plan != null) {
                            HorizontalDivider(color = colors.border)
                            Text(plan.summary(), color = colors.textPrimary)
                            Text(
                                "Use Sync queue for multiple uploads or downloads. " +
                                    "Resolve conflicts separately. Deletions are never transferred.",
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
                if (plan != null) {
                    stickyHeader {
                        val incoming = plan.downloads
                        val count = incoming.count { it.path !in state.excluded }
                        val label =
                            when {
                                count > 0 -> "Download $count and open"
                                onTerminal == null -> "Open local copy"
                                else -> "Done"
                            }
                        FlowRow(
                            Modifier.fillMaxWidth().background(colors.toolWindowBackground),
                            horizontalArrangement = space,
                            verticalArrangement = space,
                        ) {
                            IntelliJButton(
                                label,
                                { dispatch(RemoteIntent.Download) },
                                style = ButtonStyle.PRIMARY,
                                enabled = idle,
                            )
                            if (plan.changes.any { !it.needsResolution }) {
                                IntelliJButton("Sync queue…", { dispatch(QueueIntent.Open) }, enabled = idle)
                            }
                            if (incoming.size > 1) {
                                val all = count == incoming.size
                                IntelliJButton(
                                    if (all) "Clear selection" else "Select all",
                                    { dispatch(RemoteIntent.Select(null, !all)) },
                                    enabled = idle,
                                )
                            }
                        }
                    }
                    items(plan.changes, key = { it.path }) { change ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                            if (change.direction == SyncDirection.PULL) {
                                IntelliJCheckbox(
                                    change.path !in state.excluded,
                                    { dispatch(RemoteIntent.Select(change.path, it)) },
                                    enabled = idle,
                                    accessibleLabel = "Download ${change.path}",
                                )
                            }
                            Text(change.path, Modifier.weight(1f), color = colors.textPrimary)
                            if (!change.reviewable) {
                                Text("Unsupported local file", color = colors.warning)
                                return@Row
                            }
                            if (change.direction == SyncDirection.PUSH) {
                                IntelliJButton(
                                    "Upload",
                                    { dispatch(RemoteIntent.Push(change)) },
                                    enabled = idle,
                                )
                            } else {
                                val tint = if (change.needsResolution) colors.warning else colors.textSecondary
                                Text(change.direction.label, color = tint)
                            }
                            val action = if (change.needsResolution) "Resolve…" else "Diff"
                            IntelliJButton(
                                action,
                                { dispatch(RemoteIntent.Review(change)) },
                                modifier = Modifier.semantics { contentDescription = "$action ${change.path}" },
                                enabled = idle,
                            )
                        }
                    }
                }
            }
        }
    }
}
