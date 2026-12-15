package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.awaitCancellation
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class CodeEditorCompositionUiTest {
    @Test
    fun composingTextCanBeReplacedAndCancelledWithoutTriggeringEditorActions() =
        runComposeUiTest {
            val state = mutableStateOf(EditorState(content = " = 1"))
            lateinit var input: PlatformTextInputMethodRequest
            val typed = mutableListOf<EditorIntent.CharacterTyped>()
            val filters = mutableListOf<String>()
            setContent {
                InterceptPlatformTextInput(
                    interceptor = { request, _ ->
                        input = request
                        awaitCancellation()
                    },
                ) {
                    JetaProgTheme(darkTheme = true) {
                        CodeEditor(
                            state = state.value,
                            onContentChange = { state.value = state.value.copy(content = it) },
                            onIntent = { if (it is EditorIntent.CharacterTyped) typed.add(it) },
                            onCompletionFilterChange = { filters.add(it) },
                        )
                    }
                }
            }
            onNode(hasSetTextAction()).requestFocus()

            fun update(
                committed: String,
                composing: String = "",
            ) {
                runOnIdle {
                    input.editText {
                        commitText(committed, 1)
                        if (composing.isNotEmpty()) setComposingText(composing, 1)
                    }
                }
                waitForIdle()
            }

            update("", "とうきょう")
            update("東京", "と")
            assertEquals("東京と = 1", state.value.content)
            update("都")
            update("", "(")
            assertEquals("東京都( = 1", state.value.content)
            runOnIdle { assertEquals(TextRange(3, 4), input.state.composition) }
            update("")
            assertEquals("東京都 = 1", state.value.content)
            update("", "[")
            update("[]")
            assertEquals("東京都[] = 1", state.value.content)
            assertTrue(typed.isEmpty())
            assertTrue(filters.isEmpty())

            update("(")
            assertEquals("東京都[]() = 1", state.value.content)
            assertEquals(1, typed.size)
        }
}
