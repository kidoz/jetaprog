package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests the keyboard hand-off that follows an editor reveal, [CodeEditor]'s
 * `focusRequest`: it focuses the text field itself, is served exactly once, and
 * nothing is focused without it.
 */
@OptIn(ExperimentalTestApi::class)
class CodeEditorFocusUiTest {
    private val state =
        EditorState(
            content = "fun main() {}\n",
            languageId = LanguageId.KOTLIN,
            activeDocumentUri = DocumentUri.file("/demo/A.kt"),
        )

    @Test
    fun aFocusRequestMovesTheKeyboardIntoTheEditor() =
        runComposeUiTest {
            var handled = 0
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state,
                        onContentChange = {},
                        focusRequest = 1,
                        onFocusRequestHandled = { handled++ },
                    )
                }
            }

            // The text field itself, not the scroll container that sits in front of it.
            onNode(hasSetTextAction()).assertIsFocused()
            assertEquals(1, handled)
        }

    @Test
    fun aRequestArrivingLaterIsServedByTheComposedEditor() =
        runComposeUiTest {
            val request = mutableStateOf(0)
            var handled = 0
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state,
                        onContentChange = {},
                        focusRequest = request.value,
                        onFocusRequestHandled = { handled++ },
                    )
                }
            }
            onNode(hasSetTextAction()).assertIsNotFocused()

            runOnIdle { request.value = 1 }

            onNode(hasSetTextAction()).assertIsFocused()
            assertEquals(1, handled)
        }

    @Test
    fun withoutAFocusRequestTheKeyboardIsLeftAlone() =
        runComposeUiTest {
            var handled = 0
            setContent {
                JetaProgTheme {
                    CodeEditor(
                        state,
                        onContentChange = {},
                        onFocusRequestHandled = { handled++ },
                    )
                }
            }

            onNode(hasSetTextAction()).assertIsNotFocused()
            assertEquals(0, handled)
        }
}
