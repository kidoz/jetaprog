package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.quickfix.QuickFix
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.QuickFixState
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class FoldedReplacementActionsUiTest {
    @Test
    fun onlyPlainEnterConfirmsInDarkTheme() = checkActions(true)

    @Test
    fun onlyPlainEnterConfirmsInLightTheme() = checkActions(false)

    private fun checkActions(dark: Boolean) =
        runComposeUiTest {
            val imports = "import demo.A\nimport demo.B\nimport demo.C"
            val suffix = "\n\nfun main() = runExample()"
            val draft = ReplacementPreview(imports.length, 0, "import demo.*", 13, 13)
            val uri = DocumentUri.file("/Example.kt")
            val intents = mutableListOf<EditorIntent>()
            val changes = mutableListOf<String>()
            val stale = QuickFix("Remove import", emptyList())
            val state =
                EditorState(
                    tabs = listOf(EditorTab(uri, "Example.kt", replacementPreview = draft)),
                    activeTabIndex = 0,
                    activeDocumentUri = uri,
                    content = imports + suffix,
                    languageId = LanguageId.KOTLIN,
                    quickFixState = QuickFixState(isVisible = true, fixes = listOf(stale)),
                )
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    CodeEditor(
                        state,
                        onIntent = { intents += it },
                        onContentChange = { changes += it },
                        onFormatDocument = { intents += EditorIntent.FormatDocument },
                    )
                }
            }
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performKeyInput {
                withKeyDown(Key.AltLeft) { pressKey(Key.Enter) }
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.AltLeft) { pressKey(Key.L) }
                    pressKey(Key.Enter)
                }
                withKeyDown(Key.ShiftLeft) { pressKey(Key.NumPadEnter) }
            }
            waitForIdle()
            assertEquals(listOf<EditorIntent>(EditorIntent.RequestQuickFixes, EditorIntent.FormatDocument), intents)
            assertEquals(emptyList(), changes)
            onNodeWithText("Remove import").assertDoesNotExist()
            onNodeWithText("Replace (Enter)").assertExists()
            assertEquals(TextRange(13), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            onRoot().saveUiArtifacts("preview-actions-" + if (dark) "dark" else "light")
            field.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(listOf("import demo.*$suffix"), changes)
        }
}
