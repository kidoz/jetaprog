package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.app.viewmodel.needsRecovery
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.RecoverySource
import su.kidoz.jetaprog.platform.filesystem.FileSystem

@Composable
internal fun TabRecoveryHost(
    fileSystem: FileSystem,
    model: EditorViewModel,
) {
    // Finishing a save can outlive the dialog that started it.
    val scope = rememberCoroutineScope()
    val pending by model.tabRecovery.collectAsState()
    val request = pending ?: return
    val editor by model.state.collectAsState()
    val files = model.closeFiles(request, editor)
    var selected by remember(request) { mutableStateOf<RecoverySource?>(null) }
    var failure by remember(request) { mutableStateOf(false) }
    val source = selected
    val action =
        when {
            request.single -> "Close tab"
            request.keep != null -> "Close other tabs"
            else -> "Close all tabs"
        }
    val kept = request.keep?.let { "Keep open · " + it.value.filePath() }
    val cancel = { model.cancelTabRecovery(request) }
    val review: () -> Unit = { scope.launch { model.reviewTabRecovery(request) } }

    fun respond(
        reviewed: List<RecoverySource>,
        save: Boolean,
    ) {
        scope.launch { model.respondToTabRecovery(request, reviewed, save) }
    }

    when {
        source != null -> {
            TransitionPicker(fileSystem, model, source, request) { failed ->
                failure = failed
                selected = null
            }
        }

        !request.matches(editor.tabs) -> {
            ConfirmationDialog(
                title = "Open tabs changed",
                message = "Check the current tabs and try closing again. No tabs were closed by this request.",
                confirmLabel = "Return to editor",
                onConfirm = cancel,
                onDismiss = cancel,
                destructive = false,
            )
        }

        failure -> {
            RecoveryFailure(review) { failure = false }
        }

        files.any { it.tab.needsRecovery } -> {
            MissingFileTransitionDialog(
                title = "$action?",
                destination = null,
                files = files,
                onRecover = { selected = it },
                onReview = review,
                onCancel = cancel,
                onDiscard = { respond(it, false) },
                kept = kept,
                single = request.single,
            )
        }

        files.any { it.tab.replacementPreview != null } -> {
            ConfirmationDialog(
                title = "$action?",
                message = "Review the pending replacement before closing.",
                confirmLabel = "Review draft",
                onConfirm = review,
                onDismiss = cancel,
                destructive = false,
            )
        }

        files.isEmpty() -> {
            val detail =
                kept ?: request.targets
                    .singleOrNull()
                    ?.value
                    ?.filePath()
            ConfirmationDialog(
                title = "$action?",
                message = "No unsaved changes remain in the selected tabs." + (detail?.let { "\n\n$it" } ?: ""),
                confirmLabel = action,
                onConfirm = { respond(files, true) },
                onDismiss = cancel,
                destructive = false,
            )
        }

        else -> {
            val paths =
                files.joinToString("\n") {
                    it.tab.uri.value
                        .filePath()
                }
            ConfirmationDialog(
                title = "$action?",
                message = "Save changes before closing?\n\n$paths" + (kept?.let { "\n\n$it" } ?: ""),
                confirmLabel = "Discard",
                onConfirm = { respond(files, false) },
                onDismiss = cancel,
                alternateLabel = "Save and close",
                onAlternate = { respond(files, true) },
                onReview = review,
            )
        }
    }
}
