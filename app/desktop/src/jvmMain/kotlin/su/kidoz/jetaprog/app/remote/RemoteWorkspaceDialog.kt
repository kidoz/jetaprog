package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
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
    val busy: String? = null,
    val notice: String? = null,
    val error: String? = null,
)

internal sealed interface RemoteIntent {
    data class Edit(
        val target: SshEndpoint,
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
    private val onOpen: (File, List<File>) -> Unit,
) {
    val state = MutableStateFlow(RemoteState())

    suspend fun load(current: String?) {
        val saved = copies.saved()
        val target = saved.find { copies.directory(it).path == current }
        state.update { before ->
            val initial = target?.takeIf { before.target == SshEndpoint("", "") }
            before.copy(saved = saved, target = initial ?: before.target)
        }
    }

    fun dispatch(intent: RemoteIntent) {
        val before = state.value
        if (before.busy != null) return
        val target = before.target
        val plan = before.plan
        val activity =
            when (intent) {
                is RemoteIntent.Edit -> {
                    state.value = RemoteState(intent.target, before.saved)
                    return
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
                when (intent) {
                    RemoteIntent.Compare -> {
                        state.updateAfterCompare(copies.compare(target), null)
                    }

                    RemoteIntent.Download -> {
                        val preview = checkNotNull(plan)
                        val updated = copies.download(preview, dirty)
                        onOpen(preview.directory, updated)
                    }

                    is RemoteIntent.Push -> {
                        copies.upload(checkNotNull(plan), intent.change, dirty)
                        val message = "Uploaded ${intent.change.path}"
                        state.update { it.copy(notice = message, plan = null) }
                        state.updateAfterCompare(copies.compare(target), message)
                    }

                    is RemoteIntent.Edit -> {
                        return@launch
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = if (failure is IllegalStateException) failure.message else null
                state.update {
                    it.copy(plan = null, error = reason ?: "Could not sync files. Check permissions and compare again.")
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
        update { it.copy(plan = plan, notice = message) }
    }
}

@Composable
internal fun RemoteWorkspaceDialog(
    window: ProjectWindow,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
    onTerminal: ((SshEndpoint) -> Unit)? = null,
    onRunRemote: (() -> Unit)? = null,
) {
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
            }) { root, changed ->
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
                onOpen(root.path)
            }
        }
    LaunchedEffect(model) { model.load(current) }
    val state by model.state.collectAsState()
    val matched = state.target in state.saved && current != null && copies.directory(state.target).path == current
    RemotePanel(state, model::dispatch, onDismiss, onTerminal?.takeIf { matched }, onRunRemote?.takeIf { matched })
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
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val idle = state.busy == null
    val target = state.target
    val plan = state.plan

    fun edit(value: SshEndpoint) = dispatch(RemoteIntent.Edit(value))
    DialogOverlay(true, onDismiss) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Remote Workspaces",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                IntelliJButton(if (idle) "Close" else "Cancel", onDismiss)
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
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
                    "Compare reads UTF-8 files into memory. Hidden files, links and common build folders are excluded.",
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
                    if (onTerminal != null) IntelliJButton("Open SSH terminal", { onTerminal(target) }, enabled = idle)
                    if (onRunRemote != null) IntelliJButton("Run over SSH…", onRunRemote, enabled = idle)
                }
                state.busy?.let { Text(it, color = colors.textSecondary) }
                state.notice?.let { Text(it, color = colors.success) }
                state.error?.let { Text(it, color = colors.error) }
                if (plan != null) {
                    HorizontalDivider(color = colors.border)
                    Text(plan.summary(), color = colors.textPrimary)
                    Text(
                        "Edits, builds and agents use the local copy. Upload saved files individually. " +
                            "Conflicts and deletions stay untouched.",
                        color = colors.textSecondary,
                    )
                    val label =
                        when {
                            plan.downloads.isNotEmpty() -> "Download ${plan.downloads.size} and open"
                            onTerminal == null -> "Open local copy"
                            else -> "Done"
                        }
                    IntelliJButton(
                        label,
                        { dispatch(RemoteIntent.Download) },
                        style = ButtonStyle.PRIMARY,
                        enabled = idle,
                    )
                    if (plan.changes.isNotEmpty()) {
                        LazyColumn(
                            Modifier.heightIn(max = Dimensions.popupSearchHeight.dp),
                            verticalArrangement = space,
                        ) {
                            items(plan.changes, key = { it.path }) { change ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                                    Text(change.path, Modifier.weight(1f), color = colors.textPrimary)
                                    if (change.direction == SyncDirection.PUSH) {
                                        IntelliJButton(
                                            "Upload",
                                            { dispatch(RemoteIntent.Push(change)) },
                                            enabled = idle,
                                        )
                                    } else {
                                        val incoming = change.direction == SyncDirection.PULL
                                        val tint = if (incoming) colors.textSecondary else colors.warning
                                        Text(change.direction.label, color = tint)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
