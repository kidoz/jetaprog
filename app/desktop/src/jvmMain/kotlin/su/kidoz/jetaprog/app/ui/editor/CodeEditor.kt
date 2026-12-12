package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.contextMenuOpenDetector
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuRepresentation
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionTriggerKind
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.editing.CommentSyntax
import su.kidoz.jetaprog.editor.editing.EditResult
import su.kidoz.jetaprog.editor.editing.TextEditingOps
import su.kidoz.jetaprog.editor.folding.DependencyFolding
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.caretScrollOffset
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.LightSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxColor
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.TokenStyle
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.math.roundToInt

/**
 * Code editor composable with syntax highlighting support.
 *
 * A right-click opens the context menu: the text field's own Cut, Copy, Paste and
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
    onFocusRequestHandled: () -> Unit = {},
    onRunAction: (() -> Unit)? = null,
) {
    val palette = LocalIntelliJColors.current
    val effectiveSyntaxTheme = syntaxTheme ?: if (palette.isDark) DarkSyntaxTheme else LightSyntaxTheme
    val verticalScrollState = remember(state.activeDocumentUri) { androidx.compose.foundation.ScrollState(0) }
    val horizontalScrollState = remember(state.activeDocumentUri) { androidx.compose.foundation.ScrollState(0) }

    val focusRequester = remember { FocusRequester() }
    // The text field reveals its caret whenever it gains focus, using the caret it held
    // before the click that focused it (see EditorBringIntoViewSpec). Reveals stay muted
    // while the field is unfocused and for a couple of frames after focus arrives, which
    // is when that stale request is processed; typing afterwards reveals the caret as usual.
    val bringIntoViewSpec = rememberEditorBringIntoViewSpec()
    var textFieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(textFieldFocused) {
        if (!textFieldFocused) {
            bringIntoViewSpec.suppressed = true
            return@LaunchedEffect
        }
        repeat(FOCUS_REVEAL_GRACE_FRAMES) { withFrameNanos {} }
        bringIntoViewSpec.suppressed = false
    }
    val grid = editorTextStyle()
    val textStyle =
        remember(grid) {
            grid.copy(
                // Overlays (bracket match, caret line, inlay hints, pointer hit-testing)
                // all position themselves on a fixed line grid, so the text has to use
                // exactly that line height instead of whatever the font's metrics imply.
                // Without this the two drift apart by a fraction of a line per line, and
                // by the bottom of a screenful the highlight sits on the wrong row.
                lineHeightStyle =
                    LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.None,
                    ),
            )
        }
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
    var textFieldValue by remember(state.activeDocumentUri) {
        mutableStateOf(TextFieldValue(state.content, selection = selectionOfCursor(state.content, state.cursor)))
    }

    val documentKey = state.activeDocumentUri?.value.orEmpty()
    val expandedByDocument = remember { mutableStateMapOf<String, Set<String>>() }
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
            FoldProjection(textFieldValue.text, dependencyFolds.filterNot { it.key in expandedFolds })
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
        FoldProjection(
            textFieldValue.text,
            projection.folds.filterNot {
                it.key in expandedByDocument[documentKey].orEmpty()
            },
        ).visualLine(line)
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
                    val start = positionToOffset(textFieldValue.text, TextPosition(range.startLine, range.startColumn))
                    val end = positionToOffset(textFieldValue.text, TextPosition(range.endLine, range.endColumn))
                    FindMatch(start, end).takeIf { start < end }
                }
        }

    // Track last known content to detect external changes (file reload, undo from outside, etc.)
    var lastKnownContent by remember(state.activeDocumentUri) { mutableStateOf(state.content) }

    val reportSelection: (String, TextRange, TextRange) -> Unit = { text, previous, current ->
        val anchor = offsetToPosition(text, current.start)
        val active = offsetToPosition(text, current.end)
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

    // Apply a text-editing operation result to the field and propagate the change
    val applyEdit: (EditResult) -> Unit = edit@{ result ->
        revealRange(textFieldValue.selection.min, textFieldValue.selection.max)
        val hidden = projection.hiddenDeletion(result.text)
        if (textFieldValue.selection.collapsed && hidden.isNotEmpty()) {
            expandFolds(hidden)
            return@edit
        }
        lastKnownContent = result.text
        val previousSelection = textFieldValue.selection
        textFieldValue =
            TextFieldValue(
                text = result.text,
                selection = TextRange(result.selectionStart, result.selectionEnd),
            )
        reportSelection(result.text, previousSelection, textFieldValue.selection)
        onContentChange(result.text)
    }

    val commentPrefix = remember(state.languageId) { CommentSyntax.lineCommentPrefix(state.languageId) }

    // Handle external content changes (not from user typing): undo/redo, Format Document,
    // an applied quick fix, a file reloaded from disk.
    //
    // Keyed on the content itself. Observing it through snapshotFlow did not work: the
    // effect captures one immutable EditorState, and reading a field of it records no
    // snapshot read, so the flow emitted once and never fired again.
    LaunchedEffect(state.activeDocumentUri, state.content) {
        val newContent = state.content
        if (newContent != lastKnownContent && newContent != textFieldValue.text) {
            // Follow the cursor and selection requested by the view model. Offsets are
            // resolved against the new content, so shortened documents cannot leave an
            // invalid Compose selection behind.
            textFieldValue =
                TextFieldValue(text = newContent, selection = selectionOfCursor(newContent, state.cursor))
        }
        lastKnownContent = newContent
    }

    // The viewport belongs to the scroll state, which is recreated for every document: a
    // freshly opened file has none until its first layout. That state also bounds the end of
    // the document, as it is the one that knows the document's current height.
    val awaitViewport: suspend () -> Int = { snapshotFlow { verticalScrollState.viewportSize }.first { it > 0 } }

    val scrollToLine: suspend (Int, CaretScroll) -> Unit = { line, scroll ->
        val viewportHeight = awaitViewport()
        val lineHeight = with(density) { textStyle.lineHeight.roundToPx() }
        verticalScrollState.animateScrollTo(
            caretScrollOffset(
                scroll = scroll,
                lineTop = revealedLine(line) * lineHeight,
                lineHeight = lineHeight,
                viewportTop = verticalScrollState.value,
                viewportHeight = viewportHeight,
            ),
        )
    }

    /** Whether [line] lies wholly inside the viewport. */
    val lineOnScreen: (Int) -> Boolean = { line ->
        val lineHeight = with(density) { textStyle.lineHeight.roundToPx() }
        val top = revealedLine(line) * lineHeight
        val viewportTop = verticalScrollState.value
        top >= viewportTop && top + lineHeight <= viewportTop + verticalScrollState.viewportSize
    }

    // Programmatic navigation and edits (go-to-definition, search result, restored session, an
    // applied completion) explicitly signal the field so normal cursor updates do not collapse
    // selections. The viewport then places the caret as the sync says, see [CaretScroll]. A
    // document switch signals nothing of its own: its caret goes a third of the way down, where
    // a jump to it would land.
    var syncedDocument by remember { mutableStateOf(state.activeDocumentUri) }
    LaunchedEffect(state.activeDocumentUri, state.caretSyncVersion) {
        val switched = syncedDocument != state.activeDocumentUri
        syncedDocument = state.activeDocumentUri
        if (state.caretSyncVersion == 0L) return@LaunchedEffect
        val selection = selectionOfCursor(textFieldValue.text, state.cursor)
        revealRange(selection.min, selection.max)
        textFieldValue = textFieldValue.copy(selection = selection)
        scrollToLine(state.cursor.position.line, if (switched) CaretScroll.Center else state.caretSyncScroll)
    }

    // Stepping between highlighted usages selects the one reached. The view model records the
    // selection, and the caret sync above applies it to the field. As F3 in IntelliJ IDEA, the
    // step is placed in the direction it takes from the caret.
    LaunchedEffect(usageMatches, usageHighlights?.currentIndex, usageHighlights?.stepVersion) {
        val usage = usageMatches.getOrNull(usageHighlights?.currentIndex ?: -1) ?: return@LaunchedEffect
        revealRange(usage.start, usage.end)
        val caret = positionToOffset(textFieldValue.text, state.cursor.position)
        onIntent(
            EditorIntent.Select(
                su.kidoz.jetaprog.common.text.TextRange(
                    offsetToPosition(textFieldValue.text, usage.start),
                    offsetToPosition(textFieldValue.text, usage.end),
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
        val match = state.findReplaceState.currentMatch ?: return@LaunchedEffect
        val length = textFieldValue.text.length
        if (match.start > length || match.end > length) return@LaunchedEffect

        revealRange(match.start, match.end)
        textFieldValue = textFieldValue.copy(selection = TextRange(match.start, match.end))

        // Whether the match shows can only be told once the document has a viewport.
        awaitViewport()
        val matchLine = offsetToPosition(textFieldValue.text, match.start).line
        if (!lineOnScreen(matchLine)) scrollToLine(matchLine, CaretScroll.Center)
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
                val start = positionToOffset(textFieldValue.text, diagnostic.range.start)
                val end = positionToOffset(textFieldValue.text, diagnostic.range.end)
                DiagnosticSpan(
                    start = start,
                    // Widen empty ranges so they stay visible
                    end = if (end > start) end else (start + 1).coerceAtMost(textFieldValue.text.length),
                    severity = diagnostic.severity,
                )
            }
        }

    // The same diagnostics for the minimap, worst severity first where they overlap
    val minimapMarks =
        remember(diagnosticSpans, palette) {
            diagnosticSpans.map { span ->
                MinimapMark(span.start, span.end, span.severity.stripeColor(palette), span.severity.ordinal)
            }
        }

    // Built from the editable buffer, not state.content: the highlighted layer and the
    // input layer are stacked, so if they ever hold different text their layouts disagree
    // and the caret stops lining up with the glyphs. Tokens may lag by a frame, which at
    // worst leaves the last typed character unstyled until they catch up.
    val annotatedString =
        remember(
            textFieldValue.text,
            state.tokens,
            effectiveSyntaxTheme,
            palette,
            state.findReplaceState.matches,
            state.findReplaceState.currentMatchIndex,
            diagnosticSpans,
            settings.showWhitespace,
            usageMatches,
        ) {
            val highlighted =
                buildHighlightedText(
                    textFieldValue.text,
                    state.tokens,
                    effectiveSyntaxTheme,
                    palette,
                    state.findReplaceState.matches,
                    state.findReplaceState.currentMatchIndex,
                    diagnosticSpans,
                    settings.showWhitespace,
                )
            withUsageHighlights(highlighted, usageMatches, palette.accentMuted)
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

    // Keep the fractional line height and round per row: the text layout accumulates
    // the float value, so multiplying a pre-rounded height under-shoots by the lost
    // fraction every line and the overlays drift a full row over a screenful on
    // fractional density scales (e.g. 125%).
    val lineHeightPxF = with(density) { textStyle.lineHeight.toPx() }
    val editorPaddingStartPx = with(density) { 8.dp.roundToPx() }
    val editorPaddingTopPx = with(density) { 4.dp.roundToPx() }
    val charWidthDp = with(density) { charWidthPx.toDp() }
    val lineHeightDp = with(density) { lineHeightPxF.toDp() }

    // Anchors a popup to a text position, in the coordinate space of the editor content
    // area - the same space the bracket and inlay overlays use. That area already begins
    // after the line-number gutter, so the gutter width must not be added again, and the
    // scroll offsets must be subtracted or the popup stays pinned to the document rather
    // than the viewport and sails off screen as soon as the file is scrolled.
    val anchorPopup: (TextPosition, Boolean) -> IntOffset = { position, below ->
        val row = projection.visualLine(position.line) + if (below) 1 else 0
        IntOffset(
            x =
                editorPaddingStartPx + (position.column * charWidthPx).roundToInt() -
                    horizontalScrollState.value,
            y = editorPaddingTopPx + (row * lineHeightPxF).roundToInt() - verticalScrollState.value,
        )
    }

    val popupOffset = anchorPopup(state.cursor.position, true)
    val quickFixOffset = anchorPopup(state.quickFixState.position, true)
    val hoverOffset = anchorPopup(state.hoverState.position, true)
    val signatureHelpOffset = anchorPopup(state.signatureHelpState.position, false)

    // Read by the content area's pointer handling, which outlives recompositions.
    val wordWrapEnabled by rememberUpdatedState(settings.wordWrap)
    val scrollbarThicknessPx = with(density) { LocalScrollbarStyle.current.thickness.roundToPx() }

    Column(modifier = modifier.background(effectiveSyntaxTheme.background.toComposeColor())) {
        if (state.findReplaceState.isVisible) {
            FindReplaceBar(
                state = state.findReplaceState,
                onIntent = onIntent,
            )
        }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // The input must be composed before it can accept the initial focus request.
            LaunchedEffect(focusRequest) {
                if (focusRequest != 0) {
                    focusRequester.requestFocus()
                    onFocusRequestHandled()
                }
            }

            val digits =
                state.lineCount
                    .toString()
                    .length
                    .coerceAtLeast(3)
            val minimum = charWidthDp * (Dimensions.editorMinColumns + digits) + Dimensions.editorFixedInsets.dp
            val minimapFits = maxWidth >= minimum + Dimensions.editorMinimapWidth.dp
            Row(modifier = Modifier.fillMaxSize()) {
                // Line numbers gutter
                if (settings.showLineNumbers) {
                    LineNumbers(
                        lineCount = state.lineCount,
                        currentLine = state.currentLine,
                        scrollState = verticalScrollState,
                        modifier = Modifier.fillMaxHeight(),
                        breakpointLines = debug?.breakpointLines ?: emptySet(),
                        executionLine = debug?.executionLine,
                        onToggleBreakpoint = { line -> debug?.onToggleBreakpoint?.invoke(line) },
                        lineChangeMarkers = state.lineChangeMarkers,
                        visibleSourceLines = projection.visibleSourceLines,
                        foldRegions =
                            dependencyFolds.map { fold ->
                                FoldRegion(
                                    fold.startLine + 1,
                                    fold.endLine + 1,
                                    fold.key !in expandedFolds,
                                    "${fold.label} (${fold.declarationCount})",
                                )
                            },
                        onToggleFold = { region ->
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

                // Editor content area
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .pointerInput(state.activeDocumentUri, charWidthPx, lineHeightPxF) {
                                // Track the mouse to request hover info for the symbol under it
                                var lastHoverPosition: TextPosition? = null
                                var cachedText = ""
                                var cachedLines = listOf("")
                                var swallowRelease = false

                                // The scrollbars overlay the content area: a pointer over one is not over text.
                                fun overScrollbar(pointer: Offset): Boolean {
                                    val onVertical = pointer.x >= size.width - scrollbarThicknessPx
                                    val onHorizontal =
                                        wordWrapEnabled.not() && pointer.y >= size.height - scrollbarThicknessPx
                                    return onVertical || onHorizontal
                                }
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val tracked =
                                            event.type == PointerEventType.Move ||
                                                event.type == PointerEventType.Press
                                        val pointer = event.changes.firstOrNull()?.position
                                        if (tracked && pointer != null && overScrollbar(pointer)) {
                                            // Leaving the text for a scrollbar ends any hover.
                                            if (lastHoverPosition != null) {
                                                lastHoverPosition = null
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

                                            PointerEventType.Move -> {
                                                if (event.buttons.isPrimaryPressed) continue
                                                val pointer =
                                                    event.changes.firstOrNull()?.position ?: continue
                                                val text = liveProjection.text
                                                if (text != cachedText) {
                                                    cachedText = text
                                                    cachedLines = text.lines()
                                                }
                                                val position =
                                                    pointerTextPosition(
                                                        pointer = pointer,
                                                        lines = cachedLines,
                                                        scrollY = verticalScrollState.value - editorPaddingTopPx,
                                                        scrollX = horizontalScrollState.value - editorPaddingStartPx,
                                                        lineHeightPx = lineHeightPxF,
                                                        charWidthPx = charWidthPx,
                                                    )
                                                val sourcePosition =
                                                    position
                                                        ?.let(liveProjection::sourcePosition)
                                                        ?.takeUnless { pos ->
                                                            liveProjection.folds.any {
                                                                it.startLine ==
                                                                    pos.line
                                                            }
                                                        }
                                                if (sourcePosition != lastHoverPosition) {
                                                    lastHoverPosition = sourcePosition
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
                                                val sourceLine = liveProjection.visibleSourceLines.getOrNull(visualLine)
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
                                                val position =
                                                    pointerTextPosition(
                                                        pointer = pointer,
                                                        lines = liveProjection.text.lines(),
                                                        scrollY = verticalScrollState.value - editorPaddingTopPx,
                                                        scrollX = horizontalScrollState.value - editorPaddingStartPx,
                                                        lineHeightPx = lineHeightPxF,
                                                        charWidthPx = charWidthPx,
                                                    ) ?: continue
                                                event.changes.forEach { it.consume() }
                                                swallowRelease = true
                                                onGoToDefinition?.invoke(liveProjection.sourcePosition(position))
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
                        val caretLine =
                            projection.visualLine(
                                offsetToPosition(textFieldValue.text, textFieldValue.selection.start).line,
                            )
                        Box(
                            modifier =
                                Modifier
                                    .offset {
                                        IntOffset(
                                            0,
                                            editorPaddingTopPx + (caretLine * lineHeightPxF).roundToInt() -
                                                verticalScrollState.value,
                                        )
                                    }.fillMaxWidth()
                                    .height(lineHeightDp)
                                    .background(LocalIntelliJColors.current.editorCurrentLine),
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
                                                (projection.visualLine(execLine - 1) * lineHeightPxF).roundToInt() -
                                                verticalScrollState.value,
                                        )
                                    }.fillMaxWidth()
                                    .height(lineHeightDp)
                                    .background(LocalIntelliJColors.current.executionLineBackground),
                        )
                    }

                    // End-of-line inline variable values (debugger)
                    if (debug?.showInlineValues == true && debug.executionLine != null) {
                        val docLines = textFieldValue.text.lines()
                        val inlineHints =
                            remember(textFieldValue.text, debug.variableValues, debug.executionLine) {
                                computeInlineHints(docLines, debug.variableValues)
                            }
                        inlineHints.forEach { (lineIndex, hint) ->
                            val column = docLines.getOrNull(lineIndex)?.length ?: 0
                            Box(
                                modifier =
                                    Modifier.offset {
                                        IntOffset(
                                            editorPaddingStartPx + ((column + 2) * charWidthPx).roundToInt() -
                                                horizontalScrollState.value,
                                            editorPaddingTopPx +
                                                (projection.visualLine(lineIndex) * lineHeightPxF).roundToInt() -
                                                verticalScrollState.value,
                                        )
                                    },
                            ) {
                                Text(
                                    text = hint,
                                    color = LocalIntelliJColors.current.inlineValueText,
                                    fontStyle = FontStyle.Italic,
                                    fontFamily = grid.fontFamily,
                                    fontSize = grid.fontSize,
                                )
                            }
                        }
                    }

                    // Matching bracket highlights (behind the text layer)
                    bracketPair?.let { (first, second) ->
                        listOf(first, second).forEach { bracketOffset ->
                            val position = offsetToPosition(textFieldValue.text, bracketOffset)
                            Box(
                                modifier =
                                    Modifier
                                        .offset {
                                            IntOffset(
                                                editorPaddingStartPx +
                                                    (position.column * charWidthPx).roundToInt() -
                                                    horizontalScrollState.value,
                                                editorPaddingTopPx +
                                                    (
                                                        projection.visualLine(
                                                            position.line,
                                                        ) * lineHeightPxF
                                                    ).roundToInt() -
                                                    verticalScrollState.value,
                                            )
                                        }.size(width = charWidthDp, height = lineHeightDp)
                                        .background(LocalIntelliJColors.current.accentSubtle),
                            )
                        }
                    }

                    // The actions the context menu shares with their shortcuts: one code
                    // path for both. They read the field when they run, not when composed.
                    val formatDocument: () -> Unit = { onFormatDocument?.invoke() }
                    val duplicateLine: () -> Unit = { onIntent(EditorIntent.DuplicateLine) }
                    val deleteLine: () -> Unit = { onIntent(EditorIntent.DeleteLine) }
                    val toggleLineComment: () -> Unit = {
                        commentPrefix?.let { prefix ->
                            applyEdit(
                                TextEditingOps.toggleLineComment(
                                    textFieldValue.text,
                                    textFieldValue.selection.min,
                                    textFieldValue.selection.max,
                                    prefix,
                                ),
                            )
                        }
                    }
                    val currentMenuActions by rememberUpdatedState(
                        EditorMenuActions(
                            caretPosition = { offsetToPosition(textFieldValue.text, textFieldValue.selection.end) },
                            // Hit-tested the way hover and Ctrl+Click are, on the editor's fixed
                            // character grid. The grid is laid out by text line, so a wrapped
                            // document defers to the text field's own answer.
                            onCharacter = { position ->
                                settings.wordWrap ||
                                    pointerTextPosition(
                                        pointer = position,
                                        lines = liveProjection.text.lines(),
                                        scrollY = 0,
                                        scrollX = 0,
                                        lineHeightPx = lineHeightPxF,
                                        charWidthPx = charWidthPx,
                                    ) != null
                            },
                            goToDeclaration = onGoToDefinition,
                            goToDeclarationShortcut = goToDeclarationShortcut,
                            findUsages = onFindUsages,
                            findUsagesShortcut = findUsagesShortcut,
                            formatDocument = onFormatDocument,
                            toggleLineComment = commentPrefix?.let { toggleLineComment },
                            duplicateLine = duplicateLine,
                            deleteLine = deleteLine,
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
                                    Box(
                                        Modifier.contextMenuOpenDetector(key = state) { position ->
                                            // As in IntelliJ, and on every platform: the click keeps a
                                            // selection it lands in, and otherwise selects the word
                                            // under the pointer. Past the end of a line there is no
                                            // word, and the selection stays as it was.
                                            if (currentMenuActions.onCharacter(position)) {
                                                textManager.selectWordAtPositionIfNotAlreadySelected(position)
                                            }
                                            state.status = ContextMenuState.Status.Open(Rect(position, 0f))
                                        },
                                    ) {
                                        content()
                                        IdeContextMenuRepresentation.Representation(state) {
                                            currentMenuActions.items(textManager)
                                        }
                                    }
                                }
                            }
                        }

                    ProvideEditorTextField(textContextMenu, bringIntoViewSpec) {
                        BasicTextField(
                            value = textFieldValue,
                            onValueChange = change@{ newValue ->
                                revealRange(newValue.selection.min, newValue.selection.max)
                                val hidden = projection.hiddenDeletion(newValue.text)
                                if (textFieldValue.selection.collapsed && hidden.isNotEmpty()) {
                                    expandFolds(hidden)
                                    return@change
                                }
                                val oldText = textFieldValue.text
                                val oldSelection = textFieldValue.selection

                                // Detect a single typed character (for auto-close and triggers)
                                val typedChar =
                                    if (newValue.text.length == oldText.length + 1 &&
                                        newValue.selection.collapsed &&
                                        newValue.selection.start > 0 &&
                                        oldText ==
                                        newValue.text.removeRange(
                                            newValue.selection.start - 1,
                                            newValue.selection.start,
                                        )
                                    ) {
                                        newValue.text[newValue.selection.start - 1]
                                    } else {
                                        null
                                    }

                                // Auto-close brackets/quotes or skip over an existing closer
                                val processed =
                                    typedChar
                                        ?.takeIf { settings.autoCloseBrackets }
                                        ?.let {
                                            TextEditingOps.autoCloseAfterInsert(
                                                newValue.text,
                                                newValue.selection.start,
                                                it,
                                            )
                                        }?.let {
                                            TextFieldValue(
                                                text = it.text,
                                                selection = TextRange(it.selectionStart, it.selectionEnd),
                                            )
                                        } ?: newValue

                                textFieldValue = processed
                                if (processed.selection != oldSelection) {
                                    reportSelection(processed.text, oldSelection, processed.selection)
                                }
                                // Compare against the previous local text, not state.content:
                                // the ViewModel lags by at least a frame, so typing a character
                                // and deleting it again could leave the new text equal to the
                                // stale state.content and the deletion was never propagated.
                                if (processed.text != oldText) {
                                    // Update lastKnownContent to prevent LaunchedEffect from resetting cursor
                                    lastKnownContent = processed.text
                                    onContentChange(processed.text)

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
                                    } else if (processed.text.length < oldText.length) {
                                        val prefix =
                                            extractIdentifierPrefix(processed.text, processed.selection.end)
                                        onCompletionFilterChange(prefix)
                                    }
                                }
                            },
                            textStyle =
                                textStyle.copy(
                                    // Keep the input layer invisible so the highlighted layer shows through.
                                    color = Color.Transparent,
                                ),
                            visualTransformation =
                                VisualTransformation { text ->
                                    TransformedText(projection.project(text), projection)
                                },
                            cursorBrush = SolidColor(effectiveSyntaxTheme.cursor.toComposeColor()),
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    // hasFocus, not isFocused: the scroll modifiers below carry a
                                    // focus target of their own, so the field is a descendant here.
                                    .onFocusChanged { textFieldFocused = it.hasFocus }
                                    .verticalScroll(verticalScrollState)
                                    .let { scrollModifier ->
                                        if (settings.wordWrap) {
                                            scrollModifier
                                        } else {
                                            scrollModifier.horizontalScroll(horizontalScrollState)
                                        }
                                    }.padding(start = 8.dp, top = 4.dp)
                                    .onPreviewKeyEvent { keyEvent ->
                                        if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false

                                        // Check for format shortcut: Ctrl+Alt+L (Windows/Linux) or Cmd+Option+L (macOS)
                                        val isFormatShortcut =
                                            keyEvent.key == Key.L &&
                                                keyEvent.isAltPressed &&
                                                (keyEvent.isCtrlPressed || keyEvent.isMetaPressed)
                                        val ctrlOrMeta = keyEvent.isCtrlPressed || keyEvent.isMetaPressed
                                        val plainCtrlOrMeta =
                                            ctrlOrMeta && !keyEvent.isAltPressed && !keyEvent.isShiftPressed

                                        when {
                                            ctrlOrMeta && keyEvent.isShiftPressed &&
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

                                            ctrlOrMeta && keyEvent.isShiftPressed &&
                                                keyEvent.key == Key.RightBracket -> {
                                                expandFolds(dependencyFolds.map { it.key }.toSet())
                                                true
                                            }

                                            // Format document shortcut
                                            isFormatShortcut -> {
                                                formatDocument()
                                                true
                                            }

                                            // Redo: Ctrl+Shift+Z / Cmd+Shift+Z
                                            ctrlOrMeta && keyEvent.isShiftPressed && keyEvent.key == Key.Z -> {
                                                onIntent(EditorIntent.Redo)
                                                true
                                            }

                                            // Undo: Ctrl+Z / Cmd+Z
                                            plainCtrlOrMeta && keyEvent.key == Key.Z -> {
                                                onIntent(EditorIntent.Undo)
                                                true
                                            }

                                            // Quick fixes: Alt+Enter
                                            keyEvent.isAltPressed && keyEvent.key == Key.Enter -> {
                                                onIntent(EditorIntent.RequestQuickFixes)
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

                                            // Find: Ctrl+F / Cmd+F
                                            plainCtrlOrMeta && keyEvent.key == Key.F -> {
                                                onIntent(EditorIntent.OpenFindBar(withReplace = false))
                                                true
                                            }

                                            // Replace: Ctrl+R / Cmd+R
                                            plainCtrlOrMeta && keyEvent.key == Key.R -> {
                                                onIntent(EditorIntent.OpenFindBar(withReplace = true))
                                                true
                                            }

                                            // Next/previous match: F3 / Shift+F3
                                            keyEvent.key == Key.F3 && state.findReplaceState.isVisible -> {
                                                onIntent(
                                                    if (keyEvent.isShiftPressed) {
                                                        EditorIntent.FindPrevious
                                                    } else {
                                                        EditorIntent.FindNext
                                                    },
                                                )
                                                true
                                            }

                                            // Duplicate line: Ctrl+D / Cmd+D
                                            plainCtrlOrMeta && keyEvent.key == Key.D -> {
                                                duplicateLine()
                                                true
                                            }

                                            // Delete line: Ctrl+Y / Cmd+Y
                                            plainCtrlOrMeta && keyEvent.key == Key.Y -> {
                                                deleteLine()
                                                true
                                            }

                                            // Ctrl+Shift+Space - smart completion, narrowed to
                                            // the type expected at the caret. Must precede the
                                            // plain Ctrl+Space branch, which would swallow it.
                                            ctrlOrMeta &&
                                                keyEvent.isShiftPressed &&
                                                keyEvent.key == Key.Spacebar -> {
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

                                            // Ctrl+Space - manual completion trigger
                                            keyEvent.isCtrlPressed && keyEvent.key == Key.Spacebar -> {
                                                val prefix =
                                                    extractIdentifierPrefix(
                                                        textFieldValue.text,
                                                        textFieldValue.selection.start,
                                                    )
                                                onCompletionRequest(CompletionTriggerKind.Invoked, null, prefix)
                                                true
                                            }

                                            // When completion is visible, handle navigation
                                            state.completionState.isVisible -> {
                                                when (keyEvent.key) {
                                                    Key.DirectionUp -> {
                                                        onCompletionMoveUp()
                                                        true
                                                    }

                                                    Key.DirectionDown -> {
                                                        onCompletionMoveDown()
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

                                                    Key.Escape -> {
                                                        onCompletionDismiss()
                                                        true
                                                    }

                                                    else -> {
                                                        false
                                                    }
                                                }
                                            }

                                            // Run action (e.g. execute SQL statement at caret/selection): Cmd/Ctrl+Enter
                                            keyEvent.key == Key.Enter &&
                                                ctrlOrMeta &&
                                                !keyEvent.isAltPressed &&
                                                !keyEvent.isShiftPressed &&
                                                onRunAction != null -> {
                                                onRunAction()
                                                true
                                            }

                                            // Smart Enter with auto-indent
                                            keyEvent.key == Key.Enter &&
                                                !ctrlOrMeta &&
                                                !keyEvent.isAltPressed &&
                                                !keyEvent.isShiftPressed -> {
                                                applyEdit(
                                                    TextEditingOps.autoIndentNewline(
                                                        textFieldValue.text,
                                                        textFieldValue.selection.min,
                                                        textFieldValue.selection.max,
                                                        indentUnit,
                                                    ),
                                                )
                                                true
                                            }

                                            // Dedent: Shift+Tab
                                            keyEvent.key == Key.Tab && keyEvent.isShiftPressed -> {
                                                applyEdit(
                                                    TextEditingOps.dedentLines(
                                                        textFieldValue.text,
                                                        textFieldValue.selection.min,
                                                        textFieldValue.selection.max,
                                                        indentUnit,
                                                    ),
                                                )
                                                true
                                            }

                                            // Indent: Tab
                                            keyEvent.key == Key.Tab -> {
                                                applyEdit(
                                                    TextEditingOps.indentLines(
                                                        textFieldValue.text,
                                                        textFieldValue.selection.min,
                                                        textFieldValue.selection.max,
                                                        indentUnit,
                                                    ),
                                                )
                                                true
                                            }

                                            // Toggle line comment: Ctrl+/ or Cmd+/
                                            plainCtrlOrMeta && keyEvent.key == Key.Slash -> {
                                                toggleLineComment()
                                                true
                                            }

                                            // Move lines up/down: Alt+Shift+Up / Alt+Shift+Down
                                            keyEvent.isAltPressed &&
                                                keyEvent.isShiftPressed &&
                                                (
                                                    keyEvent.key == Key.DirectionUp ||
                                                        keyEvent.key == Key.DirectionDown
                                                ) -> {
                                                TextEditingOps
                                                    .moveLines(
                                                        textFieldValue.text,
                                                        textFieldValue.selection.min,
                                                        textFieldValue.selection.max,
                                                        up = keyEvent.key == Key.DirectionUp,
                                                    )?.let(applyEdit)
                                                true
                                            }

                                            // Close find bar with Escape
                                            keyEvent.key == Key.Escape && state.findReplaceState.isVisible -> {
                                                onIntent(EditorIntent.CloseFindBar)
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
                            decorationBox = { innerTextField ->
                                Box {
                                    // Render syntax-highlighted text as visual layer
                                    Text(
                                        text = projection.project(annotatedString),
                                        // Same style object as the input layer: two separately
                                        // declared styles can silently drift out of alignment.
                                        style =
                                            textStyle.copy(
                                                color = effectiveSyntaxTheme.defaultForeground.toComposeColor(),
                                            ),
                                    )
                                    // Invisible input field on top (handles cursor and input). The
                                    // selection wash is translucent because it paints over the
                                    // highlighted layer below, not behind the glyphs.
                                    CompositionLocalProvider(
                                        LocalTextSelectionColors provides editorSelectionColors,
                                    ) {
                                        // Measure both layers independently. A wide, tall document can
                                        // exceed Compose's packed limits for fixed-size constraints.
                                        innerTextField()
                                    }
                                }
                            },
                        )
                    }

                    // Vertical scrollbar
                    VerticalScrollbar(
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        adapter = rememberScrollbarAdapter(verticalScrollState),
                    )

                    // Horizontal scrollbar
                    HorizontalScrollbar(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        adapter = rememberScrollbarAdapter(horizontalScrollState),
                    )

                    // Completion popup
                    CompletionPopup(
                        state = state.completionState,
                        onItemSelect = onCompletionSelect,
                        onDismiss = onCompletionDismiss,
                        offset = popupOffset,
                    )

                    // Quick fix popup
                    QuickFixPopup(
                        state = state.quickFixState,
                        onSelect = { index -> onIntent(EditorIntent.ApplyQuickFix(index)) },
                        onDismiss = { onIntent(EditorIntent.DismissQuickFixes) },
                        offset = quickFixOffset,
                    )

                    // Hover popup
                    HoverPopup(
                        state = state.hoverState,
                        onDismiss = onHoverDismiss,
                        offset = hoverOffset,
                    )

                    // Signature help popup
                    SignatureHelpPopup(
                        state = state.signatureHelpState,
                        onNextSignature = onSignatureHelpNextSignature,
                        onPreviousSignature = onSignatureHelpPreviousSignature,
                        onDismiss = onSignatureHelpDismiss,
                        offset = signatureHelpOffset,
                    )
                }
                if (settings.showMinimap && minimapFits) {
                    EditorMinimap(
                        text = textFieldValue.text,
                        tokens = state.tokens,
                        sourceLines = projection.visibleSourceLines,
                        marks = minimapMarks,
                        theme = effectiveSyntaxTheme,
                        scrollState = verticalScrollState,
                        lineHeightPx = lineHeightPxF,
                    )
                }
            }
        }
    }
}

/**
 * Debugger decorations overlaid on the editor for the active file.
 *
 * @property breakpointLines 1-based lines that have an enabled breakpoint.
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
)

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
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalTextContextMenu provides textContextMenu) {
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
    private val caretPosition: () -> TextPosition,
    val onCharacter: (Offset) -> Boolean,
    private val goToDeclaration: ((TextPosition) -> Unit)?,
    private val goToDeclarationShortcut: String?,
    private val findUsages: ((TextPosition) -> Unit)?,
    private val findUsagesShortcut: String?,
    private val formatDocument: (() -> Unit)?,
    private val toggleLineComment: (() -> Unit)?,
    private val duplicateLine: () -> Unit,
    private val deleteLine: () -> Unit,
) {
    /** The menu rows: the text field's own actions, then the editor's. */
    fun items(textManager: TextContextMenu.TextManager): List<ContextMenuItem> =
        listOfNotNull(
            textManager.cut?.let { action -> textItem("Cut", Key.X, action) },
            textManager.copy?.let { action -> textItem("Copy", Key.C, action) },
            textManager.paste?.let { action -> textItem("Paste", Key.V, action) },
            textManager.selectAll?.let { action -> textItem("Select All", Key.A, action) },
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
            formatDocument?.let { action -> actionItem("Format Document", shortcutLabel(Key.L, alt = true), action) },
            toggleLineComment?.let { action -> actionItem("Toggle Line Comment", shortcutLabel(Key.Slash), action) },
            actionItem("Duplicate Line", shortcutLabel(Key.D), duplicateLine),
            actionItem("Delete Line", shortcutLabel(Key.Y), deleteLine),
        )

    private fun textItem(
        label: String,
        key: Key,
        action: TextContextMenu.Action,
    ): ContextMenuItem =
        IdeContextMenuItem(label, onClick = action.execute, enabled = action.enabled, shortcut = shortcutLabel(key))

    /** An editor action; [startsGroup] puts its row below a separator. */
    private fun actionItem(
        label: String,
        shortcut: String?,
        onClick: () -> Unit,
        startsGroup: Boolean = false,
    ): ContextMenuItem = IdeContextMenuItem(label, onClick = onClick, shortcut = shortcut, startsGroup = startsGroup)
}

/** A chord the text field or the editor handles itself, printed as the menus print shortcuts. */
private fun shortcutLabel(
    key: Key,
    alt: Boolean = false,
): String = KeyboardShortcut(key, ctrl = true, alt = alt).toDisplayString()

/** Maximum lines scanned for inline value hints, to bound work on large files. */
private const val MAX_INLINE_SCAN_LINES = 4000

private val IDENTIFIER_REGEX = Regex("[A-Za-z_][A-Za-z0-9_]*")

/**
 * Compute end-of-line inline value hints by matching in-scope variable names that
 * appear as whole-word identifiers on each line.
 */
private fun computeInlineHints(
    lines: List<String>,
    variableValues: Map<String, String>,
): Map<Int, String> {
    if (variableValues.isEmpty()) return emptyMap()
    val hints = mutableMapOf<Int, String>()
    lines.take(MAX_INLINE_SCAN_LINES).forEachIndexed { index, line ->
        val names =
            IDENTIFIER_REGEX
                .findAll(line)
                .map { it.value }
                .filter { it in variableValues }
                .distinct()
                .take(2)
                .toList()
        if (names.isNotEmpty()) {
            hints[index] = names.joinToString("  ") { "$it = ${variableValues[it]}" }
        }
    }
    return hints
}

/** Frames to keep caret reveals muted after the text field gains focus. */
private const val FOCUS_REVEAL_GRACE_FRAMES = 2

/** Alpha for the selection wash, which overlays the highlighted text layer. */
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

/** The color the minimap paints a diagnostic in: the stripe token of its severity. */
private fun DiagnosticSeverity.stripeColor(palette: IntelliJPalette): Color =
    when (this) {
        DiagnosticSeverity.ERROR -> palette.diagnosticErrorStripe
        DiagnosticSeverity.WARNING -> palette.diagnosticWarningStripe
        DiagnosticSeverity.INFORMATION -> palette.diagnosticInfoStripe
        DiagnosticSeverity.HINT -> palette.diagnosticHintStripe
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

/**
 * Build an AnnotatedString with syntax highlighting, diagnostics, and find-match
 * highlighting applied.
 */
private fun buildHighlightedText(
    text: String,
    tokens: TokenList,
    theme: SyntaxTheme,
    palette: IntelliJPalette,
    findMatches: List<FindMatch> = emptyList(),
    currentMatchIndex: Int = -1,
    diagnostics: List<DiagnosticSpan> = emptyList(),
    showWhitespace: Boolean = false,
): AnnotatedString =
    buildAnnotatedString {
        val displayText = if (showWhitespace) visualizeWhitespace(text) else text
        if (tokens.isEmpty()) {
            // No tokens, just append plain text
            append(displayText)
        } else {
            var lastEnd = 0
            for (token in tokens) {
                // Add unstyled text before this token
                if (token.start > lastEnd && lastEnd < text.length) {
                    val endIndex = minOf(token.start, text.length)
                    append(displayText.substring(lastEnd, endIndex))
                }

                // Add styled token
                if (token.start < text.length) {
                    val tokenEnd = minOf(token.end, text.length)
                    val style = theme.styleFor(token.type)
                    withStyle(style.toSpanStyle()) {
                        append(displayText.substring(token.start, tokenEnd))
                    }
                    lastEnd = tokenEnd
                }
            }

            // Add remaining text after the last token
            if (lastEnd < text.length) {
                append(displayText.substring(lastEnd))
            }
        }

        // Overlay diagnostic underlines (find matches draw on top)
        diagnostics.forEach { diagnostic ->
            if (diagnostic.start < text.length) {
                val background =
                    when (diagnostic.severity) {
                        DiagnosticSeverity.ERROR -> palette.errorMuted
                        DiagnosticSeverity.WARNING -> palette.warningMuted
                        DiagnosticSeverity.INFORMATION, DiagnosticSeverity.HINT -> palette.infoMuted
                    }
                addStyle(
                    SpanStyle(background = background, textDecoration = TextDecoration.Underline),
                    diagnostic.start,
                    diagnostic.end.coerceAtMost(text.length),
                )
            }
        }

        // Overlay find-match highlighting
        findMatches.forEachIndexed { index, match ->
            if (match.start < text.length) {
                val background =
                    if (index == currentMatchIndex) {
                        palette.accentMuted
                    } else {
                        palette.editorSelection
                    }
                addStyle(
                    SpanStyle(background = background),
                    match.start,
                    match.end.coerceAtMost(text.length),
                )
            }
        }
    }

/**
 * [text] with a wash behind each usage in [usages], the way IntelliJ IDEA marks them after
 * Highlight Usages in File. Usages outside the text are ignored.
 */
internal fun withUsageHighlights(
    text: AnnotatedString,
    usages: List<FindMatch>,
    color: Color,
): AnnotatedString =
    if (usages.isEmpty()) {
        text
    } else {
        buildAnnotatedString {
            append(text)
            usages.forEach { usage ->
                if (usage.start < text.length) {
                    addStyle(SpanStyle(background = color), usage.start, usage.end.coerceAtMost(text.length))
                }
            }
        }
    }

private fun visualizeWhitespace(text: String): String =
    buildString(text.length) {
        text.forEach { character ->
            append(
                when (character) {
                    ' ' -> '·'
                    '\t' -> '→'
                    else -> character
                },
            )
        }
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

/**
 * Empty editor placeholder when no file is open.
 */
@Composable
public fun EmptyEditorPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(LocalIntelliJColors.current.editorBackground),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Text(
                "JetaProg",
                fontSize = 36.sp,
                color = LocalIntelliJColors.current.textSecondary,
            )
            androidx.compose.material3.Text(
                "Welcome to JetaProg IDE",
                fontSize = 16.sp,
                color = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.padding(top = 8.dp),
            )
            androidx.compose.material3.Text(
                "Open a file from the Project panel to get started",
                fontSize = 14.sp,
                color = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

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
