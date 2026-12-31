package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.contextMenuOpenDetector
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.ProjectTreeActions
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuRepresentation
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.debug.debugPreview
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.editing.CommentSyntax
import su.kidoz.jetaprog.editor.editing.EditResult
import su.kidoz.jetaprog.editor.editing.SelectedLines
import su.kidoz.jetaprog.editor.editing.TextEditingOps
import su.kidoz.jetaprog.editor.folding.DependencyFolding
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.caretScrollOffset
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.LightSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxColor
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.TokenStyle
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The active editor and the status bar share one index for the current buffer. */
internal val LocalEditorLineCache = staticCompositionLocalOf<EditorLineIndexCache?> { null }

/**
 * Code editor composable with syntax highlighting support.
 *
 * A right-click opens the context menu: Cut, Copy, Paste and
 * Select All, then the editor actions below. The click keeps a selection it lands in
 * and otherwise selects the word under the pointer, as in IntelliJ, so Copy always
 * has something to take.
 *
 * @param onGoToDefinition Jumps to the declaration of the symbol at the given position,
 * for Ctrl/Cmd+Click and the context menu. Null leaves the context-menu item out.
 * @param onFormatDocument Formats the whole document, for Ctrl/Cmd+Alt+L and the context
 * menu. Null leaves the context-menu item out.
 * @param onFindUsages Finds the usages of the symbol at the given position, the context
 * menu's counterpart of the Find Usages shortcut. Null leaves the item out.
 * @param goToDeclarationShortcut How the menus print the Go to Declaration shortcut, shown
 * next to the context-menu item.
 * @param findUsagesShortcut How the menus print the Find Usages shortcut, shown next to
 * the context-menu item.
 * @param usageHighlights Usages of a symbol in the active document, painted as IntelliJ IDEA
 * marks them after Highlight Usages in File; F3 / Shift+F3 step through them. Null paints none.
 * @param focusRequest Incremented by the shell whenever the editor was revealed (a file
 * was opened or navigated to). The editor then takes the keyboard, as IntelliJ does
 * after navigation.
 * @param onClipboardChange Records clipboard edits, line commands and confirmed replacements as separate undo steps.
 * @param onFocusRequestHandled Reports that [focusRequest] was served, so the shell can
 * clear it: an editor composed later for unrelated reasons must not take the keyboard.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
public fun CodeEditor(
    state: EditorState,
    onContentChange: (String) -> Unit,
    onCompletionRequest: (CompletionTriggerKind, Char?, String) -> Unit = { _, _, _ -> },
    onCompletionSelect: (CompletionItem) -> Unit = {},
    onCompletionMoveUp: () -> Unit = {},
    onCompletionMoveDown: () -> Unit = {},
    onCompletionDismiss: () -> Unit = {},
    onCompletionFilterChange: (String) -> Unit = {},
    onCursorMove: (TextPosition) -> Unit = {},
    onGoToDefinition: ((TextPosition) -> Unit)? = null,
    onHoverRequest: (TextPosition) -> Unit = {},
    onHoverDismiss: () -> Unit = {},
    onSignatureHelpNextSignature: () -> Unit = {},
    onSignatureHelpPreviousSignature: () -> Unit = {},
    onSignatureHelpDismiss: () -> Unit = {},
    onFormatDocument: (() -> Unit)? = null,
    onIntent: (EditorIntent) -> Unit = {},
    onFindUsages: ((TextPosition) -> Unit)? = null,
    goToDeclarationShortcut: String? = null,
    findUsagesShortcut: String? = null,
    indentUnit: String = TextEditingOps.DEFAULT_INDENT_UNIT,
    settings: EditorSettings = EditorSettings.DEFAULT,
    modifier: Modifier = Modifier,
    syntaxTheme: SyntaxTheme? = null,
    debug: EditorDebugInfo? = null,
    usageHighlights: EditorUsageHighlights? = null,
    focusRequest: Int = 0,
    onClipboardChange: (String) -> Unit = onContentChange,
    onFocusRequestHandled: () -> Unit = {},
    onRunAction: (() -> Unit)? = null,
    sqlHighlight: IntRange? = null,
    sqlTiming: Pair<Int, Long>? = null,
    runTargets: Map<Int, List<GutterRunTarget>> = emptyMap(),
    onSaveSelection: ((String, Int) -> Unit)? = null,
    onInsertSnippet: (() -> Unit)? = null,
    inlayHints: List<EditorInlayHint> = emptyList(),
    sqlWarnings: List<IntRange> = emptyList(),
) {
    val palette = LocalIntelliJColors.current
    val bindings = editorBindings()
    val keymap = LocalKeymapManager.current
    val effectiveSyntaxTheme = syntaxTheme ?: if (palette.isDark) DarkSyntaxTheme else LightSyntaxTheme
    val viewports = rememberWorkspaceViewports()
    val uri = state.activeDocumentUri
    val library = state.activeTab?.library
    val saved =
        remember(viewports, uri) {
            viewports.editors[uri]?.takeIf { viewports.lastCaretSync == state.caretSyncVersion }
        }
    val verticalScrollState = remember(viewports, uri) { ScrollState(saved?.y ?: 0) }
    val horizontalScrollState =
        remember(viewports, uri, settings.wordWrap) { ScrollState(if (settings.wordWrap) 0 else saved?.x ?: 0) }
    DisposableEffect(viewports, uri, horizontalScrollState) {
        onDispose {
            if (uri != null) {
                viewports.editors[uri] =
                    WorkspaceViewports.Editor(horizontalScrollState.value, verticalScrollState.value)
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    // The text field reveals its caret whenever it gains focus, using the caret it held
    // before the click that focused it (see EditorBringIntoViewSpec). Reveals stay muted
    // while the field is unfocused and for a couple of frames after focus arrives, which
    // is when that stale request is processed; typing afterwards reveals the caret as usual.
    val bringIntoViewSpec = rememberEditorBringIntoViewSpec()
    var textFieldFocused by remember { mutableStateOf(false) }
    var focusGeneration by remember { mutableIntStateOf(0) }
    LaunchedEffect(textFieldFocused, uri) {
        bringIntoViewSpec.suppressed = true
        if (!textFieldFocused) {
            return@LaunchedEffect
        }
        repeat(FOCUS_REVEAL_GRACE_FRAMES) { withFrameNanos {} }
        bringIntoViewSpec.suppressed = false
    }
    val textStyle = editorTextStyle()
    val editorSelectionColors =
        remember(palette) {
            TextSelectionColors(
                handleColor = palette.accent,
                backgroundColor = palette.editorSelectionActive.copy(alpha = SELECTION_OVERLAY_ALPHA),
            )
        }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val charWidthPx =
        remember(textStyle, textMeasurer) {
            // Measure a run and divide rather than measuring one glyph: a single
            // character's width is reported in whole pixels, and that rounding error
            // accumulates across a line until overlays no longer sit over their glyph.
            val sample = CHAR_WIDTH_SAMPLE
            textMeasurer
                .measure(AnnotatedString("M".repeat(sample)), style = textStyle)
                .size.width
                .toFloat() / sample
        }

    // Track the text field value - keyed by document URI to reset when switching files
    val field =
        remember(uri) {
            mutableStateOf(state.activeTab?.replacementPreview?.fieldValue(state.content) ?: TextFieldValue())
        }
    // Adopt external edits before computing the projection. A model echo of a local edit
    // must keep the field's selection and any in-progress input method composition.
    var preview by remember(field) { mutableStateOf(state.activeTab?.replacementPreview?.restore(state)) }
    // A confirmed reload may have the same text as the source underneath a draft.
    var comparedVersion by remember(field) { mutableStateOf<Int?>(null) }
    val pendingEdits = remember(field) { PendingEditorEdits() }
    val sendContent: (String, (String) -> Unit) -> Unit = { content, send ->
        pendingEdits.sent(content)
        send(content)
    }
    var textFieldValue by remember(field, state.content, state.documentVersion) {
        val source = preview?.original ?: field.value
        val reloaded =
            comparedVersion != null && comparedVersion != state.documentVersion && state.activeTab?.diskChange == null
        if (reloaded || (!pendingEdits.isIntermediate(state) && source.text != state.content)) {
            comparedVersion = null
            preview = null
            field.value = TextFieldValue(state.content, selection = selectionOfCursor(state.content, state.cursor))
        }
        field
    }

    val scope = rememberCoroutineScope()
    val keys = remember(field) { EditorKeyQueue(scope) }
    DisposableEffect(keys) { onDispose(keys::dispose) }
    val currentEditor by rememberUpdatedState(state)
    val workspaceHistory = LocalEditorHistory.current
    val history: (EditorIntent) -> Unit = { intent ->
        if (workspaceHistory == null) {
            onIntent(intent)
        } else {
            keys.history {
                val restored = workspaceHistory.perform(state.activeDocumentUri, intent) ?: return@history false
                if (restored.activeDocumentUri != state.activeDocumentUri) return@history false
                snapshotFlow { currentEditor.documentVersion }.first { it >= restored.documentVersion }
                currentEditor.activeDocumentUri == restored.activeDocumentUri
            }
        }
    }

    val documentKey = state.activeDocumentUri?.value.orEmpty()
    val expandedByDocument = remember { mutableStateMapOf<String, Set<String>>() }
    val lineCache = LocalEditorLineCache.current ?: remember(field) { EditorLineIndexCache() }
    val documentLines = lineCache.index(textFieldValue.text, textFieldValue.selection.end)
    val dependencyFolds =
        remember(textFieldValue.text, state.languageId, settings.collapseImportsByDefault) {
            if (settings.collapseImportsByDefault) {
                DependencyFolding.detect(
                    textFieldValue.text,
                    state.languageId,
                )
            } else {
                emptyList()
            }
        }
    val expandedFolds = expandedByDocument[documentKey].orEmpty()
    val projection =
        remember(textFieldValue.text, dependencyFolds, expandedFolds) {
            FoldProjection(documentLines, dependencyFolds.filterNot { it.key in expandedFolds })
        }
    val liveProjection by rememberUpdatedState(projection)
    val expandFolds: (Set<String>) -> Unit = { keys ->
        if (keys.isNotEmpty()) expandedByDocument[documentKey] = expandedByDocument[documentKey].orEmpty() + keys
    }
    val revealRange: (Int, Int) -> Unit = { start, end ->
        expandFolds(
            projection.folds
                .filter {
                    if (start == end) start >= it.start && start < it.end else start < it.end && end > it.start
                }.map { it.key }
                .toSet(),
        )
    }
    val revealedLine: (Int) -> Int = { line ->
        val expanded = expandedByDocument[documentKey].orEmpty()
        if (projection.folds.none { it.key in expanded }) {
            projection.visualLine(line)
        } else {
            FoldProjection(documentLines, projection.folds.filterNot { it.key in expanded }).visualLine(line)
        }
    }

    // Usages of the highlighted symbol, as offsets into this document's text. Highlights that
    // belong to another file, or no longer fall inside the text, are ignored.
    val usageMatches =
        remember(
            textFieldValue.text,
            state.activeDocumentUri,
            usageHighlights?.filePath,
            usageHighlights?.ranges,
        ) {
            usageHighlights
                ?.takeIf { DocumentUri.file(it.filePath) == state.activeDocumentUri }
                ?.ranges
                .orEmpty()
                .mapNotNull { range ->
                    val start = documentLines.offset(TextPosition(range.startLine, range.startColumn))
                    val end = documentLines.offset(TextPosition(range.endLine, range.endColumn))
                    FindMatch(start, end).takeIf { start < end }
                }
        }

    val reportSelection: (String, TextRange, TextRange) -> Unit = report@{ text, previous, current ->
        if (preview != null) return@report
        val lines = lineCache.index(text, current.end)
        val anchor = lines.position(current.start)
        val active = if (current.collapsed) anchor else lines.position(current.end)
        val range =
            su.kidoz.jetaprog.common.text.TextRange(
                minOf(anchor, active),
                maxOf(anchor, active),
            )
        if (current.collapsed && previous.collapsed) {
            onCursorMove(range.end)
        } else {
            // The field made this selection itself. The view model only records it, so the
            // viewport stays where the user put it.
            onIntent(EditorIntent.SelectionChanged(range, reversed = current.start > current.end))
        }
    }

    fun recordPreview() {
        if (uri == null) return
        onIntent(EditorIntent.SetReplacementPreview(uri, state.documentVersion, preview?.snapshot(textFieldValue)))
    }

    fun cancelPreview() {
        val draft = preview ?: return
        textFieldValue = draft.original
        preview = null
        recordPreview()
    }

    // A rapid Enter may belong to the same event batch as the initial input or IME commit.
    val readyPreview = preview?.takeIf { textFieldValue.composition == null }

    fun acceptPreview() {
        val draft = preview ?: return
        if (draft !== readyPreview) return
        val value = textFieldValue
        if (value.composition != null || !draft.contains(value)) return
        preview = null
        recordPreview()
        // Like Paste, a confirmed replacement must never coalesce with earlier typing.
        if (value.text != draft.original.text) sendContent(value.text, onClipboardChange)
        reportSelection(value.text, draft.original.selection, value.selection)
    }

    fun previewReplacement(
        value: TextFieldValue,
        typedInput: Boolean = false,
    ): Boolean {
        val current = textFieldValue
        if (library != null && value.text != current.text) return true
        val selection = current.selection
        var draft = preview
        if (draft == null) {
            if (selection.collapsed || current.text == value.text) return false
            val hidden = liveProjection.hiddenInRange(selection.min, selection.max)
            if (hidden.isEmpty()) return false
            val folds = liveProjection.folds.filter { it.key in hidden }
            draft = FoldedReplacement(current, folds)
            if (!draft.contains(value)) return false
            expandFolds(hidden)
            preview = draft
        } else if (!draft.contains(value)) {
            cancelPreview()
            return true
        }
        // A preview owns only the replacement. Never skip a closer in the original suffix,
        // pair a clipboard entry or interfere with an input method's candidate.
        textFieldValue =
            if (typedInput && settings.autoCloseBrackets && !value.isCompositionChangeFrom(current)) {
                val typed = value.singleInsertionInto(current.text, selection)
                value.autoClosed(typed)?.takeIf(draft::contains) ?: value
            } else {
                value
            }
        recordPreview()
        return true
    }

    val publishResult: (EditResult, (String) -> Unit) -> Unit = publish@{ result, send ->
        if (library != null && result.text != textFieldValue.text) return@publish
        val previousSelection = textFieldValue.selection
        val changed = result.text != textFieldValue.text
        textFieldValue =
            TextFieldValue(
                text = result.text,
                selection = TextRange(result.selectionStart, result.selectionEnd),
            )
        // Undo snapshots the cursor when it receives the content change.
        if (changed) sendContent(result.text, send)
        reportSelection(result.text, previousSelection, textFieldValue.selection)
    }

    // Apply a text-editing operation result to the field and propagate the change
    val applyResult: (EditResult, (String) -> Unit) -> Unit = edit@{ result, send ->
        // An Enter queued behind Paste must not publish the draft before it has appeared.
        if (preview != null) return@edit
        revealRange(textFieldValue.selection.min, textFieldValue.selection.max)
        val hidden = projection.hiddenDeletion(result.text)
        if (textFieldValue.selection.collapsed && hidden.isNotEmpty()) {
            expandFolds(hidden)
            return@edit
        }
        publishResult(result, send)
    }

    val applyEdit: (EditResult) -> Unit = { applyResult(it, onContentChange) }

    fun smartEnter() {
        val value = textFieldValue
        if (preview != null || value.composition != null) return
        val range = value.selection
        // Splitting the line at either edge of a folded label also affects hidden source.
        val start = if (range.collapsed) range.end - 1 else range.min
        val end = if (range.collapsed) range.end + 1 else range.max
        val hidden = liveProjection.hiddenInRange(start, end)
        if (hidden.isNotEmpty()) {
            expandFolds(hidden)
            return
        }
        val result = TextEditingOps.autoIndentNewline(value.text, range.start, range.end, indentUnit)
        // Keep ordinary typing synchronous. Replacing a selection gets its own undo step.
        publishResult(result, if (range.collapsed) onContentChange else onClipboardChange)
    }

    fun revealBeforeDeletion(key: Key): Boolean {
        val range = textFieldValue.selection
        val hidden =
            when {
                !range.collapsed -> liveProjection.hiddenInRange(range.min, range.max)
                key == Key.X -> return false
                key == Key.Backspace -> liveProjection.hiddenInRange(range.end - 1, range.end)
                else -> liveProjection.hiddenInRange(range.end, range.end + 1)
            }
        expandFolds(hidden)
        return hidden.isNotEmpty()
    }

    val clipboard = LocalClipboard.current
    val clipboardCommand: (Key) -> Unit = command@{ key ->
        if (library != null && key != Key.C) return@command
        keys.enqueue(paste = key == Key.V) {
            // Resolve Cut after queued navigation, before writing even a single clipboard entry.
            if (key == Key.X && revealBeforeDeletion(key)) return@enqueue
            clipboard.editSelection(key, { textFieldValue }) { result ->
                val value = TextFieldValue(result.text, TextRange(result.selectionStart, result.selectionEnd))
                if (!previewReplacement(value)) applyResult(result, onClipboardChange)
            }
        }
    }

    val commentPrefix = remember(state.languageId) { CommentSyntax.lineCommentPrefix(state.languageId) }

    val textLayout = remember(uri, settings.wordWrap) { mutableStateOf<TextLayoutResult?>(null) }
    val wrapped = settings.wordWrap && documentLines.lineCount == documentLines.displayLineCount
    val bundledGrid = LocalAppearance.current.fontFamily in JetaProgFonts.editorFamilies
    val wrapEligible =
        wrapped && documentLines.supportsParagraphs() && projection.folds.isEmpty() &&
            bundledGrid
    var measuredWraps by remember(uri, wrapEligible, textStyle, density, settings.showWhitespace) {
        mutableStateOf<WrappedRows?>(null)
    }
    val wrapAnchor = remember(uri, wrapEligible, textStyle, density, settings.showWhitespace) { WrapAnchor() }
    val previousWraps = measuredWraps
    val editedLine =
        remember(previousWraps, documentLines) {
            val previous = previousWraps?.lines
            if (previous === documentLines) {
                null
            } else {
                previous?.editedRow(documentLines.text, textFieldValue.selection.end)
            }
        }
    val wraps =
        remember(previousWraps, documentLines, editedLine) {
            when {
                previousWraps == null -> null
                previousWraps.lines === documentLines || editedLine != null -> previousWraps
                else -> previousWraps.withLineBreakEdit(documentLines, textFieldValue.selection.end)
            }
        }
    val resizeModifier =
        remember(wrapAnchor, verticalScrollState) {
            if (wrapEligible) wrapAnchor.modifier(verticalScrollState) else Modifier
        }
    val rowHeight = with(density) { textStyle.lineHeight.roundToPx() }

    @Suppress("DEPRECATION")
    val inlayLayoutState = remember { mutableStateOf<TransformedText?>(null) }
    val positionTop: (TextPosition) -> Int = { position ->
        val layout = if (wrapped) textLayout.value else null
        val measured = measuredWraps
        if (measured != null && measured.lines === documentLines) {
            measured.top(measured.row(documentLines.offset(position)))
        } else if (layout != null && layout.layoutInput.text.length == inlayLayoutState.value?.text?.length) {
            val offset =
                inlayLayoutState.value?.offsetMapping?.originalToTransformed(documentLines.offset(position)) ?: 0
            layout.getCursorRect(offset).top.roundToInt()
        } else {
            revealedLine(position.line) * rowHeight
        }
    }

    // The viewport belongs to the scroll state, which is recreated for every document: a
    // freshly opened file has none until its first layout. That state also bounds the end of
    // the document, as it is the one that knows the document's current height.
    val awaitViewport: suspend () -> Int = { snapshotFlow { verticalScrollState.viewportSize }.first { it > 0 } }

    val scrollToPosition: suspend (TextPosition, CaretScroll) -> Unit = { position, scroll ->
        val viewportHeight = awaitViewport()
        val lineHeight = with(density) { textStyle.lineHeight.roundToPx() }
        val destination =
            caretScrollOffset(
                scroll = scroll,
                lineTop = positionTop(position),
                lineHeight = lineHeight,
                viewportTop = verticalScrollState.value,
                viewportHeight = viewportHeight,
            )
        // A distant jump has no overlapping rows. Avoid laying out every intervening page.
        if (abs(destination - verticalScrollState.value) > viewportHeight) {
            verticalScrollState.scrollTo(destination)
        } else {
            verticalScrollState.animateScrollTo(destination)
        }
    }

    val positionOnScreen: (TextPosition) -> Boolean = { position ->
        val lineHeight = with(density) { textStyle.lineHeight.roundToPx() }
        val top = positionTop(position)
        val viewportTop = verticalScrollState.value
        top >= viewportTop && top + lineHeight <= viewportTop + verticalScrollState.viewportSize
    }

    // Programmatic navigation and edits (go-to-definition, search result, restored session, an
    // applied completion) explicitly signal the field so normal cursor updates do not collapse
    // selections. An ordinary return keeps the exact viewport, even if the user scrolled
    // away from the caret. A new navigation request takes precedence over that position.
    var syncedDocument by remember { mutableStateOf(state.activeDocumentUri) }
    LaunchedEffect(state.activeDocumentUri, state.caretSyncVersion) {
        val switched = syncedDocument != state.activeDocumentUri
        syncedDocument = state.activeDocumentUri
        val newRequest = viewports.lastCaretSync != state.caretSyncVersion
        viewports.lastCaretSync = state.caretSyncVersion
        // Source offsets, including late navigation results, do not address the draft.
        if (preview != null) {
            expandFolds(preview?.keys.orEmpty())
            return@LaunchedEffect
        }
        if (state.caretSyncVersion == 0L || (saved != null && !newRequest)) return@LaunchedEffect
        val selection = selectionOfCursor(textFieldValue.text, state.cursor)
        val target = state.navigationHighlight?.range
        revealRange(target?.startOffset ?: selection.min, target?.endOffset ?: selection.max)
        textFieldValue = textFieldValue.copy(selection = selection)
        scrollToPosition(state.cursor.position, if (switched) CaretScroll.Center else state.caretSyncScroll)
    }

    // Stepping between highlighted usages selects the one reached. The view model records the
    // selection, and the caret sync above applies it to the field. As F3 in IntelliJ IDEA, the
    // step is placed in the direction it takes from the caret.
    LaunchedEffect(usageMatches, usageHighlights?.currentIndex, usageHighlights?.stepVersion) {
        val usage = usageMatches.getOrNull(usageHighlights?.currentIndex ?: -1) ?: return@LaunchedEffect
        revealRange(usage.start, usage.end)
        val caret = documentLines.offset(state.cursor.position)
        onIntent(
            EditorIntent.Select(
                su.kidoz.jetaprog.common.text.TextRange(
                    documentLines.position(usage.start),
                    documentLines.position(usage.end),
                ),
                scroll = if (usage.start > caret) CaretScroll.Forward else CaretScroll.Backward,
            ),
        )
    }

    // An edit or a file switch moves the text that highlighted usages point at, so they are dropped.
    LaunchedEffect(state.activeDocumentUri, state.content) {
        usageHighlights?.onCleared()
    }

    // Select the current find match. As in the find bar of IntelliJ IDEA, a match that is on
    // screen keeps its place; only one out of view is placed a third down, like a jump.
    LaunchedEffect(state.findReplaceState.currentMatchIndex, state.findReplaceState.matches) {
        if (preview != null) return@LaunchedEffect
        val match = state.findReplaceState.currentMatch ?: return@LaunchedEffect
        val length = textFieldValue.text.length
        if (match.start > length || match.end > length) return@LaunchedEffect

        revealRange(match.start, match.end)
        textFieldValue = textFieldValue.copy(selection = TextRange(match.start, match.end))

        // Whether the match shows can only be told once the document has a viewport.
        awaitViewport().let { /* Wait for the viewport before measuring the match position. */ }
        val position = documentLines.position(match.start)
        if (!positionOnScreen(position)) scrollToPosition(position, CaretScroll.Center)
    }

    LaunchedEffect(state.activeDocumentUri, debug?.executionLine) {
        debug?.executionLine?.let { line ->
            val offset = offsetOfPosition(textFieldValue.text, TextPosition((line - 1).coerceAtLeast(0), 0))
            revealRange(offset, offset)
        }
    }

    // Diagnostic ranges converted to character offsets for underline rendering
    val diagnosticSpans =
        remember(textFieldValue.text, state.diagnostics) {
            state.diagnostics.map { diagnostic ->
                val start = documentLines.offset(diagnostic.range.start)
                val end = documentLines.offset(diagnostic.range.end)
                DiagnosticSpan(
                    start = start,
                    // Widen empty ranges so they stay visible
                    end = if (end > start) end else (start + 1).coerceAtMost(textFieldValue.text.length),
                    severity = diagnostic.severity,
                )
            }
        }

    // Give the field one layout for painting, hit testing, selection and the caret.
    // Syntax, whitespace and overlays only change the presentation of the source.
    val tokenStyles =
        remember(effectiveSyntaxTheme) {
            val default = TokenStyle(effectiveSyntaxTheme.defaultForeground)
            TokenType.entries.associateWith { type ->
                effectiveSyntaxTheme.styleFor(type).takeUnless { it == default }?.toSpanStyle()
            }
        }
    // Keep the fractional line height and round per row: the text layout accumulates
    // the float value, so multiplying a pre-rounded height under-shoots by the lost
    // fraction every line and the overlays drift a full row over a screenful on
    // fractional density scales (e.g. 125%).
    val lineHeightPxF = if (wrapped) rowHeight.toFloat() else with(density) { textStyle.lineHeight.toPx() }
    val gapHeight = if (wrapped) with(density) { rowHeight.toSp() } else textStyle.lineHeight
    val editorPaddingStartPx = with(density) { Spacing.sm.dp.roundToPx() }
    val editorPaddingTopPx = with(density) { Spacing.xs.dp.roundToPx() }

    // Move the highlight window in pages so small scrolls reuse the existing text layout.
    val largeFile = documentLines.usesLargeFileLayout
    val syntaxRows by remember(verticalScrollState, lineHeightPxF, editorPaddingTopPx, largeFile, wraps) {
        derivedStateOf {
            val top = verticalScrollState.value - editorPaddingTopPx
            syntaxRowsForViewport(
                wraps?.let { it.rowAt(top) * rowHeight } ?: top,
                verticalScrollState.viewportSize,
                lineHeightPxF,
                largeFile,
            )
        }
    }
    val edit = remember(field, textFieldValue) { Any() }
    val wrappedLayout = if (wrapped) textLayout.value else null
    val sourceRows = wraps?.sourceLines(syntaxRows) ?: syntaxRows
    val syntaxRange =
        when {
            documentLines.lineCount != documentLines.displayLineCount -> projection.source.indices
            !wrapped -> syntaxOffsets(documentLines, projection.visibleSourceLines, syntaxRows)
            !wrapEligible -> projection.source.indices
            else -> syntaxOffsets(documentLines, projection.visibleSourceLines, sourceRows)
        }
    // Keep the viewport, caret and selection anchor independently addressable.
    val viewportLines = verticalScrollState.viewportSize / lineHeightPxF
    val requiredRows =
        if (bundledGrid && largeFile) {
            requiredEditorRows(
                sourceRows,
                projection.visualLine(documentLines.lineOfOffset(textFieldValue.selection.end)),
                projection.visualLine(documentLines.lineOfOffset(textFieldValue.selection.start)),
                pageLines = ceil(viewportLines).toInt() + 1,
                wraps = wraps,
            )
        } else {
            null
        }
    val paragraphs =
        remember(projection, settings.wordWrap, settings.showWhitespace, requiredRows, gapHeight, wraps) {
            if (wrapEligible && wraps == null) {
                editorParagraphs(documentLines, showWhitespace = settings.showWhitespace, measureWrap = true)
            } else if (settings.wordWrap && wraps == null) {
                null
            } else {
                editorParagraphs(
                    documentLines,
                    requiredRows,
                    gapHeight,
                    settings.showWhitespace,
                    wraps,
                    projection = projection.takeIf { it.folds.isNotEmpty() },
                )
            }
        }
    val viewport = paragraphs?.viewport
    val viewportNavigation = remember(documentLines) { EditorViewportNavigation(documentLines) }
    val caretX: (TextPosition) -> Float = { position ->
        val layout = textLayout.value
        when {
            wrapped && layout != null && layout.layoutInput.text.length == inlayLayoutState.value?.text?.length -> {
                layout
                    .getCursorRect(
                        inlayLayoutState.value?.offsetMapping?.originalToTransformed(documentLines.offset(position))
                            ?: 0,
                    ).left
            }

            viewport != null && layout != null && layout.layoutInput.text.length == viewport.length -> {
                layout.getCursorRect(viewport.originalToTransformed(documentLines.offset(position))).left
            }

            else -> {
                position.column * charWidthPx
            }
        }
    }
    val selectFromKeyboard: (TextRange) -> Unit = { selection ->
        val old = textFieldValue
        if (old.selection != selection) {
            textFieldValue = old.copy(selection = selection, composition = null)
            reportSelection(old.text, old.selection, selection)
            // We consumed the key before BasicTextField could scroll the caret into view.
            val position = documentLines.position(selection.end)
            val top = verticalScrollState.value
            val target =
                caretScrollOffset(
                    CaretScroll.Keep,
                    positionTop(position),
                    lineHeightPxF.roundToInt(),
                    top,
                    verticalScrollState.viewportSize,
                )
            if (target != top) verticalScrollState.dispatchRawDelta((target - top).toFloat())
            val x = editorPaddingStartPx + caretX(position) - horizontalScrollState.value
            val right = horizontalScrollState.viewportSize - charWidthPx
            when {
                wrapped -> Unit
                x < editorPaddingStartPx -> horizontalScrollState.dispatchRawDelta(x - editorPaddingStartPx)
                x > right -> horizontalScrollState.dispatchRawDelta(x - right)
            }
        }
    }
    // Resolve navigation against the fresh document and its display mapping. The handler
    // receiving the physical key can still refer to the layout from before Paste or Undo.
    val navigate by rememberUpdatedState<(KeyEvent) -> Unit> { event ->
        viewportNavigation.move(
            event,
            viewportLines.toInt().coerceAtLeast(1),
            textFieldValue.selection,
            viewport,
            projection,
            textLayout.value,
            selectFromKeyboard,
        )
    }
    val findMatches = if (preview == null) state.findReplaceState.matches else emptyList()
    val syntaxTokens = remember(state.tokens) { EditorSyntaxTokens(state.tokens) }
    val navigation = state.navigationHighlight?.takeIf { textFieldValue.text == state.content }
    val inactiveRanges =
        remember(textFieldValue.text, state.inactiveRegions, projection) {
            state.inactiveRegions
                .map { range ->
                    documentLines.offset(range.start) until documentLines.offset(range.end)
                }.filter { !it.isEmpty() }
        }
    val highlighted =
        remember(
            projection,
            syntaxRange,
            state.tokens,
            tokenStyles,
            palette,
            findMatches,
            state.findReplaceState.currentMatchIndex,
            diagnosticSpans,
            usageMatches,
            sqlHighlight,
            sqlWarnings,
            navigation?.range,
            inactiveRanges,
        ) {
            buildHighlightedText(
                projection.source,
                syntaxRange,
                syntaxTokens,
                tokenStyles,
                palette,
                findMatches,
                state.findReplaceState.currentMatchIndex,
                diagnosticSpans,
                usageMatches,
                sqlHighlight,
                sqlWarnings,
                navigation?.range,
                inactiveRanges,
            )
        }
    if (wraps?.provisional == true && wraps.lines === documentLines) {
        LaunchedEffect(wraps) {
            delay(WRAP_SETTLE_MS)
            val input = textLayout.value?.layoutInput ?: return@LaunchedEffect
            if (input.constraints.maxWidth != wraps.width || measuredWraps !== wraps) return@LaunchedEffect
            val settled = wraps.settled(input, highlighted, settings.showWhitespace)
            if (measuredWraps === wraps) measuredWraps = settled
        }
    }
    val inlaySpanStyle =
        remember(palette) {
            // Mixing font sizes can increase Skia's line height and shift later rows away from the gutter.
            SpanStyle(color = palette.inlayHintText, background = palette.inlayHintBackground)
        }
    val inlayLineOffsets = remember(textFieldValue.text) { lineStartOffsets(textFieldValue.text) }
    val inlayVisibleLines = remember(projection) { projection.visibleSourceLines.toSet() }
    val inlayTransformed =
        remember(
            projection,
            paragraphs,
            highlighted,
            settings.showWhitespace,
            inlayHints,
            inlaySpanStyle,
            inlayLineOffsets,
            inlayVisibleLines,
        ) {
            val baseText =
                if (paragraphs != null) {
                    paragraphs.highlight(highlighted.spanStyles)
                } else {
                    val source = if (settings.showWhitespace) highlighted.withVisibleWhitespace() else highlighted
                    projection.project(source)
                }
            buildInlayTransformedText(
                baseText = baseText,
                baseMapping = paragraphs?.viewport ?: projection,
                hints = inlayHints,
                lineOffsets = inlayLineOffsets,
                visibleSourceLines = inlayVisibleLines,
                style = inlaySpanStyle,
                hiddenRanges = projection.folds.map { it.start until it.end },
            )
        }
    SideEffect { inlayLayoutState.value = inlayTransformed }
    @Suppress("DEPRECATION")
    val transformation =
        remember(inlayTransformed, inlayHints, paragraphs, projection, highlighted, settings.showWhitespace) {
            if (inlayHints.isEmpty() && paragraphs == null && projection.folds.isEmpty() &&
                highlighted.spanStyles.isEmpty() &&
                !settings.showWhitespace
            ) {
                VisualTransformation.None
            } else {
                VisualTransformation { input ->
                    // IME changes can reach the field before the next composition.
                    if (input.text == projection.source) inlayTransformed else VisualTransformation.None.filter(input)
                }
            }
        }

    // Matching bracket pair at the caret
    val bracketPair =
        remember(textFieldValue.text, textFieldValue.selection, settings.bracketMatching) {
            if (settings.bracketMatching && textFieldValue.selection.collapsed) {
                TextEditingOps.findMatchingBracket(textFieldValue.text, textFieldValue.selection.start)
            } else {
                null
            }
        }

    val charWidthDp = with(density) { charWidthPx.toDp() }
    val lineHeightDp = with(density) { lineHeightPxF.toDp() }

    // Anchors a popup to a text position, in the coordinate space of the editor content
    // area - the same space the bracket and inlay overlays use. That area already begins
    // after the line-number gutter, so the gutter width must not be added again, and the
    // scroll offsets must be subtracted or the popup stays pinned to the document rather
    // than the viewport and sails off screen as soon as the file is scrolled.
    val anchorPopup: (TextPosition, Boolean) -> IntOffset = { position, below ->
        val top = positionTop(position) + if (below) lineHeightPxF.roundToInt() else 0
        IntOffset(
            x =
                editorPaddingStartPx + caretX(position).roundToInt() -
                    horizontalScrollState.value,
            y = editorPaddingTopPx + top - verticalScrollState.value,
        )
    }

    val controls = debug?.breakpoints?.takeIf { preview == null }
    var markerMenu by remember(documentKey, preview) { mutableStateOf<Int?>(null) }
    var markerEdit by remember(documentKey) { mutableStateOf<MarkerEdit?>(null) }
    var breakpointHeld by remember(documentKey) { mutableStateOf<Key?>(null) }

    fun openMarkerMenu(line: Int) {
        markerEdit = null
        markerMenu = line
    }

    fun caretLine(): Int = documentLines.lineOfOffset(textFieldValue.selection.end) + 1

    // Read by the content area's pointer handling, which outlives recompositions.
    val wordWrapEnabled = settings.wordWrap
    val inspectLocals = debug?.quickEvaluate != null && debug.executionLine != null && preview == null
    val localHover =
        remember(uri, inspectLocals, state.documentVersion) {
            if (inspectLocals) mutableStateOf<TextPosition?>(null) else null
        }
    val liveLines by rememberUpdatedState(documentLines)
    val git =
        rememberGitGutter(documentKey, documentLines, preview == null && library == null) { textFieldValue.selection }
    val commands = LocalEditorLineCommands.current
    val annotations = git != null && commands?.annotate == true
    val markers = if (git == null) state.lineChangeMarkers else git.comparison?.markers.orEmpty()
    val liveViewport by rememberUpdatedState(viewport)
    // An edited line can keep its old wrap table until the first layout measures the new breaks.
    val navigationReady = {
        val measured = liveViewport?.wraps?.lines?.text ?: liveProjection.source
        measured == textFieldValue.text && liveProjection.source == textFieldValue.text
    }
    val scrollbarThicknessPx = with(density) { LocalScrollbarStyle.current.thickness.roundToPx() }

    Column(modifier = modifier.background(effectiveSyntaxTheme.background.toComposeColor())) {
        if (library != null) {
            val kind =
                when {
                    library.languageId == "csharp" -> {
                        if ("Decompiled" in state.content.take(1024)) "Decompiled C#" else "C# library"
                    }

                    state.content.startsWith("// Source code is decompiled") -> {
                        "Decompiled Java"
                    }

                    else -> {
                        "Java library"
                    }
                }
            Text(
                text = "$kind · Read-only · ${library.displayPath}",
                color = palette.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(palette.surface)
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            )
        }
        if (preview == null && state.findReplaceState.isVisible) {
            FindReplaceBar(
                state = state.findReplaceState,
                onIntent = onIntent,
            )
        }
        navigation?.let {
            NavigationHintBar(it.message) {
                onIntent(EditorIntent.DismissNavigationHighlight)
                focusRequester.requestFocus()
            }
        }
        state.activeTab?.takeIf { it.diskChange != null }?.let { tab ->
            DiskChangeBar(
                tab = tab,
                version = state.documentVersion,
                local = textFieldValue.text,
                onIntent = {
                    comparedVersion = state.documentVersion
                    onIntent(it)
                },
                focusEditor = { focusRequester.requestFocus() },
            )
        }
        preview?.let { draft ->
            FoldedReplacementBar(
                preview = draft,
                composing = textFieldValue.composition != null,
                apply = {
                    acceptPreview()
                    focusRequester.requestFocus()
                },
                cancel = {
                    cancelPreview()
                    focusRequester.requestFocus()
                },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // The input must be composed before it can accept the initial focus request.
            LaunchedEffect(focusRequest) {
                if (focusRequest != 0) {
                    focusRequester.requestFocus()
                    onFocusRequestHandled()
                }
            }

            Row(modifier = Modifier.fillMaxSize()) {
                // Line numbers gutter
                if (settings.showLineNumbers || debug != null || runTargets.isNotEmpty() || annotations ||
                    markers.isNotEmpty()
                ) {
                    LineNumbers(
                        lineCount = documentLines.displayLineCount,
                        currentLine = state.currentLine,
                        scrollState = verticalScrollState,
                        modifier = Modifier.fillMaxHeight(),
                        breakpointLines = debug?.breakpointLines ?: emptySet(),
                        runTargets = if (preview == null) runTargets else emptyMap(),
                        executionLine = debug?.executionLine,
                        onToggleBreakpoint = debug?.onToggleBreakpoint?.takeIf { preview == null },
                        breakpoints = controls,
                        showNumbers = settings.showLineNumbers,
                        onBreakpointMenu = controls?.let { ::openMarkerMenu },
                        lineChangeMarkers = markers,
                        onInspectChange = git?.let { it::marker },
                        leadingDeletion = git?.comparison?.deletedBefore(0) != null,
                        annotation = if (annotations) { line -> GitAnnotation(git, line) } else null,
                        visibleSourceLines =
                            if (wrappedLayout == null) {
                                projection.visibleSourceLines
                            } else {
                                wrappedGutterLines(wrappedLayout, projection, documentLines, wraps)
                            },
                        foldRegions =
                            dependencyFolds.map { fold ->
                                FoldRegion(
                                    fold.startLine + 1,
                                    fold.endLine + 1,
                                    fold.key !in expandedFolds,
                                    "${fold.label} (${fold.declarationCount})",
                                )
                            },
                        onToggleFold = toggle@{ region ->
                            if (preview != null) return@toggle
                            val fold = dependencyFolds.first { it.startLine + 1 == region.startLine }
                            expandedByDocument[documentKey] =
                                if (region.isFolded) expandedFolds + fold.key else expandedFolds - fold.key
                            if (!region.isFolded && textFieldValue.selection.end in fold.start until fold.end) {
                                textFieldValue = textFieldValue.copy(selection = TextRange(fold.start))
                                onCursorMove(offsetToPosition(textFieldValue.text, fold.start))
                            }
                        },
                    )
                }

                // Highlights and guides scroll by offset outside the text field's own clip.
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clipToBounds()
                            .pointerInput(uri, charWidthPx, lineHeightPxF, wordWrapEnabled, localHover) {
                                // Track the mouse to request hover info for the symbol under it
                                var lastHoverPosition: TextPosition? = null
                                var swallowRelease = false

                                fun pointerSource(pointer: Offset): TextPosition? {
                                    val scrollY = verticalScrollState.value - editorPaddingTopPx
                                    val scrollX = horizontalScrollState.value - editorPaddingStartPx
                                    if (!wordWrapEnabled) {
                                        return pointerTextPosition(
                                            pointer,
                                            liveProjection.visualLines,
                                            scrollY,
                                            scrollX,
                                            lineHeightPxF,
                                            charWidthPx,
                                        )?.let(liveProjection::sourcePosition)
                                    }
                                    val layout = textLayout.value ?: return null
                                    val point = Offset(pointer.x + scrollX, pointer.y + scrollY)
                                    val offset = layout.characterAt(point) ?: return null
                                    val mapping = inlayLayoutState.value?.offsetMapping ?: liveProjection
                                    return liveLines.position(mapping.transformedToOriginal(offset))
                                }

                                // The horizontal scrollbar overlays the bottom of the text field.
                                fun overScrollbar(pointer: Offset): Boolean =
                                    !wordWrapEnabled && pointer.y >= size.height - scrollbarThicknessPx

                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.type == PointerEventType.Press ||
                                            event.type == PointerEventType.Scroll ||
                                            event.type == PointerEventType.Exit
                                        ) {
                                            localHover?.value = null
                                        }
                                        val tracked =
                                            event.type == PointerEventType.Enter ||
                                                event.type == PointerEventType.Move ||
                                                event.type == PointerEventType.Press
                                        val pointer = event.changes.firstOrNull()?.position
                                        if (tracked && pointer != null && overScrollbar(pointer)) {
                                            // Leaving the text for a scrollbar ends any hover.
                                            if (lastHoverPosition != null) {
                                                lastHoverPosition = null
                                                localHover?.value = null
                                                onHoverDismiss()
                                            }
                                            continue
                                        }
                                        when (event.type) {
                                            PointerEventType.Release -> {
                                                if (swallowRelease) {
                                                    swallowRelease = false
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }

                                            PointerEventType.Enter, PointerEventType.Move -> {
                                                if (event.type == PointerEventType.Enter && localHover == null) continue
                                                if (event.buttons.isPrimaryPressed) continue
                                                val pointer =
                                                    event.changes.firstOrNull()?.position ?: continue
                                                val sourcePosition =
                                                    pointerSource(pointer)
                                                        ?.takeUnless { pos ->
                                                            liveProjection.folds.any {
                                                                it.startLine ==
                                                                    pos.line
                                                            }
                                                        }
                                                if (sourcePosition != lastHoverPosition) {
                                                    lastHoverPosition = sourcePosition
                                                    localHover?.value = sourcePosition
                                                    if (sourcePosition != null) {
                                                        onHoverRequest(sourcePosition)
                                                    } else {
                                                        onHoverDismiss()
                                                    }
                                                }
                                            }

                                            PointerEventType.Exit -> {
                                                lastHoverPosition = null
                                                onHoverDismiss()
                                            }

                                            // Ctrl+Click (Cmd+Click on macOS) jumps to the
                                            // declaration under the pointer. The click is consumed
                                            // here so the text field never sees it: it used to place
                                            // the caret on release, and when the declaration resolved
                                            // instantly the editor had already scrolled, so the caret
                                            // landed on whatever line was under the pointer by then.
                                            PointerEventType.Press -> {
                                                val modifiers = event.keyboardModifiers
                                                val pointer = event.changes.firstOrNull()?.position ?: continue
                                                val visualLine =
                                                    (
                                                        (
                                                            pointer.y + verticalScrollState.value -
                                                                editorPaddingTopPx
                                                        ) /
                                                            lineHeightPxF
                                                    ).toInt()
                                                val sourceLine =
                                                    if (wordWrapEnabled) {
                                                        pointerSource(pointer)?.line
                                                    } else {
                                                        liveProjection.visibleSourceLines.getOrNull(visualLine)
                                                    }
                                                val folded =
                                                    liveProjection.folds.firstOrNull {
                                                        it.startLine ==
                                                            sourceLine
                                                    }
                                                if (folded != null && event.buttons.isPrimaryPressed) {
                                                    expandedByDocument[documentKey] =
                                                        expandedByDocument[documentKey].orEmpty() + folded.key
                                                    event.changes.forEach { it.consume() }
                                                    swallowRelease = true
                                                    continue
                                                }
                                                if (!modifiers.isCtrlPressed && !modifiers.isMetaPressed) continue
                                                val position = pointerSource(pointer) ?: continue
                                                event.changes.forEach { it.consume() }
                                                swallowRelease = true
                                                if (preview != null) {
                                                    onIntent(EditorIntent.GoToDefinition)
                                                } else {
                                                    onGoToDefinition?.invoke(position)
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                ) {
                    if (settings.maxLineLength > 0) {
                        Box(
                            modifier =
                                Modifier
                                    .offset {
                                        IntOffset(
                                            editorPaddingStartPx +
                                                (settings.maxLineLength * charWidthPx).roundToInt() -
                                                horizontalScrollState.value,
                                            0,
                                        )
                                    }.fillMaxHeight()
                                    .width(Dimensions.editorGuideWidth.dp)
                                    .background(LocalIntelliJColors.current.divider),
                        )
                    }

                    // Current line highlight (behind the text layer)
                    if (settings.highlightCurrentLine && textFieldValue.selection.collapsed) {
                        val caret = documentLines.position(textFieldValue.selection.start)
                        Box(
                            modifier =
                                Modifier
                                    .offset {
                                        IntOffset(
                                            0,
                                            editorPaddingTopPx + positionTop(caret) -
                                                verticalScrollState.value,
                                        )
                                    }.fillMaxWidth()
                                    .height(lineHeightDp)
                                    .background(LocalIntelliJColors.current.editorCurrentLine),
                        )
                    }

                    git?.request?.let { target ->
                        val anchor = anchorPopup(TextPosition(target.lines.first, 0), true)
                        GitLinePopup(git, target, IntOffset(0, anchor.y)) {
                            git.request = null
                            focusRequester.requestFocus()
                        }
                    }

                    val menuLine = markerMenu
                    if (menuLine != null && controls != null) {
                        val anchor = anchorPopup(TextPosition(menuLine - 1, 0), markerEdit != null)
                        BreakpointMenu(
                            controls,
                            menuLine,
                            offset = IntOffset(0, anchor.y),
                            editing = markerEdit,
                            edit = {
                                markerMenu = menuLine
                                markerEdit = it
                            },
                            dismiss = {
                                markerMenu = null
                                focusRequester.requestFocus()
                            },
                        )
                    }

                    // Current execution line wash (debugger)
                    debug?.executionLine?.let { execLine ->
                        Box(
                            modifier =
                                Modifier
                                    .offset {
                                        IntOffset(
                                            0,
                                            editorPaddingTopPx +
                                                positionTop(TextPosition(execLine - 1, 0)) -
                                                verticalScrollState.value,
                                        )
                                    }.fillMaxWidth()
                                    .height(lineHeightDp)
                                    .background(LocalIntelliJColors.current.executionLineBackground),
                        )
                    }

                    // Position the timing after the executed line without changing the editable text.
                    if (sqlTiming != null && textFieldValue.text == state.content) {
                        val (end, millis) = sqlTiming
                        val line = documentLines.lineOfOffset(end)
                        if (projection.folds.none { line in it.startLine..it.endLine }) {
                            val position = documentLines.position(documentLines.end(line))
                            Text(
                                text = "$millis ms",
                                color = palette.textSecondary,
                                fontFamily = textStyle.fontFamily,
                                fontSize = textStyle.fontSize,
                                maxLines = 1,
                                modifier =
                                    Modifier.offset {
                                        IntOffset(
                                            editorPaddingStartPx + (caretX(position) + 2 * charWidthPx).roundToInt() -
                                                horizontalScrollState.value,
                                            editorPaddingTopPx + positionTop(position) - verticalScrollState.value,
                                        )
                                    },
                            )
                        }
                    }

                    // End-of-line inline variable values (debugger)
                    if (debug?.showInlineValues == true && debug.executionLine != null) {
                        val visibleRows by remember(verticalScrollState, lineHeightPxF, editorPaddingTopPx) {
                            derivedStateOf {
                                val top = verticalScrollState.value - editorPaddingTopPx
                                val bottom = top + verticalScrollState.viewportSize
                                (top / lineHeightPxF).toInt().coerceAtLeast(0)..(bottom / lineHeightPxF).toInt()
                            }
                        }
                        val inlineHints =
                            remember(projection, visibleRows, debug.variableValues) {
                                inlineDebugHints(documentLines, projection, visibleRows, debug.variableValues)
                            }
                        inlineHints.forEach { (row, column, hint) ->
                            Box(
                                modifier =
                                    Modifier.offset {
                                        IntOffset(
                                            editorPaddingStartPx + ((column + 2) * charWidthPx).roundToInt() -
                                                horizontalScrollState.value,
                                            editorPaddingTopPx +
                                                (row * lineHeightPxF).roundToInt() -
                                                verticalScrollState.value,
                                        )
                                    },
                            ) {
                                Text(
                                    text = hint,
                                    maxLines = 1,
                                    color = LocalIntelliJColors.current.inlineValueText,
                                    fontStyle = FontStyle.Italic,
                                    fontFamily = textStyle.fontFamily,
                                    fontSize = textStyle.fontSize,
                                )
                            }
                        }
                    }

                    // Matching bracket highlights (behind the text layer)
                    bracketPair?.let { (first, second) ->
                        listOf(first, second).forEach { bracketOffset ->
                            val position = documentLines.position(bracketOffset)
                            Box(
                                modifier =
                                    Modifier
                                        .offset {
                                            IntOffset(
                                                editorPaddingStartPx +
                                                    caretX(position).roundToInt() -
                                                    horizontalScrollState.value,
                                                editorPaddingTopPx + positionTop(position) -
                                                    verticalScrollState.value,
                                            )
                                        }.size(width = charWidthDp, height = lineHeightDp)
                                        .background(LocalIntelliJColors.current.accentSubtle),
                            )
                        }
                    }

                    // The Code menu, context menu and shortcuts all resolve the latest selection.
                    val formatDocument: () -> Unit = { onFormatDocument?.invoke() }

                    fun editLines(
                        affected: (SelectedLines) -> IntRange? = { it.start until it.end },
                        operation: (SelectedLines) -> EditResult?,
                    ) {
                        focusRequester.requestFocus()
                        keys.enqueue {
                            snapshotFlow { liveProjection.source == textFieldValue.text }.first { it }
                            if (preview != null || textFieldValue.composition != null) return@enqueue
                            val value = textFieldValue
                            val lines = SelectedLines(value.text, value.selection.start, value.selection.end)
                            // At either edge of a folded label the caret itself can be outside
                            // the fold. Check the full lines before modifying the document.
                            val range = affected(lines) ?: return@enqueue
                            val hidden = liveProjection.hiddenInRange(range.first, range.last + 1)
                            if (hidden.isNotEmpty()) {
                                expandFolds(hidden)
                                return@enqueue
                            }
                            operation(lines)?.let { publishResult(it, onClipboardChange) }
                        }
                    }

                    val deleteLine: () -> Unit = { editLines(operation = SelectedLines::delete) }
                    val duplicateLine: () -> Unit = {
                        editLines { lines ->
                            val result = lines.duplicate()
                            // A copied header may introduce another fold with its own key.
                            if (settings.collapseImportsByDefault) {
                                val end = lines.end + (result.text.length - textFieldValue.text.length)
                                expandFolds(
                                    DependencyFolding
                                        .detect(result.text, state.languageId)
                                        .filter { it.start < end && it.end > lines.end }
                                        .map { it.key }
                                        .toSet(),
                                )
                            }
                            result
                        }
                    }
                    val toggleLineComment: () -> Unit = {
                        commentPrefix?.let { prefix ->
                            editLines {
                                val value = textFieldValue
                                TextEditingOps.toggleLineComment(
                                    value.text,
                                    value.selection.start,
                                    value.selection.end,
                                    prefix,
                                )
                            }
                        }
                    }

                    fun changeIndent(outdent: Boolean) {
                        val edit = if (outdent) TextEditingOps::dedentLines else TextEditingOps::indentLines
                        editLines {
                            val value = textFieldValue
                            edit(value.text, value.selection.start, value.selection.end, indentUnit)
                        }
                    }

                    fun moveLines(up: Boolean) {
                        editLines(affected = { it.moveRange(up) }) {
                            val value = textFieldValue
                            TextEditingOps.moveLines(value.text, value.selection.start, value.selection.end, up)
                        }
                    }

                    BindEditorLineCommands(
                        deleteLine,
                        duplicateLine,
                        commentPrefix?.let { toggleLineComment },
                        enabled = library == null && preview == null && textFieldValue.composition == null,
                        toggleBreakpoint = controls?.let { { it.toggle(caretLine()) } },
                        runToCursor = controls?.takeIf { it.canRunToCursor }?.let { { it.runToCursor(caretLine()) } },
                    )
                    val currentMenuActions by rememberUpdatedState(
                        EditorMenuActions(
                            bindings = bindings,
                            gitCommands = commands.takeIf { git != null },
                            clipboardCommand = clipboardCommand,
                            saveSelection =
                                onSaveSelection?.let { save ->
                                    {
                                        val range = textFieldValue.selection
                                        if (!range.collapsed) {
                                            save(
                                                textFieldValue.text.substring(range.min, range.max),
                                                offsetToPosition(textFieldValue.text, range.min).line + 1,
                                            )
                                        }
                                    }
                                },
                            insertSnippet = onInsertSnippet.takeIf { library == null },
                            caretPosition = { offsetToPosition(textFieldValue.text, textFieldValue.selection.end) },
                            lineAt = { point ->
                                val offset = textLayout.value?.getOffsetForPosition(point)
                                val mapping = inlayLayoutState.value?.offsetMapping ?: liveProjection
                                offset?.let { liveLines.lineOfOffset(mapping.transformedToOriginal(it)) + 1 }
                            },
                            prepareSelection = { position, selectWord ->
                                // A folded label represents one source range. Compose's word selection
                                // would collapse it to a caret and reveal it as the menu opens.
                                val fold =
                                    if (liveProjection.folds.isEmpty()) {
                                        null
                                    } else {
                                        val mapping = inlayLayoutState.value?.offsetMapping ?: liveProjection
                                        textLayout.value
                                            ?.characterAt(position)
                                            ?.let(mapping::transformedToOriginal)
                                            ?.let { offset -> liveProjection.folds.firstOrNull { it.start == offset } }
                                    }
                                if (fold != null) {
                                    val range = textFieldValue.selection
                                    if (range.min > fold.start || range.max < fold.end) {
                                        selectFromKeyboard(TextRange(fold.start, fold.end))
                                    }
                                } else if (settings.wordWrap ||
                                    pointerTextPosition(
                                        pointer = position,
                                        lines = liveProjection.visualLines,
                                        scrollY = 0,
                                        scrollX = 0,
                                        lineHeightPx = lineHeightPxF,
                                        charWidthPx = charWidthPx,
                                    ) != null
                                ) {
                                    selectWord()
                                }
                            },
                            debug = debug,
                            selectedText = {
                                val range = textFieldValue.selection
                                textFieldValue.text.substring(range.min, range.max)
                            },
                            goToDeclaration = onGoToDefinition,
                            goToDeclarationShortcut = goToDeclarationShortcut,
                            findUsages = onFindUsages.takeIf { library == null },
                            findUsagesShortcut = findUsagesShortcut,
                            formatDocument = onFormatDocument.takeIf { library == null },
                            toggleLineComment = commentPrefix?.takeIf { library == null }?.let { toggleLineComment },
                            duplicateLine = duplicateLine.takeIf { library == null },
                            deleteLine = deleteLine.takeIf { library == null },
                        ),
                    )
                    val textContextMenu =
                        remember {
                            object : TextContextMenu {
                                @Composable
                                override fun Area(
                                    textManager: TextContextMenu.TextManager,
                                    state: ContextMenuState,
                                    content: @Composable () -> Unit,
                                ) {
                                    var clickedLine by remember(state) { mutableStateOf<Int?>(null) }
                                    Box(
                                        Modifier.contextMenuOpenDetector(key = state) { position ->
                                            if (preview != null) return@contextMenuOpenDetector
                                            // As in IntelliJ, and on every platform: the click keeps a
                                            // selection it lands in, and otherwise selects the word
                                            // under the pointer. Past the end of a line there is no
                                            // word, and the selection stays as it was.
                                            clickedLine = currentMenuActions.lineAt(position)
                                            currentMenuActions.prepareSelection(position) {
                                                textManager.selectWordAtPositionIfNotAlreadySelected(position)
                                            }
                                            state.status = ContextMenuState.Status.Open(Rect(position, 0f))
                                        },
                                    ) {
                                        content()
                                        IdeContextMenuRepresentation.Representation(state) {
                                            currentMenuActions.items(textManager, clickedLine)
                                        }
                                    }
                                }
                            }
                        }

                    ProvideEditorTextField(
                        textContextMenu,
                        bringIntoViewSpec,
                        editorSelectionColors,
                        editorFontResolver(
                            documentKey = if (paragraphs == null) documentKey else null,
                            length = textFieldValue.text.length,
                            version = state.documentVersion,
                        ),
                    ) {
                        val sourceSemantics =
                            editorSourceSemantics(
                                paragraphs,
                                documentLines,
                                highlighted,
                                settings.showWhitespace,
                                textLayout,
                                field,
                                reportSelection,
                            )
                        val changeValue: (TextFieldValue) -> Unit = change@{ newValue ->
                            if (previewReplacement(newValue, typedInput = true)) return@change
                            revealRange(newValue.selection.min, newValue.selection.max)
                            val hidden = projection.hiddenDeletion(newValue.text)
                            if (textFieldValue.selection.collapsed && hidden.isNotEmpty()) {
                                expandFolds(hidden)
                                return@change
                            }
                            val oldText = textFieldValue.text
                            val oldSelection = textFieldValue.selection

                            // Let the input method replace or cancel its text without pairing delimiters
                            // or triggering completion on intermediate candidates.
                            val composing = newValue.isCompositionChangeFrom(textFieldValue)
                            val typedChar = if (composing) null else newValue.singleInsertionInto(oldText)

                            val processed =
                                if (settings.autoCloseBrackets) newValue.autoClosed(typedChar) ?: newValue else newValue

                            textFieldValue = processed
                            // Snapshot the pre-edit cursor for Undo, then publish the new selection.
                            val changed = processed.text != oldText
                            if (changed) sendContent(processed.text, onContentChange)
                            if (processed.selection != oldSelection) {
                                reportSelection(processed.text, oldSelection, processed.selection)
                            }
                            if (changed) {
                                // Check for trigger characters to auto-trigger completion
                                if (typedChar != null) {
                                    // The view model decides what a typed character starts:
                                    // it knows the servers' and plugins' trigger characters.
                                    onIntent(
                                        EditorIntent.CharacterTyped(
                                            typedChar,
                                            extractIdentifierPrefix(processed.text, processed.selection.end),
                                        ),
                                    )
                                } else if (!composing && processed.text.length < oldText.length) {
                                    val prefix =
                                        extractIdentifierPrefix(processed.text, processed.selection.end)
                                    onCompletionFilterChange(prefix)
                                }
                            }
                        }

                        fun handleDeletion(
                            event: KeyEvent,
                            stale: Boolean,
                        ): Boolean {
                            val key = event.key
                            val backward = key == Key.Backspace
                            if (!backward && key != Key.Delete && key != Key.NumPadDelete) return false
                            val modified = event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                            val crlf = if (backward) textFieldValue.afterCrLf() else textFieldValue.beforeCrLf()
                            if (modified || (!stale && !crlf)) return revealBeforeDeletion(key)

                            // The field's processor may still point at the caret before the last move.
                            keys.edit {
                                if (!revealBeforeDeletion(key)) {
                                    val value = textFieldValue
                                    changeValue(if (backward) value.backspace() else value.deleteForward())
                                }
                            }
                            return true
                        }

                        // Preview edits such as smart Enter change the local value immediately.
                        // Compose's keyboard processor still holds its own value until recomposition.
                        val composedValue = textFieldValue
                        var processorValue = composedValue
                        @Suppress("DEPRECATION")
                        BasicTextField(
                            value = textFieldValue,
                            readOnly = library != null,
                            onValueChange = change@{ value ->
                                val previous = processorValue
                                processorValue = value
                                // Compose collapses to the high endpoint just before it reports focus loss.
                                // Check focus after that event so the Code menu keeps the directed selection.
                                val range = previous.selection
                                if (previous === textFieldValue && !range.collapsed &&
                                    value.selection == TextRange(range.max) && value.text == previous.text &&
                                    !value.isCompositionChangeFrom(previous)
                                ) {
                                    val generation = focusGeneration
                                    keys.enqueue {
                                        // The queue can run before Compose finishes dispatching focus loss.
                                        // Even if a menu returns focus in the same frame, its collapse is stale.
                                        withFrameNanos {}
                                        if (generation == focusGeneration && textFieldFocused &&
                                            previous === textFieldValue
                                        ) {
                                            changeValue(value)
                                        }
                                    }
                                    return@change
                                }
                                val stale = keys.waiting || previous !== textFieldValue
                                val selectionOnly =
                                    stale && value.text == textFieldValue.text &&
                                        !value.isCompositionChangeFrom(textFieldValue)
                                val rebased = previous === preview?.rebasedCandidate && previous.text != value.text
                                if (rebased || (stale && !selectionOnly)) {
                                    val base = if (rebased) previous.copy(composition = null) else previous
                                    val replace = value.replacementFrom(base) ?: value.replacementFrom(composedValue)
                                    if (replace != null) {
                                        keys.edit {
                                            val edit = replace(textFieldValue)
                                            changeValue(edit)
                                            if (edit.composition != null && edit.text != value.text) {
                                                preview?.rebasedCandidate = edit
                                            }
                                        }
                                    } else if (!keys.waiting) {
                                        changeValue(value)
                                    }
                                } else {
                                    changeValue(value)
                                }
                            },
                            textStyle = textStyle.copy(color = effectiveSyntaxTheme.defaultForeground.toComposeColor()),
                            visualTransformation = transformation,
                            onTextLayout = { layout ->
                                textLayout.value = layout
                                if (wrapEligible) {
                                    val next =
                                        if (wraps != null && viewport != null) {
                                            wraps.reflow(layout, viewport, documentLines, editedLine)
                                        } else {
                                            WrappedRows.measure(documentLines, layout)
                                        }
                                    measuredWraps = next
                                    wrapAnchor.measured(
                                        next,
                                        textFieldValue.selection.end,
                                        verticalScrollState,
                                        editorPaddingTopPx,
                                    )
                                }
                            },
                            cursorBrush = SolidColor(effectiveSyntaxTheme.cursor.toComposeColor()),
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .then(sourceSemantics)
                                    // hasFocus, not isFocused: the scroll modifiers below carry a
                                    // focus target of their own, so the field is a descendant here.
                                    .onFocusChanged {
                                        if (textFieldFocused && !it.hasFocus) {
                                            focusGeneration++
                                            breakpointHeld = null
                                            keys.focusLost()
                                        }
                                        textFieldFocused = it.hasFocus
                                    }.then(resizeModifier)
                                    .selectionAutoScroll(verticalScrollState, lineHeightPxF, focusGeneration) { point ->
                                        val layout = textLayout.value ?: return@selectionAutoScroll
                                        val value = textFieldValue
                                        if (value.text != projection.source ||
                                            layout.layoutInput.text.length != inlayTransformed.text.length
                                        ) {
                                            return@selectionAutoScroll
                                        }
                                        val position =
                                            Offset(
                                                point.x + horizontalScrollState.value - editorPaddingStartPx,
                                                point.y + verticalScrollState.value - editorPaddingTopPx,
                                            )
                                        val offset = layout.getOffsetForPosition(position)
                                        val end = inlayTransformed.offsetMapping.transformedToOriginal(offset)
                                        if (end != value.selection.end) {
                                            changeValue(value.copy(selection = TextRange(value.selection.start, end)))
                                        }
                                    }.verticalScroll(verticalScrollState)
                                    .let { scrollModifier ->
                                        if (settings.wordWrap) {
                                            scrollModifier
                                        } else {
                                            scrollModifier.horizontalScroll(horizontalScrollState)
                                        }
                                    }.padding(start = Spacing.sm.dp, top = Spacing.xs.dp)
                                    .then(EditorPage(edit, syntaxRows))
                                    .onPreviewKeyEvent { keyEvent ->
                                        // Tree-only bindings must leave the editor's text clipboard commands available.
                                        val action =
                                            (keymap?.findAction(keyEvent) ?: bindings.findAction(keyEvent))
                                                .takeUnless { it in ProjectTreeActions.all }
                                        if (controls != null && textFieldValue.composition == null) {
                                            if (keyEvent.type == KeyEventType.KeyUp && keyEvent.key == breakpointHeld) {
                                                breakpointHeld = null
                                            }
                                            val toggle =
                                                if (keymap != null) {
                                                    action == RunActions.TOGGLE_BREAKPOINT
                                                } else {
                                                    controls.shortcut?.matches(keyEvent) == true
                                                }
                                            val run = controls.canRunToCursor && action == RunActions.RUN_TO_CURSOR
                                            if (keyEvent.type == KeyEventType.KeyDown && (toggle || run)) {
                                                if (breakpointHeld != keyEvent.key) {
                                                    val line = caretLine()
                                                    if (run) controls.runToCursor(line) else controls.toggle(line)
                                                }
                                                breakpointHeld = keyEvent.key
                                                return@onPreviewKeyEvent true
                                            }
                                            if (keyEvent.opensContextMenu()) {
                                                openMarkerMenu(caretLine())
                                                return@onPreviewKeyEvent true
                                            }
                                        }
                                        val stale = keys.waiting || processorValue !== textFieldValue
                                        if (stale && textFieldValue.composition == null) {
                                            keyEvent.typedCharacter()?.let { char ->
                                                keys.edit { changeValue(textFieldValue.insertCharacter(char)) }
                                                return@onPreviewKeyEvent true
                                            }
                                        }
                                        if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                                        // Leave candidate navigation, acceptance and cancellation to the input method.
                                        if (textFieldValue.composition != null && !keyEvent.isCtrlPressed &&
                                            !keyEvent.isMetaPressed
                                        ) {
                                            return@onPreviewKeyEvent false
                                        }

                                        val ctrlOrMeta = keyEvent.isCtrlPressed || keyEvent.isMetaPressed
                                        val plainCtrlOrMeta =
                                            ctrlOrMeta && !keyEvent.isAltPressed && !keyEvent.isShiftPressed

                                        // Route shortcuts through the same preview check as the Edit menu.
                                        if (action == EditorActions.FIND || action == EditorActions.REPLACE) {
                                            val replace = action == EditorActions.REPLACE
                                            onIntent(EditorIntent.OpenFindBar(withReplace = replace))
                                            return@onPreviewKeyEvent true
                                        }
                                        val canStep = preview != null || state.findReplaceState.isVisible
                                        val previous = action == NavigationActions.PREV_HIGHLIGHTED
                                        if (canStep && (previous || action == NavigationActions.NEXT_HIGHLIGHTED)) {
                                            val step =
                                                if (previous) {
                                                    EditorIntent.FindPrevious
                                                } else {
                                                    EditorIntent.FindNext
                                                }
                                            onIntent(step)
                                            return@onPreviewKeyEvent true
                                        }

                                        val enter = keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter
                                        if (action == EditorActions.QUICK_FIX) {
                                            onIntent(EditorIntent.RequestQuickFixes)
                                            return@onPreviewKeyEvent true
                                        }
                                        if (action == EditorActions.INSPECT_LINES && commands?.inspect != null) {
                                            commands.inspect?.invoke()
                                            return@onPreviewKeyEvent true
                                        }
                                        if (action == EditorActions.BLAME && commands?.toggleBlame != null) {
                                            commands.toggleBlame?.invoke()
                                            return@onPreviewKeyEvent true
                                        }
                                        if (action == EditorActions.FORMAT) {
                                            formatDocument()
                                            return@onPreviewKeyEvent true
                                        }

                                        if (preview != null) {
                                            return@onPreviewKeyEvent when {
                                                keyEvent.key == Key.Escape -> {
                                                    cancelPreview()
                                                    true
                                                }

                                                enter -> {
                                                    if (!ctrlOrMeta && !keyEvent.isShiftPressed) acceptPreview()
                                                    true
                                                }

                                                action == EditorActions.UNDO -> {
                                                    cancelPreview()
                                                    true
                                                }

                                                ctrlOrMeta -> {
                                                    if (keyEvent.key.isClipboardKey()) clipboardCommand(keyEvent.key)
                                                    true
                                                }

                                                else -> {
                                                    handleDeletion(keyEvent, stale)
                                                }
                                            }
                                        }

                                        when {
                                            action == EditorActions.REDO -> {
                                                history(EditorIntent.Redo)
                                                true
                                            }

                                            action == EditorActions.UNDO -> {
                                                history(EditorIntent.Undo)
                                                true
                                            }

                                            action == EditorActions.COMMENT -> {
                                                toggleLineComment()
                                                true
                                            }

                                            action == EditorActions.MOVE_UP || action == EditorActions.MOVE_DOWN -> {
                                                moveLines(up = action == EditorActions.MOVE_UP)
                                                true
                                            }

                                            action == null && ctrlOrMeta && keyEvent.isShiftPressed &&
                                                keyEvent.key == Key.LeftBracket -> {
                                                expandedByDocument[documentKey] = emptySet()
                                                dependencyFolds
                                                    .firstOrNull {
                                                        textFieldValue.selection.end in
                                                            it.start until it.end
                                                    }?.let { fold ->
                                                        textFieldValue =
                                                            textFieldValue.copy(selection = TextRange(fold.start))
                                                        onCursorMove(offsetToPosition(textFieldValue.text, fold.start))
                                                    }
                                                true
                                            }

                                            action == null && ctrlOrMeta && keyEvent.isShiftPressed &&
                                                keyEvent.key == Key.RightBracket -> {
                                                expandFolds(dependencyFolds.map { it.key }.toSet())
                                                true
                                            }

                                            action == null && plainCtrlOrMeta && keyEvent.key.isClipboardKey() -> {
                                                clipboardCommand(keyEvent.key)
                                                true
                                            }

                                            // While the quick-fix popup is open it owns these keys.
                                            state.quickFixState.isVisible &&
                                                keyEvent.key == Key.DirectionDown -> {
                                                onIntent(EditorIntent.MoveQuickFixSelection(1))
                                                true
                                            }

                                            state.quickFixState.isVisible &&
                                                keyEvent.key == Key.DirectionUp -> {
                                                onIntent(EditorIntent.MoveQuickFixSelection(-1))
                                                true
                                            }

                                            state.quickFixState.isVisible && keyEvent.key == Key.Enter -> {
                                                onIntent(
                                                    EditorIntent.ApplyQuickFix(state.quickFixState.selectedIndex),
                                                )
                                                true
                                            }

                                            state.quickFixState.isVisible && keyEvent.key == Key.Escape -> {
                                                onIntent(EditorIntent.DismissQuickFixes)
                                                true
                                            }

                                            action == EditorActions.DUPLICATE -> {
                                                duplicateLine()
                                                true
                                            }

                                            action == EditorActions.DELETE -> {
                                                deleteLine()
                                                true
                                            }

                                            action == EditorActions.SMART_COMPLETION -> {
                                                onIntent(
                                                    EditorIntent.RequestCompletion(
                                                        triggerKind = CompletionTriggerKind.Invoked,
                                                        filterText =
                                                            extractIdentifierPrefix(
                                                                textFieldValue.text,
                                                                textFieldValue.selection.start,
                                                            ),
                                                        smart = true,
                                                    ),
                                                )
                                                true
                                            }

                                            action == EditorActions.COMPLETION -> {
                                                val prefix =
                                                    extractIdentifierPrefix(
                                                        textFieldValue.text,
                                                        textFieldValue.selection.start,
                                                    )
                                                onCompletionRequest(CompletionTriggerKind.Invoked, null, prefix)
                                                true
                                            }

                                            // While a provider is loading, Enter and Tab still edit the buffer.
                                            state.completionState.isVisible && keyEvent.key == Key.Escape -> {
                                                onCompletionDismiss()
                                                true
                                            }

                                            state.completionState.isVisible &&
                                                state.completionState.selectedItem != null -> {
                                                when (keyEvent.key) {
                                                    Key.DirectionUp -> {
                                                        onCompletionMoveUp()
                                                        true
                                                    }

                                                    Key.DirectionDown -> {
                                                        onCompletionMoveDown()
                                                        true
                                                    }

                                                    Key.PageUp, Key.PageDown -> {
                                                        if (ctrlOrMeta || keyEvent.isAltPressed ||
                                                            keyEvent.isShiftPressed
                                                        ) {
                                                            return@onPreviewKeyEvent false
                                                        }
                                                        val popup = state.completionState
                                                        val up = keyEvent.key == Key.PageUp
                                                        val index = popup.pageIndex(up)
                                                        onIntent(EditorIntent.SelectCompletionItem(index))
                                                        true
                                                    }

                                                    // Enter keeps the rest of the word after the
                                                    // caret; Tab overwrites it, as in IntelliJ.
                                                    Key.Enter -> {
                                                        state.completionState.selectedItem?.let {
                                                            onCompletionSelect(it)
                                                        }
                                                        true
                                                    }

                                                    Key.Tab -> {
                                                        state.completionState.selectedItem?.let {
                                                            onIntent(
                                                                EditorIntent.ApplyCompletion(it, replaceSuffix = true),
                                                            )
                                                        }
                                                        true
                                                    }

                                                    else -> {
                                                        false
                                                    }
                                                }
                                            }

                                            keyEvent.editorBoundary() != null || keyEvent.isPageMovement() ||
                                                (keyEvent.isSelectionArrow() && (stale || !navigationReady())) -> {
                                                if (keys.waiting || !navigationReady()) {
                                                    keys.enqueue {
                                                        snapshotFlow(navigationReady).first { it }
                                                        navigate(keyEvent)
                                                    }
                                                } else {
                                                    navigate(keyEvent)
                                                }
                                                true
                                            }

                                            handleDeletion(keyEvent, stale) -> {
                                                true
                                            }

                                            viewport != null &&
                                                viewportNavigation.handle(
                                                    keyEvent,
                                                    textFieldValue.selection,
                                                    viewport,
                                                    textLayout.value,
                                                    pageLines = viewportLines.toInt().coerceAtLeast(1),
                                                    select = selectFromKeyboard,
                                                    edit = applyEdit,
                                                )
                                            -> {
                                                true
                                            }

                                            action == EditorActions.RUN_SQL && onRunAction != null -> {
                                                onRunAction()
                                                true
                                            }

                                            (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
                                                !ctrlOrMeta &&
                                                !keyEvent.isAltPressed &&
                                                !keyEvent.isShiftPressed -> {
                                                keys.edit { smartEnter() }
                                                true
                                            }

                                            keyEvent.key == Key.Tab -> {
                                                changeIndent(outdent = keyEvent.isShiftPressed)
                                                true
                                            }

                                            // Close find bar with Escape
                                            keyEvent.key == Key.Escape && state.findReplaceState.isVisible -> {
                                                onIntent(EditorIntent.CloseFindBar)
                                                true
                                            }

                                            keyEvent.key == Key.Escape && navigation != null -> {
                                                onIntent(EditorIntent.DismissNavigationHighlight)
                                                true
                                            }

                                            // Drop highlighted usages with Escape, as IntelliJ does
                                            keyEvent.key == Key.Escape && usageHighlights != null -> {
                                                usageHighlights.onCleared()
                                                true
                                            }

                                            else -> {
                                                false
                                            }
                                        }
                                    }
                                    // Last in the chain on purpose: the scroll modifiers carry
                                    // a focus target that is never focusable, and a requester
                                    // serves the first target below itself.
                                    .focusRequester(focusRequester),
                        )
                    }

                    // Horizontal scrollbar
                    if (!settings.wordWrap) {
                        HorizontalScrollbar(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                            adapter = rememberScrollbarAdapter(horizontalScrollState),
                        )
                    }

                    // Read scroll offsets only for popups currently anchored to the viewport.
                    if (state.completionState.isVisible) {
                        CompletionPopup(
                            state = state.completionState,
                            onItemSelect = onCompletionSelect,
                            onDismiss = onCompletionDismiss,
                            offset = anchorPopup(state.cursor.position, true),
                        )
                    }

                    if (preview == null && state.quickFixState.isVisible) {
                        QuickFixPopup(
                            state = state.quickFixState,
                            onSelect = { index -> onIntent(EditorIntent.ApplyQuickFix(index)) },
                            onDismiss = { onIntent(EditorIntent.DismissQuickFixes) },
                            offset = anchorPopup(state.quickFixState.position, true),
                        )
                    }

                    EditorHover(
                        state.hoverState,
                        localHover,
                        documentLines,
                        syntaxTokens,
                        debug,
                        onHoverDismiss,
                        anchorPopup,
                    )

                    if (state.signatureHelpState.isVisible || state.signatureHelpState.isLoading) {
                        SignatureHelpPopup(
                            state = state.signatureHelpState,
                            onNextSignature = onSignatureHelpNextSignature,
                            onPreviousSignature = onSignatureHelpPreviousSignature,
                            onDismiss = onSignatureHelpDismiss,
                            offset = anchorPopup(state.signatureHelpState.position, false),
                        )
                    }
                }
                EditorScrollbar(
                    scroll = verticalScrollState,
                    layout = textLayout,
                    lines = documentLines,
                    projection = projection,
                    viewport = viewport,
                    diagnostics = state.diagnostics,
                    changes = markers,
                    matches = findMatches,
                )
            }
        }
    }
}

/**
 * Debugger decorations overlaid on the editor for the active file.
 *
 * @property breakpointLines 1-based lines with markers, including disabled ones when [breakpoints] is present.
 * @property executionLine The 1-based current execution line, or null when not paused here.
 * @property variableValues In-scope locals (name → value) used to render inline hints.
 * @property showInlineValues Whether end-of-line inline value hints are shown.
 * @property onToggleBreakpoint Toggles a breakpoint at the given 1-based line.
 */
public data class EditorDebugInfo(
    val breakpointLines: Set<Int>,
    val executionLine: Int?,
    val variableValues: Map<String, String>,
    val showInlineValues: Boolean,
    val onToggleBreakpoint: (Int) -> Unit,
    /** Explicit evaluation action available while paused in a C# program. */
    val quickEvaluate: ((String) -> Unit)? = null,
    /** Current frame's local types for the hover popup. */
    val variableTypes: Map<String, String> = emptyMap(),
    /** Saves an expression from a C# editor, including before a debug session starts. */
    val addWatch: ((String) -> Unit)? = null,
    /** Expressions already saved for the project. */
    val watchedExpressions: Set<String> = emptySet(),
    /** Saves an expression for manual refresh without evaluating it on creation. */
    val addDisabledWatch: ((String) -> Unit)? = null,
    /** Reveals an existing watch for the selected expression without evaluating it. */
    val focusWatch: ((String) -> Unit)? = null,
    /** File-scoped marker states, actions and effective keyboard binding. */
    val breakpoints: EditorBreakpoints? = null,
)

private const val LARGE_DOCUMENT_VERSIONS = 16

/**
 * Skia keeps shaped paragraphs in the font resolver's native cache. Keep large buffers out
 * of the window-wide cache. Only bounded paragraphs share a resolver across tabs (null key).
 * Both paths release old layouts after a batch of edits.
 */
@Composable
private fun editorFontResolver(
    documentKey: String?,
    length: Int,
    version: Int,
): FontFamily.Resolver {
    if (length < LARGE_DOCUMENT_CHARS) return LocalFontFamilyResolver.current
    val factor = if (documentKey == null) PARAGRAPH_CACHE_FACTOR else 1
    val batchSize = LARGE_DOCUMENT_VERSIONS * factor
    return remember(documentKey, version / batchSize) { createFontFamilyResolver() }
}

/**
 * Wraps the editor's text field in what it needs on top of a plain Compose text
 * field: the editor's context menu and the bring-into-view policy its caret
 * reveals follow.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProvideEditorTextField(
    textContextMenu: TextContextMenu,
    bringIntoViewSpec: EditorBringIntoViewSpec,
    selectionColors: TextSelectionColors,
    resolver: FontFamily.Resolver,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalFontFamilyResolver provides resolver,
        LocalTextContextMenu provides textContextMenu,
        LocalTextSelectionColors provides selectionColors,
    ) {
        ProvideEditorBringIntoViewSpec(bringIntoViewSpec, content)
    }
}

/**
 * What the editor's context menu can do. The rows are built when the menu opens,
 * so they act on the selection the right-click left and call the host's current
 * callbacks. An action whose host gives no handler has no row.
 */
@OptIn(ExperimentalFoundationApi::class)
private class EditorMenuActions(
    private val gitCommands: EditorLineCommands?,
    private val bindings: ResolvedKeymap,
    private val clipboardCommand: (Key) -> Unit,
    private val saveSelection: (() -> Unit)?,
    private val insertSnippet: (() -> Unit)?,
    private val caretPosition: () -> TextPosition,
    val lineAt: (Offset) -> Int?,
    val prepareSelection: (Offset, () -> Unit) -> Unit,
    private val debug: EditorDebugInfo?,
    private val selectedText: () -> String,
    private val goToDeclaration: ((TextPosition) -> Unit)?,
    private val goToDeclarationShortcut: String?,
    private val findUsages: ((TextPosition) -> Unit)?,
    private val findUsagesShortcut: String?,
    private val formatDocument: (() -> Unit)?,
    private val toggleLineComment: (() -> Unit)?,
    private val duplicateLine: (() -> Unit)?,
    private val deleteLine: (() -> Unit)?,
) {
    /** The menu rows: the text field's own actions, then the editor's. */
    fun items(
        textManager: TextContextMenu.TextManager,
        clickedLine: Int?,
    ): List<ContextMenuItem> {
        val hasWatchActions = debug?.addWatch != null || debug?.addDisabledWatch != null || debug?.focusWatch != null
        val expression = if (hasWatchActions) selectedText().trim() else ""
        val watched = expression.isNotEmpty() && expression in debug?.watchedExpressions.orEmpty()
        val focusWatch = debug?.focusWatch?.takeIf { watched }
        val canAdd = expression.isNotEmpty() && !watched
        return listOfNotNull(
            textManager.cut?.let { textItem("Cut", Key.X, it) { clipboardCommand(Key.X) } },
            textManager.copy?.let { textItem("Copy", Key.C, it) { clipboardCommand(Key.C) } },
            textManager.paste?.let { textItem("Paste", Key.V, it) { clipboardCommand(Key.V) } },
            textManager.selectAll?.let { action -> textItem("Select All", Key.A, action) },
            saveSelection?.takeIf { textManager.copy?.enabled == true }?.let {
                actionItem("Save Selection As…", null, it, startsGroup = true)
            },
            insertSnippet?.let { actionItem("Insert Snippet…", null, it) },
            debug?.quickEvaluate?.let { open ->
                actionItem("Quick Evaluate…", null, { open(selectedText()) }, startsGroup = true)
            },
            focusWatch?.let { focus ->
                actionItem(
                    "Focus Existing Watch",
                    null,
                    { focus(expression) },
                    startsGroup = debug.quickEvaluate == null,
                )
            },
            debug?.addWatch?.takeIf { focusWatch == null }?.let { add ->
                IdeContextMenuItem(
                    "Add to Watches",
                    onClick = { add(expression) },
                    enabled = canAdd,
                    startsGroup = debug.quickEvaluate == null,
                )
            },
            debug?.addDisabledWatch?.takeIf { focusWatch == null }?.let { add ->
                IdeContextMenuItem(
                    "Add as Disabled Watch",
                    onClick = { add(expression) },
                    enabled = canAdd,
                    startsGroup = debug.quickEvaluate == null && debug.addWatch == null,
                )
            },
            debug?.breakpoints?.takeIf { it.canRunToCursor }?.let { controls ->
                actionItem(
                    "Run to Cursor",
                    bindings.label(RunActions.RUN_TO_CURSOR),
                    { controls.runToCursor(clickedLine ?: (caretPosition().line + 1)) },
                    startsGroup = true,
                )
            },
            goToDeclaration?.let { action ->
                actionItem(
                    "Go to Declaration",
                    goToDeclarationShortcut,
                    onClick = { action(caretPosition()) },
                    startsGroup = true,
                )
            },
            findUsages?.let { action ->
                actionItem("Find Usages", findUsagesShortcut, onClick = { action(caretPosition()) })
            },
            gitCommands?.inspect?.let {
                val label = if (selectedText().contains('\n')) "Inspect Selection" else "Inspect Line"
                actionItem(label, bindings.label(EditorActions.INSPECT_LINES), it, startsGroup = true)
            },
            gitCommands?.toggleBlame?.let {
                val label = if (gitCommands.annotate) "Hide Git Blame" else "Show Git Blame"
                actionItem(label, bindings.label(EditorActions.BLAME), it)
            },
            formatDocument?.let { action ->
                actionItem("Format Document", bindings.label(EditorActions.FORMAT), action)
            },
            toggleLineComment?.let { action ->
                actionItem("Toggle Line Comment", bindings.label(EditorActions.COMMENT), action)
            },
            duplicateLine?.let { actionItem("Duplicate Line", bindings.label(EditorActions.DUPLICATE), it) },
            deleteLine?.let { actionItem("Delete Line", bindings.label(EditorActions.DELETE), it) },
        )
    }

    private fun textItem(
        label: String,
        key: Key,
        action: TextContextMenu.Action,
        execute: () -> Unit = action.execute,
    ): ContextMenuItem =
        IdeContextMenuItem(
            label,
            onClick = execute,
            enabled = action.enabled,
            shortcut = primaryShortcut(key).toDisplayString(DefaultKeymap.isMac),
        )

    /** An editor action; [startsGroup] puts its row below a separator. */
    private fun actionItem(
        label: String,
        shortcut: String?,
        onClick: () -> Unit,
        startsGroup: Boolean = false,
    ): ContextMenuItem = IdeContextMenuItem(label, onClick = onClick, shortcut = shortcut, startsGroup = startsGroup)
}

private val IDENTIFIER_REGEX = Regex("[A-Za-z_][A-Za-z0-9_]*")

internal data class InlineDebugHint(
    val row: Int,
    val column: Int,
    val text: String,
)

/** Resolve only visible source rows. Hidden declarations must not share a hint with their fold. */
internal fun inlineDebugHints(
    lines: EditorLineIndex,
    projection: FoldProjection,
    rows: IntRange,
    values: Map<String, String>,
): List<InlineDebugHint> {
    if (values.isEmpty()) return emptyList()
    return buildList {
        for (row in rows) {
            val line = projection.visibleSourceLines.getOrNull(row) ?: break
            if (projection.folds.any { it.startLine == line }) continue
            val content =
                if (lines.displayLineCount == lines.lineCount) {
                    lines.text.substring(lines.start(line), lines.end(line))
                } else {
                    projection.visualLines[row]
                }
            val names =
                IDENTIFIER_REGEX
                    .findAll(content)
                    .map { it.value }
                    .filter { it in values }
                    .distinct()
                    .take(2)
            val hint = names.joinToString("  ") { "$it = ${values.getValue(it).debugPreview()}" }
            if (hint.isNotEmpty()) add(InlineDebugHint(row, content.length, hint))
        }
    }
}

/** Quiet interval before recalculating the offscreen wrap positions. */
private const val WRAP_SETTLE_MS = 140L

/** Frames to keep caret reveals muted after the text field gains focus. */
private const val FOCUS_REVEAL_GRACE_FRAMES = 2

/** Opacity of the editor selection background. */
private const val SELECTION_OVERLAY_ALPHA = 0.55f

/** Glyph run measured to derive a fractional character advance. */
private const val CHAR_WIDTH_SAMPLE = 64

/**
 * Extract the identifier prefix at the given cursor position.
 */
private fun extractIdentifierPrefix(
    text: String,
    cursorPosition: Int,
): String {
    if (cursorPosition <= 0 || cursorPosition > text.length) return ""

    var start = cursorPosition - 1
    while (start >= 0) {
        val char = text[start]
        if (char.isLetterOrDigit() || char == '_') {
            start--
        } else {
            break
        }
    }
    return text.substring(start + 1, cursorPosition)
}

/**
 * Convert a character offset to a line/column position.
 */
internal fun offsetToPosition(
    text: String,
    offset: Int,
): TextPosition {
    if (offset <= 0) return TextPosition.Zero
    var line = 0
    var column = 0
    var index = 0
    while (index < text.length && index < offset) {
        when (text[index]) {
            '\n' -> {
                line++
                column = 0
            }

            '\r' -> {}

            else -> {
                column++
            }
        }
        index++
    }
    return TextPosition(line, column)
}

/**
 * A diagnostic mapped to character offsets for rendering.
 */
private data class DiagnosticSpan(
    val start: Int,
    val end: Int,
    val severity: DiagnosticSeverity,
)

// A hit reports the nearest insertion point, which may be after the glyph under the pointer.
private fun TextLayoutResult.characterAt(point: Offset): Int? {
    val hit = getOffsetForPosition(point)
    if (hit < layoutInput.text.length && getBoundingBox(hit).contains(point)) return hit
    if (hit > 0 && getBoundingBox(hit - 1).contains(point)) return hit - 1
    return null
}

/**
 * Map a pointer location to the text position under it, or null when the pointer
 * is not over a character.
 */
internal fun pointerTextPosition(
    pointer: Offset,
    lines: List<String>,
    scrollY: Int,
    scrollX: Int,
    lineHeightPx: Float,
    charWidthPx: Float,
): TextPosition? {
    val line = ((pointer.y + scrollY) / lineHeightPx).toInt()
    val column = ((pointer.x + scrollX) / charWidthPx).toInt()
    val onCharacter = line in lines.indices && column >= 0 && column < lines[line].length
    return if (onCharacter) TextPosition(line, column) else null
}

/**
 * Convert a line/column position to a character offset.
 */
internal fun positionToOffset(
    text: String,
    position: TextPosition,
): Int {
    if (position.line <= 0 && position.column <= 0) return 0
    var index = 0
    var line = 0
    while (index < text.length && line < position.line) {
        if (text[index] == '\n') line++
        index++
    }
    // Clamp to the end of the target line: a column past the line end would otherwise
    // resolve onto the following line and, for a diagnostic, underline the wrong text.
    var lineEnd = index
    while (lineEnd < text.length && text[lineEnd] != '\r' && text[lineEnd] != '\n') lineEnd++
    return (index + position.column).coerceIn(index, lineEnd)
}

/** Include the final transition out of composition, even if it looks like a single typed character. */
private fun TextFieldValue.isCompositionChangeFrom(previous: TextFieldValue): Boolean =
    composition != null || previous.composition != null

private fun TextFieldValue.autoClosed(typed: Char?): TextFieldValue? {
    if (typed == null) return null
    val result = TextEditingOps.autoCloseAfterInsert(text, selection.start, typed) ?: return null
    return TextFieldValue(result.text, TextRange(result.selectionStart, result.selectionEnd))
}

/** Recognize one keystroke, optionally replacing a selection, without copying the document. */
private fun TextFieldValue.singleInsertionInto(
    previous: String,
    replaced: TextRange? = null,
): Char? {
    val index = selection.start - 1
    if (!selection.collapsed || index < 0 || text.length != previous.length - (replaced?.length ?: 0) + 1) return null
    if (replaced != null && index != replaced.min) return null
    val tail = replaced?.max ?: index
    return text[index].takeIf {
        text.regionMatches(0, previous, 0, index) &&
            text.regionMatches(index + 1, previous, tail, previous.length - tail)
    }
}

/** Apply ranges to one copy of the buffer, even if a token is stale or overlaps another token. */
private fun buildHighlightedText(
    text: String,
    syntaxRange: IntRange,
    tokens: EditorSyntaxTokens,
    styles: Map<TokenType, SpanStyle?>,
    palette: IntelliJPalette,
    findMatches: List<FindMatch>,
    currentMatchIndex: Int,
    diagnostics: List<DiagnosticSpan>,
    usages: List<FindMatch>,
    sqlHighlight: IntRange?,
    sqlWarnings: List<IntRange>,
    navigation: OffsetRange?,
    inactiveRanges: List<IntRange> = emptyList(),
): AnnotatedString {
    val spans =
        buildList {
            fun span(
                style: SpanStyle,
                start: Int,
                end: Int,
            ) {
                val from = start.coerceAtLeast(0)
                val to = end.coerceAtMost(text.length)
                if (from < to) add(AnnotatedString.Range(style, from, to))
            }

            sqlHighlight?.let { span(SpanStyle(background = palette.editorSelection), it.first, it.last + 1) }
            for (token in tokens.intersecting(syntaxRange)) {
                val style = styles[token.type] ?: continue
                span(style, maxOf(token.start, syntaxRange.first), minOf(token.end, syntaxRange.last + 1))
            }
            for (inactive in inactiveRanges) {
                span(SpanStyle(color = palette.textMuted), inactive.first, inactive.last + 1)
            }
            for (issue in sqlWarnings) {
                span(
                    SpanStyle(background = palette.warningMuted, textDecoration = TextDecoration.Underline),
                    issue.first,
                    issue.last + 1,
                )
            }
            for (diagnostic in diagnostics) {
                val background =
                    when (diagnostic.severity) {
                        DiagnosticSeverity.ERROR -> palette.errorMuted
                        DiagnosticSeverity.WARNING -> palette.warningMuted
                        DiagnosticSeverity.INFORMATION, DiagnosticSeverity.HINT -> palette.infoMuted
                    }
                span(
                    SpanStyle(background = background, textDecoration = TextDecoration.Underline),
                    diagnostic.start,
                    diagnostic.end,
                )
            }
            findMatches.forEachIndexed { index, match ->
                val background = if (index == currentMatchIndex) palette.accentMuted else palette.editorSelection
                span(SpanStyle(background = background), match.start, match.end)
            }
            for (usage in usages) span(SpanStyle(background = palette.accentMuted), usage.start, usage.end)
            if (navigation != null) {
                span(
                    SpanStyle(background = palette.warningMuted, textDecoration = TextDecoration.Underline),
                    navigation.startOffset,
                    navigation.endOffset,
                )
            }
        }
    return AnnotatedString(text, spanStyles = spans)
}

/**
 * Convert SyntaxColor to Compose Color.
 */
internal fun SyntaxColor.toComposeColor(): Color =
    Color(
        red = red / 255f,
        green = green / 255f,
        blue = blue / 255f,
        alpha = alpha / 255f,
    )

/**
 * Convert TokenStyle to Compose SpanStyle.
 */
internal fun TokenStyle.toSpanStyle(): SpanStyle =
    SpanStyle(
        color = foreground.toComposeColor(),
        fontWeight = if (bold) FontWeight.Bold else null,
        fontStyle = if (italic) FontStyle.Italic else null,
        textDecoration = if (underline) TextDecoration.Underline else null,
    )

/** Character offset of [position] within [content], clamped to its bounds. */
private fun offsetOfPosition(
    content: String,
    position: TextPosition,
): Int = positionToOffset(content, position)

private fun selectionOfCursor(
    content: String,
    cursor: Cursor,
): TextRange {
    val active = offsetOfPosition(content, cursor.position)
    val anchor = cursor.anchor?.let { offsetOfPosition(content, it) } ?: active
    return TextRange(anchor, active)
}

/**
 * UpdateContent returns the same String through the model. A burst can get several
 * edits ahead of the state flow, which may also skip intermediate values. Match by
 * identity so equal text from an external replacement is still a new document edit.
 * Never keep earlier large buffers alive just to identify their acknowledgements.
 */
private class PendingEditorEdits {
    private val pending = ArrayDeque<WeakReference<String>>()
    private var latestVersion = 0

    fun sent(content: String) {
        while (pending.isNotEmpty() && pending.first().get() == null) pending.removeFirst()
        pending.addLast(WeakReference(content))
        latestVersion++
    }

    fun isIntermediate(state: EditorState): Boolean {
        // Undo can reuse an earlier String even when the last local version was
        // conflated away. At or beyond that version the model is authoritative.
        if (state.documentVersion < latestVersion) {
            while (pending.isNotEmpty()) {
                if (pending.removeFirst().get() === state.content && pending.isNotEmpty()) return true
            }
        }
        pending.clear()
        latestVersion = state.documentVersion
        return false
    }
}
