package su.kidoz.jetaprog.configuration.execution

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DotNetConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.ProcessResult
import su.kidoz.jetaprog.platform.process.RunningProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DotNetExecutionOrchestratorTest {
    @Test
    fun selectedHostAppliesToBuildRunAndTest() =
        runTest {
            val tools = DotNetToolchain(cli = "/custom sdk/dotnet", environment = mapOf("DOTNET_ROOT" to "/custom sdk"))
            val targets =
                listOf(
                    dotNetConfiguration(ConfigurationType.DOTNET_BUILD, ConfigurationSettings.DotNetBuild()),
                    dotNetConfiguration(ConfigurationType.DOTNET_RUN, ConfigurationSettings.DotNetRun()),
                    dotNetConfiguration(ConfigurationType.DOTNET_TEST, ConfigurationSettings.DotNetTest()),
                )
            for (target in targets) {
                val executor = CapturingProcessExecutor(ImmediateProcess())
                val session = ExecutionOrchestrator(executor, this) { tools }.execute(target, "/workspace")
                assertIs<ExecutionResult.Success>(session.result.filterNotNull().first())
                assertEquals(tools.cli, executor.lastConfig?.command?.first())
                assertEquals("/custom sdk", executor.lastConfig?.environment?.get("DOTNET_ROOT"))
            }
        }

    @Test
    fun `run forwards project configuration arguments and environment`() =
        runTest {
            val executor = CapturingProcessExecutor(ImmediateProcess())
            val orchestrator = ExecutionOrchestrator(executor, this)
            val configuration =
                dotNetConfiguration(
                    type = ConfigurationType.DOTNET_RUN,
                    settings =
                        ConfigurationSettings.DotNetRun(
                            projectPath = "/workspace/src/App/App.csproj",
                            configuration = DotNetConfigurationType.RELEASE,
                            noRestore = true,
                            targetFramework = "net11.0",
                            programArguments = listOf("--port", "8080"),
                            environment = mapOf("ASPNETCORE_ENVIRONMENT" to "Development"),
                        ),
                )

            val session = orchestrator.execute(configuration, "/workspace")
            assertIs<ExecutionResult.Success>(session.result.filterNotNull().first())

            assertEquals(
                listOf(
                    "dotnet",
                    "run",
                    "--project",
                    "/workspace/src/App/App.csproj",
                    "--configuration",
                    "Release",
                    "--framework",
                    "net11.0",
                    "--no-restore",
                    "--",
                    "--port",
                    "8080",
                ),
                executor.lastConfig?.command,
            )
            assertEquals("en", executor.lastConfig?.environment?.get("DOTNET_CLI_UI_LANGUAGE"))
            assertEquals("Development", executor.lastConfig?.environment?.get("ASPNETCORE_ENVIRONMENT"))
        }

    @Test
    fun `test forwards filter and execution is cancellable`() =
        runTest {
            val process = BlockingProcess()
            val executor = CapturingProcessExecutor(process)
            val orchestrator = ExecutionOrchestrator(executor, this)
            val configuration =
                dotNetConfiguration(
                    type = ConfigurationType.DOTNET_TEST,
                    settings =
                        ConfigurationSettings.DotNetTest(
                            targetPath = "/workspace/App.sln",
                            filter = "FullyQualifiedName~AppTests",
                            noBuild = true,
                            arguments = listOf("--verbosity", "normal"),
                        ),
                )

            val session = orchestrator.execute(configuration, "/workspace")
            process.started.await()
            orchestrator.stop(session.id)

            assertIs<ExecutionResult.Cancelled>(session.result.filterNotNull().first())
            assertEquals(
                listOf(
                    "dotnet",
                    "test",
                    "/workspace/App.sln",
                    "--configuration",
                    "Debug",
                    "--filter",
                    "FullyQualifiedName~AppTests",
                    "--no-build",
                    "--verbosity",
                    "normal",
                ),
                executor.lastConfig?.command,
            )
            assertTrue(process.killCalled)
        }

    private fun dotNetConfiguration(
        type: ConfigurationType,
        settings: ConfigurationSettings,
    ): RunConfiguration =
        RunConfiguration(
            id = ConfigurationId("dotnet-test"),
            name = ".NET",
            type = type,
            settings = settings,
        )

    private class CapturingProcessExecutor(
        private val process: RunningProcess,
    ) : ProcessExecutor {
        var lastConfig: ProcessConfig? = null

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

        override suspend fun start(config: ProcessConfig): Result<RunningProcess> {
            lastConfig = config
            return Result.success(process)
        }
    }

    private class ImmediateProcess : RunningProcess {
        override suspend fun writeStdin(text: String) = Unit

        override suspend fun closeStdin() = Unit

        override fun kill() = Unit

        override suspend fun waitFor(): Int = 0

        override val isAlive: Boolean = false
        override val output: Flow<ProcessOutput> = flowOf(ProcessOutput.Exited(0))
    }

    private class BlockingProcess : RunningProcess {
        val started = CompletableDeferred<Unit>()
        var killCalled: Boolean = false

        override suspend fun writeStdin(text: String) = Unit

        override suspend fun closeStdin() = Unit

        override fun kill() {
            killCalled = true
        }

        override suspend fun waitFor(): Int = 0

        override val isAlive: Boolean get() = !killCalled
        override val output: Flow<ProcessOutput> =
            flow {
                started.complete(Unit)
                awaitCancellation()
            }
    }
}
