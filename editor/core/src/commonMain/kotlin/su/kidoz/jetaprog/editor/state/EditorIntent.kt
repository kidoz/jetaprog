package su.kidoz.jetaprog.editor.state

import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.document.LibraryDocument

/**
 * Intents (actions) that can be dispatched to the editor.
 */
public sealed interface EditorIntent : Intent {
    /** Keep a preview with its originating document until confirmation, cancellation or a source edit. */
    public data class SetReplacementPreview(
        val uri: DocumentUri,
        val expectedVersion: Int,
        val preview: ReplacementPreview?,
    ) : EditorIntent

    /** Switch the visible surface only if [uri] still owns the active SVG tab. */
    public data class SetSvgViewMode(
        val uri: DocumentUri,
        val mode: SvgViewMode,
    ) : EditorIntent

    // File operations

    /**
     * Open a file at the given path.
     *
     * @param requestFocus Whether the open is an explicit navigation (Go to File, a
     * search result, the Open File dialog), after which the editor takes the keyboard.
     * A click in the Project tree passes false: the editor is revealed, but the tree
     * keeps the keyboard so the arrow keys keep navigating it.
     */
    public data class OpenFile(
        val path: String,
        val requestFocus: Boolean = true,
    ) : EditorIntent

    /**
     * Open or activate an in-memory virtual document tab (such as a SQL query console)
     * that is not backed by a file on disk.
     */
    public data class OpenVirtualDocument(
        /** Stable virtual URI (for example `sql-console://profile-1/1`). */
        val uri: DocumentUri,
        /** Tab display title. */
        val name: String,
        /** Initial buffer content when the tab is created (or updated if [replaceContent] is true). */
        val content: String,
        /** Explicit syntax language identifier for tokenization and completion. */
        val languageId: LanguageId,
        /** Whether opening this virtual tab should focus the editor. */
        val requestFocus: Boolean = true,
        /** Whether to overwrite existing buffer content if a tab with [uri] is already open. */
        val replaceContent: Boolean = false,
        /** Center this caret only if the open buffer matches [content]. */
        val position: TextPosition? = null,
        /** Optional source emphasis for [position] in the original proposal. */
        val highlight: NavigationHighlight? = null,
    ) : EditorIntent

    /**
     * Override the syntax language of the active editor tab and re-tokenize its content.
     */
    public data class SetActiveLanguage(
        /** Choose a language, or pass null to resume automatic detection. */
        val languageId: LanguageId?,
    ) : EditorIntent

    /**
     * Restore the tabs of a previous editing session.
     *
     * Missing files are skipped silently. [activeTabIndex] indexes into
     * [filePaths] and is remapped to the surviving tabs; [cursor] applies
     * to the restored active tab.
     */
    public data class RestoreSession(
        val filePaths: List<String>,
        val activeTabIndex: Int,
        val cursor: TextPosition? = null,
        /** Saved positions keyed by the original file path, including inactive tabs. */
        val cursors: Map<String, TextPosition> = emptyMap(),
    ) : EditorIntent

    /**
     * Save the active document.
     */
    public data object Save : EditorIntent

    /** Save a dirty document if it still has the version that scheduled autosave. */
    public data class AutoSave(
        val uri: DocumentUri,
        val expectedVersion: Int,
    ) : EditorIntent

    /**
     * Save every dirty document.
     */
    public data object SaveAll : EditorIntent

    /**
     * Reload an open tab from disk after the file changed externally
     * (e.g. Replace in Files).
     *
     * Dirty buffers are retained unless the user explicitly confirms [discardChanges].
     * Paths without an open tab are ignored.
     */
    public data class ReloadFile(
        val path: String,
        /** Whether the user has explicitly confirmed discarding unsaved edits. */
        val discardChanges: Boolean = false,
    ) : EditorIntent

    /** Check open files at or below a deleted or restored path, including a moved parent directory. */
    public data class RecheckPath(
        val path: String,
        /** Report the result of a manual check, keeping watcher events silent. */
        val announce: Boolean = false,
    ) : EditorIntent

    /** Discard only the exact editor state and disk revision reviewed in the comparison. */
    public data class ReloadComparedFile(
        val uri: DocumentUri,
        val expectedVersion: Int,
        val preview: ReplacementPreview?,
        val change: DiskChange,
    ) : EditorIntent

    /**
     * Save the active document to a new path.
     */
    public data class SaveAs(
        val path: String,
        /** Required to confirm a missing file's draft. Recovery always creates a new file. */
        val recovery: RecoverySource? = null,
    ) : EditorIntent

    /**
     * Close a tab.
     *
     * [discardChanges] is reserved for the confirmation flow. Normal callers
     * must leave it false so dirty documents cannot be closed silently.
     */
    public data class CloseTab(
        val index: Int,
        val discardChanges: Boolean = false,
    ) : EditorIntent

    /**
     * Save a tab and close it only if the save succeeds.
     */
    public data class SaveAndCloseTab(
        val index: Int,
    ) : EditorIntent

    /**
     * Close all tabs.
     */
    public data class CloseAllTabs(
        val discardChanges: Boolean = false,
    ) : EditorIntent

    /**
     * Close every tab but the one at [keepIndex], which becomes the active tab.
     *
     * Unsaved tabs go through the same confirmation as [CloseAllTabs]. As with
     * [CloseTab], [discardChanges] is reserved for that confirmation flow.
     */
    public data class CloseOtherTabs(
        val keepIndex: Int,
        val discardChanges: Boolean = false,
    ) : EditorIntent

    /**
     * Switch to a tab by index.
     */
    public data class SwitchTab(
        val index: Int,
        /** Move keyboard input to the editor after an explicit tab activation. */
        val requestFocus: Boolean = false,
    ) : EditorIntent

    /** Move a document into the target's slot while keeping the current editor active. */
    public data class MoveTab(
        val source: DocumentUri,
        val target: DocumentUri,
    ) : EditorIntent

    // Text editing

    /**
     * Insert text at the current cursor position.
     */
    public data class InsertText(
        val text: String,
    ) : EditorIntent

    /**
     * Delete text in a range.
     */
    public data class DeleteRange(
        val range: TextRange,
    ) : EditorIntent

    /**
     * Delete the character before the cursor.
     */
    public data object Backspace : EditorIntent

    /**
     * Delete the character after the cursor.
     */
    public data object Delete : EditorIntent

    /**
     * Delete the selected lines or the current line when the selection is empty.
     */
    public data object DeleteLine : EditorIntent

    /**
     * Duplicate the selected lines or the current line when the selection is empty.
     */
    public data object DuplicateLine : EditorIntent

    // Cursor movement

    /**
     * Move the cursor to a position.
     */
    public data class MoveCursor(
        val position: TextPosition,
    ) : EditorIntent

    /**
     * Move the cursor up.
     */
    public data object MoveUp : EditorIntent

    /**
     * Move the cursor down.
     */
    public data object MoveDown : EditorIntent

    /**
     * Move the cursor left.
     */
    public data object MoveLeft : EditorIntent

    /**
     * Move the cursor right.
     */
    public data object MoveRight : EditorIntent

    /**
     * Move the cursor to the start of the line.
     */
    public data object MoveToLineStart : EditorIntent

    /**
     * Move the cursor to the end of the line.
     */
    public data object MoveToLineEnd : EditorIntent

    /**
     * Move the cursor to the start of the document.
     */
    public data object MoveToDocumentStart : EditorIntent

    /**
     * Move the cursor to the end of the document.
     */
    public data object MoveToDocumentEnd : EditorIntent

    /**
     * Move the cursor to a specific line.
     */
    public data class GoToLine(
        val lineNumber: Int,
    ) : EditorIntent

    // Selection

    /**
     * Select text in a range.
     * A reversed selection starts at [range.end] and has its active caret at [range.start].
     * [scroll] says how the viewport receives that caret.
     */
    public data class Select(
        val range: TextRange,
        val reversed: Boolean = false,
        val scroll: CaretScroll = CaretScroll.Keep,
    ) : EditorIntent

    /**
     * Report a selection made in the text field itself, with the pointer or the keyboard.
     * The selection is already showing, so nothing is asked of the field, and the viewport stays
     * where the user put it.
     */
    public data class SelectionChanged(
        val range: TextRange,
        val reversed: Boolean = false,
    ) : EditorIntent

    /**
     * Select all text.
     */
    public data object SelectAll : EditorIntent

    /**
     * Clear the selection.
     */
    public data object ClearSelection : EditorIntent

    /**
     * Extend selection up.
     */
    public data object SelectUp : EditorIntent

    /**
     * Extend selection down.
     */
    public data object SelectDown : EditorIntent

    /**
     * Extend selection left.
     */
    public data object SelectLeft : EditorIntent

    /**
     * Extend selection right.
     */
    public data object SelectRight : EditorIntent

    // Undo/Redo

    /**
     * Undo the last edit.
     */
    public data object Undo : EditorIntent

    /**
     * Redo the last undone edit.
     */
    public data object Redo : EditorIntent

    // Clipboard

    /**
     * Cut the selected text.
     */
    public data object Cut : EditorIntent

    /**
     * Copy the selected text.
     */
    public data object Copy : EditorIntent

    /**
     * Paste from clipboard.
     */
    public data class Paste(
        val text: String,
    ) : EditorIntent

    // View options

    /**
     * Toggle line numbers.
     */
    public data object ToggleLineNumbers : EditorIntent

    /**
     * Toggle word wrap.
     */
    public data object ToggleWordWrap : EditorIntent

    /**
     * Scroll to a line.
     */
    public data class ScrollToLine(
        val lineNumber: Int,
    ) : EditorIntent

    // Content update

    /**
     * Update the content of the active document.
     */
    public data class UpdateContent(
        val content: String,
        /** Set to false for a standalone edit such as Cut or Paste. */
        val coalesceUndo: Boolean = true,
    ) : EditorIntent

    // Syntax tokens

    /**
     * Set syntax tokens for the active document.
     */
    public data class SetTokens(
        val tokens: List<su.kidoz.jetaprog.editor.syntax.Token>,
    ) : EditorIntent

    /**
     * Apply semantic tokens overlay.
     */
    public data class ApplySemanticTokens(
        val data: List<Int>,
        val tokenTypes: List<String>,
    ) : EditorIntent

    /**
     * Set the VCS change markers of the active document, keyed by 0-based line index.
     */
    public data class SetLineChangeMarkers(
        val markers: Map<Int, LineChangeMarker>,
    ) : EditorIntent

    /** Move the caret to the next diagnostic in the document, wrapping around. */
    public data object GoToNextDiagnostic : EditorIntent

    /** Move the caret to the previous diagnostic in the document, wrapping around. */
    public data object GoToPreviousDiagnostic : EditorIntent

    // Completion

    /**
     * A single character was typed at the caret. The view model decides whether it
     * starts completion or signature help, since it knows the servers' and plugins'
     * trigger characters.
     *
     * @param prefix the identifier ending at the caret after the insert, or empty.
     */
    public data class CharacterTyped(
        val character: Char,
        val prefix: String,
    ) : EditorIntent

    /**
     * Request code completion.
     */
    public data class RequestCompletion(
        val triggerKind: su.kidoz.jetaprog.common.completion.CompletionTriggerKind =
            su.kidoz.jetaprog.common.completion.CompletionTriggerKind.Invoked,
        val triggerCharacter: Char? = null,
        val filterText: String = "",
        /** When true, narrow the results to the type expected at the caret. */
        val smart: Boolean = false,
        /**
         * True when typing raised the request rather than the user asking for it. Typed
         * requests are debounced so a burst of keystrokes costs one provider round trip.
         */
        val automatic: Boolean = false,
    ) : EditorIntent

    /**
     * Set completion items from a provider.
     */
    public data class SetCompletionItems(
        val items: List<su.kidoz.jetaprog.common.completion.CompletionItem>,
        val isIncomplete: Boolean = false,
    ) : EditorIntent

    /**
     * Apply the selected completion item.
     *
     * @param replaceSuffix true to overwrite the rest of the word after the caret (Tab),
     * false to keep it (Enter or click).
     */
    public data class ApplyCompletion(
        val item: su.kidoz.jetaprog.common.completion.CompletionItem,
        val replaceSuffix: Boolean = false,
    ) : EditorIntent

    /**
     * Select a completion item by index.
     */
    public data class SelectCompletionItem(
        val index: Int,
    ) : EditorIntent

    /**
     * Move completion selection up.
     */
    public data object CompletionMoveUp : EditorIntent

    /**
     * Move completion selection down.
     */
    public data object CompletionMoveDown : EditorIntent

    /**
     * Dismiss the completion popup.
     */
    public data object DismissCompletion : EditorIntent

    /**
     * Update the completion filter text.
     */
    public data class UpdateCompletionFilter(
        val filterText: String,
    ) : EditorIntent

    // Hover

    /**
     * Request hover information at position.
     */
    public data class RequestHover(
        val position: TextPosition,
    ) : EditorIntent

    /**
     * Set hover content.
     */
    public data class SetHoverContent(
        val contents: List<su.kidoz.jetaprog.common.text.MarkedString>,
        val range: su.kidoz.jetaprog.common.text.TextRange? = null,
    ) : EditorIntent

    /**
     * Dismiss the hover popup.
     */
    public data object DismissHover : EditorIntent

    // Signature help

    /**
     * Request signature help at position.
     */
    public data class RequestSignatureHelp(
        val triggerCharacter: Char? = null,
        val isRetrigger: Boolean = false,
    ) : EditorIntent

    /**
     * Set signature help content.
     */
    public data class SetSignatureHelp(
        val signatures: List<SignatureInfo>,
        val activeSignature: Int = 0,
        val activeParameter: Int = 0,
        val position: TextPosition,
    ) : EditorIntent

    /**
     * Update the active parameter index.
     */
    public data class UpdateActiveParameter(
        val index: Int,
    ) : EditorIntent

    /**
     * Navigate to next signature.
     */
    public data object NextSignature : EditorIntent

    /**
     * Navigate to previous signature.
     */
    public data object PreviousSignature : EditorIntent

    /**
     * Dismiss signature help.
     */
    public data object DismissSignatureHelp : EditorIntent

    // Navigation

    /**
     * Compute quick fixes for the caret position and show the popup.
     */
    public data object RequestQuickFixes : EditorIntent

    /**
     * Apply the quick fix at [index] of the offered list.
     */
    public data class ApplyQuickFix(
        val index: Int,
    ) : EditorIntent

    /**
     * Move the quick-fix selection by [delta] entries.
     */
    public data class MoveQuickFixSelection(
        val delta: Int,
    ) : EditorIntent

    /**
     * Close the quick-fix popup without applying anything.
     */
    public data object DismissQuickFixes : EditorIntent

    /**
     * Go to definition of symbol at cursor.
     */
    public data object GoToDefinition : EditorIntent

    /**
     * Find references of symbol at cursor.
     */
    public data object FindReferences : EditorIntent

    /**
     * Open the symbol search dialog.
     */
    public data object OpenSymbolSearch : EditorIntent

    /**
     * Navigate to a file at a position.
     * [scroll] says how the viewport receives that position.
     */
    public data class NavigateTo(
        val path: String,
        val position: TextPosition,
        val scroll: CaretScroll = CaretScroll.Center,
        /** Back and Forward already moved the history pointer. */
        val fromHistory: Boolean = false,
        /** Optional source emphasis independent of the caret and selection. */
        val highlight: NavigationHighlight? = null,
        /** Read-only destination owned by a language server. */
        val library: LibraryDocument? = null,
    ) : EditorIntent

    /** Clear the current navigation hint without moving the caret. */
    public data object DismissNavigationHighlight : EditorIntent

    // Formatting

    /**
     * Format the entire document.
     */
    public data object FormatDocument : EditorIntent

    /**
     * Format the selected region.
     */
    public data class FormatSelection(
        val range: TextRange,
    ) : EditorIntent

    // Search

    /**
     * Find text.
     */
    public data class Find(
        val query: String,
        val caseSensitive: Boolean = false,
    ) : EditorIntent

    /**
     * Find and replace text.
     */
    public data class Replace(
        val find: String,
        val replaceWith: String,
        val all: Boolean = false,
    ) : EditorIntent

    /**
     * Open the find bar, optionally with the replace row shown.
     */
    public data class OpenFindBar(
        val withReplace: Boolean = false,
    ) : EditorIntent

    /**
     * Close the find bar.
     */
    public data object CloseFindBar : EditorIntent

    /**
     * Update the find query and recompute matches.
     */
    public data class UpdateFindQuery(
        val query: String,
    ) : EditorIntent

    /**
     * Update the replacement text.
     */
    public data class UpdateReplaceText(
        val text: String,
    ) : EditorIntent

    /**
     * Toggle a find option and recompute matches.
     */
    public data class ToggleFindOption(
        val option: FindToggle,
    ) : EditorIntent

    /**
     * Move to the next match.
     */
    public data object FindNext : EditorIntent

    /**
     * Move to the previous match.
     */
    public data object FindPrevious : EditorIntent

    /**
     * Replace the current match with the replacement text.
     */
    public data object ReplaceCurrent : EditorIntent

    /**
     * Replace all matches with the replacement text.
     */
    public data object ReplaceAll : EditorIntent
}

/**
 * Find options that can be toggled from the find bar.
 */
public enum class FindToggle {
    /**
     * Case-sensitive matching.
     */
    CASE_SENSITIVE,

    /**
     * Whole-word matching.
     */
    WHOLE_WORD,

    /**
     * Regular-expression matching.
     */
    REGEX,
}

/**
 * Information about a function/method signature.
 */
public data class SignatureInfo(
    /**
     * The signature label.
     */
    val label: String,
    /**
     * Documentation for the signature.
     */
    val documentation: String? = null,
    /**
     * The parameters.
     */
    val parameters: List<SignatureParameter> = emptyList(),
)

/**
 * Information about a parameter in a signature.
 */
public data class SignatureParameter(
    /**
     * The parameter label.
     */
    val label: String,
    /**
     * Documentation for the parameter.
     */
    val documentation: String? = null,
)
