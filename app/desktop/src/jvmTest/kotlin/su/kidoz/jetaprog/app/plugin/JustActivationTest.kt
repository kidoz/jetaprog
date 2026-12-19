package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.just.JustPlugin
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JustActivationTest {
    @Test
    fun onlyOpenDocumentsNeedEditingProviders() =
        runBlocking {
            val root = Files.createTempDirectory("just workspace").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                root.resolve("Justfile").writeText("mod tasks")
                val module = root.resolve("tasks.just").apply { writeText("test:\n    echo ok") }
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val commands = JustPlugin.COMMANDS.map { it.first }
                assertTrue(session.commandService.getCommands().containsAll(commands))
                assertFalse(
                    session.pluginReports
                        .first()
                        .plugins
                        .single { it.id == JustPlugin.PLUGIN_ID }
                        .active,
                )
                assertFalse(session.hasJustFormatter())

                session.editorViewModel.perform(EditorIntent.OpenFile(module.path))
                session.awaitEditing(true)
                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
                settings.perform(SettingsIntent.TogglePlugin(JustPlugin.PLUGIN_ID, false))
                settings.perform(SettingsIntent.Apply)
                session.awaitEditing(false)
                settings.perform(SettingsIntent.TogglePlugin(JustPlugin.PLUGIN_ID, true))
                settings.perform(SettingsIntent.Apply)
                session.awaitEditing(true)

                val index =
                    session.editorViewModel.state.value.tabs.indexOfFirst {
                        it.uri.value ==
                            fileUri(
                                module.path,
                            )
                    }
                assertTrue(index >= 0)
                session.editorViewModel.perform(EditorIntent.CloseTab(index))
                session.awaitEditing(false)
                // Idle release publishes inactive status before restoring the lazy commands.
                withTimeout(5_000) {
                    while (!session.commandService.getCommands().containsAll(commands)) delay(25)
                }
                session.commandService.executeCommand(JustPlugin.COMMAND_INIT)
                session.awaitEditing(true)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun ProjectSession.hasJustFormatter(): Boolean =
        LanguageId.JUST in languageRegistry.formatters.getAllFormatters()

    private suspend fun ProjectSession.awaitEditing(expected: Boolean) {
        withTimeout(10_000) {
            pluginReports.first { status -> status.plugins.single { it.id == JustPlugin.PLUGIN_ID }.active == expected }
            while (hasJustFormatter() != expected) delay(25)
        }
    }
}
