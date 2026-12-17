package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.cursor.Cursor
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.FindReplaceState
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class FoldedReplacementNavigationUiTest {
    @Test
    fun navigationPreservesTheDraftInDarkTheme() = checkNavigation(true)

    @Test
    fun navigationPreservesTheDraftInLightTheme() = checkNavigation(false)

    private fun checkNavigation(dark: Boolean) =
        runComposeUiTest {
            val imports = "import demo.A\nimport demo.B\nimport demo.C"
            val suffix = "\n\nfun main() {}"
            val draft = ReplacementPreview(imports.length, 0, "(x)", 2, 2)
            val uri = DocumentUri.file("/Example.kt")
            val intents = mutableListOf<EditorIntent>()
            var state by mutableStateOf(
                EditorState(
                    tabs = listOf(EditorTab(uri, "Example.kt", replacementPreview = draft)),
                    activeTabIndex = 0,
                    activeDocumentUri = uri,
                    content = imports + suffix,
                    languageId = LanguageId.KOTLIN,
                ),
            )
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    CodeEditor(
                        state,
                        onIntent = { intents += it },
                        onContentChange = { error("Unexpected edit") },
                        onGoToDefinition = { error("Draft offsets must not reach the navigation service") },
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    pressKey(Key.F)
                    pressKey(Key.R)
                    field.performMouseInput { click(Offset(20f, 14f)) }
                }
                pressKey(Key.F3)
                withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) }
            }
            waitForIdle()
            assertEquals(
                listOf(
                    EditorIntent.OpenFindBar(),
                    EditorIntent.OpenFindBar(withReplace = true),
                    EditorIntent.GoToDefinition,
                    EditorIntent.FindNext,
                    EditorIntent.FindPrevious,
                ),
                intents.filterNot { it is EditorIntent.SetReplacementPreview },
            )
            // Simulate a result already in flight when the preview opened.
            state =
                state.copy(
                    caretSyncVersion = 2,
                    cursor = Cursor(TextPosition(4, 4)),
                    findReplaceState =
                        FindReplaceState(
                            isVisible = true,
                            query = "import",
                            matches = listOf(FindMatch(0, 6)),
                            currentMatchIndex = 0,
                        ),
                )
            waitForIdle()
            assertEquals("(x)$suffix", displayedEditorText().text)
            assertEquals(TextRange(2), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            onRoot().saveUiArtifacts("preview-navigation-" + if (dark) "dark" else "light")
            state = state.copy(findReplaceState = FindReplaceState())
            onNodeWithText("Cancel (Esc)").performClick()
            assertEquals(imports + suffix, displayedEditorText().text)
            assertEquals(
                TextRange(imports.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
        }
}
