package su.kidoz.jetaprog.app.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationManager
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationStorage
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DockerBuildSettings
import su.kidoz.jetaprog.configuration.GoCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.RunOutputType
import su.kidoz.jetaprog.configuration.discovery.ConfigurationDiscovery
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.RunningProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConfigurationAvailabilityTest {
    @Test
    fun runPanelKeepsCompleteOutputAndCommandsForExternalTools() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))

            suspend fun checkRun(
                type: ConfigurationType,
                settings: ConfigurationSettings,
                command: String,
                setupCommand: String? = null,
            ) {
                val config =
                    RunConfiguration(
                        id = ConfigurationId(type.name),
                        name = type.name,
                        type = type,
                        settings = settings,
                    )
                val state = ConfigurationState(configurations = listOf(config), activeConfigurationId = config.id)
                val manager = mockk<ConfigurationManager>()
                every { manager.refreshPython(emptyList()) } returns state
                coEvery { manager.initialize(any()) } returns Result.success(state)
                coEvery { manager.selectConfiguration(config.id) } returns Result.success(state)
                val executor = mockk<ProcessExecutor>()
                val process = mockk<RunningProcess>()
                val commands = mutableListOf<ProcessConfig>()
                coEvery { executor.start(capture(commands)) } returns Result.success(process)
                if (setupCommand != null) {
                    coEvery { process.waitFor() } returnsMany listOf(0, 7)
                } else {
                    coEvery { process.waitFor() } returns 7
                }
                every { process.output } returns
                    flow {
                        repeat(500) { emit(ProcessOutput.Stdout(it.toString())) }
                        emit(ProcessOutput.Stderr("last error"))
                        emit(ProcessOutput.Exited(7))
                    }
                val vm =
                    ConfigurationViewModel(
                        manager,
                        executor,
                        mockk(),
                        mockk(),
                        ExecutionOrchestrator(
                            executor,
                            this@runTest,
                        ),
                        mockk(),
                        discoverPython = {
                            false
                        },
                    )
                try {
                    vm.perform(ConfigurationIntent.Initialize("/project"))
                    vm.perform(ConfigurationIntent.RunActive)
                    advanceUntilIdle()
                    val result = vm.state.value
                    assertEquals(7, result.lastExecutionExitCode, "$type ${result.executionOutput.takeLast(2)}")
                    if (setupCommand != null) {
                        assertEquals(listOf(setupCommand.split(" "), command.split(" ")), commands.map { it.command })
                    } else {
                        assertEquals(command.split(" "), commands.single().command)
                    }
                    val stdoutLines =
                        result.executionOutput
                            .filter { it.type == RunOutputType.STDOUT }
                            .map { it.text }
                    assertTrue(stdoutLines.size >= 500, stdoutLines.size.toString())
                    assertEquals("499", stdoutLines.last())
                    assertTrue(
                        result.executionOutput.any { it.type == RunOutputType.STDERR && it.text == "last error" },
                    )
                    assertTrue(
                        result.executionOutput
                            .last()
                            .text
                            .contains("7"),
                    )
                } finally {
                    vm.dispose()
                }
            }
            try {
                checkRun(ConfigurationType.GO_RUN, ConfigurationSettings.Go(GoCommand.RUN), "go run .")
                checkRun(ConfigurationType.GO_BUILD, ConfigurationSettings.Go(GoCommand.BUILD), "go build .")
                checkRun(
                    ConfigurationType.MESON_BUILD,
                    ConfigurationSettings.MesonBuild(target = "demo"),
                    "meson compile -C builddir demo",
                    setupCommand = "meson setup builddir --buildtype=debug",
                )
                checkRun(
                    ConfigurationType.MESON_RUN,
                    ConfigurationSettings.MesonRun(executable = "demo"),
                    command =
                        su.kidoz.jetaprog.configuration.execution.NativeExecutablePaths
                            .resolveMesonExecutable("/project", "builddir", "demo"),
                )
                checkRun(
                    ConfigurationType.SHELL_SCRIPT,
                    ConfigurationSettings.ShellScript("demo.sh"),
                    "/bin/sh demo.sh",
                )
                checkRun(
                    ConfigurationType.CARGO_BUILD,
                    ConfigurationSettings.CargoBuild(allFeatures = true),
                    "cargo build --all-features",
                )
                checkRun(
                    ConfigurationType.CARGO_RUN,
                    ConfigurationSettings.CargoRun(bin = "demo"),
                    "cargo run --bin=demo",
                )
                checkRun(
                    ConfigurationType.CARGO_TEST,
                    ConfigurationSettings.CargoTest(nocapture = true),
                    "cargo test -- --nocapture",
                )
                checkRun(
                    ConfigurationType.CARGO_CLIPPY,
                    ConfigurationSettings.CargoClippy(),
                    "cargo clippy --all-targets",
                )
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun failedSaveCanBeRetriedWithoutDuplicatingOrLosingTheDraft() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val storage = mockk<ConfigurationStorage>()
            val manager = ConfigurationManager(storage)
            val vm = ConfigurationViewModel(manager, mockk(), mockk(), mockk(), mockk(), mockk())
            try {
                vm.perform(ConfigurationIntent.CreateNew(ConfigurationType.APPLICATION))
                val draft = manager.createApplicationConfiguration("Example", "/program")
                coEvery { storage.save(any(), any()) } returns Result.failure(IllegalStateException("Disk full"))
                val failed = vm.perform(ConfigurationIntent.SaveFromDialog(draft))
                assertTrue(failed.isDialogOpen)
                assertTrue(failed.dialogError.orEmpty().contains("Disk full"))
                assertTrue(manager.getState().configurations.isEmpty())

                coEvery { storage.save(any(), any()) } returns Result.success(Unit)
                val applied = vm.perform(ConfigurationIntent.SaveFromDialog(draft, closeAfterSave = false))
                assertTrue(applied.isDialogOpen)
                assertNull(applied.dialogError)
                assertEquals(draft, applied.editingConfiguration)
                assertEquals(listOf(draft), manager.getState().configurations)

                val renamed = draft.copy(name = "Renamed")
                val closed = vm.perform(ConfigurationIntent.SaveFromDialog(renamed))
                assertFalse(closed.isDialogOpen)
                assertEquals(listOf(renamed), manager.getState().configurations)
                val reopened = vm.perform(ConfigurationIntent.OpenDialog)
                assertEquals(renamed, reopened.editingConfiguration)
                val deleted = vm.perform(ConfigurationIntent.Delete(renamed.id))
                assertNull(deleted.editingConfiguration)
                assertTrue(deleted.configurations.isEmpty())
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun unsupportedConfigurationCannotStartThroughRunOrDebugIntents() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val config =
                RunConfiguration(
                    id = ConfigurationId("docker"),
                    name = "Image",
                    type = ConfigurationType.DOCKER_BUILD,
                    settings = DockerBuildSettings(imageName = "app"),
                )
            val manager = mockk<ConfigurationManager>()
            val discovery = mockk<ConfigurationDiscovery>()
            coEvery { discovery.pythonConfigurations("/project") } returns emptyList()
            every { manager.refreshPython(emptyList()) } returns
                ConfigurationState(configurations = listOf(config), activeConfigurationId = config.id)
            coEvery { manager.initialize(any()) } returns
                Result.success(
                    ConfigurationState(configurations = listOf(config), activeConfigurationId = config.id),
                )
            val executor = mockk<ProcessExecutor>()
            val debugger = mockk<DebugService>()
            val vm = ConfigurationViewModel(manager, executor, mockk(), discovery, mockk(), debugger)
            try {
                vm.perform(ConfigurationIntent.Initialize("/project"))
                vm.perform(ConfigurationIntent.RunActive)
                advanceUntilIdle()
                assertFalse(vm.state.value.isRunning)
                assertTrue(
                    vm.state.value.error
                        .orEmpty()
                        .contains("not available"),
                )
                vm.perform(ConfigurationIntent.ClearError)
                vm.perform(ConfigurationIntent.DebugActive)
                assertFalse(vm.state.value.isRunning)
                assertTrue(
                    vm.state.value.error
                        .orEmpty()
                        .contains("not available"),
                )
                coVerify(exactly = 0) { debugger.startDebugSession(any(), any()) }
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun runDebugAndRerunStopBeforePreparingTargetsWhenSavingFails() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val config =
                RunConfiguration(
                    id = ConfigurationId("app"),
                    name = "Sample",
                    type = ConfigurationType.APPLICATION,
                    settings = ConfigurationSettings.Application("my-program"),
                )
            val state = ConfigurationState(configurations = listOf(config), activeConfigurationId = config.id)
            val manager = mockk<ConfigurationManager>()
            coEvery { manager.initialize(any()) } returns Result.success(state)
            every { manager.refreshPython(emptyList()) } returns state
            val executor = mockk<ProcessExecutor>()
            var saves = 0
            var preparations = 0
            val model =
                ConfigurationViewModel(
                    manager,
                    executor,
                    mockk(),
                    mockk(),
                    mockk(),
                    startDebug = { _, _ -> error("Debugger started") },
                    stopDebug = {},
                    dotNet = { DotNetWorkspace() },
                    discoverPython = { false },
                    prepareTarget = { target, _ ->
                        preparations++
                        target
                    },
                    saveBeforeLaunch = {
                        saves++
                        false
                    },
                )
            try {
                model.perform(ConfigurationIntent.Initialize("/project"))
                model.perform(ConfigurationIntent.RunActive)
                model.perform(ConfigurationIntent.DebugActive)
                model.perform(ConfigurationIntent.Run(config.id))
                model.perform(ConfigurationIntent.EditorTarget(config))
                model.perform(ConfigurationIntent.EditorTarget(config, debug = true))
                advanceUntilIdle()
                assertEquals(5, saves)
                assertEquals(0, preparations)
                assertFalse(model.state.value.isRunning)
                coVerify(exactly = 0) { executor.start(any()) }
            } finally {
                model.dispose()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun applicationReportsLaunchFailuresAndProgramOutputInTheRunPanel() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val config =
                RunConfiguration(
                    id = ConfigurationId("app"),
                    name = "Sample",
                    type = ConfigurationType.APPLICATION,
                    settings = ConfigurationSettings.Application("my-program"),
                )
            val state = ConfigurationState(configurations = listOf(config), activeConfigurationId = config.id)
            val manager = mockk<ConfigurationManager>()
            val discovery = mockk<ConfigurationDiscovery>()
            coEvery { discovery.pythonConfigurations("/project") } returns emptyList()
            every { manager.refreshPython(emptyList()) } returns
                ConfigurationState(configurations = listOf(config), activeConfigurationId = config.id)
            coEvery { manager.initialize(any()) } returns Result.success(state)
            coEvery { manager.selectConfiguration(config.id) } returns Result.success(state)
            val executor = mockk<ProcessExecutor>()
            coEvery { executor.start(any()) } returns Result.failure(IllegalStateException("Executable missing"))
            val vm = ConfigurationViewModel(manager, executor, mockk(), discovery, mockk(), mockk())
            try {
                vm.perform(ConfigurationIntent.Initialize("/project"))
                vm.perform(ConfigurationIntent.RunActive)
                advanceUntilIdle()
                assertFalse(vm.state.value.isRunning)
                assertEquals(config.id, vm.state.value.outputConfigurationId)
                assertEquals(
                    RunOutputType.ERROR,
                    vm.state.value.executionOutput
                        .single()
                        .type,
                )
                assertTrue(
                    vm.state.value.executionOutput
                        .single()
                        .text
                        .contains("Executable missing"),
                )
                val process = mockk<RunningProcess>()
                coEvery { process.closeStdin() } returns Unit
                every { process.isAlive } returns false
                every { process.output } returns
                    flowOf(
                        ProcessOutput.Stdout("ready"),
                        ProcessOutput.Stderr("warning"),
                        ProcessOutput.Exited(7),
                    )
                coEvery { executor.start(any()) } returns Result.success(process)
                vm.perform(ConfigurationIntent.Run(config.id))
                advanceUntilIdle()
                assertEquals(7, vm.state.value.lastExecutionExitCode)
                assertEquals(
                    listOf("ready", "warning"),
                    vm.state.value.executionOutput
                        .map { it.text },
                )
                assertEquals(
                    RunOutputType.STDERR,
                    vm.state.value.executionOutput
                        .last()
                        .type,
                )
                vm.perform(ConfigurationIntent.CreateRecommended)
                assertTrue(vm.state.value.isDialogOpen)
                assertNull(vm.state.value.editingConfiguration)
            } finally {
                vm.dispose()
                Dispatchers.resetMain()
            }
        }
}
