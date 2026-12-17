package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.OffsetRange
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.NavigationHighlight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class CodeEditorNavigationHintUiTest {
    @Test
    fun darkHintDismissesWithEscape() = verifyHint(dark = true)

    @Test
    fun lightHintDismissesWithCloseButton() = verifyHint(dark = false)

    private fun verifyHint(dark: Boolean) =
        runComposeUiTest {
            val expression = "() -> work()"
            val source = "class Job {\n    Runnable task = $expression;\n}"
            val start = source.indexOf(expression)
            val message = "Lambdas and method references · Requires Java 8+ · Build level Java 7"
            val mark = NavigationHighlight(OffsetRange(start, start + expression.length), message)
            val state =
                mutableStateOf(
                    EditorState(
                        activeDocumentUri = DocumentUri.file("/w/Job.java"),
                        languageId = LanguageId.JAVA,
                        content = source,
                        cursor = Cursor(TextPosition(1, source.indexOf("->") - source.indexOf('\n') - 1)),
                        caretSyncVersion = 1,
                        navigationHighlight = mark,
                    ),
                )
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    CodeEditor(
                        state = state.value,
                        onContentChange = {},
                        onIntent = {
                            if (it == EditorIntent.DismissNavigationHighlight) {
                                state.value = state.value.copy(navigationHighlight = null)
                            }
                        },
                        modifier =
                            Modifier.size(
                                Dimensions.popupSearchWidth.dp,
                                Dimensions.bottomPanelInitialHeight.dp,
                            ),
                        focusRequest = 1,
                    )
                }
            }
            onNodeWithText(message).assertIsDisplayed()
            val spans = displayedEditorText().spanStyles
            assertEquals(listOf(start to start + expression.length), spans.map { it.start to it.end })
            val field = onNode(hasSetTextAction())
            val selection = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
            assertTrue(selection.collapsed)
            assertEquals(source.indexOf("->"), selection.start)
            onRoot().saveUiArtifacts("java-editor-hint-${if (dark) "dark" else "light"}")
            if (dark) {
                field.performKeyInput { pressKey(Key.Escape) }
            } else {
                onNodeWithContentDescription("Dismiss navigation hint").performClick()
            }
            onNodeWithText(message).assertDoesNotExist()
            assertTrue(displayedEditorText().spanStyles.isEmpty())
        }
}
