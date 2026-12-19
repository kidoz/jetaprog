package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.meson.MesonPlugin
import su.kidoz.jetaprog.plugins.vala.ValaPlugin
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

/** Opt-in test requiring Meson, Ninja, C, Vala and vala-language-server. */
class ValaServerLiveTest {
    @Test
    fun mesonCommandsStayIndependentAndEachValaProjectOwnsItsServer() =
        runBlocking {
            val root = Files.createTempDirectory("vala projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val native = root.resolve("native").apply { mkdir() }
                native.resolve("main.c").writeText("int main(void) { return 0; }")
                native.resolve("meson.build").writeText("project('native', 'c')\nexecutable('native', 'main.c')\n")
                val first = project(root, "first")
                val second = project(root, "second")
                val bindings = first.parentFile.resolve("sample.vapi")
                bindings.writeText("namespace Sample { public void print_message (); }\n")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                session.openBuild(native)
                assertFalse(
                    session.pluginReports
                        .first()
                        .plugins
                        .single { it.id == MesonPlugin.PLUGIN_ID }
                        .active,
                )
                session.runBuild("meson.setup")
                session.runBuild("meson.compile")
                assertTrue(native.resolve("builddir/compile_commands.json").isFile)
                session.openBuild(first.parentFile)
                session.runBuild("meson.setup")
                session.runBuild("vala.build")
                session.runBuild("vala.test")
                val report = session.pluginReports.first()
                assertFalse(report.plugins.single { it.id == ValaPlugin.PLUGIN_ID }.active)
                assertTrue(report.servers.isEmpty())

                val shared = session.openSource(first)
                assertEquals(shared.pid(), session.openSource(bindings).pid())
                val other = session.openSource(second)
                assertNotEquals(shared.pid(), other.pid())
                assertNull(
                    session.languageRegistry.synchronizedServer(
                        serverName(first),
                        fileUri(second.path),
                        second.readText(),
                    ),
                )
                session.closeSource(first)
                delay(1500)
                assertTrue(shared.isAlive)
                session.closeSource(bindings)
                awaitExit(shared)
                assertTrue(other.isAlive)
                session.closeSource(second)
                awaitExit(other)
                withTimeout(5000) {
                    session.pluginReports.first { current ->
                        current.servers.isEmpty() && current.plugins.none { it.id == ValaPlugin.PLUGIN_ID && it.active }
                    }
                }
                val restarted = session.openSource(first)
                assertNotEquals(shared.pid(), restarted.pid())
                app.closeProject()
                awaitExit(restarted)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun project(
        root: File,
        name: String,
    ): File {
        val folder = root.resolve(name).apply { mkdir() }
        folder.resolve("meson.build").writeText(
            """
            project('$name', 'vala', 'c')
            app = executable('$name', 'main.vala', dependencies: [dependency('glib-2.0'), dependency('gobject-2.0')])
            test('$name', app)
            """.trimIndent(),
        )
        return folder.resolve("main.vala").apply { writeText("int main () { return 0; }\n") }
    }

    private suspend fun ProjectSession.openBuild(folder: File) {
        val file = folder.resolve("meson.build")
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        withTimeout(5000) { languageRegistry.openDocuments.first { fileUri(file.path) in it } }
    }

    private suspend fun ProjectSession.runBuild(id: String) {
        val result = withTimeout(60_000) { commandService.executeCommand(id).toString() }
        assertTrue("Build SUCCESS" in result, result)
    }

    private fun serverName(file: File) = "${ValaPlugin.DEFAULT_COMMAND} · ${file.parent}"

    private suspend fun ProjectSession.openSource(file: File): ProcessHandle {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        val name = serverName(file)
        val uri = fileUri(file.path)
        val report = withTimeout(30_000) { pluginReports.first { it.servers.any { server -> server.name == name } } }
        val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
        println("VALA_SERVER $name pid=${process.pid()}")
        withTimeout(15_000) {
            while (languageRegistry.synchronizedServer(name, uri, file.readText()) == null) delay(50)
            if (file.extension == "vala") {
                while (languageRegistry.provideDocumentSymbols("vala", uri).none { it.name == "main" }) delay(100)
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
        println("VALA_SERVER exited pid=${process.pid()}")
    }
}
