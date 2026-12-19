package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.java.JavaPlugin
import su.kidoz.jetaprog.plugins.kotlin.KotlinPlugin
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt-in test requiring jdtls and kotlin-language-server. */
class JvmServerLiveTest {
    @Test
    fun openSourcesShareServersOnlyWithinTheirBuildAndLanguage() =
        runBlocking {
            val root = Files.createTempDirectory("jvm projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val first = build(root, "first")
                val second = build(root, "second")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )

                val java = session.openSource(first, "Alpha.java")
                assertEquals(java.pid(), session.openSource(first, "Beta.java").pid())
                val sibling = session.openSource(second, "Alpha.java")
                assertNotEquals(java.pid(), sibling.pid())
                val other = second.resolve("Alpha.java")
                assertNull(
                    session.languageRegistry.synchronizedServer(
                        serverName(first, "java"),
                        fileUri(other.path),
                        other.readText(),
                    ),
                )
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                session.closeSource(first.resolve("Alpha.java"))
                session.closeSource(first.resolve("Beta.java"))
                awaitExit(java)
                assertTrue(sibling.isAlive)

                val kotlin = session.openSource(first, "Sample.kt")
                assertTrue(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.SetScope(SettingsScope.WORKSPACE))
                settings.perform(SettingsIntent.TogglePlugin(KotlinPlugin.PLUGIN_ID, false))
                settings.perform(SettingsIntent.Apply)
                awaitExit(kotlin)
                assertFalse(session.embeddedServerRegistry.hasFactory("kotlin"))
                assertFalse(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                assertTrue(sibling.isAlive)
                settings.perform(SettingsIntent.TogglePlugin(KotlinPlugin.PLUGIN_ID, true))
                settings.perform(SettingsIntent.Apply)
                val restarted = session.awaitServer(first, "Sample.kt")
                assertNotEquals(kotlin.pid(), restarted.pid())
                assertTrue(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                session.closeSource(first.resolve("Sample.kt"))
                awaitExit(restarted)
                assertFalse(session.embeddedServerRegistry.hasActiveServer("kotlin"))
                app.closeProject()
                awaitExit(sibling)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun build(
        root: File,
        name: String,
    ): File =
        root.resolve(name).apply {
            mkdir()
            resolve("settings.gradle").writeText("rootProject.name = '$name'")
            resolve("Alpha.java").writeText("public class Alpha {}")
            resolve("Beta.java").writeText("public class Beta {}")
            resolve("Sample.kt").writeText("class Sample")
        }

    private fun serverName(
        root: File,
        language: String,
    ): String {
        val server =
            if (language ==
                "java"
            ) {
                JavaPlugin.LANGUAGE_SERVER_NAME
            } else {
                KotlinPlugin.DEFAULT_KOTLIN_LSP_COMMAND
            }
        return "$server · ${root.path}"
    }

    private suspend fun ProjectSession.openSource(
        root: File,
        name: String,
    ): ProcessHandle {
        editorViewModel.perform(EditorIntent.OpenFile(root.resolve(name).path))
        return awaitServer(root, name)
    }

    private suspend fun ProjectSession.awaitServer(
        root: File,
        name: String,
    ): ProcessHandle {
        val file = root.resolve(name)
        val language = if (file.extension == "java") "java" else "kotlin"
        val serverName = serverName(root, language)
        val uri = fileUri(file.path)
        val report =
            withTimeout(60_000) {
                pluginReports.first {
                    it.servers.any { server ->
                        server.name == serverName
                    }
                }
            }
        val process = ProcessHandle.of(report.servers.single { it.name == serverName }.pid).orElseThrow()
        println("JVM_SERVER $serverName pid=${process.pid()}")
        withTimeout(45_000) {
            while (languageRegistry.synchronizedServer(serverName, uri, file.readText()) == null) delay(50)
            while (languageRegistry
                    .provideDocumentSymbols(
                        language,
                        uri,
                    ).none { it.name == file.nameWithoutExtension }
            ) {
                delay(150)
            }
        }
        return process
    }

    private suspend fun ProjectSession.closeSource(file: File) {
        val uri = fileUri(file.path)
        val index =
            editorViewModel.state.value.tabs
                .indexOfFirst { it.uri.value == uri }
        editorViewModel.perform(EditorIntent.CloseTab(index))
        withTimeout(5000) { languageRegistry.openDocuments.first { uri !in it } }
    }

    private suspend fun awaitExit(process: ProcessHandle) {
        withTimeout(15_000) { while (process.isAlive) delay(100) }
        println("JVM_SERVER exited pid=${process.pid()}")
    }
}
