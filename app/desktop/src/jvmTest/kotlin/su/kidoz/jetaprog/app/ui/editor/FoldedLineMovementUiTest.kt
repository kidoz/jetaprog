package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FoldedLineMovementUiTest {
    private val before = "// before\r\n"
    private val imports = "    import demo.A\r\n    import demo.B\r\n    import demo.C"
    private val after = "fun main() {}"

    @Test
    fun tabRevealsBeforeIndentingABackwardSelection() = checkIndent(outdent = false)

    @Test
    fun shiftTabRevealsBeforeOutdentingABackwardSelection() = checkIndent(outdent = true)

    private fun checkIndent(outdent: Boolean) =
        runComposeUiTest {
            val state =
                EditorState(
                    content = "$imports\r\n$after",
                    languageId = LanguageId.KOTLIN,
                    cursor = Cursor(TextPosition(2, "    import demo.C".length)),
                )
            val changes = mutableListOf<String>()
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state,
                        onContentChange = { error("Expected a separate undo step") },
                        onClipboardChange = changes::add,
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            assertTrue("imports … (3)" in displayedEditorText().text)

            fun tab() =
                field.performKeyInput {
                    if (outdent) withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } else pressKey(Key.Tab)
                }

            field.performKeyInput {
                withKeyDown(if (DefaultKeymap.isMac) Key.AltLeft else Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionLeft) }
                }
            }
            tab()
            assertEquals(state.content, displayedEditorText().text)
            assertEquals(
                TextRange(imports.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            assertEquals(emptyList(), changes)
            tab()
            val block = imports.replace("    import", if (outdent) "import" else "        import")
            assertEquals(listOf("$block\r\n$after"), changes)
            assertEquals(
                TextRange(block.length, if (outdent) 0 else 4),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            field.assertIsFocused()
        }

    @Test
    fun movingDownRevealsTheFirstHiddenNeighbor() = checkMove(up = false)

    @Test
    fun movingUpRevealsTheLastHiddenNeighbor() = checkMove(up = true)

    private fun checkMove(up: Boolean) =
        runComposeUiTest {
            val text = "$before$imports\r\n$after"
            val state =
                EditorState(
                    content = text,
                    languageId = LanguageId.KOTLIN,
                    cursor = Cursor(TextPosition(if (up) 4 else 0, 3)),
                )
            val changes = mutableListOf<String>()
            setContent { JetaProgTheme { CodeEditor(state, onContentChange = changes::add) } }
            val field = onNode(hasSetTextAction())
            field.requestFocus()

            fun move() =
                field.performKeyInput {
                    withKeyDown(Key.AltLeft) {
                        withKeyDown(Key.ShiftLeft) { pressKey(if (up) Key.DirectionUp else Key.DirectionDown) }
                    }
                }

            assertTrue("imports … (3)" in displayedEditorText().text)
            move()
            assertEquals(text, displayedEditorText().text)
            assertEquals(emptyList(), changes)
            move()
            val expected =
                if (up) {
                    before + imports.substringBeforeLast("\r\n") + "\r\n$after\r\n    import demo.C"
                } else {
                    "    import demo.A\r\n" + before + imports.substringAfter("\r\n") + "\r\n$after"
                }
            assertEquals(expected, displayedEditorText().text)
            assertEquals(listOf(expected), changes)
            val caret = expected.indexOf(if (up) after else before) + 3
            assertEquals(TextRange(caret), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }
}
