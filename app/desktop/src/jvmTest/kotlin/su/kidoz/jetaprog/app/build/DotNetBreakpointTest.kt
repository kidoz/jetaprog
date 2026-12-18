package su.kidoz.jetaprog.app.build

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import su.kidoz.jetaprog.app.debug.DebugPrefsStore
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.viewmodel.DebugViewModel
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotNetBreakpointTest {
    private val processes = JvmProcessExecutor()
    private val files = JvmFileSystem()
    private val thrown = setOf(DotNetExceptionFilter.THROWN)

    @Test
    fun projectSettingsRoundTripAndMutePreservesChoices() =
        runBlocking {
            val root = Files.createTempDirectory("Breakpoints").toRealPath().toFile()
            val service = DebugService(processes, this)
            val model = DebugViewModel(service, root.path, files)
            try {
                val store = DebugPrefsStore(files, root.path)
                val added = model.perform(DebugIntent.ToggleBreakpoint(root.resolve("Program.cs").path, 4))
                val bp = added.breakpoints.single().copy(condition = "  i == 2  ")
                model.perform(DebugIntent.ApplyBreakpoints(listOf(bp), thrown))
                model.perform(DebugIntent.SetBreakpointsMuted(true))
                assertTrue(model.dotNetBreakpoints().exceptions.isEmpty())
                assertFalse(
                    model
                        .dotNetBreakpoints()
                        .lines
                        .single()
                        .enabled,
                )
                assertEquals(
                    "i == 2",
                    store
                        .load()
                        .breakpoints
                        .single()
                        .condition,
                )
                assertEquals(thrown, store.load().dotNetExceptions)
                model.perform(DebugIntent.SetBreakpointsMuted(false))
                assertEquals(thrown, model.dotNetBreakpoints().exceptions)
                val cleared = bp.copy(condition = "  ", enabled = false)
                model.perform(DebugIntent.ApplyBreakpoints(listOf(cleared), emptySet()))
                assertNull(
                    store
                        .load()
                        .breakpoints
                        .single()
                        .condition,
                )
                assertTrue(store.load().dotNetExceptions.isEmpty())
                assertFalse(
                    model
                        .dotNetBreakpoints()
                        .lines
                        .single()
                        .enabled,
                )
            } finally {
                model.dispose()
                service.dispose()
                root.deleteRecursively()
            }
        }

    @Test
    @EnabledIfEnvironmentVariable(named = "JETAPROG_NETCOREDBG", matches = ".+")
    fun conditionalStopsAndCaughtExceptionsOnBothSdks() =
        runBlocking {
            val versions = processes.execute(listOf("dotnet", "--list-sdks")).getOrThrow().stdout
            for (major in listOf("10", "11")) {
                val sdk = versions.lines().last { it.startsWith("$major.") }.substringBefore(' ')
                launchExample(major, sdk)
            }
        }

    private suspend fun launchExample(
        major: String,
        sdk: String,
    ) = coroutineScope {
        val root = Files.createTempDirectory("CSharp breakpoints ").toRealPath().toFile()
        val tools = DotNetToolchain(debugger = System.getenv("JETAPROG_NETCOREDBG"))
        lateinit var model: DebugViewModel
        val service = DebugService(processes, this, { model.dotNetBreakpoints() }) { tools }
        model = DebugViewModel(service, root.path, files)
        try {
            root.resolve("global.json").writeText("""{"sdk":{"version":"$sdk","rollForward":"disable"}}""")
            root.resolve("Demo.csproj").writeText(
                """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup><OutputType>Exe</OutputType>
                <TargetFramework>net$major.0</TargetFramework></PropertyGroup></Project>""",
            )
            val source = root.resolve("Program.cs")
            source.writeText(
                """
                using System;
                for (int i = 0; i < 5; i++)
                {
                    Console.WriteLine(i);
                }
                try {
                    throw new InvalidOperationException("caught");
                } catch (InvalidOperationException) {}
                try {
                    throw new ArgumentException("ignored");
                } catch (ArgumentException) {}
                var task = System.Threading.Tasks.Task.Run(() => {
                    throw new FormatException("handled by Task");
                });
                try { task.Wait(); } catch (AggregateException) {}
                try { throw new Exception("cleared"); } catch (Exception) {}
                """.trimIndent(),
            )
            val build = processes.execute(listOf("dotnet", "build"), workingDirectory = root.path).getOrThrow()
            assertTrue(build.isSuccess, build.stdout + build.stderr)
            val added = model.perform(DebugIntent.ToggleBreakpoint(source.path, 4))
            val bp = added.breakpoints.single().copy(condition = "i == 2")
            model.perform(DebugIntent.ApplyBreakpoints(listOf(bp), thrown))
            val program = root.resolve("bin/Debug/net$major.0/Demo.dll").path
            val config =
                RunConfiguration(
                    ConfigurationId.generate(),
                    "Demo",
                    ConfigurationType.DOTNET_DEBUG,
                    settings = ConfigurationSettings.DotNetDebug(programPath = program),
                )
            withTimeout(30000) {
                val session = service.startDebugSession(config, root.path).getOrThrow()
                val line = SourceLocation(source.path, 4)
                val first = model.state.first { it.stoppedAt == line && "i" in it.variableValues }
                assertEquals("2", first.variableValues["i"])
                val invalid = bp.copy(condition = "missingName == 3")
                model.perform(DebugIntent.ApplyBreakpoints(listOf(invalid), thrown))
                model.perform(DebugIntent.Resume)
                val failure = model.state.first { it.stoppedAt == line && it.variableValues["i"] == "3" }
                assertTrue(failure.conditionError.orEmpty().contains("missingName"))
                model.perform(DebugIntent.ApplyBreakpoints(listOf(bp.copy(condition = "i == 4")), thrown))
                model.perform(DebugIntent.Resume)
                model.state.first { it.stoppedAt == line && it.variableValues["i"] == "4" }
                model.perform(DebugIntent.Resume)
                val exception = model.state.first { it.stoppedAt == SourceLocation(source.path, 7) }
                assertTrue(exception.pausedException.orEmpty().contains("InvalidOperationException"))
                val unhandled = setOf(DotNetExceptionFilter.USER_UNHANDLED)
                model.perform(DebugIntent.ApplyBreakpoints(emptyList(), unhandled))
                model.perform(DebugIntent.Resume)
                val task = model.state.first { it.stoppedAt == SourceLocation(source.path, 13) }
                assertTrue(task.pausedException.orEmpty().contains("FormatException"))
                model.perform(DebugIntent.ApplyBreakpoints(emptyList(), emptySet()))
                model.perform(DebugIntent.Resume)
                model.state.first { it.status == DebugStatus.TERMINATED }
                assertEquals(0, session.exitCode.value)
            }
        } finally {
            model.dispose()
            service.dispose()
            root.deleteRecursively()
        }
    }
}
