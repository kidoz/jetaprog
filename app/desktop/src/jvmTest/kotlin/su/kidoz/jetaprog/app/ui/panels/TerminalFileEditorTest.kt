package su.kidoz.jetaprog.app.ui.panels

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.terminal.TerminalFileResolver
import su.kidoz.jetaprog.app.terminal.TerminalRows
import su.kidoz.jetaprog.app.terminal.fileAt
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.EditorSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalFileEditorTest {
    @Test
    fun navigationReusesTheUnsavedEditorTab() =
        runTest {
            val root = Files.createTempDirectory("terminal-editor")
            val settings = mockk<SettingsService>()
            val config = AllSettings(editor = EditorSettings(autoSave = false))
            every { settings.getCurrentSettings() } returns config
            every { settings.settings } returns MutableStateFlow(config)
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val file = Files.createDirectories(root.resolve("Integration.Application")).resolve("DEV-3479.md")
                Files.writeString(file, "Payment methods")
                val resolver = TerminalFileResolver(root.toString(), root.toString(), true)

                suspend fun intent(suffix: String): EditorIntent {
                    val screen = TerminalEmulator().accept("• Added Integration.Application/DEV-3479.md$suffix")
                    val hit = checkNotNull(TerminalRows(screen.styledLines).fileAt(0, 10))
                    return terminalFileIntent(
                        resolver
                            .resolve(hit)
                            .paths
                            .single()
                            .toString(),
                        hit.position,
                    )
                }

                val editor = EditorViewModel(JvmFileSystem(), settings)
                try {
                    val initial = editor.perform(intent(""))
                    assertEquals(DocumentUri.file(file.toString()), initial.activeDocumentUri)
                    assertEquals("Payment methods", initial.content)
                    editor.perform(EditorIntent.UpdateContent("Payment methods\nNew text"))
                    val state = editor.perform(intent(":2:3"))
                    assertEquals(1, state.tabs.size)
                    assertEquals(TextPosition(1, 2), state.cursor.position)
                    assertTrue(state.hasUnsavedChanges)
                    assertEquals("Payment methods", Files.readString(file))
                    assertEquals("Payment methods\nNew text", state.content)
                } finally {
                    editor.dispose()
                }
            } finally {
                Dispatchers.resetMain()
                root.toFile().deleteRecursively()
            }
        }
}
