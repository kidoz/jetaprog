package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.WorkspaceViewportHost
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.CaretScroll
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.FindReplaceState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.cpp.CppLexer
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Viewport tests for the code editor, placed as IntelliJ IDEA places a caret: jumps go a third of
 * the way down, steps move on only past that line, and edits and selections made in the field keep
 * the viewport where it is.
 *
 * Compose's text field reveals the caret it held *before* the click that focused it, which used to
 * drag the viewport back to a restored session caret (or the top of a freshly opened file) on the
 * first click after opening a project. The reveal must stay off for that click, yet still work for
 * typing.
 */
@OptIn(ExperimentalTestApi::class)
class CodeEditorScrollUiTest {
    private val content = (1..300).joinToString(separator = "\n") { "line $it" }

    /** Lines are 21sp tall; density 1 in the headless test makes that 21px, below 4px padding. */
    private fun yForLine(line: Int): Float = 4f + (line * 21f) + 10f

    private fun SemanticsNodeInteraction.scrollOffset(): Float =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** Scroll offset that leaves a third of the 300px viewport above [line]. */
    private fun offsetForJumpTo(line: Int): Float = (line * 21 - 100).coerceAtLeast(0).toFloat()

    /** The view model announcing a caret on (0-based) [line], placed as [scroll] says. */
    private fun MutableState<EditorState>.syncCaretTo(
        line: Int,
        scroll: CaretScroll = CaretScroll.Keep,
    ) {
        value =
            value.copy(
                cursor = Cursor(position = TextPosition(line, 0)),
                caretSyncVersion = value.caretSyncVersion + 1,
                caretSyncScroll = scroll,
            )
    }

    /** Shows the editor in a 300px-high box, reading [state] so a test can move the caret or switch files. */
    private fun ComposeUiTest.showEditor(state: MutableState<EditorState>) {
        setContent {
            JetaProgTheme(darkTheme = true) {
                Box(Modifier.size(400.dp, 300.dp)) {
                    CodeEditor(
                        state = state.value,
                        onContentChange = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @Test
    fun holdingSelectionBeyondEitherEdgeScrollsUntilReentryOrRelease() =
        runComposeUiTest {
            showEditor(mutableStateOf(EditorState(content = content)))
            val field = onNode(hasSetTextAction())

            fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 50 * 21f).let { } }
            waitForIdle()
            mainClock.autoAdvance = false
            field.performMouseInput {
                updatePointerTo(Offset(30f, yForLine(6)))
                press()
                moveTo(Offset(30f, height + 12f))
            }
            mainClock.advanceTimeBy(100)
            val down = selection()
            val scrolled = field.scrollOffset()
            mainClock.advanceTimeBy(400)
            assertTrue(field.scrollOffset() > scrolled, "a stationary drag below the field should keep scrolling")
            assertEquals(56, offsetToPosition(content, down.start).line)
            assertEquals(down.start, selection().start)
            assertTrue(selection().end > down.end)
            onRoot().saveUiArtifacts("code-editor-selection-scroll")

            field.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(100)
            val inside = field.scrollOffset()
            mainClock.advanceTimeBy(300)
            assertEquals(inside, field.scrollOffset())

            field.performMouseInput { moveTo(Offset(30f, -12f)) }
            mainClock.advanceTimeBy(100)
            val up = selection()
            val returning = field.scrollOffset()
            mainClock.advanceTimeBy(400)
            assertTrue(field.scrollOffset() < returning, "a stationary drag above the field should keep scrolling")
            assertEquals(down.start, selection().start)
            assertTrue(selection().end < up.end)
            assertTrue(selection().reversed)

            field.performMouseInput { release() }
            val released = field.scrollOffset()
            val range = selection()
            mainClock.advanceTimeBy(400)
            assertEquals(released, field.scrollOffset())
            assertEquals(range, selection())
        }

    @Test
    fun draggingAcrossWrappedRowsStopsAtBothDocumentEnds() =
        runComposeUiTest {
            val text = "word ".repeat(180)
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state = EditorState(content = text),
                        onContentChange = {},
                        settings = EditorSettings.DEFAULT.copy(wordWrap = true),
                        modifier = Modifier.size(300.dp, 160.dp),
                    )
                }
            }
            val field = onNode(hasSetTextAction())

            fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

            waitForIdle()
            mainClock.autoAdvance = false
            field.performMouseInput {
                updatePointerTo(center)
                press()
                moveTo(Offset(right, height + 100f))
            }
            mainClock.advanceTimeBy(1500)
            val down = selection()
            assertTrue(field.scrollOffset() > 0f)
            assertTrue(down.start in 1 until text.length)
            assertEquals(text.length, down.end)

            field.performMouseInput { moveTo(Offset(0f, -100f)) }
            mainClock.advanceTimeBy(1500)
            field.performMouseInput { release() }
            mainClock.advanceTimeBy(100)
            assertEquals(0f, field.scrollOffset())
            assertEquals(TextRange(down.start, 0), selection())
        }

    @Test
    fun scrollingPastMatchingBracesKeepsHighlightsOutOfTheHeader() =
        runComposeUiTest {
            val state = EditorState(content = "{\n    work()\n}\n$content", cursor = Cursor(TextPosition(2, 0)))
            val header = IntelliJColors.surface
            val headerHeight = 100
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(400.dp).background(header).padding(top = headerHeight.dp)) {
                        CodeEditor(state = state, onContentChange = {}, modifier = Modifier.fillMaxSize())
                    }
                }
            }

            val field = onNode(hasSetTextAction())
            val before = onRoot().captureToImage().toPixelMap()
            val opening = headerHeight + yForLine(0).toInt()
            val closing = headerHeight + yForLine(2).toInt()
            assertTrue((0 until 400).any { before[it, opening] == IntelliJColors.accentSubtle })
            assertEquals(IntelliJColors.editorCurrentLine, before[300, closing])

            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 84f).let { } }
            assertEquals(84f, field.scrollOffset())
            onRoot().saveUiArtifacts("editor-scrolled-past-braces")
            val after = onRoot().captureToImage().toPixelMap()
            for (y in 0 until headerHeight) {
                assertTrue((0 until 400).all { after[it, y] == header }, "Editor painted over header at y=$y")
            }
        }

    @Test
    fun scrollingMovesSyntaxStylesWithoutChangingTheBufferOrPullingTheCaretIntoView() =
        runComposeUiTest {
            val text = "val a = 1\n".repeat(900)
            val index = EditorLineIndex(text)
            val tokens = TokenList(List(900) { Token(TokenType.KEYWORD, index.start(it), 3, it) })
            val state = mutableStateOf(EditorState(content = text, tokens = tokens))
            showEditor(state)
            val field = onNode(hasSetTextAction())
            val first = displayedEditorText()
            assertEquals(text, first.text)
            assertEquals(0, first.spanStyles.first().start)
            assertTrue(first.spanStyles.size < 300)

            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 600 * 21f).let { } }
            val scrolled = displayedEditorText()
            assertEquals(text, scrolled.text)
            assertEquals(600 * 21f, field.scrollOffset())
            assertTrue(scrolled.spanStyles.none { it.start == 0 })
            for (line in 600..614) {
                assertTrue(scrolled.spanStyles.any { it.start == index.start(line) })
            }
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -600 * 21f).let { } }
            assertEquals(first, displayedEditorText())
        }

    @Test
    fun fractionalScaleGutterTracksPartialRowsAndTargetsTheUnfoldedSourceLine() =
        runComposeUiTest {
            val scroll = ScrollState(0)
            val toggled = mutableListOf<Int>()
            val visible = (0 until 3_000).filterNot { it in 2..6 }
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1.25f)) {
                    JetaProgTheme {
                        Box(Modifier.size(400.dp, 300.dp)) {
                            LineNumbers(
                                lineCount = 3_000,
                                currentLine = 1,
                                scrollState = scroll,
                                visibleSourceLines = visible,
                                onToggleBreakpoint = toggled::add,
                            )
                        }
                    }
                }
            }

            // At 125% the editor snaps its 21sp line grid to 26px, with 5px of top padding.
            for (offset in listOf(0, 7, 29, 26_011, 13_009, 0)) {
                runOnIdle { scroll.dispatchRawDelta((offset - scroll.value).toFloat()) }
                waitForIdle()
                val visual = offset / 26 + 2
                val source = visible[visual] + 1
                val target = onNodeWithContentDescription("Set breakpoint on line $source")
                val expectedTop = 5 + visual * 26 - offset
                assertEquals(
                    expectedTop.toFloat(),
                    target.fetchSemanticsNode().boundsInRoot.top,
                    absoluteTolerance = 0.5f,
                )
                target.performMouseInput { click() }
                runOnIdle { assertEquals(source, toggled.last()) }
            }
        }

    @Test
    fun tallDocumentWithAVeryLongLineOpensForEditing() =
        runComposeUiTest {
            val document = "x".repeat(48_000) + "\nshort".repeat(1_800)
            var edited = ""
            setContent {
                JetaProgTheme {
                    CodeEditor(state = EditorState(content = document), onContentChange = { edited = it })
                }
            }

            onNode(hasSetTextAction()).performTextInput("a")
            runOnIdle { assertEquals("a$document", edited) }
        }

    @Test
    fun firstClickIntoUnfocusedEditorKeepsViewportWhereUserClicked() =
        runComposeUiTest {
            val moved = mutableListOf<Int>()
            val state = mutableStateOf(EditorState(content = content))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(400.dp, 300.dp)) {
                        CodeEditor(
                            state = state.value,
                            onContentChange = {},
                            onCursorMove = { moved += it.line },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // Session restore: caret on line 200, editor scrolled to it like a jump.
            runOnIdle {
                state.value =
                    state.value.copy(
                        cursor = Cursor(position = TextPosition(line = 200, column = 0)),
                        caretSyncVersion = 1,
                        caretSyncScroll = CaretScroll.Center,
                    )
            }
            waitForIdle()
            val field = onNode(hasSetTextAction())
            val restoredOffset = field.scrollOffset()
            assertTrue(restoredOffset > 21f * 150, "expected the editor to scroll to the restored caret")

            // The user scrolls back to the top of the file...
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -restoredOffset).let { } }
            waitForIdle()
            assertTrue(field.scrollOffset() < 21f, "expected the editor at the top")

            // ...and clicks a visible line in the still unfocused editor.
            field.performMouseInput { click(Offset(right - 40f, yForLine(line = 3))) }
            waitForIdle()

            assertEquals(3, moved.lastOrNull(), "caret should land on the clicked line")
            val afterClick = field.scrollOffset()
            assertTrue(afterClick < 21f, "viewport jumped away from the click to offset $afterClick")
        }

    @Test
    fun typingAtTheBottomEdgeStillRevealsTheCaret() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(400.dp, 300.dp)) {
                        CodeEditor(
                            state = EditorState(content = content),
                            onContentChange = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            val field = onNode(hasSetTextAction())
            // Line 13 is the last line fully inside the 300px viewport.
            field.performMouseInput { click(Offset(right - 40f, yForLine(line = 13))) }
            waitForIdle()
            assertTrue(field.scrollOffset() < 1f, "focusing click must not scroll")

            // A newline pushes the caret onto line 14, just below the viewport.
            field.performTextInput("\n")
            waitForIdle()

            val afterTyping = field.scrollOffset()
            assertTrue(afterTyping > 0f, "typing past the viewport edge should reveal the caret")
        }

    /**
     * Jumps land their line a third of the way down the viewport, the way IntelliJ IDEA
     * places a navigation target, instead of on the viewport's top edge.
     */
    @Test
    fun jumpLandsItsLineAThirdOfTheWayDownTheViewport() =
        runComposeUiTest {
            // A session restore is a jump that arrives before the editor has ever been laid out.
            val state =
                mutableStateOf(
                    EditorState(
                        activeDocumentUri = DocumentUri.file("/w/A.kt"),
                        content = content,
                        cursor = Cursor(position = TextPosition(line = 200, column = 0)),
                        caretSyncVersion = 1,
                        caretSyncScroll = CaretScroll.Center,
                    ),
                )
            showEditor(state)
            val field = onNode(hasSetTextAction())

            fun jumpTo(line: Int) {
                runOnIdle { state.syncCaretTo(line, CaretScroll.Center) }
                waitForIdle()
            }

            waitForIdle()
            assertEquals(offsetForJumpTo(200), field.scrollOffset(), absoluteTolerance = 0.5f)
            onNodeWithText("201").assertIsDisplayed()

            // Line 205 is on screen at that position; a jump still moves it a third down.
            jumpTo(205)
            assertEquals(offsetForJumpTo(205), field.scrollOffset(), absoluteTolerance = 0.5f)

            jumpTo(100)
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)
            onNodeWithText("101").assertIsDisplayed()

            // Too close to the start to have a viewport third above it: the scroll stops at the top.
            jumpTo(2)
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun hintsArrivingAfterScrollingKeepSourceRowsAlignedWithTheGutter() =
        runComposeUiTest {
            val header = (1..85).joinToString("") { "#include \"header$it.hpp\"\n" }
            val text = header + "auto& value = live.value;\n".repeat(6_500)
            val lines = EditorLineIndex(text)
            val state = EditorState(content = text, languageId = LanguageId.CPP)
            val hints = mutableStateOf(emptyList<EditorInlayHint>())
            setContent {
                JetaProgTheme { CodeEditor(state = state, onContentChange = {}, inlayHints = hints.value) }
            }
            val field = onNode(hasSetTextAction())
            val axis = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val height = axis.maxValue()
            val top = 780 * 21f
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, top).let { } }
            runOnIdle {
                hints.value =
                    (85 until lines.lineCount - 1 step 2).map { EditorInlayHint(lines.start(it) + 11, ": int &") }
            }
            val row = 780 + 84 + 5
            onNodeWithText((row + 1).toString()).assertIsDisplayed()
            assertEquals(top, axis.value())
            assertEquals(height, axis.maxValue())
            field.performMouseInput { click(Offset(right - 40f, yForLine(5))) }
            assertEquals(
                TextRange(lines.end(row)),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
        }

    @Test
    fun scrollingPastCollapsedIncludesKeepsGutterClicksAndEditsOnSourceLines() =
        runComposeUiTest {
            val header = (1..85).joinToString("") { "#include \"header$it.hpp\"\n" }
            val text = header + (1..6_500).joinToString("\n") { "int value$it = $it;" }
            val lines = EditorLineIndex(text)
            val state = EditorState(content = text, languageId = LanguageId.CPP, tokens = CppLexer().tokenize(text))
            showEditor(mutableStateOf(state))
            val field = onNode(hasSetTextAction())
            onNodeWithContentDescription("Expand includes (85)").assertIsDisplayed()
            field.requestFocus()
            val top = 6_000 * 21f
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, top).let { } }
            assertEquals(top, field.scrollOffset(), absoluteTolerance = 1f)
            val row = 6_000 + 84 + 5
            onNodeWithText((row + 1).toString()).assertIsDisplayed()
            field.performMouseInput { click(Offset(right - 40f, yForLine(5))) }
            assertEquals(
                TextRange(lines.end(row)),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            field.performKeyInput { pressKey(Key.DirectionDown) }
            val end = lines.end(row + 1)
            assertEquals(TextRange(end), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.performTextInput("!")
            assertEquals(
                text.substring(0, end) + "!" + text.substring(end),
                field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
            )
        }

    @Test
    fun distantJumpsKeepTheTargetVisibleAndClicksEditTheDisplayedSourceRow() =
        runComposeUiTest {
            val text = (1..12_000).joinToString("\n") { "val row$it = $it" }
            val lines = EditorLineIndex(text)
            val state = mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file("/w/rows.kt"), content = text))
            showEditor(state)
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            waitForIdle()
            val extent = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            for (row in listOf(10_999, 512, 8_192, 1_023, 10_999)) {
                runOnIdle { state.syncCaretTo(row, CaretScroll.Center) }
                waitForIdle()
                assertEquals(offsetForJumpTo(row), field.scrollOffset(), absoluteTolerance = 1f)
                assertEquals(
                    extent,
                    field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue(),
                )
                assertEquals(
                    lines.start(row),
                    field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange].end,
                )
                onNodeWithText((row + 1).toString()).assertIsDisplayed()
            }
            onRoot().saveUiArtifacts("large-file-destination")
            field.performMouseInput { click(Offset(right - 40f, 114f)) }
            val end = lines.end(10_999)
            assertEquals(end, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange].end)
            field.performTextInput("!")
            assertEquals(
                text.substring(0, end) + "!" + text.substring(end),
                field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
            )
            onRoot().saveUiArtifacts("large-file-edited")
        }

    @Test
    fun mixedWidthArrowsAndLineEndClicksPreserveWindowsLineBreaks() =
        runComposeUiTest {
            val row = 10_999
            val line = "val café\t= 42 // тест λ\r\n"
            val text =
                line.repeat(row) +
                    "ab\tcafé\r\nab\te\u0301xyz\r\n\r\nab\tcafé\r\n東京 🧭\r\n" +
                    line.repeat(1_000)
            val index = EditorLineIndex(text)
            val state = mutableStateOf(EditorState(content = text))
            showEditor(state)
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            runOnIdle { state.syncCaretTo(row, CaretScroll.Center) }
            waitForIdle()
            assertEquals(offsetForJumpTo(row), field.scrollOffset(), absoluteTolerance = 1f)

            fun selection() = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            val start = index.start(row) + 4
            field.performSemanticsAction(SemanticsActions.SetSelection) { it(start, start, true).let { } }
            field.performKeyInput { pressKey(Key.DirectionDown) }
            assertEquals(TextRange(index.start(row + 1) + 5), selection())
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { repeat(2) { pressKey(Key.DirectionDown) } } }
            assertEquals(TextRange(index.start(row + 1) + 5, index.start(row + 3) + 4), selection())
            onRoot().saveUiArtifacts("large-file-mixed")

            field.performMouseInput { click(Offset(right - 40f, 114f)) }
            val end = index.end(row)
            assertEquals(TextRange(end), selection())
            field.performKeyInput { pressKey(Key.DirectionRight) }
            assertEquals(TextRange(end + 2), selection())
            field.performKeyInput { pressKey(Key.Backspace) }
            assertEquals(
                text.removeRange(end, end + 2),
                field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text,
            )
            onRoot().saveUiArtifacts("large-file-joined")
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(text, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
            assertEquals(TextRange(end + 2), selection())
        }

    @Test
    fun hundredThousandRowsKeepTheGutterAndClickTargetAlignedAcrossPageBoundaries() =
        runComposeUiTest {
            val text = (1..100_000).joinToString("\r\n") { "key$it\t= $it  # café λ тест" }
            val index = EditorLineIndex(text)
            val state = mutableStateOf(EditorState(content = text))
            showEditor(state)
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            waitForIdle()
            val range = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val extent = range.maxValue()
            for (row in listOf(89_998, 90_015, 90_016, 90_021, 90_018, 90_015, 99_980)) {
                val top = row * 21f + 9f
                val delta = top - field.scrollOffset()
                field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta).let { } }
                waitForIdle()
                assertEquals(top, field.scrollOffset(), absoluteTolerance = 1f)
                assertEquals(extent, range.maxValue())
                val number = onNodeWithText((row + 6).toString()).assertIsDisplayed()
                assertEquals(100f, number.fetchSemanticsNode().boundsInRoot.top, absoluteTolerance = 1f)
                field.performMouseInput { click(Offset(right - 25f, 110f)) }
                assertEquals(
                    TextRange(index.end(row + 5)),
                    field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
                )
                if (row == 90_016) onRoot().saveUiArtifacts("large-file-100k-scroll")
            }
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, extent).let { } }
            waitForIdle()
            onNodeWithText("100000").assertIsDisplayed()
            assertEquals(extent, field.scrollOffset())
            onRoot().saveUiArtifacts("large-file-100k-end")
            field.performMouseInput { click(Offset(right - 3f, 285f)) }
            assertEquals(
                TextRange(text.length),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            assertEquals(text, field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }

    @Test
    fun typingAfterScrollingAwayRevealsTheCaretAgain() =
        runComposeUiTest {
            val text = "val target = 42\n".repeat(12_000)
            val state = mutableStateOf(EditorState(content = text))
            showEditor(state)
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            waitForIdle()
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1000 * 21f).let { } }
            waitForIdle()
            assertEquals(21_000f, field.scrollOffset(), absoluteTolerance = 1f)
            field.performTextInput("A")
            waitForIdle()
            assertTrue(field.scrollOffset() < 21f, "caret still at offset " + field.scrollOffset())
            assertEquals("A$text", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        }

    @Test
    fun arrowKeysRevealEachNewPageInADeferredFile() =
        runComposeUiTest {
            val text = "val target = 42\n".repeat(12_000)
            val state = mutableStateOf(EditorState(content = text))
            showEditor(state)
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            runOnIdle { state.syncCaretTo(8178, CaretScroll.Center) }
            waitForIdle()
            repeat(22) {
                field.performKeyInput { pressKey(Key.DirectionDown) }
                waitForIdle()
            }
            assertEquals(8200 * 16, field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange].end)
            assertTrue(field.scrollOffset() > offsetForJumpTo(8178))
            onNodeWithText("8201").assertIsDisplayed()
        }

    @Test
    fun jumpIntoAnotherFileWaitsForItsViewport() =
        runComposeUiTest {
            val state =
                mutableStateOf(
                    EditorState(
                        activeDocumentUri = DocumentUri.file("/w/A.kt"),
                        content = content,
                    ),
                )
            showEditor(state)
            val field = onNode(hasSetTextAction())

            // Go to Declaration in another file: the new document recreates the scroll state,
            // which has no viewport until the file has been laid out.
            runOnIdle {
                state.value =
                    state.value.copy(
                        activeDocumentUri = DocumentUri.file("/w/B.kt"),
                        cursor = Cursor(position = TextPosition(line = 150, column = 0)),
                        caretSyncVersion = 1,
                        caretSyncScroll = CaretScroll.Center,
                    )
            }
            waitForIdle()

            assertEquals(offsetForJumpTo(150), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun jumpNearTheEndOfTheDocumentStopsAtItsBottom() =
        runComposeUiTest {
            val state =
                mutableStateOf(
                    EditorState(
                        content = content,
                        cursor = Cursor(position = TextPosition(line = 299, column = 0)),
                        caretSyncVersion = 1,
                        caretSyncScroll = CaretScroll.Center,
                    ),
                )
            showEditor(state)
            waitForIdle()
            val field = onNode(hasSetTextAction())
            val range = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

            assertTrue(
                offsetForJumpTo(299) > range.maxValue(),
                "the last line is too close to the end to sit a third down",
            )
            assertEquals(range.maxValue(), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun findMatchIsPlacedLikeAJumpTarget() =
        runComposeUiTest {
            val matchStart = content.indexOf("line 200")
            val matchLine = content.substring(0, matchStart).count { it == '\n' }
            val state =
                mutableStateOf(
                    EditorState(
                        content = content,
                        findReplaceState =
                            FindReplaceState(
                                matches = listOf(FindMatch(matchStart, matchStart + "line 200".length)),
                                currentMatchIndex = 0,
                            ),
                    ),
                )
            showEditor(state)
            waitForIdle()
            val field = onNode(hasSetTextAction())

            assertEquals(offsetForJumpTo(matchLine), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aFindMatchOnScreenKeepsItsPlace() =
        runComposeUiTest {
            val matchStart = content.indexOf("line 10")
            val matchLine = content.substring(0, matchStart).count { it == '\n' }
            val state =
                mutableStateOf(
                    EditorState(
                        content = content,
                        findReplaceState =
                            FindReplaceState(
                                matches = listOf(FindMatch(matchStart, matchStart + "line 10".length)),
                                currentMatchIndex = 0,
                            ),
                    ),
                )
            showEditor(state)
            waitForIdle()

            // On screen, below where a jump would put it: the find bar leaves it where it is.
            assertTrue(offsetForJumpTo(matchLine) > 0f)
            assertEquals(0f, onNode(hasSetTextAction()).scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun anEditKeepsTheViewportUnlessTheCaretLeavesIt() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = content))
            showEditor(state)
            waitForIdle()
            val field = onNode(hasSetTextAction())

            // A completion accepted on a visible line: the caret follows it, the viewport stays.
            runOnIdle { state.syncCaretTo(10) }
            waitForIdle()
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)

            // The caret leaves the viewport: it is followed, with a line kept below it.
            runOnIdle { state.syncCaretTo(60) }
            waitForIdle()
            assertEquals(62 * 21f - 300f, field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    /** Lines 2 to 12 are all on screen: selecting them with the pointer must not move the view. */
    @Test
    fun aSelectionMadeWithThePointerKeepsTheViewport() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = content))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(400.dp, 300.dp)) {
                        CodeEditor(
                            state = state.value,
                            onContentChange = {},
                            onIntent = { intent ->
                                // What EditorViewModel does with the two selection intents.
                                when (intent) {
                                    is EditorIntent.Select -> {
                                        state.value =
                                            state.value.copy(
                                                cursor = Cursor(intent.range.end, intent.range.start),
                                                caretSyncVersion = state.value.caretSyncVersion + 1,
                                                caretSyncScroll = intent.scroll,
                                            )
                                    }

                                    is EditorIntent.SelectionChanged -> {
                                        val caret = if (intent.reversed) intent.range.start else intent.range.end
                                        val anchor = if (intent.reversed) intent.range.end else intent.range.start
                                        state.value =
                                            state.value.copy(cursor = Cursor(position = caret, anchor = anchor))
                                    }

                                    else -> {
                                        // The other intents leave the state alone here.
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            waitForIdle()

            field.performMouseInput {
                updatePointerTo(Offset(15f, yForLine(line = 2)))
                press()
                moveTo(Offset(55f, yForLine(line = 12)))
                release()
            }
            waitForIdle()

            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aStepMovesATargetPastTheThirdLineUpToIt() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = content))
            showEditor(state)
            waitForIdle()
            val field = onNode(hasSetTextAction())

            runOnIdle { state.syncCaretTo(100, CaretScroll.Center) }
            waitForIdle()
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)

            // Line 103 is on screen, below the third one: a step down to it moves it up to it.
            runOnIdle { state.syncCaretTo(103, CaretScroll.Forward) }
            waitForIdle()
            assertEquals(offsetForJumpTo(103), field.scrollOffset(), absoluteTolerance = 0.5f)

            // The caret was clicked onto line 110. Line 101 is on screen above the third one: a
            // step up to it moves it down to it.
            runOnIdle { state.value = state.value.copy(cursor = Cursor(TextPosition(110, 0))) }
            runOnIdle { state.syncCaretTo(101, CaretScroll.Backward) }
            waitForIdle()
            assertEquals(offsetForJumpTo(101), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aStepDownLeavesATargetAtOrAboveTheThirdLineWhereItIs() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = content))
            showEditor(state)
            waitForIdle()
            val field = onNode(hasSetTextAction())

            runOnIdle { state.syncCaretTo(100, CaretScroll.Center) }
            waitForIdle()
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)

            // The caret was clicked onto line 95 and the next target is two lines below it, both
            // above the third line: the viewport stays.
            runOnIdle { state.value = state.value.copy(cursor = Cursor(TextPosition(95, 0))) }
            runOnIdle { state.syncCaretTo(97, CaretScroll.Forward) }
            waitForIdle()
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aStepUpLeavesATargetBelowTheThirdLineWhereItIs() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = content))
            showEditor(state)
            waitForIdle()
            val field = onNode(hasSetTextAction())

            runOnIdle { state.syncCaretTo(100, CaretScroll.Center) }
            waitForIdle()

            // The caret was clicked onto line 110. Line 105 is on screen below the third one:
            // the viewport stays.
            runOnIdle { state.value = state.value.copy(cursor = Cursor(TextPosition(110, 0))) }
            runOnIdle { state.syncCaretTo(105, CaretScroll.Backward) }
            waitForIdle()
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun hidingTheEditorPreservesItsPositionOnlyInTheSameProject() =
        runComposeUiTest {
            val session = mutableStateOf("project A")
            val visible = mutableStateOf(true)
            val state = EditorState(activeDocumentUri = DocumentUri.file("/shared/A.kt"), content = content)
            setContent {
                JetaProgTheme {
                    WorkspaceViewportHost(session.value) {
                        if (visible.value) {
                            Box(Modifier.size(400.dp, 300.dp)) {
                                CodeEditor(state, onContentChange = {}, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
            val field = onNode(hasSetTextAction())
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 727f).let { } }
            waitForIdle()
            val scrolled = field.scrollOffset()
            assertTrue(scrolled > 700f)
            runOnIdle { visible.value = false }
            field.assertDoesNotExist()
            runOnIdle { visible.value = true }
            waitForIdle()
            assertEquals(scrolled, field.scrollOffset(), absoluteTolerance = 0.5f)
            runOnIdle { session.value = "project B" }
            waitForIdle()
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun revisitingATabRestoresItsViewportUntilAnExplicitJumpOverridesIt() =
        runComposeUiTest {
            val first =
                EditorState(
                    activeDocumentUri = DocumentUri.file("/w/A.kt"),
                    content = content,
                    cursor = Cursor(TextPosition(200, 0)),
                    caretSyncVersion = 1,
                    caretSyncScroll = CaretScroll.Center,
                )
            val second =
                first.copy(
                    activeDocumentUri = DocumentUri.file("/w/B.kt"),
                    cursor = Cursor(TextPosition(100, 0)),
                )
            val state = mutableStateOf(first)
            showEditor(state)
            val field = onNode(hasSetTextAction())
            field.performSemanticsAction(SemanticsActions.RequestFocus)
            waitForIdle()
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -875f).let { } }
            waitForIdle()
            val original = field.scrollOffset()
            assertTrue(original < offsetForJumpTo(200) - 500f)
            runOnIdle { state.value = second }
            waitForIdle()
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)
            runOnIdle { state.value = first }
            waitForIdle()
            assertEquals(original, field.scrollOffset(), absoluteTolerance = 0.5f)
            runOnIdle { state.value = second.copy(caretSyncVersion = 2, cursor = Cursor(TextPosition(40, 0))) }
            waitForIdle()
            assertEquals(offsetForJumpTo(40), field.scrollOffset(), absoluteTolerance = 0.5f)
        }

    @Test
    fun aDocumentSwitchBringsBackItsCaretLikeAJump() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file("/w/A.kt"), content = content))
            showEditor(state)
            runOnIdle { state.syncCaretTo(20) }
            waitForIdle()

            // Another tab takes over, with a caret of its own and no caret sync announcing it.
            runOnIdle {
                state.value =
                    state.value.copy(
                        activeDocumentUri = DocumentUri.file("/w/B.kt"),
                        cursor = Cursor(TextPosition(150, 0)),
                        caretSyncScroll = CaretScroll.Keep,
                    )
            }
            waitForIdle()

            assertEquals(offsetForJumpTo(150), onNode(hasSetTextAction()).scrollOffset(), absoluteTolerance = 0.5f)
        }
}
