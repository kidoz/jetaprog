package su.kidoz.jetaprog.plugins.dotnet.ef

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.dotnet.DotNetOutput
import su.kidoz.jetaprog.build.dotnet.DotNetProject
import su.kidoz.jetaprog.build.dotnet.DotNetRunner
import su.kidoz.jetaprog.build.dotnet.DotNetTarget
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.PackageReference
import su.kidoz.jetaprog.plugins.api.PluginContext
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import java.io.File
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EntityFrameworkPluginTest {
    @Test
    fun manifestDependsOnDotNetPlugin() {
        val manifest = EntityFrameworkPlugin().manifest
        assertEquals(EntityFrameworkPlugin.PLUGIN_ID, manifest.id)
        assertTrue(DotNetPlugin.PLUGIN_ID in manifest.dependencies)
    }

    @Test
    fun onlyCommandsActivateEf() {
        val manifest = EntityFrameworkPlugin.descriptor()
        val ids =
            listOf(
                "migrations.add",
                "migrations.list",
                "migrations.remove",
                "database.update",
                "dbcontext.list",
                "dbcontext.info",
            ).map { "dotnet.ef.$it" }
        assertEquals(ids, manifest.contributes.commands.map { it.command })
        assertEquals(ids.map { "onCommand:$it" }, manifest.activationEvents)
    }

    @Test
    fun rechecksTheSelectedTargetBeforeEveryCommand() =
        runTest {
            val context = mockk<PluginContext>(relaxed = true)
            val handlers = mutableMapOf<String, suspend (List<Any?>) -> Any?>()
            every { context.commands.registerCommand(any(), any()) } answers {
                handlers[firstArg()] = secondArg()
                mockk(relaxed = true)
            }
            val runner = mockk<DotNetRunner>(relaxed = true)
            coEvery { runner.ef(any(), any(), any()) } returns Result.success(flowOf(DotNetOutput.Stdout("ok")))
            val workspace = MutableStateFlow(DotNetWorkspace())
            var created = 0
            val plugin =
                EntityFrameworkPlugin({
                    created++
                    runner
                }, workspace)
            plugin.activate(context)
            try {
                val data =
                    DotNetTarget(
                        "/work/Data.csproj",
                        "net10.0",
                        true,
                        false,
                        "Data",
                        null,
                        packages = listOf(PackageReference("microsoft.entityframeworkcore.Design")),
                    )
                val other = data.copy(path = "/work/Other.csproj")
                val plain =
                    data.copy(
                        path = "/work/App.csproj",
                        packages = listOf(PackageReference("Microsoft.EntityFrameworkCoreExtra")),
                    )
                val solution = DotNetWorkspace(entry = "/work/App.slnx", targets = listOf(data, other))
                val update = handlers.getValue("dotnet.ef.database.update")
                for (invalid in listOf(
                    DotNetWorkspace(),
                    solution,
                    solution.copy(targets = listOf(plain)),
                    solution.copy(targets = listOf(data, plain), startup = plain),
                    solution.copy(startup = data, loading = true),
                    solution.copy(startup = data, problem = "stale"),
                )) {
                    workspace.value = invalid
                    assertTrue(update(emptyList()) != "ok")
                }
                assertEquals(0, created)
                workspace.value = solution.copy(startup = data)
                assertEquals("ok", update(listOf("Initial")))
                workspace.value = solution.copy(startup = other)
                assertEquals("ok", handlers.getValue("dotnet.ef.migrations.add")(listOf("AddIndex")))
                workspace.value = DotNetWorkspace()
                assertTrue(update(emptyList()) != "ok")
                assertEquals(1, created)
                coVerify(exactly = 1) {
                    runner.ef(
                        DotNetProject(File(data.path).parent, projectPath = data.path, targetFramework = "net10.0"),
                        listOf("database", "update", "Initial", "--framework", "net10.0"),
                    )
                    runner.ef(
                        DotNetProject(File(other.path).parent, projectPath = other.path, targetFramework = "net10.0"),
                        listOf("migrations", "add", "AddIndex", "--framework", "net10.0"),
                    )
                }
                coVerify(exactly = 2) { runner.ef(any(), any(), any()) }
            } finally {
                plugin.deactivate()
            }
        }

    @Test
    fun defaultMigrationNameIsAValidIdentifier() {
        val name =
            EntityFrameworkPlugin.defaultMigrationName(
                LocalDateTime.of(2026, 8, 9, 15, 30, 45),
            )
        assertEquals("Migration_20260809_153045", name)
        assertTrue(name.all { it.isLetterOrDigit() || it == '_' })
    }
}
