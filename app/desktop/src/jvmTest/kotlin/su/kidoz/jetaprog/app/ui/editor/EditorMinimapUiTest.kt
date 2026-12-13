package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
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
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.IntelliJLightColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The minimap is the editor's second way to move through a file, as in VS Code: a click centres the
 * viewport on the spot, the slider drags, and the wheel scrolls the editor under the pointer.
 */
@OptIn(ExperimentalTestApi::class)
class EditorMinimapUiTest {
    private val content = (1..300).joinToString(separator = "\n") { "line $it" }

    /** Rows that fit a 600dp minimap, two device px each. */
    private val rowsThatFit = 300

    /** Middle of the minimap, which fills the last 80dp of a 600dp-wide editor. */
    private val minimapX = 560f

    private fun SemanticsNodeInteraction.scrollOffset(): Float =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun ComposeUiTest.showEditor(
        dark: Boolean = true,
        state: () -> EditorState,
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                Box(Modifier.size(600.dp, 300.dp)) {
                    CodeEditor(state = state(), onContentChange = {}, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }

    @Test
    fun shrinkingBelowTheCodeBudgetHidesTheMapUntilThereIsRoomAgain() =
        runComposeUiTest {
            val width = mutableStateOf(600.dp)
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(width.value, 300.dp)) {
                        CodeEditor(EditorState(content = content), {}, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            onNodeWithContentDescription("Minimap").assertExists()
            runOnIdle { width.value = 400.dp }
            onNodeWithContentDescription("Minimap").assertDoesNotExist()
            runOnIdle { width.value = 600.dp }
            onNodeWithContentDescription("Minimap").assertExists()
        }

    @Test
    fun clickOnMinimapCentresTheViewportOnTheClick() =
        runComposeUiTest {
            showEditor { EditorState(content = content) }
            val field = onNode(hasSetTextAction())
            assertEquals(0f, field.scrollOffset())

            // A 300-line document is squeezed into the 300px minimap: one pixel per line.
            onRoot().performMouseInput { click(Offset(minimapX, 200f)) }
            waitForIdle()

            assertEquals(200 * 21 - 150f, field.scrollOffset(), absoluteTolerance = 1f)
        }

    @Test
    fun draggingTheSliderScrollsWithThePointer() =
        runComposeUiTest {
            showEditor { EditorState(content = content) }
            val field = onNode(hasSetTextAction())

            // A 16px slider travels 284px to cover the editor's complete scroll range.
            val maxScroll = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            // The slider starts at the top, 16px tall. Grab it ten pixels down: the hold is kept.
            onRoot().performMouseInput {
                updatePointerTo(Offset(minimapX, 10f))
                press()
                moveTo(Offset(minimapX, 100f))
                release()
            }
            waitForIdle()
            assertEquals(maxScroll * 90 / 284, field.scrollOffset(), absoluteTolerance = 1f)

            // It now spans 90..106, so the pointer is still on it: drag on from there.
            onRoot().performMouseInput {
                updatePointerTo(Offset(minimapX, 100f))
                press()
                moveTo(Offset(minimapX, 200f))
                release()
            }
            waitForIdle()
            assertEquals(maxScroll * 190 / 284, field.scrollOffset(), absoluteTolerance = 1f)

            // Past the end of the document the viewport stops at its last line.
            onRoot().performMouseInput {
                updatePointerTo(Offset(minimapX, 200f))
                press()
                moveTo(Offset(minimapX, 299f))
                release()
            }
            waitForIdle()
            val range = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(range.maxValue(), field.scrollOffset(), absoluteTolerance = 1f)
        }

    @Test
    fun clickOutsideTheSliderThenDragsOnFromThere() =
        runComposeUiTest {
            showEditor { EditorState(content = content) }
            val field = onNode(hasSetTextAction())

            // A click below the slider centres line 200; the hold is kept for the drag.
            onRoot().performMouseInput {
                updatePointerTo(Offset(minimapX, 200f))
                press()
                moveTo(Offset(minimapX, 210f))
                release()
            }
            waitForIdle()
            val maxScroll = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            assertEquals(200 * 21 - 150 + 10 * maxScroll / 284, field.scrollOffset(), absoluteTolerance = 2f)
        }

    @Test
    fun switchingBetweenEqualLengthFilesUsesTheNewTabsScrollState() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file("/w/A.kt"), content = content))
            showEditor { state.value }
            val field = onNode(hasSetTextAction())
            onRoot().performMouseInput { click(Offset(minimapX, 200f)) }
            waitForIdle()
            assertTrue(field.scrollOffset() > 0f)
            runOnIdle { state.value = state.value.copy(activeDocumentUri = DocumentUri.file("/w/B.kt")) }
            waitForIdle()
            assertEquals(0f, field.scrollOffset())

            // Grab the new tab's slider at the top and move it halfway down its track.
            onRoot().performMouseInput {
                updatePointerTo(Offset(minimapX, 8f))
                press()
                moveTo(Offset(minimapX, 150f))
                release()
            }
            waitForIdle()
            val range = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(range.maxValue() / 2, field.scrollOffset(), absoluteTolerance = 1f)
        }

    @Test
    fun aLongFileCanBeDraggedToItsLastLineAndBackWithoutLosingTheGrab() =
        runComposeUiTest {
            val source = kotlinFile(300)
            val lastLine = source.count { it == '\n' } + 1
            val state = EditorState(content = source, tokens = KotlinLexer().tokenize(source))
            showEditor { state }
            val field = onNode(hasSetTextAction())
            val root = onRoot()
            val range = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            root.performMouseInput {
                updatePointerTo(Offset(minimapX, 8f))
                press()
                moveTo(Offset(minimapX, 292f))
            }
            waitForIdle()
            assertEquals(range.maxValue(), field.scrollOffset(), absoluteTolerance = 1f)
            onNodeWithText(lastLine.toString()).assertIsDisplayed()
            root.saveUiArtifacts("editor-scroll-end")

            root.performMouseInput { moveTo(Offset(minimapX, 150f)) }
            waitForIdle()
            assertEquals(range.maxValue() / 2, field.scrollOffset(), absoluteTolerance = 1f)
            onNodeWithText((lastLine / 2).toString()).assertIsDisplayed()
            root.saveUiArtifacts("editor-scroll-middle")

            root.performMouseInput {
                moveTo(Offset(minimapX, 8f))
                release()
            }
            waitForIdle()
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 1f)
            onNodeWithText("1").assertIsDisplayed()
        }

    @Test
    fun wheelOverTheMinimapScrollsTheEditor() =
        runComposeUiTest {
            showEditor { EditorState(content = content) }
            val field = onNode(hasSetTextAction())

            // The wheel arrives after the pointer has moved onto the minimap, as it does in use.
            onRoot().performMouseInput { moveTo(Offset(minimapX, 150f)) }
            waitForIdle()
            onRoot().performMouseInput { scroll(120f) }
            waitForIdle()

            assertTrue(field.scrollOffset() > 0f, "the wheel should scroll the editor over the minimap")
        }

    @Test
    fun shortDocumentIsDrawnFromTheTopAndNeverScrolls() =
        runComposeUiTest {
            showEditor { EditorState(content = "one\ntwo\nthree") }
            val field = onNode(hasSetTextAction())

            onRoot().performMouseInput { click(Offset(minimapX, 250f)) }
            waitForIdle()

            assertEquals(0f, field.scrollOffset(), "a document that fits has nothing to scroll to")
        }

    @Test
    fun repeatedBlankSeparatorsDoNotEraseTheCompressedMinimap() =
        runComposeUiTest {
            // At two source lines per minimap row, sampling the first would always draw a blank.
            val source = List(150) { "\nval x = 1" }.joinToString("\n")
            val state = EditorState(content = source, tokens = KotlinLexer().tokenize(source))
            showEditor { state }
            val minimap = onNodeWithContentDescription("Minimap").captureToImage().toPixelMap()
            // Check every row below the slider, inside the leading keyword.
            for (y in 20 until minimap.height step 2) {
                val ink = minimap[6, y]
                assertTrue(ink.blue - ink.red > 0.15f, "missing keyword at y=$y")
            }
        }

    @Test
    fun minimapPaintsTokensAndDiagnosticMarks() =
        runComposeUiTest {
            val source = "fun main() {\n    val x = 1 // note\n}\n"
            val error = TextRange(TextPosition(1, 8), TextPosition(1, 9))
            showEditor {
                EditorState(
                    content = source,
                    tokens =
                        TokenList(
                            listOf(
                                Token(TokenType.KEYWORD, 0, 3),
                                Token(TokenType.FUNCTION, 4, 4),
                                Token(TokenType.PUNCTUATION, 8, 2),
                                Token(TokenType.BRACKET, 11, 1),
                                Token(TokenType.KEYWORD, 17, 3),
                                Token(TokenType.PROPERTY, 21, 1),
                                Token(TokenType.NUMBER, 25, 1),
                                Token(TokenType.COMMENT_LINE, 27, 7),
                            ),
                        ),
                    diagnostics =
                        listOf(
                            Diagnostic(error, "Unresolved reference: x", DiagnosticSeverity.ERROR),
                        ),
                )
            }
            waitForIdle()

            val minimap = onNodeWithContentDescription("Minimap").captureToImage()
            // Colors are compared in their 0..1 components.
            // Line 0 is the first pixel row: "fun" starts at the text origin, in the keyword blue.
            assertTrue(minimap.at(6, 0).blue - minimap.at(6, 0).red > 0.15f, "keyword should be painted blue")
            // The diagnostic colours its own characters and leaves a stripe in the gutter.
            assertTrue(minimap.at(13, 2).red - minimap.at(13, 2).green > 0.2f, "diagnostic should be painted red")
            assertTrue(minimap.at(2, 2).red - minimap.at(2, 2).green > 0.2f, "gutter should mark the diagnostic")
            assertTrue(minimap.at(2, 0).red - minimap.at(2, 0).green < 0.1f, "line 0 has no diagnostic")
        }

    /**
     * Real tokens in both themes. A short file leaves the bottom of the minimap blank; a long one
     * is squeezed to fill it.
     */
    @Test
    fun fileIsDrawnFromTheTopAndLongFilesFillTheMinimap() {
        val renders =
            listOf(
                Triple(true, 20, "dark"),
                Triple(false, 20, "light"),
                Triple(true, 90, "squeezed"),
            )
        for ((dark, functions, name) in renders) {
            runComposeUiTest {
                val source = kotlinFile(functions)
                val lines = source.lines()
                val failing = lines.indexOfFirst { it.contains("val row =") }
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(900.dp, 600.dp)) {
                            CodeEditor(
                                state =
                                    EditorState(
                                        content = source,
                                        tokens = KotlinLexer().tokenize(source),
                                        diagnostics =
                                            listOf(
                                                Diagnostic(
                                                    TextRange(TextPosition(failing, 18), TextPosition(failing, 27)),
                                                    "Unresolved reference: sliderTop",
                                                    DiagnosticSeverity.ERROR,
                                                ),
                                            ),
                                    ),
                                onContentChange = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                waitForIdle()

                // Lines are two device px apart, and the slider covers only the top of the viewport.
                val minimap = onNodeWithContentDescription("Minimap").captureToImage()
                val background = (if (dark) IntelliJColors else IntelliJLightColors).gutterBackground
                val paintedBelow =
                    (minimap.height * 9 / 10 until minimap.height).sumOf { y ->
                        (9 until minimap.width).count { x -> minimap.at(x, y) != background }
                    }
                if (lines.size > rowsThatFit) {
                    assertTrue(paintedBelow > 0, "a long file fills the minimap")
                } else {
                    assertEquals(0, paintedBelow, "a short file leaves the bottom of the minimap blank")
                    // The last line is a closing brace in the first text column, 4dp gutter and 1px gap in.
                    assertTrue(minimap.at(5, 2 * (lines.size - 1)) != background, "the last line is painted")
                }
                onRoot().saveUiArtifacts("editor-minimap-$name")
            }
        }
    }

    /** A Kotlin file of about eight lines per [function], with something to highlight in each. */
    private fun kotlinFile(functions: Int): String =
        buildString {
            appendLine("package su.kidoz.jetaprog.app.ui.editor")
            appendLine()
            appendLine("import androidx.compose.foundation.layout.Box")
            appendLine("import androidx.compose.runtime.Composable")
            appendLine("import androidx.compose.ui.Modifier")
            appendLine()
            appendLine("/** Moves a viewport over the lines of a document. */")
            appendLine("internal class MinimapScroller(private val lines: Int) {")
            appendLine("    private var offset = 0")
            appendLine()
            repeat(functions) { index ->
                appendLine("    /** Places the viewport so that row $index is a third of the way down. */")
                appendLine("    fun scrollToRow$index(sliderTop: Float): Int {")
                appendLine("        val row = (sliderTop * lines).toInt().coerceIn(0, lines - 1)")
                appendLine("        if (row == offset) return offset")
                appendLine("        offset = row")
                appendLine("        return checkBounds(\"row $index\", row)")
                appendLine("    }")
                appendLine()
            }
            append("}")
        }

    @Test
    fun hoveringTheScrollbarsDoesNotRequestSymbolInfo() =
        runComposeUiTest {
            val hovers = mutableListOf<TextPosition>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(600.dp, 300.dp)) {
                        CodeEditor(
                            state = EditorState(content = (1..40).joinToString("\n") { "x".repeat(300) }),
                            onContentChange = {},
                            onHoverRequest = hovers::add,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // The editor's pointer handling starts with its first move and reports from the second,
            // so move over the text twice before measuring.
            onRoot().performMouseInput {
                moveTo(Offset(80f, 10f))
                moveTo(Offset(100f, 10f))
            }
            waitForIdle()
            val overText = hovers.size
            assertTrue(overText > 0, "moving over text should report the symbol under it")

            // Four pixels inside the content's right edge is the 8dp-wide vertical scrollbar.
            onRoot().performMouseInput { moveTo(Offset(516f, 10f)) }
            waitForIdle()
            assertEquals(overText, hovers.size, "the vertical scrollbar is not over text: $hovers")

            // The horizontal scrollbar along the bottom is 8dp tall.
            onRoot().performMouseInput { moveTo(Offset(100f, 296f)) }
            waitForIdle()
            assertEquals(overText, hovers.size, "the horizontal scrollbar is not over text: $hovers")
        }

    private fun ImageBitmap.at(
        x: Int,
        y: Int,
    ): Color = toPixelMap()[x, y]
}
