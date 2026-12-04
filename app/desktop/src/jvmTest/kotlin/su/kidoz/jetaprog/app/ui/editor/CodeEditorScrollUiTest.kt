package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.FindReplaceState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Viewport tests for the code editor. Compose's text field reveals the caret it held
 * *before* the click that focused it, which used to drag the viewport back to a restored
 * session caret (or the top of a freshly opened file) on the first click after opening a
 * project. The reveal must stay off for that click, yet still work for typing.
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

            // Session restore: caret on line 200, editor scrolled to it.
            runOnIdle {
                state.value =
                    state.value.copy(
                        cursor = Cursor(position = TextPosition(line = 200, column = 0)),
                        caretSyncVersion = 1,
                    )
            }
            waitForIdle()
            val field = onNode(hasSetTextAction())
            val restoredOffset = field.scrollOffset()
            assertTrue(restoredOffset > 21f * 150, "expected the editor to scroll to the restored caret")

            // The user scrolls back to the top of the file...
            field.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -restoredOffset) }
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
                    ),
                )
            showEditor(state)
            val field = onNode(hasSetTextAction())

            fun jumpTo(line: Int) {
                runOnIdle {
                    state.value =
                        state.value.copy(
                            cursor = Cursor(position = TextPosition(line = line, column = 0)),
                            caretSyncVersion = state.value.caretSyncVersion + 1,
                        )
                }
                waitForIdle()
            }

            waitForIdle()
            assertEquals(offsetForJumpTo(200), field.scrollOffset(), absoluteTolerance = 0.5f)

            // Line 205 is on screen at that position; a jump still moves it a third down.
            jumpTo(205)
            assertEquals(offsetForJumpTo(205), field.scrollOffset(), absoluteTolerance = 0.5f)

            jumpTo(100)
            assertEquals(offsetForJumpTo(100), field.scrollOffset(), absoluteTolerance = 0.5f)

            // Too close to the start to have a viewport third above it: the scroll stops at the top.
            jumpTo(2)
            assertEquals(0f, field.scrollOffset(), absoluteTolerance = 0.5f)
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
}
