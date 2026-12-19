package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.go.GoPlugin
import su.kidoz.jetaprog.plugins.support.formatters.FormattingResult
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt-in test requiring Go and gopls on PATH. */
class GoServerLiveTest {
    @Test
    fun commandsStayIndependentAndWorkspaceMembersShareGopls() =
        runBlocking {
            val root = Files.createTempDirectory("go projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val workspace = root.resolve("engine").apply { mkdir() }
                val work = workspace.resolve("go.work")
                work.writeText(
                    """
                    go 1.22
                    use (
                        ./first
                        ./second
                    )
                    """.trimIndent(),
                )
                val first = module(workspace, "first")
                val second = module(workspace, "second")
                val other = module(workspace, "other")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val manifest = first.parentFile.resolve("go.mod")
                val registry = session.languageRegistry
                for (file in listOf(work, manifest)) {
                    session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
                    withTimeout(5000) { registry.openDocuments.first { fileUri(file.path) in it } }
                    val report = session.pluginReports.first()
                    assertFalse(report.plugins.single { it.id == GoPlugin.PLUGIN_ID }.active)
                    assertTrue(report.servers.isEmpty())
                }
                session.checkPackage("first")
                val sync = withTimeout(30_000) { session.commandService.executeCommand("go.work.sync").toString() }
                assertTrue("SUCCESS" in sync, sync)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )

                val shared = session.openSource(first, workspace)
                assertEquals(shared.pid(), session.openSource(second, workspace).pid())
                val independent = session.openSource(other, other.parentFile)
                session.checkPackage("other")
                val formatter = assertNotNull(registry.formatters.getAllFormatters()[LanguageId.GO])
                val result =
                    formatter.formatDocument(
                        "package other\nfunc answer() int{return 42}",
                        FormattingOptions(documentUri = fileUri(other.path)),
                    )
                assertTrue(
                    "func answer() int { return 42 }" in assertIs<FormattingResult.Success>(result).formattedText,
                )
                assertNotEquals(shared.pid(), independent.pid())
                assertEquals(
                    2,
                    session.pluginReports
                        .first()
                        .servers.size,
                )
                assertNull(registry.synchronizedServer(serverName(workspace), fileUri(other.path), other.readText()))

                val original = work.readText()
                work.writeText(original + "\nuse ./other\n")
                awaitExit(independent)
                assertEquals(shared.pid(), session.openSource(other, workspace).pid())
                work.writeText(original)
                val separate = session.openSource(other, other.parentFile)
                assertNotEquals(shared.pid(), separate.pid())
                session.closeSource(first)
                delay(1500)
                assertTrue(shared.isAlive)
                session.closeSource(second)
                awaitExit(shared)
                assertTrue(separate.isAlive)
                assertTrue(registry.provideDocumentSymbols("go", fileUri(other.path)).any { it.name == "other" })
                session.closeSource(other)
                awaitExit(separate)
                withTimeout(5000) {
                    session.pluginReports.first { current ->
                        current.servers.isEmpty() &&
                            current.plugins.none { it.id == GoPlugin.PLUGIN_ID && it.active }
                    }
                }
                assertTrue(fileUri(manifest.path) in registry.openDocuments.value)
                assertFalse(LanguageId.GO in registry.formatters.getAllFormatters())
                val restarted = session.openSource(first, workspace)
                assertNotEquals(shared.pid(), restarted.pid())
                app.closeProject()
                awaitExit(restarted)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun ProjectSession.checkPackage(name: String) {
        val output = withTimeout(30_000) { commandService.executeCommand("go.list").toString() }
        assertTrue("SUCCESS" in output && "example.com/$name" in output, output)
    }

    private fun module(
        workspace: File,
        name: String,
    ): File {
        val root = workspace.resolve(name).apply { mkdir() }
        root.resolve("go.mod").writeText("module example.com/$name\n\ngo 1.22\n")
        return root.resolve("main.go").apply { writeText("package $name\n\nfunc $name() int { return 42 }\n") }
    }

    private fun serverName(root: File) = "${GoPlugin.LANGUAGE_SERVER_NAME} · ${root.path}"

    private suspend fun ProjectSession.openSource(
        file: File,
        root: File,
    ): ProcessHandle {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        val name = serverName(root)
        val uri = fileUri(file.path)
        val report = withTimeout(30_000) { pluginReports.first { it.servers.any { server -> server.name == name } } }
        val process = ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
        println("GO_SERVER $name pid=${process.pid()}")
        withTimeout(15_000) {
            while (languageRegistry.synchronizedServer(name, uri, file.readText()) == null) delay(50)
            val symbol = file.parentFile.name
            while (languageRegistry.provideDocumentSymbols("go", uri).none { it.name == symbol }) delay(100)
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
        println("GO_SERVER exited pid=${process.pid()}")
    }
}
