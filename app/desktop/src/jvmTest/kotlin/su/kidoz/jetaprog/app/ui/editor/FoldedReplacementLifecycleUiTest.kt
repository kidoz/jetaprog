package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.editor.state.ReplacementPreview
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class FoldedReplacementLifecycleUiTest {
    @Test
    fun twoTabsKeepIndependentPreviewsInDarkTheme() = checkTabs(true)

    @Test
    fun twoTabsKeepIndependentPreviewsInLightTheme() = checkTabs(false)

    private fun checkTabs(dark: Boolean) =
        runComposeUiTest {
            val imports = "import demo.A\r\nimport demo.B"
            val suffix = "\r\nfun main() {}"
            var tabs by mutableStateOf(
                listOf("A.kt", "B.kt").mapIndexed { index, name ->
                    val pair = if (index == 0) "()" else "[]"
                    EditorTab(
                        DocumentUri.file("/$name"),
                        name,
                        isDirty = index == 1,
                        replacementPreview = ReplacementPreview(imports.length, 0, pair, 1, 1),
                    )
                },
            )
            var active by mutableStateOf(0)
            setContent {
                JetaProgTheme(darkTheme = dark) {
                    Column {
                        IntelliJEditorTabs(tabs, active, onTabClick = { active = it }, onTabClose = {})
                        CodeEditor(
                            EditorState(
                                tabs = tabs,
                                activeTabIndex = active,
                                activeDocumentUri = tabs[active].uri,
                                content = imports + suffix,
                                languageId = LanguageId.KOTLIN,
                                caretSyncVersion = 2,
                            ),
                            onContentChange = { error("A preview must stay out of the document") },
                            onIntent = { intent ->
                                if (intent is EditorIntent.SetReplacementPreview) {
                                    tabs =
                                        tabs.map {
                                            if (it.uri == intent.uri) {
                                                it.copy(replacementPreview = intent.preview)
                                            } else {
                                                it
                                            }
                                        }
                                }
                            },
                        )
                    }
                }
            }
            val pending = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Replacement preview")
            onNode(pending).assertExists()
            val field = onNode(hasSetTextAction())
            field.requestFocus()
            field.performTextInput("x")
            assertEquals("(x)$suffix", displayedEditorText().text)
            onNodeWithText("B.kt").performClick()
            assertEquals("[]$suffix", displayedEditorText().text)
            onNodeWithText("Cancel (Esc)").performClick()
            assertEquals(imports + suffix, displayedEditorText().text)
            onNodeWithText("A.kt").performClick()
            assertEquals("(x)$suffix", displayedEditorText().text)
            assertEquals(TextRange(2), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
            onRoot().saveUiArtifacts("preview-tabs-" + if (dark) "dark" else "light")
            onNodeWithText("Cancel (Esc)").performClick()
            assertEquals(imports + suffix, displayedEditorText().text)
            assertEquals(
                TextRange(imports.length, 0),
                field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange],
            )
            assertEquals(listOf(null, null), tabs.map { it.replacementPreview })
        }
}
