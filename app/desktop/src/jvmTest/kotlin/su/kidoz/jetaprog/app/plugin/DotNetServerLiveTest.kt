package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt-in test requiring the .NET 10 SDK or newer and roslyn-language-server on PATH. */
class DotNetServerLiveTest {
    @Test
    fun onlyTrustedSourcesNeedRoslyn() =
        runBlocking {
            val root = Files.createTempDirectory("selected solution").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val folder = root.resolve("App").apply { mkdir() }
                val project = folder.resolve("App.csproj")
                project.writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>""",
                )
                val solution = root.resolve("App.slnx")
                solution.writeText("""<Solution><Project Path="App/App.csproj"/></Solution>""")
                val source = folder.resolve("Thing.cs").apply { writeText("public class Thing {}") }
                val outside = root.resolve("Outside.cs").apply { writeText("public class Outside {}") }
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                assertEquals(
                    project.path,
                    session.dotNet.state.value.targets
                        .single()
                        .path,
                )
                assertTrue(
                    session.pluginReports
                        .first()
                        .plugins
                        .none { it.active },
                )
                assertFalse(session.dotNet.state.value.evaluated)
                session.openFile(project)
                assertTrue(
                    session.pluginReports
                        .first()
                        .plugins
                        .none { it.active },
                )
                val info = session.commandService.executeCommand("dotnet.info").toString()
                assertTrue(".NET SDK" in info, info)
                session.awaitRelease()
                session.openFile(source)
                withTimeout(10_000) {
                    session.pluginReports.first { report ->
                        report.plugins.any {
                            it.active &&
                                it.id == DotNetPlugin.PLUGIN_ID
                        }
                    }
                }
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                session.closeFile(source)
                session.awaitRelease()

                session.dotNet.dispatch(DotNetIntent.Sync)
                val request =
                    withTimeout(10_000) {
                        app.gradleApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertTrue(root.path in request.message)
                request.allow()
                val model = withTimeout(60_000) { session.dotNet.state.first { it.evaluated || it.problem != null } }
                assertNull(model.problem)
                assertTrue(
                    session.pluginReports
                        .first()
                        .plugins
                        .none { it.active },
                )
                val output = withTimeout(60_000) { session.commandService.executeCommand("dotnet.build").toString() }
                assertTrue("Command succeeded with exit code 0" in output, output)
                assertTrue(
                    session.pluginReports
                        .first()
                        .servers
                        .isEmpty(),
                )
                session.openFile(outside)
                session.openFile(source)
                val first = session.awaitRoslyn(source)
                val registry = session.languageRegistry
                assertNull(registry.synchronizedServer(ROSLYN, fileUri(outside.path), outside.readText()))
                session.closeFile(source)
                withTimeout(15_000) { while (first.isAlive) delay(50) }
                session.openFile(source)
                val restarted = session.awaitRoslyn(source)
                app.closeProject()
                withTimeout(15_000) { while (restarted.isAlive) delay(50) }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun ProjectSession.openFile(file: File) {
        editorViewModel.perform(EditorIntent.OpenFile(file.path))
        withTimeout(10_000) { languageRegistry.openDocuments.first { fileUri(file.path) in it } }
    }

    private suspend fun ProjectSession.closeFile(file: File) {
        val uri = fileUri(file.path)
        val index =
            editorViewModel.state.value.tabs
                .indexOfFirst { it.uri.value == uri }
        assertTrue(index >= 0)
        editorViewModel.perform(EditorIntent.CloseTab(index))
        withTimeout(10_000) { languageRegistry.openDocuments.first { uri !in it } }
    }

    private suspend fun ProjectSession.awaitRelease() {
        withTimeout(10_000) {
            pluginReports.first { report -> report.plugins.none { it.active } }
            while (!commandService.hasCommand("dotnet.info")) delay(25)
        }
    }

    private suspend fun ProjectSession.awaitRoslyn(file: File): ProcessHandle =
        withTimeout(45_000) {
            val report = pluginReports.first { status -> status.servers.any { it.name == ROSLYN } }
            val process = ProcessHandle.of(report.servers.single { it.name == ROSLYN }.pid).orElseThrow()
            val uri = fileUri(file.path)
            while (languageRegistry.synchronizedServer(ROSLYN, uri, file.readText()) == null) delay(50)
            while (languageRegistry.provideDocumentSymbols("csharp", uri).none { it.name == "Thing" }) delay(150)
            process
        }

    private companion object {
        const val ROSLYN = "roslyn-language-server"
    }
}
