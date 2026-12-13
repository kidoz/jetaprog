package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.editing.TextEditingOps
import su.kidoz.jetaprog.editor.state.CompletionState
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Ctrl+Click (Cmd+Click on macOS) asks for the declaration under the pointer; a plain
 * click does not.
 */
@OptIn(ExperimentalTestApi::class)
class CodeEditorNavigationUiTest {
    private val content = (1..20).joinToString(separator = "\n") { "line $it" }

    /** Lines are 21sp tall; density 1 in the headless test makes that 21px, below 4px padding. */
    private fun yForLine(line: Int): Float = 4f + (line * 21f) + 10f

    @Test
    fun aLoadingPopupLetsEnterAndTabEditButStillHandlesEscape() =
        runComposeUiTest {
            var edited = ""
            var dismissed = 0
            val pending = CompletionState(isVisible = true, isLoading = true)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(
                        state = EditorState(completionState = pending),
                        onContentChange = { edited = it },
                        onCompletionDismiss = { dismissed++ },
                    )
                }
            }

            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performKeyInput { pressKey(Key.Enter) }
            runOnIdle { assertEquals("\n", edited) }
            field.performKeyInput { pressKey(Key.Tab) }
            runOnIdle { assertEquals("\n" + TextEditingOps.DEFAULT_INDENT_UNIT, edited) }
            field.performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(1, dismissed) }
        }

    @Test
    fun modifierClickRequestsTheDeclarationUnderThePointer() =
        runComposeUiTest {
            val requested = mutableListOf<TextPosition>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CodeEditor(
                        state = EditorState(content = content),
                        onContentChange = {},
                        onGoToDefinition = { requested += it },
                    )
                }
            }

            val field = onNode(hasSetTextAction())

            fun selection(): TextRange? =
                field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange)

            field.performMouseInput { click(Offset(right - 40f, yForLine(line = 2))) }
            waitForIdle()
            assertTrue(requested.isEmpty(), "a plain click must not navigate")
            val afterPlainClick = selection()
            assertTrue((afterPlainClick?.start ?: 0) > 0, "a plain click places the caret under the pointer")

            field.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    field.performMouseInput { click(Offset(20f, yForLine(line = 7))) }
                }
            }
            waitForIdle()

            assertEquals(1, requested.size, "one modifier click should request one declaration")
            assertEquals(7, requested.single().line)
            // Navigation alone positions the caret; the text field must not also place it on
            // release, which lands on the wrong line once the editor has scrolled to the target.
            assertEquals(afterPlainClick, selection(), "a modifier click must not move the caret itself")
        }

    @Test
    fun pageKeysMoveCompletionSelectionAndKeepEditorFocus() =
        runComposeUiTest {
            val items = List(27) { CompletionItem("candidate$it") }
            val popup = mutableStateOf(CompletionState(isVisible = true, items = items))
            var accepted: CompletionItem? = null
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state = EditorState(completionState = popup.value),
                        onContentChange = {},
                        onCompletionSelect = { accepted = it },
                        onIntent = {
                            if (it is EditorIntent.SelectCompletionItem) {
                                popup.value =
                                    popup.value.copy(selectedIndex = it.index)
                            }
                        },
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()

            fun page(
                key: Key,
                index: Int,
            ) {
                field.performKeyInput { pressKey(key) }
                onNodeWithText("candidate$index").assertIsSelected().assertIsDisplayed()
                field.assertIsFocused()
            }
            field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.PageDown) } }
            onNodeWithText("candidate0").assertIsSelected()
            page(Key.PageDown, 12)
            page(Key.PageDown, 24)
            page(Key.PageDown, 26)
            page(Key.PageUp, 14)
            page(Key.PageUp, 2)
            page(Key.PageUp, 0)
            field.performKeyInput { pressKey(Key.Enter) }
            assertEquals(items.first(), accepted)
        }
}
