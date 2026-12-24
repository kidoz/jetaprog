package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.app.project.ProjectConfig
import su.kidoz.jetaprog.app.project.ProjectCreator
import su.kidoz.jetaprog.app.project.RustCargoTemplate
import su.kidoz.jetaprog.build.cargo.CargoMetadata
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.discovery.configurations
import su.kidoz.jetaprog.configuration.execution.CompilerDiagnostic
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.configuration.execution.ExecutionOutput
import su.kidoz.jetaprog.configuration.execution.ExecutionResult
import su.kidoz.jetaprog.configuration.execution.prepareCargoDebug
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.dap.service.DotNetBreakpoints
import su.kidoz.jetaprog.dap.service.UserBreakpoint
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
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
import kotlin.test.assertIs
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
                WorkspaceTrust(root.path, { true }).allow()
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

                val imported = session.commandService.executeCommand("cargo.refresh").toString()
                assertTrue("first" in imported && "second" in imported && "other" !in imported, imported)
                val targets = session.configurationViewModel.state.value.configurations
                assertTrue(targets.any { (it.settings as? ConfigurationSettings.CargoBuild)?.packageName == "second" })
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )

                val added = session.commandService.executeCommand("cargo.add", "second").toString()
                assertTrue("Command SUCCESS" in added && "../second" in manifest.readText(), added)
                val removed = session.commandService.executeCommand("cargo.remove", "second").toString()
                assertTrue("Command SUCCESS" in removed && "../second" !in manifest.readText(), removed)

                val snapshot = SnapshotTextDocument.of(first.path, LanguageId.RUST, "fn demo(){let x=2;}")
                val edits = registry.provideFormatting(snapshot, FormattingOptions())
                assertTrue(edits.single().newText.contains("let x = 2;"))
                assertTrue("demo" !in first.readText())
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

    @Test
    fun trustedWorkspaceImportsAndPublishesChecksWithoutOpeningRustSource() =
        runBlocking {
            val root = Files.createTempDirectory("rust auto import ").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                root.resolve("Cargo.toml").writeText("[workspace]\nmembers = [\"crates/*\"]\nresolver = \"2\"\n")
                val source = crate(root, "first")
                crate(root, "second")
                WorkspaceTrust(root.path, { true }).allow()
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val state =
                    withTimeout(15_000) {
                        session.configurationViewModel.state.first { state ->
                            state.configurations.any { it.name == "second Check" }
                        }
                    }
                assertTrue(
                    state.configurations.any { (it.settings as? ConfigurationSettings.CargoBuild)?.workspace == true },
                )
                assertFalse(
                    session.pluginReports
                        .first()
                        .plugins
                        .single { it.id == RustPlugin.descriptor().id }
                        .active,
                )
                for (command in listOf("fmt", "fmtCheck", "tree", "fetch", "test", "doc")) {
                    val output =
                        withTimeout(30_000) { session.commandService.executeCommand("cargo.$command").toString() }
                    assertTrue("Command SUCCESS" in output, output)
                }
                val diagnostic = CompletableDeferred<String>()
                val registration =
                    session.languageRegistry.onDiagnostics { origin, uri, items ->
                        if (origin == "build" && uri == fileUri(source.path) && items.isNotEmpty()) {
                            diagnostic.complete(items.first().message)
                        }
                    }
                try {
                    source.writeText("pub fn broken() -> u32 { false }\n")
                    val output = session.commandService.executeCommand("cargo.check").toString()
                    assertTrue("Command FAILED" in output, output)
                    assertTrue("E0308" in withTimeout(5000) { diagnostic.await() })
                    assertTrue(
                        session.pluginReports
                            .first()
                            .servers
                            .isEmpty(),
                    )
                } finally {
                    registration.dispose()
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun generatedProjectRunsTestsDebugsAndReportsCompilerErrors() =
        runBlocking {
            val root = Files.createTempDirectory("cargo build ").toRealPath().toFile()
            val executor = JvmProcessExecutor()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val problems = mutableListOf<CompilerDiagnostic>()
            val runner = ExecutionOrchestrator(executor, scope, onBuildDiagnostic = { problems.add(it) })
            try {
                val config =
                    ProjectConfig(
                        name = "demo-app",
                        location = root.path,
                        template = RustCargoTemplate,
                        packageName = "",
                        initGit = false,
                        createReadme = false,
                    )
                val project = File(ProjectCreator(JvmFileSystem(), executor).createProject(config).getOrThrow())
                val source = project.resolve("src/main.rs")
                val tests = project.resolve("tests").apply { mkdir() }
                tests.resolve("smoke.rs").writeText("#[test]\nfn smoke() { assert_eq!(2 + 2, 4); }\n")
                project
                    .resolve("examples")
                    .apply { mkdir() }
                    .resolve("hello.rs")
                    .writeText("fn main() {}\n")
                project
                    .resolve(
                        "Cargo.toml",
                    ).appendText(
                        "\n[features]\nextra = []\n[[example]]\nname = \"hello\"\nrequired-features = [\"extra\"]\n",
                    )
                val targets = CargoMetadata.load(executor, project.path).configurations(root.path)

                suspend fun execute(
                    name: String,
                    success: Boolean = true,
                ): List<String> {
                    val lines = mutableListOf<String>()
                    val job =
                        runner.execute(targets.single { it.name.endsWith(name) }, root.path) {
                            if (it is ExecutionOutput.Stdout) lines.add(it.line)
                            if (it is ExecutionOutput.Stderr) lines.add(it.line)
                        }
                    val result = withTimeout(60_000) { job.result.filterNotNull().first() }
                    assertEquals(success, result is ExecutionResult.Success, "$result $lines")
                    return lines
                }
                assertTrue(execute("demo-app Run").contains("Hello, demo-app!"))
                execute("demo-app Check")
                execute("Example hello")
                assertTrue(execute("Test smoke").any { "test smoke ... ok" in it })
                execute("Clippy")
                val test = targets.single { it.name.endsWith("Test smoke") }
                val harness = executor.prepareCargoDebug(test.settings, root.path).getOrThrow()
                assertTrue(File(harness.executablePath).isFile)
                val binary = targets.single { it.name.endsWith("demo-app Run") }
                val settings = assertIs<ConfigurationSettings.CargoRun>(binary.settings)
                val custom = settings.copy(environment = mapOf("CARGO_TARGET_DIR" to root.resolve("custom path").path))
                val prepared = executor.prepareCargoDebug(custom, root.path).getOrThrow()
                assertTrue("custom path" in prepared.executablePath && File(prepared.executablePath).isFile)
                if (CommandResolver.find("lldb-dap") != null) {
                    debugBinary(scope, binary.copy(settings = custom), root, source)
                }
                source.writeText("fn main() { let n: u32 = false; }\n")
                execute("demo-app Build", success = false)
                assertTrue(
                    problems.any { it.filePath == source.path && it.line == 1 && "E0308" in it.message },
                    problems.toString(),
                )
            } finally {
                runner.dispose()
                scope.cancel()
                root.deleteRecursively()
            }
        }

    private suspend fun debugBinary(
        scope: CoroutineScope,
        binary: RunConfiguration,
        root: File,
        source: File,
    ) {
        val service =
            DebugService(
                JvmProcessExecutor(),
                scope,
                dotNetBreakpoints = { DotNetBreakpoints(listOf(UserBreakpoint(source.path, 2))) },
            )
        try {
            withTimeout(30_000) {
                val session = service.startDebugSession(binary, root.path).getOrThrow()
                val state = session.state.first { it == DebugState.PAUSED || it == DebugState.STOPPED }
                assertEquals(DebugState.PAUSED, state, session.output.value.toString())
                println("RUST_DEBUG paused at ${source.path}:2")
                session.continueExecution().getOrThrow()
                session.state.first { it == DebugState.STOPPED }
            }
        } finally {
            service.stopAllSessions()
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
