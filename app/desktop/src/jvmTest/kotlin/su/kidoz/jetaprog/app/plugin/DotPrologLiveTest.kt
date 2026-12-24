package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.adapter.TextDocumentAdapter
import su.kidoz.jetaprog.app.project.DotPrologTemplate
import su.kidoz.jetaprog.app.project.ProjectConfig
import su.kidoz.jetaprog.app.project.ProjectCreator
import su.kidoz.jetaprog.app.project.ProjectTemplateVersions
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologPlugin
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Opt-in test requiring .NET 10 and the DotProlog SDK, compiler and runtime packages. */
class DotPrologLiveTest {
    @Test
    fun projectCommandsRunOnlyTheSelectedProjectAndReleaseWhenIdle() =
        runBlocking {
            val root = Files.createTempDirectory("DotProlog projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val demo = createProject(root, "Demo")
                val sibling = createProject(root, "Other")
                val solution = root.resolve("App.slnx")
                solution.writeText("""<Solution><Project Path="Demo/Demo.dplproj" /></Solution>""")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                WorkspaceTrust(root.path, { true }).allow()
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val source = demo.resolve("main.pl")
                session.editorViewModel.perform(EditorIntent.OpenFile(source.path))
                withTimeout(10_000) {
                    session.languageRegistry.openDocuments.first { it[fileUri(source.path)] == "dotprolog" }
                }
                val report = session.pluginReports.first()
                assertTrue(report.plugins.none { it.active })

                val commands = session.commandService
                val list = "dotprolog.projects.list"
                val expected =
                    File("Demo", "Demo.dplproj").path + ": DotProlog.Sdk ${ProjectTemplateVersions.DOTPROLOG}"
                assertEquals(expected, commands.executeCommand(list))
                assertFalse(demo.resolve("obj").exists())
                val outside = sibling.resolve("Other.dplproj").path
                assertEquals("Unknown DotProlog project: $outside", commands.executeCommand("dotprolog.run", outside))
                val build = withTimeout(120_000) { commands.executeCommand("dotprolog.build").toString() }
                assertTrue("Command succeeded with exit code 0" in build, build)
                val pluginId = DotPrologPlugin.PLUGIN_ID
                withTimeout(10_000) {
                    session.pluginReports.first { status -> status.plugins.none { it.id == pluginId && it.active } }
                    while (!commands.hasCommand(list)) delay(25)
                }
                val output = withTimeout(60_000) { commands.executeCommand("dotprolog.run").toString() }
                assertTrue("Command succeeded with exit code 0" in output, output)
                assertTrue("Hello from DotProlog!" in output, output)
                assertFalse(sibling.resolve("obj").exists())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "DOTPROLOG_LSP", matches = ".+")
    fun projectLanguageServerAndSourceDebugger(): Unit =
        runBlocking {
            val root = Files.createTempDirectory("Prolog source tools ").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val demo = createProject(root, "Example")
                val project = demo.resolve("Example.dplproj")
                val source = demo.resolve("main.pl")
                val mapping = demo.resolve("items.dplmap")
                mapping.writeText(":- clr_record(item, 'Demo.Item', item, [field('Price', int32)]).")
                WorkspaceTrust(demo.path, { true }).allow()
                app.openProject(project.path)
                val session = assertNotNull(app.session.value)
                val registry = session.languageRegistry
                for ((file, symbol) in listOf(source to "main", mapping to "item")) {
                    println("Opening ${file.name} for language services")
                    session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
                    val uri = fileUri(file.path)
                    withTimeout(20_000) {
                        while (registry.provideDocumentSymbols("dotprolog", uri).none { it.name.startsWith(symbol) }) {
                            delay(100)
                        }
                    }
                }
                assertEquals(
                    1,
                    session.pluginReports
                        .first()
                        .servers
                        .count { it.name.startsWith("dotprolog-lsp") },
                )
                session.editorViewModel.perform(EditorIntent.OpenFile(source.path))
                val doc = TextDocumentAdapter(session.editorViewModel.state.value)
                val uri = fileUri(source.path)
                val text = source.readText()
                val position = TextPosition(2, 10)
                assertNotNull(registry.provideHover(doc, position))
                val trigger = CompletionContext(CompletionTriggerKind.Invoked)
                assertTrue(
                    registry.provideCompletions(doc, position, trigger).items.any { it.label.startsWith("write") },
                )
                assertNotNull(registry.renameProvider("dotprolog", uri, text))
                val invalid = CompletableDeferred<Unit>()
                val listener =
                    registry.onDiagnostics { _, path, diagnostics ->
                        if (path == uri && diagnostics.isNotEmpty()) invalid.complete(Unit)
                    }
                try {
                    registry.notifyDocumentChanged(uri, "dotprolog", "broken(.")
                    withTimeout(5_000) { invalid.await() }
                } finally {
                    listener.dispose()
                    registry.notifyDocumentChanged(uri, "dotprolog", text)
                }
                session.commandService.executeCommand("dotprolog.runFile")
                val tab =
                    withTimeout(10_000) {
                        session.terminalViewModel.state
                            .first { it.activeTab?.isRunning == false }
                            .activeTab
                    }
                assertTrue(assertNotNull(tab).lines.any { "Hello from DotProlog!" in it }, tab.toString())
                val terminal = session.terminalViewModel
                session.commandService.executeCommand("dotprolog.consult")
                withTimeout(10_000) {
                    val prompt =
                        terminal.state.first { state ->
                            state.activeTab?.lines?.any { "?-" in it } == true
                        }
                    assertTrue(
                        prompt.activeTab
                            ?.lines
                            .orEmpty()
                            .none { "Hello from DotProlog!" in it },
                    )
                    terminal.dispatch(TerminalIntent.SendInput("main.\r"))
                    terminal.state.first { state ->
                        state.activeTab?.lines?.any { "Hello from DotProlog!" in it } ==
                            true
                    }
                    terminal.dispatch(TerminalIntent.SendInput(":quit\r"))
                }
                val model = session.debugViewModel
                model.perform(DebugIntent.ToggleBreakpoint(source.path, 3))
                session.commandService.executeCommand("dotprolog.debugProject")
                val debug =
                    withTimeout(15_000) {
                        model.debugService.sessions
                            .first { it.isNotEmpty() }
                            .values
                            .single()
                    }
                withTimeout(10_000) {
                    debug.state.first { it == DebugState.PAUSED }
                    debug.stackFrames.first { it.any { frame -> frame.source?.path == source.path } }
                    debug.continueExecution().getOrThrow()
                    debug.state.first { it == DebugState.STOPPED }
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "DOTPROLOG_LSP", matches = ".+")
    fun looseFileServerWaitsForTrustRestartsAndExitsWhenIdle() =
        runBlocking {
            val root = Files.createTempDirectory("Prolog loose ").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val source = root.resolve("facts.pl").apply { writeText("item(book).") }
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val registry = session.languageRegistry
                session.editorViewModel.perform(EditorIntent.OpenFile(source.path))
                val trust = withTimeout(5_000) { app.gradleApprovals.requests.first { it != null } }
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                assertNotNull(trust).allow()
                val name = "dotprolog-lsp · ${root.path}"

                suspend fun server(previous: Long? = null): ProcessHandle =
                    withTimeout(15_000) {
                        val report =
                            session.pluginReports.first {
                                it.servers.any { server -> server.name == name && server.pid != previous }
                            }
                        val uri = fileUri(source.path)
                        while (registry.synchronizedServer(name, uri, source.readText()) == null) delay(50)
                        ProcessHandle.of(report.servers.single { it.name == name }.pid).orElseThrow()
                    }
                val first = server()
                session.commandService.executeCommand("dotprolog.restartServer")
                val second = server(first.pid())
                session.editorViewModel.perform(EditorIntent.CloseTab(0))
                withTimeout(10_000) {
                    while (first.isAlive || second.isAlive) delay(50)
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun createProject(
        root: File,
        name: String,
    ): File {
        val config = ProjectConfig(name, root.path, DotPrologTemplate, name, initGit = false)
        val creator = ProjectCreator(JvmFileSystem(), JvmProcessExecutor())
        return File(creator.createProject(config).getOrThrow())
    }
}
