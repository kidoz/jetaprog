package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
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
    fun onlyCommandsNeedDotPrologAndOnlyTheSelectedProjectRuns() =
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
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val source = demo.resolve("main.pl")
                session.editorViewModel.perform(EditorIntent.OpenFile(source.path))
                withTimeout(10_000) {
                    session.languageRegistry.openDocuments.first { it[fileUri(source.path)] == "dotprolog" }
                }
                val report = session.pluginReports.first()
                assertEquals(listOf(DotNetPlugin.PLUGIN_ID), report.plugins.filter { it.active }.map { it.id })

                val commands = session.commandService
                val list = "dotprolog.projects.list"
                val expected = File("Demo", "Demo.dplproj").path + ": DotProlog.Sdk 0.16.1"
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
                assertTrue("Demo-ready" in output, output)
                assertFalse(sibling.resolve("obj").exists())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private fun createProject(
        root: File,
        name: String,
    ): File {
        val folder = root.resolve(name).apply { mkdir() }
        val project =
            """
            <Project Sdk="Microsoft.NET.Sdk">
              <Sdk Name="DotProlog.Sdk" Version="0.16.1" />
              <PropertyGroup><TargetFramework>net10.0</TargetFramework><OutputType>Exe</OutputType></PropertyGroup>
              <ItemGroup>
                <PackageReference Include="DotProlog.Runtime" Version="0.16.1" />
                <PackageReference Include="DotProlog.Compiler" Version="0.16.1" />
              </ItemGroup>
            </Project>
            """.trimIndent()
        folder.resolve("$name.dplproj").writeText(project)
        folder.resolve("main.pl").writeText(":- initialization(main).\nmain :- write('$name-ready'), nl.\n")
        return folder
    }
}
