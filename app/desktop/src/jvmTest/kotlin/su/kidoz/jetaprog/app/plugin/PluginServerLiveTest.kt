package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Opt-in test against real processes. Requires pyright-langserver and clangd on PATH. */
class PluginServerLiveTest {
    @Test
    fun realServersReleaseOnIdleAndSessionClose() =
        runBlocking {
            val root = Files.createTempDirectory("plugin-servers").toRealPath().toFile()
            val solution = createSolution(root)
            val python = root.resolve("helper.py").apply { writeText("value = 42\n") }
            val c = root.resolve("main.c").apply { writeText("int main(void) { return 0; }\n") }
            val app = JetaProgApplication(mcpPort = 0)
            try {
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val initial = session.pluginReports.first()
                assertEquals(listOf(DotNetPlugin.PLUGIN_ID), initial.plugins.filter { it.active }.map { it.id })
                assertTrue(initial.servers.isEmpty())
                val editor = session.editorViewModel
                editor.perform(EditorIntent.OpenFile(python.path))
                val first = session.awaitProcess("pyright")
                editor.perform(EditorIntent.CloseTab(0))
                delay(1000)
                assertTrue(first.isAlive, "Closing a tab should allow a grace period")
                awaitExit(first)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                editor.perform(EditorIntent.OpenFile(python.path))
                val second = session.awaitProcess("pyright")
                editor.perform(EditorIntent.OpenFile(c.path))
                val clang = session.awaitProcess("clangd")
                assertTrue(second.isAlive && clang.isAlive)
                app.closeProject()
                awaitExit(second)
                awaitExit(clang)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun ProjectSession.awaitProcess(name: String): ProcessHandle {
        val report = withTimeout(45_000) { pluginReports.first { it.servers.any { server -> server.name == name } } }
        val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
        println("PLUGIN_SERVER started $name pid=${process.pid()}")
        return process
    }

    private suspend fun awaitExit(process: ProcessHandle) {
        withTimeout(45_000) { while (process.isAlive) delay(100) }
        println("PLUGIN_SERVER exited pid=${process.pid()}")
    }
}
