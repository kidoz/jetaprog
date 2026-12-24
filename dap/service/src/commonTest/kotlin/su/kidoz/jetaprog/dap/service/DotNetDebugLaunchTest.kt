package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DotNetConfigurationType
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

class DotNetDebugLaunchTest {
    private val service = DebugService(UnusedProcessExecutor, CoroutineScope(EmptyCoroutineContext))

    @Test
    fun `infers configured assembly output and forwards debug options`() {
        val settings =
            ConfigurationSettings.DotNetDebug(
                projectPath = "/workspace/src/App/App.csproj",
                targetFramework = "net10.0",
                assemblyName = "Demo.Cli",
                configuration = DotNetConfigurationType.RELEASE,
                programArguments = listOf("--seed", "42"),
                environment = mapOf("DOTNET_ENVIRONMENT" to "Development"),
                workingDirectory = "/workspace",
                stopAtEntry = true,
            )

        val launch = service.buildDotNetLaunchArgs(settings, "/fallback").getOrThrow()

        assertEquals("/workspace/src/App/bin/Release/net10.0/Demo.Cli.dll", launch.program)
        assertEquals(listOf("--seed", "42"), launch.args)
        assertEquals("/workspace", launch.cwd)
        assertEquals("Development", launch.env?.get("DOTNET_ENVIRONMENT"))
        assertEquals(true, launch.stopAtEntry)
    }

    @Test
    fun adapterUsesSelectedToolchainUnlessConfigurationOverridesIt() {
        val tools = DotNetToolchain(debugger = "/local tools/netcoredbg", environment = mapOf("DOTNET_ROOT" to "/sdk"))
        val debug = DebugService(UnusedProcessExecutor, CoroutineScope(EmptyCoroutineContext)) { tools }
        val defaults = ConfigurationSettings.DotNetDebug()
        val adapter = debug.getDotNetDebugAdapter(defaults, "/workspace")
        assertEquals(tools.debugger, adapter.command.first())
        assertEquals(tools.environment, adapter.environment)
        val custom = defaults.copy(adapterCommand = "/other/debug")
        assertEquals("/other/debug", debug.getDotNetDebugAdapter(custom, "/workspace").command.first())
    }

    private object UnusedProcessExecutor : ProcessExecutor {
        override suspend fun execute(
            command: List<String>,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.failure(UnsupportedOperationException())

        override suspend fun executeShell(
            command: String,
            workingDirectory: String?,
            environment: Map<String, String>,
            timeoutMillis: Long,
        ): Result<ProcessResult> = Result.failure(UnsupportedOperationException())

        override suspend fun start(config: ProcessConfig): Result<RunningProcess> =
            Result.failure(UnsupportedOperationException())
    }

    @Test
    fun dotPrologSourcesUseTheirOwnAdapterAndProjectMode() {
        val tools =
            DotNetToolchain(cli = "/sdk/dotnet", dotPrologServer = "/tools/server.dll", dotPrologMode = "strict-iso")
        val debug = DebugService(UnusedProcessExecutor, CoroutineScope(EmptyCoroutineContext)) { tools }
        val file = ConfigurationSettings.DotNetDebug(dotPrologSource = true, programPath = "/src/main.pl")
        val adapter = debug.getDotNetDebugAdapter(file, "/src")
        assertEquals(listOf("/sdk/dotnet", "/tools/server.dll", "--debug-adapter"), adapter.command)
        val loose = debug.buildDotNetLaunchArgs(file, "/src").getOrThrow()
        assertEquals("/src/main.pl", loose.program)
        assertEquals("strict-iso", loose.mode)
        val project = file.copy(programPath = null, projectPath = "/src/App.dplproj")
        val launch = debug.buildDotNetLaunchArgs(project, "/src").getOrThrow()
        assertEquals("/src/App.dplproj", launch.project)
        assertEquals("Debug", launch.configuration)
        assertEquals(null, launch.mode)
        assertEquals(null, launch.program)
    }
}
