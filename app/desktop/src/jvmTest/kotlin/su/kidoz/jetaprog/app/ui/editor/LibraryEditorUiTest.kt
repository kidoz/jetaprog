package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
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
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LibraryEditorUiTest {
    @Test
    fun darkLibrary() = verifyLibrary(dark = true)

    @Test
    fun lightLibrary() = verifyLibrary(dark = false)

    private fun verifyLibrary(dark: Boolean) =
        runComposeUiTest {
            val document = LibraryDocument("project", "jdt://contents/example.jar/example/Catalog.java?opaque")
            val source = "package example;\n\npublic interface Catalog {\n    String title();\n}"
            val state =
                EditorState(
                    tabs = listOf(EditorTab(document.tabUri, "Catalog.java", library = document)),
                    activeTabIndex = 0,
                    activeDocumentUri = document.tabUri,
                    content = source,
                    languageId = LanguageId.JAVA,
                )
            val changes = mutableListOf<String>()
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    CodeEditor(
                        state = state,
                        onContentChange = { changes.add(it) },
                        modifier =
                            Modifier.size(
                                Dimensions.popupSearchWidth.dp,
                                Dimensions.bottomPanelInitialHeight.dp,
                            ),
                        focusRequest = 1,
                    )
                }
            }
            onNodeWithText("Java library · Read-only · ${document.displayPath}").assertIsDisplayed()
            val field = onNodeWithText(source)
            field.performClick()
            field.performKeyInput {
                pressKey(Key.Enter)
                pressKey(Key.Backspace)
                pressKey(Key.A)
                pressKey(Key.Delete)
            }
            onNodeWithText(source).assertIsDisplayed()
            assertTrue(changes.isEmpty())
            onRoot().saveUiArtifacts("library-editor-${if (dark) "dark" else "light"}")
        }
}
