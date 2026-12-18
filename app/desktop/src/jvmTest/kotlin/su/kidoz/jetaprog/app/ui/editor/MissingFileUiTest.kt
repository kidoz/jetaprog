package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerDialog
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerIntent
import su.kidoz.jetaprog.app.ui.dialogs.filepicker.FilePickerState
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class MissingFileUiTest {
    private val source = "import demo.A\nimport demo.B\nimport demo.C"
    private val suffix = "\n\nfun main() {}"
    private val draft = ReplacementPreview(source.length, 0, "import demo.Local", 7, 7)
    private val uri = DocumentUri.file("/project/Editor.kt")
    private val tab = EditorTab(uri, "Editor.kt", replacementPreview = draft)
    private val tabs = mutableStateOf(listOf(tab))
    private val picker = mutableStateOf(FilePickerState())
    private val checks = mutableListOf<String>()

    private fun state() =
        EditorState(
            tabs = tabs.value,
            activeTabIndex = 0,
            activeDocumentUri = uri,
            content = source + suffix,
            languageId = LanguageId.KOTLIN,
        )

    private fun ComposeUiTest.show(dark: Boolean) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                Column {
                    MissingFileBar(
                        tabs,
                        0,
                        saveAs = {
                            val request = assertNotNull(recoveryRequest(state()))
                            picker.value =
                                FilePickerState(
                                    isVisible = true,
                                    request = request,
                                    currentDirectory = "/project",
                                    pathInput = "/project",
                                    fileName = request.suggestedFileName,
                                )
                        },
                        recheck = checks::add,
                    )
                    CodeEditor(state(), onContentChange = { error("Unexpected edit") })
                }
                FilePickerDialog(
                    state = picker.value,
                    onIntent = { if (it == FilePickerIntent.Dismiss) picker.value = FilePickerState() },
                    modifier = Modifier.testTag("recovery-picker"),
                )
            }
        }
        onNode(hasSetTextAction()).requestFocus()
        onNodeWithText("Save draft as…").assertDoesNotExist()
        runOnIdle { tabs.value = listOf(tab.copy(isMissing = true, isDirty = true)) }
        onNodeWithText("File missing · Editor.kt").assertIsDisplayed()
        onNodeWithText("Save draft as…").assertIsDisplayed()
        onNodeWithText("Replace (Enter)").assertIsDisplayed()
        assertEquals("import demo.Local$suffix", displayedEditorText().text)
        val mode = if (dark) "dark" else "light"
        onRoot().saveUiArtifacts("missing-file-$mode")
    }

    @Test
    fun recheckKeepsTheDraftCaretAndSelection() =
        runComposeUiTest {
            show(dark = true)
            onNodeWithText("Check again").performClick()
            runOnIdle {
                assertEquals(listOf("/project/Editor.kt"), checks)
                tabs.value = listOf(tab)
            }
            onNodeWithText("Check again").assertDoesNotExist()
            val field = onNode(hasSetTextAction())
            assertEquals(TextRange(7), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            field.requestFocus().performKeyInput { pressKey(Key.Escape) }
            assertEquals(source + suffix, displayedEditorText().text)
            assertEquals(
                TextRange(source.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
        }

    @Test
    fun cancelPickerKeepsProposedText() =
        runComposeUiTest {
            show(dark = false)
            onNodeWithText("Save draft as…").performClick()
            onNodeWithText("Save draft as a new file", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Save draft").assertIsDisplayed()
            onNodeWithText("Editor-recovered.kt", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag("recovery-picker", useUnmergedTree = true).saveUiArtifacts("missing-file-picker")
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Save draft as…").assertIsDisplayed()
            assertEquals("import demo.Local$suffix", displayedEditorText().text)
        }

    @Test
    fun narrowMissingFileOffersSaveAsWithoutADraft() =
        runComposeUiTest {
            tabs.value = listOf(tab.copy(isDirty = true, isMissing = true, replacementPreview = null))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.notificationWidth.dp).testTag("narrow")) {
                        MissingFileBar(tabs, 0, saveAs = {}, recheck = {})
                    }
                }
            }
            onNodeWithText("Save As…").assertIsDisplayed()
            onNodeWithText("Check again").assertIsDisplayed()
            onNodeWithText("Save draft as…").assertDoesNotExist()
            onNodeWithTag("narrow").saveUiArtifacts("missing-file-narrow")
        }
}
