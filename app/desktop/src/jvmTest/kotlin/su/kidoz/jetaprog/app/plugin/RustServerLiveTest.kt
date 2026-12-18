package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.rust.RustPlugin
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

/** Opt-in test requiring Cargo, rustc and rust-analyzer on PATH. */
class RustServerLiveTest {
    @Test
    fun commandsStayIndependentAndWorkspaceMembersShareAnAnalyzer() =
        runBlocking {
            val root = Files.createTempDirectory("rust projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val workspace = root.resolve("engine").apply { mkdir() }
                workspace.resolve("Cargo.toml").writeText(
                    """
                    [workspace]
                    members = ["crates/*"]
                    exclude = ["crates/other"]
                    resolver = "2"
                    """.trimIndent(),
                )
                val first = crate(workspace, "first")
                val second = crate(workspace, "second")
                val other = crate(workspace, "other")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val manifest = first.parentFile.parentFile.resolve("Cargo.toml")
                session.editorViewModel.perform(EditorIntent.OpenFile(manifest.path))
                val registry = session.languageRegistry
                withTimeout(5000) { registry.openDocuments.first { fileUri(manifest.path) in it } }
                val report = session.pluginReports.first()
                assertFalse(report.plugins.single { it.id == RustPlugin.descriptor().id }.active)
                assertTrue(report.servers.isEmpty())
                val output = withTimeout(30_000) { session.commandService.executeCommand("cargo.check").toString() }
                assertTrue("Command SUCCESS" in output && "first" in output && "second" !in output, output)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )

                val shared = session.openSource(first, workspace)
                assertEquals(shared.pid(), session.openSource(second, workspace).pid())
                val separate = session.openSource(other, other.parentFile.parentFile)
                assertNotEquals(shared.pid(), separate.pid())
                assertEquals(
                    2,
                    session.pluginReports
                        .first()
                        .servers.size,
                )
                assertNull(registry.synchronizedServer(serverName(workspace), fileUri(other.path), other.readText()))

                session.closeSource(first)
                delay(1500)
                assertTrue(shared.isAlive)
                session.closeSource(second)
                awaitExit(shared)
                assertTrue(separate.isAlive)
                assertTrue(registry.provideDocumentSymbols("rust", fileUri(other.path)).any { it.name == "other" })
                session.closeSource(other)
                awaitExit(separate)
                withTimeout(5000) {
                    session.pluginReports.first { current ->
                        current.servers.isEmpty() &&
                            current.plugins.none { it.id == RustPlugin.descriptor().id && it.active }
                    }
                }
                assertTrue(fileUri(manifest.path) in registry.openDocuments.value)
                val restarted = session.openSource(first, workspace)
                assertNotEquals(shared.pid(), restarted.pid())
                app.closeProject()
                awaitExit(restarted)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun crate(
        workspace: File,
        name: String,
    ): File {
        val root = workspace.resolve("crates/$name")
        root.resolve("src").mkdirs()
        root.resolve("Cargo.toml").writeText(
            """
            [package]
            name = "$name"
            version = "0.1.0"
            edition = "2021"
            """.trimIndent(),
        )
        return root.resolve("src/lib.rs").apply { writeText("pub fn $name() -> u32 { 42 }\n") }
    }

    private fun serverName(root: File) = "${RustPlugin.DEFAULT_COMMAND} · ${root.path}"

    private suspend fun ProjectSession.openSource(
        file: File,
        root: File,
    ): ProcessHandle {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        val name = serverName(root)
        val uri = fileUri(file.path)
        val report = withTimeout(30_000) { pluginReports.first { it.servers.any { server -> server.name == name } } }
        val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
        println("RUST_SERVER $name pid=${process.pid()}")
        withTimeout(15_000) {
            while (languageRegistry.synchronizedServer(name, uri, file.readText()) == null) delay(50)
            while (languageRegistry.provideDocumentSymbols("rust", uri).none {
                    it.name ==
                        file.parentFile.parentFile.name
                }
            ) {
                delay(100)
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
        println("RUST_SERVER exited pid=${process.pid()}")
    }
}
