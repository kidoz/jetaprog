package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.PendingProjectTransition
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerDialog
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerEffect
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerIntent
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerViewModel
import su.kidoz.jetaprog.app.ui.editor.DiskComparison
import su.kidoz.jetaprog.app.ui.editor.recoveryRequest
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.app.viewmodel.TabCloseRequest
import su.kidoz.jetaprog.app.viewmodel.needsRecovery
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.platform.filesystem.FileSystem

@Composable
internal fun PendingProjectDialog(
    window: ProjectWindows.ProjectWindow,
    transition: PendingProjectTransition,
    lastWindow: Boolean,
    transitionScope: CoroutineScope,
) {
    val session by window.app.session.collectAsState()
    val model = session?.editorViewModel
    val editor = model?.state?.collectAsState()?.value
    var selected by remember(transition) { mutableStateOf<RecoverySource?>(null) }
    var failure by remember(transition) { mutableStateOf(false) }
    val source = selected
    val action =
        when (transition) {
            is PendingProjectTransition.OpenProject -> "Open project"
            PendingProjectTransition.CloseProject -> "Close project"
            PendingProjectTransition.Exit -> if (lastWindow) "Exit JetaProg" else "Close window"
        }
    val destination = (transition as? PendingProjectTransition.OpenProject)?.projectPath
    val review: () -> Unit = { transitionScope.launch { window.reviewTransition() } }
    when {
        source != null && model != null -> {
            TransitionPicker(window.app.fileSystem, model, source) { failed ->
                failure = failed
                selected = null
            }
        }

        failure -> {
            RecoveryFailure(review) { failure = false }
        }

        editor != null && !editor.hasUnsavedChanges -> {
            ConfirmationDialog(
                title = "$action?",
                message = "No unsaved changes remain." + (destination?.let { "\n\nOpen $it?" } ?: ""),
                confirmLabel = action,
                onConfirm = { transitionScope.launch { window.resumeTransition(saveAll = true, requireClean = true) } },
                onDismiss = window::cancelTransition,
                destructive = false,
            )
        }

        editor != null && editor.tabs.any { it.needsRecovery } -> {
            MissingFileTransitionDialog(
                title = "$action?",
                destination = destination,
                files = model.transitionFiles(editor),
                onRecover = { selected = it },
                onReview = review,
                onCancel = window::cancelTransition,
                onDiscard = {
                    transitionScope.launch {
                        window.resumeTransition(
                            saveAll = false,
                            confirmedFiles = it,
                        )
                    }
                },
            )
        }

        else -> {
            ProjectTransitionDialog(
                transition = transition,
                lastWindow = lastWindow,
                editor = editor,
                onReview = review,
                onDiscard = { transitionScope.launch { window.resumeTransition(saveAll = false) } },
                onCancel = window::cancelTransition,
                onSaveAll = { transitionScope.launch { window.resumeTransition(saveAll = true) } },
            )
        }
    }
}

@Composable
internal fun RecoveryFailure(
    onReview: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmationDialog(
        title = "File wasn’t saved",
        message = "Check the latest file state and choose an unused name in a writable folder.",
        confirmLabel = "Review",
        onConfirm = onReview,
        onDismiss = onDismiss,
        destructive = false,
    )
}

@Composable
internal fun TransitionPicker(
    fileSystem: FileSystem,
    model: EditorViewModel,
    source: RecoverySource,
    close: TabCloseRequest? = null,
    onFinish: (failed: Boolean) -> Unit,
) {
    var savingCopy by remember(source) { mutableStateOf(false) }
    if (source.tab.diskChange != null && !savingCopy) {
        val editor by model.state.collectAsState()
        val latest = model.transitionFiles(editor).firstOrNull { it.tab.uri == source.tab.uri }
        if (latest?.tab !== source.tab || latest.version != source.version) {
            LaunchedEffect(Unit) { onFinish(false) }
            return
        }
        val scope = rememberCoroutineScope()
        val local = remember(source) { model.comparisonText(source) }
        if (local == null) {
            LaunchedEffect(Unit) { onFinish(false) }
            return
        }
        RecoveryComparison(
            source,
            local,
            onBack = { onFinish(false) },
            onCopy = { savingCopy = true },
            onReload = {
                scope.launch {
                    model.reloadTransitionFile(source, close)
                    onFinish(false)
                }
            },
        )
        return
    }
    // Keep recovery separate from the main editor's picker, which follows the active tab.
    val picker = remember(source) { FilePickerViewModel(fileSystem) }
    DisposableEffect(picker) { onDispose { picker.dispose() } }
    val state by picker.state.collectAsState()
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(picker) {
        picker.perform(FilePickerIntent.Show(recoveryRequest(source)))
        val result = picker.effects.first() as FilePickerEffect.Picked
        val saved = model.recoverTransitionFile(source, result.path, close)
        // If the watcher replaced this snapshot, return to the updated list instead of a generic save error.
        finish(
            !saved &&
                model.state.value.tabs
                    .any { it === source.tab },
        )
    }
    if (!state.isVisible) {
        DialogOverlay(isVisible = true, onDismiss = {}) {
            DialogContainer {
                Text(
                    "Recovering ${source.tab.name}…",
                    modifier = Modifier.focusable(),
                    color = LocalIntelliJColors.current.textPrimary,
                )
            }
        }
        return
    }
    FilePickerDialog(
        state = state,
        onIntent = { if (it == FilePickerIntent.Dismiss) finish(false) else picker.dispatch(it) },
    )
}

@Composable
internal fun RecoveryComparison(
    source: RecoverySource,
    local: String,
    onBack: () -> Unit,
    onCopy: () -> Unit,
    onReload: () -> Unit,
) {
    val tab = source.tab
    val change = tab.diskChange ?: return
    var confirming by remember(source) { mutableStateOf(false) }
    val draft = tab.replacementPreview != null
    if (confirming) {
        val loss = if (draft) "your draft and unsaved edits" else "your unsaved edits"
        ConfirmationDialog(
            title = "Reload from disk?",
            message = "Reloading ${tab.name} discards $loss and clears undo history.\n\n" + tab.uri.value.filePath(),
            confirmLabel = "Reload from disk",
            onDismiss = { confirming = false },
            onConfirm = onReload,
        )
    } else {
        DiskComparison(
            name = tab.uri.value.filePath(),
            local = local,
            disk = change.content,
            draft = draft,
            reload = { confirming = true },
            keep = onBack,
            saveCopy = onCopy,
        )
    }
}

@Composable
internal fun MissingFileTransitionDialog(
    title: String,
    destination: String?,
    files: List<RecoverySource>,
    onRecover: (RecoverySource) -> Unit,
    onReview: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: (List<RecoverySource>) -> Unit,
    kept: String? = null,
    single: Boolean = false,
) {
    val discard =
        when {
            single -> "Discard"
            kept != null -> "Discard listed"
            else -> "Discard all"
        }
    val conflict = files.any { it.tab.diskChange != null }
    val draft = files.any { it.tab.replacementPreview != null }
    var confirming by remember(files) { mutableStateOf(false) }
    if (confirming && !draft && !conflict) {
        ConfirmationDialog(
            title = if (single || kept != null) "Discard unsaved changes?" else "Discard all unsaved changes?",
            message =
                (
                    if (single) {
                        "This file is missing. Closing it will discard the editor copy.\n\n"
                    } else {
                        "Changes to these files will be lost. Missing files cannot be restored from disk.\n\n"
                    }
                ) +
                    files.joinToString("\n") {
                        "• " +
                            it.tab.uri.value
                                .filePath()
                    },
            confirmLabel = discard,
            onConfirm = { onDiscard(files) },
            onDismiss = { confirming = false },
        )
        return
    }
    IntelliJDialog(
        onDismissRequest = onCancel,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogNewProjectWidth.dp,
    ) {
        val cancel = remember { FocusRequester() }
        LaunchedEffect(Unit) { cancel.requestFocus() }
        val colors = LocalIntelliJColors.current
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.xl.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Text(
                when {
                    conflict -> "Compare the changed files before closing. Save a separate copy or reload from disk."
                    single -> "Save this missing file under a new name. Existing files won’t be overwritten."
                    else -> "Save each missing file under a new name. Existing files won’t be overwritten."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = Dimensions.dialogFilePickerListHeight.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                val context = kept ?: destination?.let { "Opening $it" }
                if (context != null) {
                    Text(
                        context,
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                files.sortedByDescending { it.tab.needsRecovery }.forEach { RecoveryRow(it, onRecover) }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                IntelliJButton("Cancel", onCancel, Modifier.focusRequester(cancel))
                IntelliJButton(if (draft) "Review draft" else "Review", onReview)
                if (!draft && !conflict) IntelliJButton("$discard…", { confirming = true }, style = ButtonStyle.DANGER)
            }
        }
    }
}

@Composable
private fun RecoveryRow(
    source: RecoverySource,
    onRecover: (RecoverySource) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val tab = source.tab
    val draft = tab.replacementPreview != null
    val path = tab.uri.value.filePath()
    val status =
        when {
            tab.diskChange != null -> "Changed on disk"
            tab.isMissing -> "Missing"
            else -> "Unsaved"
        }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (tab.needsRecovery) Modifier.background(colors.warningMuted) else Modifier)
            .padding(Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "$status · ${tab.name}" + if (draft) " · Draft" else "",
                color = colors.textPrimary,
                style = MaterialTheme.typography.labelLarge,
            )
            Text(path, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (tab.needsRecovery) {
            val label =
                when {
                    tab.diskChange != null -> "Compare"
                    draft -> "Save draft as…"
                    else -> "Save As…"
                }
            IntelliJButton(
                label,
                { onRecover(source) },
                Modifier.semantics { contentDescription = "$label $path" },
                style = ButtonStyle.PRIMARY,
            )
        }
    }
}
