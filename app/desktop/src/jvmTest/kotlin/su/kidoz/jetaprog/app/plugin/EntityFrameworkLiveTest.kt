package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.ef.EntityFrameworkPlugin
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import su.kidoz.jetaprog.settings.model.PerformanceSettings
import su.kidoz.jetaprog.settings.storage.JvmSettingsStorage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Opt-in test requiring a .NET SDK targeting net10.0, dotnet-ef and the EF Core Design package. */
class EntityFrameworkLiveTest {
    @Test
    fun listContextsOnDemandInTheSelectedSolution() =
        runBlocking {
            val root = Files.createTempDirectory("EF projects").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val project =
                    """
                    <Project Sdk="Microsoft.NET.Sdk">
                      <PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup>
                      <ItemGroup><PackageReference Include="Microsoft.EntityFrameworkCore.Design" Version="10.0.16" /></ItemGroup>
                    </Project>
                    """.trimIndent()
                for (name in listOf("Data", "Other")) {
                    val dir = root.resolve(name).apply { mkdir() }
                    dir.resolve("$name.csproj").writeText(project)
                    val source = "public class ${name}Context : Microsoft.EntityFrameworkCore.DbContext { }"
                    dir.resolve("Context.cs").writeText(source)
                }
                val solution = root.resolve("App.slnx")
                solution.writeText("""<Solution><Project Path="Data/Data.csproj" /></Solution>""")
                val policy = AllSettings(performance = PerformanceSettings(pluginIdleSeconds = 1))
                JvmSettingsStorage().save(SettingsScope.WORKSPACE, policy, root.path).getOrThrow()
                app.openProject(solution.path)
                val session = assertNotNull(app.session.value)
                val id = "dotnet.ef.dbcontext.list"
                val pluginId = EntityFrameworkPlugin.PLUGIN_ID
                val initial = session.pluginReports.first()
                assertEquals(listOf(DotNetPlugin.PLUGIN_ID), initial.plugins.filter { it.active }.map { it.id })
                repeat(2) {
                    assertTrue(session.commandService.hasCommand(id))
                    val output = withTimeout(90_000) { session.commandService.executeCommand(id).toString() }
                    assertTrue("DataContext" in output && "OtherContext" !in output, output)
                    assertTrue("Command succeeded with exit code 0" in output, output)
                    withTimeout(10_000) {
                        session.pluginReports.first { report -> report.plugins.none { it.id == pluginId && it.active } }
                        while (!session.commandService.hasCommand(id)) delay(25)
                    }
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
