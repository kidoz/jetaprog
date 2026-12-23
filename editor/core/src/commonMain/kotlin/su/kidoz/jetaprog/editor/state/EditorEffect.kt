package su.kidoz.jetaprog.editor.state

import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument

/**
 * Side effects emitted by the editor.
 */
public sealed interface EditorEffect : Effect {
    /** Open workspace settings with an unsaved module-level Java suggestion. */
    public data class SuggestJavaLevel(
        val module: String,
        val version: Int,
        val preview: Boolean = false,
    ) : EditorEffect

    /**
     * Show a notification message.
     */
    public data class ShowNotification(
        val message: String,
        val type: NotificationType,
    ) : EditorEffect

    /**
     * Show an error message.
     */
    public data class ShowError(
        val message: String,
    ) : EditorEffect

    /**
     * Navigate to a position in a file.
     */
    public data class NavigateTo(
        val path: String,
        val position: TextPosition,
        /** Read-only destination owned by a language server. */
        val library: LibraryDocument? = null,
    ) : EditorEffect

    /**
     * File was saved successfully.
     */
    public data class FileSaved(
        val path: String,
    ) : EditorEffect

    /**
     * File was opened successfully.
     */
    public data class FileOpened(
        val path: String,
    ) : EditorEffect

    /**
     * A file was opened or navigated to by request, as opposed to restored with the
     * workspace. The shell makes the editor visible, since a tool-window perspective
     * can have taken its place.
     *
     * @param requestFocus Whether the editor should also take the keyboard. False for
     * an open that came from a single click in the Project tree, which keeps it.
     */
    public data class RevealEditor(
        val requestFocus: Boolean = true,
    ) : EditorEffect

    /**
     * File was closed.
     */
    public data class FileClosed(
        val path: String,
    ) : EditorEffect

    /**
     * Copy text to clipboard.
     */
    public data class CopyToClipboard(
        val text: String,
    ) : EditorEffect

    /**
     * Request paste from clipboard.
     */
    public data object RequestPaste : EditorEffect

    /**
     * Show a confirmation dialog.
     */
    public data class ShowConfirmation(
        val message: String,
        val onConfirm: () -> Unit,
        val onCancel: () -> Unit,
        val onSave: (() -> Unit)? = null,
        /** Dialog heading; defaults to the close-tab confirmation. */
        val title: String = "Unsaved changes",
        /** Label for the explicitly destructive action. */
        val confirmLabel: String = "Discard",
    ) : EditorEffect

    /**
     * Request focus on the editor.
     */
    public data object RequestFocus : EditorEffect

    /**
     * Completion was applied.
     */
    public data class CompletionApplied(
        val item: su.kidoz.jetaprog.common.completion.CompletionItem,
        val additionalEdits: List<su.kidoz.jetaprog.common.completion.TextEditData>,
    ) : EditorEffect

    /**
     * Formatting was applied.
     */
    public data class FormattingApplied(
        val originalLength: Int,
        val newLength: Int,
    ) : EditorEffect

    /**
     * Formatting failed.
     */
    public data class FormattingFailed(
        val reason: String,
    ) : EditorEffect

    /**
     * Hover information was loaded.
     */
    public data class HoverLoaded(
        val position: TextPosition,
    ) : EditorEffect

    /**
     * Signature help was loaded.
     */
    public data class SignatureHelpLoaded(
        val position: TextPosition,
    ) : EditorEffect

    /**
     * Show usages result.
     */
    public data class ShowUsages(
        val result: su.kidoz.jetaprog.editor.navigation.FindUsagesResult,
    ) : EditorEffect

    /**
     * Show symbol search dialog.
     */
    public data object ShowSymbolSearch : EditorEffect
}

/**
 * Types of notifications.
 */
public enum class NotificationType {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}
