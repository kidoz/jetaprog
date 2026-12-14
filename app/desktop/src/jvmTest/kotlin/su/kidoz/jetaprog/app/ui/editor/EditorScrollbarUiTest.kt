package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.FindReplaceState
import su.kidoz.jetaprog.editor.state.LineChangeMarker
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class EditorScrollbarUiTest {
    private val content = (1..300).joinToString(separator = "\n") { "line $it" }

    private val scrollbarX = 594f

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
    fun clickOnScrollbarCentresTheViewportOnTheClick() =
        runComposeUiTest {
            showEditor { EditorState(content = content) }
            val field = onNode(hasSetTextAction())
            assertEquals(0f, field.scrollOffset())

            // Click two thirds of the way through the document.
            onRoot().performMouseInput { click(Offset(scrollbarX, 200f)) }
            waitForIdle()

            val maxScroll = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            assertEquals((maxScroll + 300) * 2 / 3 - 150, field.scrollOffset(), absoluteTolerance = 1f)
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
                updatePointerTo(Offset(scrollbarX, 10f))
                press()
                moveTo(Offset(scrollbarX, 100f))
                release()
            }
            waitForIdle()
            assertEquals(maxScroll * 90 / 284, field.scrollOffset(), absoluteTolerance = 1f)

            // It now spans 90..106, so the pointer is still on it: drag on from there.
            onRoot().performMouseInput {
                updatePointerTo(Offset(scrollbarX, 100f))
                press()
                moveTo(Offset(scrollbarX, 200f))
                release()
            }
            waitForIdle()
            assertEquals(maxScroll * 190 / 284, field.scrollOffset(), absoluteTolerance = 1f)

            // Past the end of the document the viewport stops at its last line.
            onRoot().performMouseInput {
                updatePointerTo(Offset(scrollbarX, 200f))
                press()
                moveTo(Offset(scrollbarX, 299f))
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
                updatePointerTo(Offset(scrollbarX, 200f))
                press()
                moveTo(Offset(scrollbarX, 210f))
                release()
            }
            waitForIdle()
            val maxScroll = field.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            assertEquals(
                (maxScroll + 300) * 2 / 3 - 150 + 10 * maxScroll / 284,
                field.scrollOffset(),
                absoluteTolerance = 2f,
            )
        }

    @Test
    fun switchingBetweenEqualLengthFilesUsesTheNewTabsScrollState() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(activeDocumentUri = DocumentUri.file("/w/A.kt"), content = content))
            showEditor { state.value }
            val field = onNode(hasSetTextAction())
            onRoot().performMouseInput { click(Offset(scrollbarX, 200f)) }
            waitForIdle()
            assertTrue(field.scrollOffset() > 0f)
            runOnIdle { state.value = state.value.copy(activeDocumentUri = DocumentUri.file("/w/B.kt")) }
            waitForIdle()
            assertEquals(0f, field.scrollOffset())

            // Grab the new tab's slider at the top and move it halfway down its track.
            onRoot().performMouseInput {
                updatePointerTo(Offset(scrollbarX, 8f))
                press()
                moveTo(Offset(scrollbarX, 150f))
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
                updatePointerTo(Offset(scrollbarX, 8f))
                press()
                moveTo(Offset(scrollbarX, 292f))
            }
            waitForIdle()
            assertEquals(range.maxValue(), field.scrollOffset(), absoluteTolerance = 1f)
            onNodeWithText(lastLine.toString()).assertIsDisplayed()
            root.saveUiArtifacts("editor-scroll-end")

            root.performMouseInput { moveTo(Offset(scrollbarX, 150f)) }
            waitForIdle()
            assertEquals(range.maxValue() / 2, field.scrollOffset(), absoluteTolerance = 1f)
            onNodeWithText((lastLine / 2).toString()).assertIsDisplayed()
            root.saveUiArtifacts("editor-scroll-middle")

            root.performMouseInput {
                moveTo(Offset(scrollbarX, 8f))
                release()
            }
            waitForIdle()
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 1f)
            onNodeWithText("1").assertIsDisplayed()
        }

    @Test
    fun wheelOverTheScrollbarScrollsTheEditor() =
        runComposeUiTest {
            showEditor { EditorState(content = content) }
            val field = onNode(hasSetTextAction())

            // The wheel arrives after the pointer has moved onto the scrollbar, as it does in use.
            onRoot().performMouseInput { moveTo(Offset(scrollbarX, 150f)) }
            waitForIdle()
            onRoot().performMouseInput { scroll(120f) }
            waitForIdle()

            assertTrue(field.scrollOffset() > 0f, "the wheel should scroll the editor over the scrollbar")
        }

    @Test
    fun wheelStillMovesTheDocumentAfterReturningToLargeTabs() =
        runComposeUiTest {
            val files =
                List(4) { tab ->
                    EditorState(
                        activeDocumentUri = DocumentUri.file("/w/large$tab.txt"),
                        content = "line in file $tab\n".repeat(12_000),
                    )
                }
            val state = mutableStateOf(files.first())
            showEditor { state.value }
            val field = onNode(hasSetTextAction())
            repeat(8) { pass ->
                runOnIdle { state.value = files[pass % files.size] }
                onRoot().performMouseInput { moveTo(Offset(300f, 150f)) }
                waitForIdle()
                onRoot().performMouseInput { repeat(24) { scroll(3f) } }
                waitForIdle()
                assertTrue(field.scrollOffset() > 0f, "wheel did not advance on pass $pass")
                onRoot().performMouseInput { repeat(24) { scroll(-3f) } }
                waitForIdle()
                assertEquals(0f, field.scrollOffset(), absoluteTolerance = 1f)
            }
        }

    @Test
    fun shortDocumentIsDrawnFromTheTopAndNeverScrolls() =
        runComposeUiTest {
            showEditor { EditorState(content = "one\ntwo\nthree") }
            val field = onNode(hasSetTextAction())

            onRoot().performMouseInput { click(Offset(scrollbarX, 250f)) }
            waitForIdle()

            assertEquals(0f, field.scrollOffset(), "a document that fits has nothing to scroll to")
        }

    private fun issue(
        line: Int,
        severity: DiagnosticSeverity,
    ): Diagnostic =
        Diagnostic(TextRange(TextPosition(line, 0), TextPosition(line, 2)), "Issue at line ${line + 1}", severity)

    @Test
    fun changesMatchesAndDiagnosticsShareOneCompactTrack() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val match = content.indexOf("line 101")
                val state =
                    EditorState(
                        content = content,
                        diagnostics =
                            listOf(
                                issue(100, DiagnosticSeverity.ERROR),
                                issue(100, DiagnosticSeverity.WARNING),
                                issue(200, DiagnosticSeverity.WARNING),
                            ),
                        lineChangeMarkers = mapOf(100 to LineChangeMarker.ADDED, 150 to LineChangeMarker.MODIFIED),
                        findReplaceState = FindReplaceState(matches = listOf(FindMatch(match, match + 4))),
                    )
                showEditor(dark) { state }
                val palette = if (dark) IntelliJColors else IntelliJLightColors
                val track = onNodeWithContentDescription("Editor scrollbar").captureToImage().toPixelMap()
                assertEquals(12, track.width)
                assertEquals(palette.diffAddedGutter, track[2, 100])
                assertEquals(palette.accent, track[2, 150])
                assertEquals(palette.findMatchStripe, track[6, 100])
                assertEquals(palette.diagnosticErrorStripe, track[10, 100])
                assertEquals(palette.diagnosticWarningStripe, track[10, 200])
                assertEquals(palette.gutterBackground, track[6, 250])
                onRoot().saveUiArtifacts(if (dark) "editor-scrollbar-dark" else "editor-scrollbar-light")
            }
        }
    }

    @Test
    fun deferredRowsPreviewTheSourceAndRenderWhenTheScrollbarJumps() =
        runComposeUiTest {
            val source = (1..12_000).joinToString("\n") { "line number $it" }
            val state = EditorState(content = source, diagnostics = listOf(issue(8_000, DiagnosticSeverity.ERROR)))
            showEditor { state }
            onRoot().saveUiArtifacts("large-file-opening")
            val field = onNode(hasSetTextAction())
            assertEquals(0f, field.scrollOffset())
            val bar = onNodeWithContentDescription("Editor scrollbar")
            bar.performMouseInput { moveTo(Offset(10f, 200f)) }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            onNodeWithText("Issue at line 8001").assertIsDisplayed()
            onNodeWithText("8001  line number 8001", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("Code preview").saveUiArtifacts("large-file-preview")
            assertEquals(0f, field.scrollOffset())
            bar.performMouseInput { click(Offset(10f, 200f)) }
            waitForIdle()
            assertEquals(4 + 8_000.5f * 21 - 150, field.scrollOffset(), absoluteTolerance = 1f)
            onRoot().saveUiArtifacts("large-file-jump")
            assertEquals(source.indexOf("line number 8001"), displayedEditorText().text.indexOf("line number 8001"))
        }

    @Test
    fun hoveringAMarkPreviewsTheCodeAndClickingJumpsToTheMarkedRow() =
        runComposeUiTest {
            showEditor { EditorState(content = content, diagnostics = listOf(issue(200, DiagnosticSeverity.ERROR))) }
            val field = onNode(hasSetTextAction())
            val bar = onNodeWithContentDescription("Editor scrollbar")
            bar.performMouseInput { moveTo(Offset(10f, 199.5f)) }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            onNodeWithText("Issue at line 201").assertIsDisplayed()
            onNodeWithText("201  line 201", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("Code preview").saveUiArtifacts("editor-scrollbar-preview")
            assertEquals(0f, field.scrollOffset())
            bar.performMouseInput { click(Offset(10f, 199.5f)) }
            waitForIdle()
            onNodeWithText("Issue at line 201").assertDoesNotExist()
            onNodeWithText("201").assertIsDisplayed()
            assertEquals(4 + 200.5f * 21 - 150, field.scrollOffset(), absoluteTolerance = 1f)
        }

    @Test
    fun aClickOnAMarkerUnderTheThumbStillReachesTheOffscreenLine() =
        runComposeUiTest {
            val source = (1..3000).joinToString("\n") { "line $it" }
            showEditor { EditorState(content = source, diagnostics = listOf(issue(100, DiagnosticSeverity.ERROR))) }
            onNodeWithContentDescription("Editor scrollbar").performMouseInput { click(Offset(10f, 10f)) }
            waitForIdle()
            onNodeWithText("101").assertIsDisplayed()
        }

    @Test
    fun aWrappedLineMovesTheFollowingMarkerDownWithTheText() =
        runComposeUiTest {
            val state =
                EditorState(
                    content = "x".repeat(90) + "\nend",
                    diagnostics = listOf(issue(1, DiagnosticSeverity.ERROR)),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(
                        state,
                        {},
                        settings = EditorSettings(wordWrap = true),
                        modifier = Modifier.size(600.dp, 300.dp),
                    )
                }
            }
            val track = onNodeWithContentDescription("Editor scrollbar").captureToImage().toPixelMap()
            // The first line wraps once. The second starts on the third display row.
            assertEquals(IntelliJColors.diagnosticErrorStripe, track[10, 56])
        }

    @Test
    fun collapsedImportsKeepTheirDiagnosticOnTheFoldedRow() =
        runComposeUiTest {
            val source = "package demo\n\nimport a.B\nimport c.D\n\nfun main() {}\n"
            showEditor {
                EditorState(
                    content = source,
                    languageId = LanguageId.KOTLIN,
                    diagnostics = listOf(issue(3, DiagnosticSeverity.ERROR)),
                )
            }
            val track = onNodeWithContentDescription("Editor scrollbar").captureToImage().toPixelMap()
            // A short file keeps the stripe next to the third display row, including the top padding.
            assertEquals(IntelliJColors.diagnosticErrorStripe, track[10, 56])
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
            appendLine("internal class ScrollbarScroller(private val lines: Int) {")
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

            // The vertical scrollbar occupies its own column.
            onRoot().performMouseInput { moveTo(Offset(scrollbarX, 10f)) }
            waitForIdle()
            assertEquals(overText, hovers.size, "the vertical scrollbar is not over text: $hovers")

            // The horizontal scrollbar along the bottom is 8dp tall.
            onRoot().performMouseInput { moveTo(Offset(100f, 296f)) }
            waitForIdle()
            assertEquals(overText, hovers.size, "the horizontal scrollbar is not over text: $hovers")
        }
}
