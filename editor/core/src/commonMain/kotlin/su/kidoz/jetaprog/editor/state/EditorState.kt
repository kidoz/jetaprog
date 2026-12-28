package su.kidoz.jetaprog.editor.state

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.search.FindOptions
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.editor.syntax.TokenList

/**
 * Represents an open editor tab.
 */
@Serializable
public data class EditorTab(
    /**
     * The document URI.
     */
    val uri: DocumentUri,
    /**
     * The display name for the tab.
     */
    val name: String,
    /**
     * Whether the document has unsaved changes.
     */
    val isDirty: Boolean = false,
    /**
     * Whether this tab is pinned.
     */
    val isPinned: Boolean = false,
    /** Unconfirmed input stays in memory and never becomes document or workspace content. */
    @Transient
    val replacementPreview: ReplacementPreview? = null,
    /** External revision retained for comparison while the editor holds local work. */
    @Transient
    val diskChange: DiskChange? = null,
    /** No file remains at this path. Keep the editor contents until recovery or explicit discard. */
    @Transient
    val isMissing: Boolean = false,
    /** Non-null for a read-only image. Changes invalidate its preview without creating a text buffer. */
    @Transient
    val imageRevision: Int? = null,
    /** Local SVG files retain a text session in both modes. */
    @Transient
    val svgMode: SvgViewMode? = null,
    /** Server-owned snapshot with no local file or editing operations. */
    @Transient
    val library: LibraryDocument? = null,
    /** Explicit language for this tab, or null to detect from the file and its contents. */
    @Transient
    val languageOverride: LanguageId? = null,
)

/** Presentation of an editable SVG document for the lifetime of its tab. */
public enum class SvgViewMode {
    /** Render the current XML buffer as a static image. */
    IMAGE,

    /** Edit the XML source. */
    CODE,
}

/** The exact tab and local edit revision for which the user opened the recovery picker. */
public data class RecoverySource(
    /** The instance identifies this opening of the file, including its pending replacement. */
    public val tab: EditorTab,
    /** Local revision at the start of recovery. */
    public val version: Int,
)

/** In-memory snapshot. Identity distinguishes separate reviews even when a file is closed and reopened. */
public class DiskChange(
    /** Text read by the file watcher. */
    public val content: String,
)

/** Directed source selection and proposed text for a single open tab. Offsets are absolute. */
public data class ReplacementPreview(
    /** Anchor of the original source selection. */
    val sourceAnchor: Int,
    /** Caret of the original source selection. */
    val sourceCaret: Int,
    /** Only the proposed replacement, without the unchanged prefix and suffix. */
    val insertion: String,
    /** Anchor in the preview field. */
    val anchor: Int,
    /** Caret in the preview field. */
    val caret: Int,
)

/** Temporary emphasis for a navigation target. It never changes the text selection. */
public data class NavigationHighlight(
    /** Half-open UTF-16 offsets in the destination buffer. */
    val range: OffsetRange,
    /** Explanation shown above the highlighted source. */
    val message: String,
)

/** A diagnostic associated with a document in the current workspace. */
@Serializable
public data class WorkspaceDiagnostic(
    /** Document that owns the diagnostic. */
    val uri: DocumentUri,
    /** Diagnostic reported for [uri]. */
    val diagnostic: Diagnostic,
)

/**
 * Immutable state for the editor.
 */
@Serializable
public data class EditorState(
    /**
     * The list of open tabs.
     */
    val tabs: List<EditorTab> = emptyList(),
    /**
     * The index of the active tab (-1 if none).
     */
    val activeTabIndex: Int = -1,
    /**
     * The document URI of the active document.
     */
    val activeDocumentUri: DocumentUri? = null,
    /**
     * The content of the active document.
     */
    val content: String = "",
    /**
     * Version of the active document, incremented after each content change.
     */
    val documentVersion: Int = 1,
    /**
     * The language ID of the active document.
     */
    val languageId: LanguageId = LanguageId.PLAIN_TEXT,
    /**
     * The current cursor position.
     */
    val cursor: Cursor = Cursor.Zero,
    /**
     * Monotonic signal used to synchronize programmatic navigation with the text field.
     */
    val caretSyncVersion: Long = 0,
    /**
     * How the viewport receives the caret announced by [caretSyncVersion].
     */
    val caretSyncScroll: CaretScroll = CaretScroll.Keep,
    /** Transient explanation tied to the last navigation in this document. */
    @Transient
    val navigationHighlight: NavigationHighlight? = null,
    /**
     * Whether the editor is loading a file.
     */
    val isLoading: Boolean = false,
    /**
     * Whether the editor is saving.
     */
    val isSaving: Boolean = false,
    /**
     * The list of diagnostics for the active document.
     */
    val diagnostics: List<Diagnostic> = emptyList(),
    /** Diagnostics retained across all documents reported in the workspace. */
    val workspaceDiagnostics: List<WorkspaceDiagnostic> = emptyList(),
    /** Preprocessor-inactive ranges in the active document reported by clangd. */
    @Transient
    val inactiveRegions: List<TextRange> = emptyList(),
    /** Non-idle clangd activity for the active document, shown in the status bar. */
    @Transient
    val languageServerActivity: String? = null,
    /**
     * VCS change markers for the active document, keyed by 0-based line index.
     */
    val lineChangeMarkers: Map<Int, LineChangeMarker> = emptyMap(),
    /**
     * Whether line numbers are shown.
     */
    val showLineNumbers: Boolean = true,
    /**
     * Whether word wrap is enabled.
     */
    val wordWrap: Boolean = false,
    /**
     * The current scroll position (line number).
     */
    val scrollLine: Int = 0,
    /**
     * Error message if an operation failed.
     */
    val error: String? = null,
    /**
     * Syntax highlighting tokens for the active document.
     */
    @Transient
    val tokens: TokenList = TokenList(emptyList()),
    /**
     * Completion popup state.
     */
    val completionState: CompletionState = CompletionState(),
    /**
     * Hover popup state.
     */
    val hoverState: HoverState = HoverState(),
    /**
     * State of the quick-fix popup (Alt+Enter).
     */
    val quickFixState: QuickFixState = QuickFixState(),
    /**
     * Signature help popup state.
     */
    val signatureHelpState: SignatureHelpState = SignatureHelpState(),
    /**
     * Find/replace bar state.
     */
    val findReplaceState: FindReplaceState = FindReplaceState(),
) : State {
    /**
     * The active tab, if any.
     */
    public val activeTab: EditorTab?
        get() = if (activeTabIndex in tabs.indices) tabs[activeTabIndex] else null

    /**
     * Whether there are any unsaved changes.
     */
    public val hasUnsavedChanges: Boolean
        get() = tabs.any { it.isDirty || it.replacementPreview != null }

    /**
     * The current line number (1-based for display).
     */
    public val currentLine: Int get() = cursor.position.line + 1

    /**
     * The current column number (1-based for display).
     */
    public val currentColumn: Int get() = cursor.position.column + 1

    /**
     * The total number of lines in the document.
     */
    public val lineCount: Int get() = content.lines().size

    /**
     * Whether there are any errors in the diagnostics.
     */
    public val hasErrors: Boolean
        get() = diagnostics.any { it.severity == DiagnosticSeverity.ERROR }

    /**
     * Whether there are any warnings in the diagnostics.
     */
    public val hasWarnings: Boolean
        get() = diagnostics.any { it.severity == DiagnosticSeverity.WARNING }
}

/**
 * Severity levels for diagnostics.
 */
public enum class DiagnosticSeverity {
    ERROR,
    WARNING,
    INFORMATION,
    HINT,
}

/**
 * The kind of VCS change shown as a gutter marker on a line.
 */
public enum class LineChangeMarker {
    /** The line was added. */
    ADDED,

    /** The line was modified. */
    MODIFIED,

    /** Content was deleted next to this line. */
    DELETED,
}

/**
 * State for the code completion popup.
 */
@Serializable
public data class CompletionState(
    /**
     * Whether the completion popup is visible.
     */
    val isVisible: Boolean = false,
    /**
     * Whether completion items are being fetched.
     */
    val isLoading: Boolean = false,
    /**
     * The list of completion items.
     */
    val items: List<CompletionItem> = emptyList(),
    /**
     * The index of the selected item.
     */
    val selectedIndex: Int = 0,
    /**
     * The current filter text.
     */
    val filterText: String = "",
    /**
     * Whether the list is incomplete.
     */
    val isIncomplete: Boolean = false,
    /**
     * The type smart completion narrowed to, or null when the list was not narrowed.
     */
    val smartTypeName: String? = null,
    /**
     * The position where completion was triggered.
     */
    val triggerPosition: TextPosition = TextPosition(0, 0),
    /**
     * The kind of trigger that started completion.
     */
    val triggerKind: CompletionTriggerKind = CompletionTriggerKind.Invoked,
    /**
     * The character that triggered completion, if any.
     */
    val triggerCharacter: Char? = null,
) {
    /**
     * The currently selected item, if any.
     */
    public val selectedItem: CompletionItem?
        get() = if (selectedIndex in items.indices) items[selectedIndex] else null
}

/**
 * State for the quick-fix popup.
 */
@Serializable
public data class QuickFixState(
    /**
     * Whether the popup is visible.
     */
    val isVisible: Boolean = false,
    /**
     * Fixes offered for the caret position.
     */
    val fixes: List<QuickFix> = emptyList(),
    /**
     * Index of the highlighted entry.
     */
    val selectedIndex: Int = 0,
    /**
     * Caret position the fixes were computed for, used to place the popup.
     */
    val position: TextPosition = TextPosition(0, 0),
)

/**
 * State for the hover information popup.
 */
@Serializable
public data class HoverState(
    /**
     * Whether the hover popup is visible.
     */
    val isVisible: Boolean = false,
    /**
     * Whether hover information is being fetched.
     */
    val isLoading: Boolean = false,
    /**
     * The hover contents (markdown/code blocks).
     */
    val contents: List<MarkedString> = emptyList(),
    /**
     * The range of text the hover applies to.
     */
    val range: TextRange? = null,
    /**
     * The position where hover was requested.
     */
    val position: TextPosition = TextPosition(0, 0),
)

/**
 * State for the find/replace bar.
 */
@Serializable
public data class FindReplaceState(
    /**
     * Whether the find bar is visible.
     */
    val isVisible: Boolean = false,
    /**
     * Whether the replace row is shown.
     */
    val showReplace: Boolean = false,
    /**
     * The current search query.
     */
    val query: String = "",
    /**
     * The current replacement text.
     */
    val replaceText: String = "",
    /**
     * The active search options.
     */
    val options: FindOptions = FindOptions(),
    /**
     * All matches of the query in the active document.
     */
    val matches: List<FindMatch> = emptyList(),
    /**
     * The index of the currently highlighted match (-1 if none).
     */
    val currentMatchIndex: Int = -1,
) {
    /**
     * The currently highlighted match, if any.
     */
    public val currentMatch: FindMatch?
        get() = matches.getOrNull(currentMatchIndex)
}

/**
 * State for the signature help popup.
 */
@Serializable
public data class SignatureHelpState(
    /**
     * Whether the signature help popup is visible.
     */
    val isVisible: Boolean = false,
    /**
     * Whether signature help is being fetched.
     */
    val isLoading: Boolean = false,
    /**
     * The available signatures.
     */
    @Transient
    val signatures: List<SignatureInfo> = emptyList(),
    /**
     * The index of the active signature.
     */
    val activeSignature: Int = 0,
    /**
     * The index of the active parameter.
     */
    val activeParameter: Int = 0,
    /**
     * The position where signature help was requested.
     */
    val position: TextPosition = TextPosition(0, 0),
) {
    /**
     * The currently active signature, if any.
     */
    public val activeSignatureInfo: SignatureInfo?
        get() = if (activeSignature in signatures.indices) signatures[activeSignature] else null
}
