package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.project.registerGitignoreCompletion
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GitignoreCompletionUiTest {
    @Test
    fun enterCompletesAnUntrackedDotfileIncludingDotsAndHyphens() =
        runComposeUiTest {
            val root = createTempDirectory("ignore completion").toFile()
            val name = ".ai-standard-install.json"
            val settings = mockk<SettingsService>()
            val manualSave = AllSettings(editor = EditorSettings(autoSave = false))
            every { settings.getCurrentSettings() } returns manualSave
            every { settings.settings } returns MutableStateFlow(manualSave)
            val files = JvmFileSystem()
            val registry = LanguageRegistry(mockk(), settings)
            registry.registerGitignoreCompletion(root.path, files)
            val editor = EditorViewModel(files, settings, languageRegistry = registry, workspacePath = root.path)
            try {
                root.resolve(name).createNewFile()
                val ignore = root.resolve(".gitignore").apply { createNewFile() }
                editor.dispatch(EditorIntent.OpenFile(ignore.path))
                waitUntil(timeoutMillis = 5000) { editor.state.value.activeTab != null }
                setContent {
                    JetaProgTheme {
                        CodeEditor(
                            state = editor.state.collectAsState().value,
                            onContentChange = { editor.dispatch(EditorIntent.UpdateContent(it)) },
                            onCursorMove = { editor.dispatch(EditorIntent.MoveCursor(it)) },
                            onCompletionSelect = { editor.dispatch(EditorIntent.ApplyCompletion(it)) },
                            onIntent = editor::dispatch,
                        )
                    }
                }
                val field = onNode(hasSetTextAction())
                field.requestFocus()
                for (character in ".ai-st") field.performTextInput(character.toString())
                waitUntil(timeoutMillis = 5000) {
                    val popup = editor.state.value.completionState
                    popup.selectedItem?.label == name
                }
                onNodeWithText(name).assertIsDisplayed()
                field.performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 5000) { !editor.state.value.completionState.isVisible }
                assertEquals(name, editor.state.value.content)
                assertEquals(TextPosition(0, name.length), editor.state.value.cursor.position)
                editor.dispatch(EditorIntent.Save)
                waitUntil(timeoutMillis = 5000) {
                    val tab = editor.state.value.activeTab
                    tab?.isDirty == false
                }
                assertEquals(name, ignore.readText().trimEnd())
            } finally {
                editor.dispose()
                root.deleteRecursively()
            }
        }
}
