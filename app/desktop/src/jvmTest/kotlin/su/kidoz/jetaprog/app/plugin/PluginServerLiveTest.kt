package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.model.SettingField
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

/** Opt-in test against real processes. Requires pyright-langserver, Python with venv and clangd on PATH. */
class PluginServerLiveTest {
    @Test
    fun twoPythonEnvironmentsUnloadAndRestartIndependently() =
        runBlocking {
            val root = Files.createTempDirectory("python-owners").toRealPath().toFile()
            val solution = createSolution(root)
            val app = JetaProgApplication(mcpPort = 0)
            try {
                fun project(name: String): File {
                    val directory = root.resolve(name).apply { mkdir() }
                    directory.resolve("pyproject.toml").writeText("[project]\nname = '$name'\n")
                    val python = if (File.separatorChar == '\\') "python" else "python3"
                    val venv =
                        ProcessBuilder(python, "-m", "venv", "--without-pip", ".venv")
                            .directory(directory)
                            .inheritIO()
                            .start()
                    assertEquals(0, venv.waitFor())
                    return directory.resolve("main.py").apply {
                        writeText(
                            "value = 42\ndef run(): pass\ndef twice(): run(); run()\n" +
                                "class Account: pass\nclass Serializer:\n    class Meta:\n        model = Account\n",
                        )
                    }
                }
                val a = project("alpha")
                val b = project("beta")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                // Only this generated fixture needs permission to start its test server.
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val editor = session.editorViewModel
                val registry = session.languageRegistry
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                editor.perform(EditorIntent.OpenFile(a.path))
                val first = session.awaitProcess("pyright · ${a.parent}")
                editor.perform(EditorIntent.OpenFile(b.path))
                val other = session.awaitProcess("pyright · ${b.parent}")
                assertNotEquals(first.pid(), other.pid())
                for (file in listOf(a, b)) {
                    val name = "pyright · ${file.parent}"
                    val server = assertNotNull(registry.synchronizedServer(name, fileUri(file.path), file.readText()))
                    val interpreter = server.config.settings?.get("python") as Map<*, *>
                    assertTrue(
                        File(
                            interpreter["pythonPath"].toString(),
                        ).toPath().startsWith(file.parentFile.resolve(".venv").toPath()),
                    )
                }
                val model = assertNotNull(session.navigationService.getDefinition(a.path, TextPosition(6, 18)))
                assertEquals(a.path, model.filePath)
                assertEquals(TextPosition(3, 6), model.position)
                assertFalse(model.approximate)
                val calls = assertNotNull(session.navigationService.getCallHierarchy(a.path, TextPosition(1, 5)))
                assertFalse(calls.approximate)
                assertEquals(
                    2,
                    calls.children
                        .single()
                        .callSites.size,
                )
                assertNull(registry.synchronizedServer("pyright · ${a.parent}", fileUri(b.path), b.readText()))
                editor.perform(EditorIntent.CloseTab(0))
                withTimeout(15_000) { awaitExit(first) }
                assertTrue(other.isAlive)
                assertEquals(
                    listOf(other.pid()),
                    session.pluginReports
                        .first()
                        .servers
                        .map { it.pid },
                )
                assertTrue(registry.provideDocumentSymbols("python", fileUri(b.path)).isNotEmpty())
                editor.perform(EditorIntent.OpenFile(a.path))
                val restarted = session.awaitProcess("pyright · ${a.parent}")
                assertNotEquals(first.pid(), restarted.pid())
                assertTrue(other.isAlive)
                app.closeProject()
                awaitExit(restarted)
                awaitExit(other)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun workspacePolicyCanReleaseAnAlreadyIdlePythonServerAndTools() =
        runBlocking {
            val root = Files.createTempDirectory("plugin-policy").toRealPath().toFile()
            val solution = createSolution(root)
            val python = root.resolve("helper.py").apply { writeText("value = 42\n") }
            val scope = SettingsScope.WORKSPACE
            val policy = PerformanceSettings(pluginIdleSeconds = 0)
            JvmSettingsStorage().save(scope, AllSettings(performance = policy), root.path).getOrThrow()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                // Only this generated fixture needs permission to start its test server.
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                session.editorViewModel.perform(EditorIntent.OpenFile(python.path))
                val process = session.awaitProcess("pyright · ${root.path}")
                withContext(Dispatchers.Main) { session.focusPython(python.path) }
                session.editorViewModel.perform(EditorIntent.CloseTab(0))
                withContext(Dispatchers.Main) { session.focusPython(null) }
                withTimeout(5000) {
                    session.pluginReports.first { report ->
                        report.plugins.any { it.id == PYTHON_ID && it.active && "Kept loaded" in it.detail }
                    }
                }
                assertTrue(process.isAlive)
                assertNotNull(session.pythonTools.value)

                val vm = app.settingsViewModel
                vm.perform(SettingsIntent.SetScope(scope))
                vm.perform(SettingsIntent.SetPerformance(SettingField.PLUGIN_IDLE, policy.copy(pluginIdleSeconds = 1)))
                vm.perform(SettingsIntent.Apply)
                withTimeout(15_000) {
                    awaitExit(process)
                    session.pythonTools.first { it == null }
                }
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

    @Test
    fun realServersReleaseOnIdleAndSessionClose() =
        runBlocking {
            val root = Files.createTempDirectory("plugin-servers").toRealPath().toFile()
            val solution = createSolution(root)
            val python = root.resolve("helper.py").apply { writeText("value = 42\n") }
            val c = root.resolve("main.c").apply { writeText("int main(void) { return 0; }\n") }
            val app = JetaProgApplication(mcpPort = 0)
            try {
                // Only this generated fixture needs permission to start its test server.
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val initial = session.pluginReports.first()
                assertTrue(initial.plugins.none { it.active })
                assertTrue(initial.servers.isEmpty())
                val editor = session.editorViewModel
                editor.perform(EditorIntent.OpenFile(python.path))
                val first = session.awaitProcess("pyright · ${root.path}")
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
                val second = session.awaitProcess("pyright · ${root.path}")
                editor.perform(EditorIntent.OpenFile(c.path))
                val clang = session.awaitProcess("clangd · ${root.path}")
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
