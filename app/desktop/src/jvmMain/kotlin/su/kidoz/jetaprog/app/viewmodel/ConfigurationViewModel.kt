package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.CANCELLED_EXECUTION_EXIT_CODE
import su.kidoz.jetaprog.app.EXECUTION_OUTPUT_LIMIT
import su.kidoz.jetaprog.app.appendOutputLine
import su.kidoz.jetaprog.app.launchProblem
import su.kidoz.jetaprog.app.nameProblem
import su.kidoz.jetaprog.app.python.poetryPlugins
import su.kidoz.jetaprog.app.validationProblem
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.MsBuildDiagnostic
import su.kidoz.jetaprog.build.dotnet.MsBuildDiagnostics
import su.kidoz.jetaprog.build.gradle.GradleOutput
import su.kidoz.jetaprog.build.gradle.GradleProject
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionEvent
import su.kidoz.jetaprog.build.gradle.execution.GradleExecutionService
import su.kidoz.jetaprog.build.server.TomcatRunner
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.configuration.BeforeLaunchTask
import su.kidoz.jetaprog.configuration.CargoProfileType
import su.kidoz.jetaprog.configuration.ConfigurationEffect
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationManager
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationState
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.DockerBuildSettings
import su.kidoz.jetaprog.configuration.DockerComposeSettings
import su.kidoz.jetaprog.configuration.DockerRunSettings
import su.kidoz.jetaprog.configuration.GoCommand
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.JavaCommand
import su.kidoz.jetaprog.configuration.NodePackageManager
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.RunOutputLine
import su.kidoz.jetaprog.configuration.RunOutputType
import su.kidoz.jetaprog.configuration.SpringBootDevServerSettings
import su.kidoz.jetaprog.configuration.SpringBootSettings
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.discovery.ConfigurationDiscovery
import su.kidoz.jetaprog.configuration.execution.ExecutionOrchestrator
import su.kidoz.jetaprog.configuration.execution.ExecutionOutput
import su.kidoz.jetaprog.configuration.execution.ExecutionResult
import su.kidoz.jetaprog.configuration.execution.GoTestJsonAccumulator
import su.kidoz.jetaprog.configuration.execution.TaskExecutor
import su.kidoz.jetaprog.configuration.execution.TaskResult
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugSession
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import java.io.File

/**
 * ViewModel for run configuration management.
 */
public class ConfigurationViewModel internal constructor(
    private val configurationManager: ConfigurationManager,
    private val processExecutor: ProcessExecutor,
    private val gradleExecutionService: GradleExecutionService,
    private val configurationDiscovery: ConfigurationDiscovery,
    private val executionOrchestrator: ExecutionOrchestrator,
    private val startDebug: suspend (RunConfiguration, String) -> Result<DebugSession>,
    private val stopDebug: suspend (String) -> Unit,
    private val dotNet: () -> DotNetWorkspace,
    private val discoverPython: () -> Boolean,
    private val prepareTarget: suspend (RunConfiguration, Boolean) -> RunConfiguration,
    private val saveBeforeLaunch: suspend () -> Boolean = { true },
    private val dotNetBuildFinished: (List<MsBuildDiagnostic>) -> Unit = {},
) : MviViewModel<ConfigurationIntent, ConfigurationState, ConfigurationEffect>(ConfigurationState()) {
    /** Construct a standalone configuration model with existing execution services. */
    public constructor(
        configurationManager: ConfigurationManager,
        processExecutor: ProcessExecutor,
        gradleExecutionService: GradleExecutionService,
        configurationDiscovery: ConfigurationDiscovery,
        executionOrchestrator: ExecutionOrchestrator,
        debugService: DebugService,
        dotNet: () -> DotNetWorkspace = { DotNetWorkspace() },
        discoverPython: () -> Boolean = { true },
        prepareTarget: suspend (RunConfiguration, Boolean) -> RunConfiguration = { config, _ -> config },
    ) : this(
        configurationManager,
        processExecutor,
        gradleExecutionService,
        configurationDiscovery,
        executionOrchestrator,
        debugService::startDebugSession,
        debugService::stopSession,
        dotNet,
        discoverPython,
        prepareTarget,
    )

    private var projectPath: String = ""
    private var debugSessionId: String? = null
    private var executionSessionId: String? = null
    private var executionJob: Job? = null

    private class ServerRun(
        val config: RunConfiguration,
        val scope: CoroutineScope,
        val debug: Boolean,
    ) {
        val job: Job get() = scope.coroutineContext.job
        lateinit var runner: TomcatRunner
        var output = emptyList<RunOutputLine>()
        var update: Job? = null
        var session: DebugSession? = null
    }

    private val servers = linkedMapOf<ConfigurationId, ServerRun>()

    override suspend fun handleIntent(intent: ConfigurationIntent) {
        when (intent) {
            ConfigurationIntent.RefreshDotNet -> {
                refreshDotNet()
            }

            ConfigurationIntent.RefreshPython -> {
                refreshPython()
            }

            is ConfigurationIntent.EditorTarget -> {
                if (currentState.isRunning || executionJob?.isActive == true) return
                if (intent.debug) {
                    debugActiveConfiguration(intent.target)
                } else {
                    updateState { copy(editorTarget = intent.target) }
                    executionJob = viewModelScope.launch { runConfiguration(intent.target.id, intent.target) }
                }
            }

            is ConfigurationIntent.Initialize -> {
                initialize(intent.projectPath)
            }

            is ConfigurationIntent.SelectConfiguration -> {
                selectConfiguration(intent.id)
            }

            is ConfigurationIntent.RunActive -> {
                startActiveConfiguration()
            }

            is ConfigurationIntent.DebugActive -> {
                debugActiveConfiguration()
            }

            is ConfigurationIntent.Run -> {
                val target = currentState.editorTarget?.takeIf { it.id == intent.id }
                if (target != null) {
                    dispatch(ConfigurationIntent.EditorTarget(target))
                } else {
                    startConfiguration(intent.id)
                }
            }

            is ConfigurationIntent.Stop -> {
                stopConfiguration()
            }

            is ConfigurationIntent.ShowServer -> {
                showServer(intent.id)
            }

            ConfigurationIntent.Redeploy -> {
                redeploy()
            }

            is ConfigurationIntent.Restart -> {
                val previous = servers[currentState.runningConfigurationId]
                stopConfiguration()
                if (previous == null) {
                    debugActiveConfiguration()
                } else {
                    val latest = configurationManager.getConfiguration(previous.config.id) ?: previous.config
                    startServer(latest, previous.debug, restarting = true)
                }
            }

            is ConfigurationIntent.Create -> {
                persistConfiguration(intent.configuration, isNew = true)
            }

            is ConfigurationIntent.Update -> {
                persistConfiguration(intent.configuration, isNew = false)
            }

            is ConfigurationIntent.Delete -> {
                deleteConfiguration(intent.id)
            }

            is ConfigurationIntent.Duplicate -> {
                duplicateConfiguration(intent.id)
            }

            is ConfigurationIntent.MakePermanent -> {
                makePermanent(intent.id)
            }

            is ConfigurationIntent.MoveToFolder -> {
                moveToFolder(intent.id, intent.folderName)
            }

            is ConfigurationIntent.OpenDialog -> {
                openDialog(currentState.activeConfiguration)
            }

            is ConfigurationIntent.EditConfiguration -> {
                editConfiguration(intent.id)
            }

            is ConfigurationIntent.CreateNew -> {
                createNewConfiguration(intent.type)
            }

            is ConfigurationIntent.CreateRecommended -> {
                createRecommendedConfiguration()
            }

            is ConfigurationIntent.CloseDialog -> {
                closeDialog()
            }

            is ConfigurationIntent.SaveFromDialog -> {
                saveFromDialog(intent.configuration, intent.closeAfterSave)
            }

            is ConfigurationIntent.ClearError -> {
                clearError()
            }

            is ConfigurationIntent.ClearExecutionOutput -> {
                clearExecutionOutput()
            }

            is ConfigurationIntent.DiscoverConfigurations -> {
                discoverConfigurations(intent.projectPath)
            }
        }
    }

    private suspend fun initialize(projectPath: String) {
        this.projectPath = projectPath
        // Clear existing state immediately so old project configs don't persist
        updateState { ConfigurationState() }
        configurationManager
            .initialize(projectPath)
            .onSuccess { state ->
                updateState {
                    copy(
                        configurations = state.configurations,
                        activeConfigurationId = state.activeConfigurationId,
                        recentConfigurationIds = state.recentConfigurationIds,
                    )
                }

                // Auto-discover configurations if none exist
                if (state.configurations.isEmpty()) {
                    discoverConfigurations(projectPath)
                } else {
                    refreshPython()
                    if (dotNet().entries.isNotEmpty()) refreshDotNet()
                }

                emitEffect(ConfigurationEffect.ConfigurationsLoaded(state.configurations.size))
            }.onFailure { error ->
                updateState { copy(error = error.message) }
                emitEffect(ConfigurationEffect.ShowError("Failed to load configurations: ${error.message}"))
            }
    }

    private suspend fun selectConfiguration(id: ConfigurationId) {
        configurationManager
            .selectConfiguration(id)
            .onSuccess { state ->
                updateState {
                    copy(
                        activeConfigurationId = state.activeConfigurationId,
                        recentConfigurationIds = state.recentConfigurationIds,
                    )
                }
            }.onFailure { error ->
                updateState { copy(error = error.message) }
            }
    }

    private fun startActiveConfiguration() {
        val activeConfig = currentState.activeConfiguration ?: return
        startConfiguration(activeConfig.id)
    }

    private fun startConfiguration(id: ConfigurationId) {
        val config = currentState.configurations.find { it.id == id } ?: return
        if (config.settings is TomcatLocalSettings || config.settings is TomcatRemoteSettings) {
            startServer(config, false)
            return
        }
        if (executionJob?.isActive == true || currentState.isRunning) return
        executionJob = viewModelScope.launch { runConfiguration(id) }
    }

    private suspend fun debugActiveConfiguration(target: RunConfiguration? = null) {
        val config = target ?: currentState.activeConfiguration ?: return

        if (rejectUnavailableConfiguration(config)) return

        if (config.settings is TomcatLocalSettings || config.settings is TomcatRemoteSettings) {
            startServer(config, true)
            return
        }
        if (currentState.isRunning || executionJob?.isActive == true || !saveBeforeLaunch()) return
        val debugTarget =
            try {
                prepareTarget(config, true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                emitEffect(ConfigurationEffect.ShowError(error.message ?: "Cannot resolve debug target"))
                return
            }
        if (target == null) selectConfiguration(config.id)

        updateState {
            copy(
                runningConfigurationId = config.id,
                isRunning = true,
            )
        }

        emitEffect(ConfigurationEffect.DebugConfigurationStarted(config))

        startDebug(debugTarget, projectPath)
            .onSuccess { session ->
                debugSessionId = session.id
                emitEffect(ConfigurationEffect.ShowSuccess("Debug session started: ${config.name}"))
                viewModelScope.launch {
                    session.state
                        .filter { it == DebugState.STOPPED }
                        .first()
                    if (debugSessionId == session.id) {
                        debugSessionId = null
                        updateState {
                            copy(
                                runningConfigurationId = null,
                                isRunning = false,
                            )
                        }
                        emitEffect(
                            ConfigurationEffect.ConfigurationFinished(
                                configuration = config,
                                success = true,
                                exitCode = session.exitCode.value ?: 0,
                            ),
                        )
                    }
                }
            }.onFailure { error ->
                updateState {
                    copy(
                        runningConfigurationId = null,
                        isRunning = false,
                        error = error.message,
                    )
                }
                emitEffect(ConfigurationEffect.ShowError("Failed to start debug session: ${error.message}"))
                emitEffect(
                    ConfigurationEffect.ConfigurationFinished(
                        configuration = config,
                        success = false,
                        exitCode = -1,
                    ),
                )
            }
    }

    private suspend fun rejectUnavailableConfiguration(config: RunConfiguration): Boolean {
        val reason = config.launchProblem ?: return false
        updateState { copy(error = reason) }
        if (config.validationProblem != null) editConfiguration(config.id)
        emitEffect(ConfigurationEffect.ShowError(reason))
        return true
    }

    private suspend fun runConfiguration(
        id: ConfigurationId,
        target: RunConfiguration? = null,
    ) {
        val config = target ?: currentState.configurations.find { it.id == id } ?: return

        if (rejectUnavailableConfiguration(config)) return

        if (!saveBeforeLaunch()) return
        // Update to recent
        if (target == null) selectConfiguration(id)

        updateState {
            copy(
                runningConfigurationId = id,
                isRunning = true,
            )
        }

        try {
            emitEffect(ConfigurationEffect.ConfigurationStarted(config))

            val result =
                try {
                    executeConfiguration(prepareTarget(config, false))
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
            result.exceptionOrNull()?.let { failure ->
                if (failure is CancellationException) throw failure
                val message = "${config.name}: ${failure.message ?: "Could not start process"}"
                if (currentState.outputConfigurationId == id) {
                    appendExecutionOutput(RunOutputLine(message, RunOutputType.ERROR))
                } else {
                    emitEffect(ConfigurationEffect.ShowError(message))
                }
            }
            val exitCode = result.getOrNull() ?: -1
            if (currentState.outputConfigurationId == id) {
                updateState { copy(lastExecutionExitCode = exitCode) }
            }
            emitEffect(
                ConfigurationEffect.ConfigurationFinished(
                    configuration = config,
                    success = result.isSuccess && exitCode == 0,
                    exitCode = exitCode,
                ),
            )
        } catch (error: CancellationException) {
            if (currentState.outputConfigurationId == id) {
                updateState { copy(lastExecutionExitCode = CANCELLED_EXECUTION_EXIT_CODE) }
            }
            emitEffect(
                ConfigurationEffect.ConfigurationFinished(
                    configuration = config,
                    success = false,
                    exitCode = -1,
                ),
            )
            throw error
        } finally {
            executionJob = null
            updateState {
                if (runningConfigurationId == id) {
                    copy(
                        runningConfigurationId = null,
                        isRunning = false,
                    )
                } else {
                    this
                }
            }
        }
    }

    private suspend fun executeConfiguration(config: RunConfiguration): Result<Int> =
        when (val settings = config.settings) {
            is ConfigurationSettings.Gradle -> {
                executeGradle(settings)
            }

            is ConfigurationSettings.MesonBuild -> {
                executeMesonBuild(settings)
            }

            is ConfigurationSettings.CMakeBuild -> {
                executeViaOrchestrator(config)
            }

            is ConfigurationSettings.MesonRun -> {
                executeMesonRun(settings)
            }

            is ConfigurationSettings.Python,
            is ConfigurationSettings.Poetry,
            is ConfigurationSettings.Uv,
            -> {
                executeViaOrchestrator(config)
            }

            is ConfigurationSettings.CargoBuild -> {
                executeCargoBuild(settings)
            }

            is ConfigurationSettings.CargoRun -> {
                executeCargoRun(settings)
            }

            is ConfigurationSettings.CargoTest -> {
                executeCargoTest(settings)
            }

            is ConfigurationSettings.CargoClippy -> {
                executeCargoClippy(settings)
            }

            is ConfigurationSettings.Go -> {
                executeGo(config)
            }

            is ConfigurationSettings.GoDebug -> {
                Result.failure(UnsupportedOperationException("Go debug requires the debug action"))
            }

            is ConfigurationSettings.Node -> {
                executeNode(config)
            }

            is ConfigurationSettings.Java -> {
                executeJava(config)
            }

            is ConfigurationSettings.DotNetBuild -> {
                executeDotNet(config)
            }

            is ConfigurationSettings.DotNetRun -> {
                executeDotNet(config)
            }

            is ConfigurationSettings.DotNetTest -> {
                executeDotNet(config)
            }

            is ConfigurationSettings.DotNetDebug -> {
                Result.failure(UnsupportedOperationException(".NET debug requires the debug action"))
            }

            is ConfigurationSettings.Application -> {
                prepareExecutionOutput(config.id)
                executeApplication(settings)
            }

            is ConfigurationSettings.ShellScript -> {
                executeShellScript(settings)
            }

            is ConfigurationSettings.Compound -> {
                prepareExecutionOutput(config.id)
                executeCompound(settings)
            }

            is TomcatLocalSettings, is TomcatRemoteSettings -> {
                val runner =
                    TomcatRunner(processExecutor, File(projectPath)) {
                        appendExecutionOutput(RunOutputLine(it, RunOutputType.STDOUT))
                    }
                Result.success(runner.run(settings))
            }

            is SpringBootSettings -> {
                executeViaOrchestrator(config)
            }

            is SpringBootDevServerSettings -> {
                executeViaOrchestrator(config)
            }

            is DockerBuildSettings -> {
                Result.failure(UnsupportedOperationException("Docker execution not implemented"))
            }

            is DockerRunSettings -> {
                Result.failure(UnsupportedOperationException("Docker execution not implemented"))
            }

            is DockerComposeSettings -> {
                Result.failure(UnsupportedOperationException("Docker Compose execution not implemented"))
            }
        }

    private suspend fun executeGradle(settings: ConfigurationSettings.Gradle): Result<Int> {
        val args = settings.arguments + settings.jvmArguments.map { "-D$it" }
        val project = GradleProject(rootPath = projectPath)
        return try {
            var exitCode = 0
            gradleExecutionService.runTask(project, settings.taskPath, args, settings.environment).collect { event ->
                when (event) {
                    is GradleExecutionEvent.Output -> {
                        val output = event.value
                        if (output is GradleOutput.BuildFinished) exitCode = output.exitCode
                    }

                    is GradleExecutionEvent.TestResults,
                    is GradleExecutionEvent.TestReportFailure,
                    -> {
                        // Test events are presented by the Gradle tool window.
                    }
                }
            }
            Result.success(exitCode)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /**
     * Runs a configuration through the execution orchestrator, which knows how to build
     * its process (used for Spring Boot, whose launch logic lives in core/configuration),
     * streaming its output to the run panel.
     */
    private suspend fun executeViaOrchestrator(config: RunConfiguration): Result<Int> =
        coroutineScope {
            prepareExecutionOutput(config.id)
            val session = executionOrchestrator.execute(config, projectPath)
            executionSessionId = session.id
            val outputJob =
                launch {
                    session.output.collect { output ->
                        appendExecutionOutput(output.toRunOutputLine())
                    }
                }
            try {
                when (val executionResult = session.result.filterNotNull().first()) {
                    is ExecutionResult.Success -> {
                        Result.success(executionResult.exitCode)
                    }

                    is ExecutionResult.Failure -> {
                        if (executionResult.exitCode >= 0) {
                            Result.success(executionResult.exitCode)
                        } else {
                            Result.failure(IllegalStateException(executionResult.message))
                        }
                    }

                    is ExecutionResult.Cancelled -> {
                        throw CancellationException("Execution cancelled")
                    }
                }
            } finally {
                outputJob.cancelAndJoin()
                if (executionSessionId == session.id) executionSessionId = null
            }
        }

    private suspend fun executeGo(config: RunConfiguration): Result<Int> =
        coroutineScope {
            val settings = config.settings as ConfigurationSettings.Go
            val accumulator = if (settings.command == GoCommand.TEST) GoTestJsonAccumulator() else null
            val session = executionOrchestrator.execute(config, projectPath)
            executionSessionId = session.id
            val outputJob =
                accumulator?.let { summaryAccumulator ->
                    launch {
                        session.output.collect { output ->
                            if (output is ExecutionOutput.Stdout) summaryAccumulator.accept(output.line)
                        }
                    }
                }

            val result =
                try {
                    when (val executionResult = session.result.filterNotNull().first()) {
                        is ExecutionResult.Success -> {
                            Result.success(executionResult.exitCode)
                        }

                        is ExecutionResult.Failure -> {
                            if (executionResult.exitCode >= 0) {
                                Result.success(executionResult.exitCode)
                            } else {
                                Result.failure(IllegalStateException(executionResult.message))
                            }
                        }

                        is ExecutionResult.Cancelled -> {
                            throw CancellationException("Go execution cancelled")
                        }
                    }
                } finally {
                    outputJob?.cancelAndJoin()
                    if (executionSessionId == session.id) executionSessionId = null
                }

            accumulator?.summary()?.let { summary ->
                emitEffect(
                    ConfigurationEffect.GoTestsFinished(
                        passed = summary.passed,
                        failed = summary.failed,
                        skipped = summary.skipped,
                        failedPackages = summary.failedPackages,
                    ),
                )
            }
            result
        }

    private suspend fun executeNode(config: RunConfiguration): Result<Int> =
        coroutineScope {
            updateState {
                copy(
                    outputConfigurationId = config.id,
                    executionOutput = emptyList(),
                    lastExecutionExitCode = null,
                )
            }
            val session = executionOrchestrator.execute(config, projectPath)
            executionSessionId = session.id
            val outputJob =
                launch {
                    session.output.collect { output ->
                        appendExecutionOutput(output.toRunOutputLine())
                    }
                }
            try {
                when (val executionResult = session.result.filterNotNull().first()) {
                    is ExecutionResult.Success -> {
                        Result.success(executionResult.exitCode)
                    }

                    is ExecutionResult.Failure -> {
                        if (executionResult.exitCode >= 0) {
                            Result.success(executionResult.exitCode)
                        } else {
                            Result.failure(IllegalStateException(executionResult.message))
                        }
                    }

                    is ExecutionResult.Cancelled -> {
                        throw CancellationException("Node.js execution cancelled")
                    }
                }
            } finally {
                outputJob.cancelAndJoin()
                if (executionSessionId == session.id) executionSessionId = null
            }
        }

    private suspend fun executeJava(config: RunConfiguration): Result<Int> {
        val settings = config.settings as ConfigurationSettings.Java
        return if (settings.buildTool == JavaBuildTool.GRADLE) {
            executeJavaGradle(config, settings)
        } else {
            executeJavaProcess(config)
        }
    }

    private suspend fun executeJavaGradle(
        config: RunConfiguration,
        settings: ConfigurationSettings.Java,
    ): Result<Int> {
        prepareExecutionOutput(config.id)
        val rootPath = settings.workingDirectory ?: projectPath
        val args =
            buildList {
                addAll(settings.buildArguments)
                settings.testFilter?.takeIf { it.isNotBlank() }?.let {
                    add("--tests")
                    add(it)
                }
                if (settings.programArguments.isNotEmpty()) {
                    add("--args=${settings.programArguments.joinToString(" ")}")
                }
                settings.jvmArguments.forEach { add("-D$it") }
            }
        return try {
            var exitCode = 0
            gradleExecutionService
                .runTask(GradleProject(rootPath = rootPath), settings.task, args, settings.environment)
                .collect { event ->
                    when (event) {
                        is GradleExecutionEvent.Output -> {
                            val output = event.value
                            appendExecutionOutput(output.toRunOutputLine())
                            if (output is GradleOutput.BuildFinished) exitCode = output.exitCode
                        }

                        is GradleExecutionEvent.TestResults -> {
                            val results = event.value
                            appendExecutionOutput(
                                RunOutputLine(
                                    "Tests: ${results.passedCount} passed, ${results.failedCount} failed, " +
                                        "${results.skippedCount} skipped",
                                    if (results.failedCount == 0) RunOutputType.SUCCESS else RunOutputType.ERROR,
                                ),
                            )
                        }

                        is GradleExecutionEvent.TestReportFailure -> {
                            appendExecutionOutput(
                                RunOutputLine(
                                    "Could not load test results: ${event.message}",
                                    RunOutputType.ERROR,
                                ),
                            )
                        }
                    }
                }
            Result.success(exitCode)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun executeJavaProcess(config: RunConfiguration): Result<Int> =
        coroutineScope {
            prepareExecutionOutput(config.id)
            val session = executionOrchestrator.execute(config, projectPath)
            executionSessionId = session.id
            val outputJob =
                launch {
                    session.output.collect { output ->
                        appendExecutionOutput(output.toRunOutputLine())
                    }
                }
            try {
                when (val executionResult = session.result.filterNotNull().first()) {
                    is ExecutionResult.Success -> {
                        Result.success(executionResult.exitCode)
                    }

                    is ExecutionResult.Failure -> {
                        if (executionResult.exitCode >= 0) {
                            Result.success(executionResult.exitCode)
                        } else {
                            Result.failure(IllegalStateException(executionResult.message))
                        }
                    }

                    is ExecutionResult.Cancelled -> {
                        throw CancellationException("Java execution cancelled")
                    }
                }
            } finally {
                outputJob.cancelAndJoin()
                if (executionSessionId == session.id) executionSessionId = null
            }
        }

    private suspend fun executeMesonBuild(settings: ConfigurationSettings.MesonBuild): Result<Int> {
        val command =
            buildList {
                add("meson")
                add("compile")
                add("-C")
                add(settings.buildDirectory)
                settings.target?.let { add(it) }
                addAll(settings.arguments)
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = projectPath,
            ).map { it.exitCode }
    }

    private suspend fun executeMesonRun(settings: ConfigurationSettings.MesonRun): Result<Int> {
        val executablePath = "$projectPath/${settings.buildDirectory}/${settings.executable}"

        val command =
            buildList {
                add(executablePath)
                addAll(settings.programArguments)
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            ).map { it.exitCode }
    }

    private suspend fun executeApplication(settings: ConfigurationSettings.Application): Result<Int> {
        val config =
            ProcessConfig(
                command = listOf(settings.executablePath) + settings.programArguments,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            )
        return processExecutor.start(config).map { process ->
            try {
                process.closeStdin()
                var exitCode: Int? = null
                process.output.buffer(EXECUTION_OUTPUT_LIMIT).collect { event ->
                    when (event) {
                        is ProcessOutput.Stdout -> {
                            appendExecutionOutput(
                                RunOutputLine(event.line, RunOutputType.STDOUT),
                            )
                        }

                        is ProcessOutput.Stderr -> {
                            appendExecutionOutput(
                                RunOutputLine(event.line, RunOutputType.STDERR),
                            )
                        }

                        is ProcessOutput.Exited -> {
                            exitCode = event.exitCode
                        }
                    }
                }
                exitCode ?: process.waitFor()
            } finally {
                if (process.isAlive) process.kill()
            }
        }
    }

    private suspend fun executeShellScript(settings: ConfigurationSettings.ShellScript): Result<Int> {
        val command =
            if (settings.isFile) {
                buildList {
                    settings.interpreter?.let { add(it) } ?: add("/bin/sh")
                    add(settings.script)
                    addAll(settings.arguments)
                }
            } else {
                buildList {
                    settings.interpreter?.let { add(it) } ?: add("/bin/sh")
                    add("-c")
                    add(settings.script)
                }
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            ).map { it.exitCode }
    }

    private suspend fun executeCompound(settings: ConfigurationSettings.Compound): Result<Int> =
        coroutineScope {
            require(settings.configurationIds.isNotEmpty()) { "Choose at least one configuration." }
            val children =
                settings.configurationIds.map { id ->
                    val child = configurationManager.getConfiguration(id) ?: error("Missing configuration: ${id.value}")
                    require(
                        child.settings !is ConfigurationSettings.Compound,
                    ) { "Nested compound targets are unsupported." }
                    child.launchProblem?.let { error(it) }
                    child
                }

            suspend fun runChild(child: RunConfiguration) {
                val target = prepareTarget(child, false)
                val log: (String) -> Unit = {
                    appendExecutionOutput(RunOutputLine("[${child.name}] $it", RunOutputType.STDOUT))
                }
                beforeLaunch(target, log)
                if (target.settings is TomcatLocalSettings || target.settings is TomcatRemoteSettings) {
                    val code = TomcatRunner(processExecutor, File(projectPath), log).run(target.settings)
                    check(code == 0) { "${child.name} exited with $code." }
                } else {
                    runChildProcess(target, log)
                }
            }
            if (settings.parallel) {
                children.forEach { child -> launch { runChild(child) } }
            } else {
                children.forEach { runChild(it) }
            }
            Result.success(0)
        }

    private suspend fun executeCargoBuild(settings: ConfigurationSettings.CargoBuild): Result<Int> {
        val command =
            buildList {
                add("cargo")
                add("build")
                if (settings.profile == CargoProfileType.RELEASE) add("--release")
                settings.target?.let { add("--target=$it") }
                if (settings.features.isNotEmpty()) add("--features=${settings.features.joinToString(",")}")
                if (settings.allFeatures) add("--all-features")
                if (settings.noDefaultFeatures) add("--no-default-features")
                settings.packageName?.let { add("--package=$it") }
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            ).map { it.exitCode }
    }

    private suspend fun executeCargoRun(settings: ConfigurationSettings.CargoRun): Result<Int> {
        val command =
            buildList {
                add("cargo")
                add("run")
                if (settings.profile == CargoProfileType.RELEASE) add("--release")
                settings.bin?.let { add("--bin=$it") }
                settings.example?.let { add("--example=$it") }
                if (settings.features.isNotEmpty()) add("--features=${settings.features.joinToString(",")}")
                if (settings.programArguments.isNotEmpty()) {
                    add("--")
                    addAll(settings.programArguments)
                }
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            ).map { it.exitCode }
    }

    private suspend fun executeCargoTest(settings: ConfigurationSettings.CargoTest): Result<Int> {
        val command =
            buildList {
                add("cargo")
                add("test")
                if (settings.profile == CargoProfileType.RELEASE) add("--release")
                settings.packageName?.let { add("--package=$it") }
                if (settings.lib) add("--lib")
                if (settings.doc) add("--doc")
                settings.testName?.let { add(it) }
                if (settings.nocapture || settings.testArguments.isNotEmpty()) {
                    add("--")
                    if (settings.nocapture) add("--nocapture")
                    addAll(settings.testArguments)
                }
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            ).map { it.exitCode }
    }

    private suspend fun executeCargoClippy(settings: ConfigurationSettings.CargoClippy): Result<Int> {
        val command =
            buildList {
                add("cargo")
                add("clippy")
                if (settings.fix) add("--fix")
                settings.packageName?.let { add("--package=$it") }
                if (settings.allTargets) add("--all-targets")
                if (settings.denyWarnings) {
                    add("--")
                    add("-D")
                    add("warnings")
                }
            }

        return processExecutor
            .execute(
                command = command,
                workingDirectory = settings.workingDirectory ?: projectPath,
                environment = settings.environment,
            ).map { it.exitCode }
    }

    private suspend fun executeDotNet(config: RunConfiguration): Result<Int> =
        coroutineScope {
            prepareExecutionOutput(config.id)
            val session = executionOrchestrator.execute(config, projectPath)
            executionSessionId = session.id
            val build = config.settings as? ConfigurationSettings.DotNetBuild
            val diagnostics = mutableSetOf<MsBuildDiagnostic>()
            val directory = build?.workingDirectory ?: projectPath
            val outputJob =
                launch {
                    session.output.collect { output ->
                        if (build != null && diagnostics.size < 500) {
                            val line =
                                when (output) {
                                    is ExecutionOutput.Stdout -> output.line
                                    is ExecutionOutput.Stderr -> output.line
                                    else -> ""
                                }
                            MsBuildDiagnostics.parse(line, directory)?.let { diagnostics.add(it) }
                        }
                        appendExecutionOutput(output.toRunOutputLine())
                    }
                }
            try {
                when (val executionResult = session.result.filterNotNull().first()) {
                    is ExecutionResult.Success -> {
                        Result.success(executionResult.exitCode)
                    }

                    is ExecutionResult.Failure -> {
                        if (executionResult.exitCode >= 0) {
                            Result.success(executionResult.exitCode)
                        } else {
                            Result.failure(IllegalStateException(executionResult.message))
                        }
                    }

                    is ExecutionResult.Cancelled -> {
                        throw CancellationException(".NET execution cancelled")
                    }
                }
            } finally {
                outputJob.cancelAndJoin()
                if (build != null) dotNetBuildFinished(diagnostics.toList())
                if (executionSessionId == session.id) executionSessionId = null
            }
        }

    private fun startServer(
        config: RunConfiguration,
        debug: Boolean,
        restarting: Boolean = false,
    ) {
        if (config.id in servers) return showServer(config.id)
        val concurrent = config.allowParallelRun || restarting
        if (currentState.isRunning && (servers.isEmpty() || !concurrent)) return
        if (debug && servers.values.any { it.debug }) {
            viewModelScope.launch { emitEffect(ConfigurationEffect.ShowError("Stop the other Tomcat debugger first.")) }
            return
        }
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (rejectUnavailableConfiguration(config)) return@launch
            val run = ServerRun(config, this, debug)
            servers[config.id] = run
            run.runner = TomcatRunner(processExecutor, File(projectPath)) { serverLog(run, it) }
            showServer(config.id)
            var exitCode = -1
            try {
                emitEffect(ConfigurationEffect.ConfigurationStarted(config))
                val target = prepareTarget(config, debug)
                beforeLaunch(target, { serverLog(run, it) })
                exitCode =
                    run.runner.run(target.settings, debug) {
                        if (run.session == null) {
                            val session = startDebug(target, projectPath).getOrThrow()
                            run.session = session
                            emitEffect(ConfigurationEffect.DebugConfigurationStarted(config))
                            if (target.settings is TomcatRemoteSettings) {
                                session.state.first { it == DebugState.STOPPED }
                            } else {
                                launch {
                                    session.state.first { it == DebugState.STOPPED }
                                    run.job.cancel()
                                }
                            }
                        }
                    }
            } catch (cancelled: CancellationException) {
                exitCode = CANCELLED_EXECUTION_EXIT_CODE
                throw cancelled
            } catch (failure: Exception) {
                val message = failure.message ?: "Tomcat launch failed"
                serverLog(run, message, RunOutputType.ERROR)
                emitEffect(ConfigurationEffect.ShowError(message))
            } finally {
                run.update?.cancel()
                servers.remove(config.id)
                val next = servers.keys.lastOrNull()
                if (next != null && currentState.runningConfigurationId == config.id) {
                    showServer(next)
                } else {
                    updateState {
                        copy(
                            runningServers = servers.keys.toList(),
                            isRunning = servers.isNotEmpty(),
                            runningConfigurationId = runningConfigurationId.takeUnless { it == config.id },
                            lastExecutionExitCode =
                                if (outputConfigurationId ==
                                    config.id
                                ) {
                                    exitCode
                                } else {
                                    lastExecutionExitCode
                                },
                        )
                    }
                }
                run.session?.let { withContext(NonCancellable) { stopDebug(it.id) } }
            }
            emitEffect(ConfigurationEffect.ConfigurationFinished(config, exitCode == 0, exitCode))
        }
    }

    private suspend fun beforeLaunch(
        config: RunConfiguration,
        log: (String) -> Unit,
        parents: Set<ConfigurationId> = emptySet(),
    ) {
        require(config.id !in parents) { "Circular before-launch dependency: ${config.name}" }
        val executor = TaskExecutor(processExecutor)
        for (task in config.beforeLaunch) {
            log(executor.getTaskDescription(task))
            if (task is BeforeLaunchTask.RunConfiguration) {
                val other =
                    configurationManager.getConfiguration(task.configurationId) ?: error("Missing prerequisite.")
                require(
                    other.settings !is ConfigurationSettings.Compound &&
                        other.settings !is TomcatLocalSettings && other.settings !is TomcatRemoteSettings,
                ) { "Select a finite build or application prerequisite." }
                other.launchProblem?.let { error(it) }
                val target = prepareTarget(other, false)
                beforeLaunch(target, log, parents + config.id)
                runChildProcess(target, log)
            } else {
                val result = executor.execute(task, projectPath)
                if (result is TaskResult.Failure) error(result.message)
            }
        }
    }

    private suspend fun runChildProcess(
        target: RunConfiguration,
        log: (String) -> Unit,
    ) = coroutineScope {
        // Prerequisites were already executed above, including nested configuration references.
        val session = executionOrchestrator.execute(target.copy(beforeLaunch = emptyList()), projectPath)
        val output = launch { session.output.collect { log(it.toRunOutputLine().text) } }
        try {
            when (val result = session.result.filterNotNull().first()) {
                is ExecutionResult.Success -> {
                    check(result.exitCode == 0) {
                        "${target.name} exited with ${result.exitCode}"
                    }
                }

                is ExecutionResult.Failure -> {
                    error("${target.name}: ${result.message}")
                }

                is ExecutionResult.Cancelled -> {
                    error("${target.name} was cancelled")
                }
            }
        } finally {
            if (!session.isCompleted) executionOrchestrator.stop(session.id)
            output.cancelAndJoin()
        }
    }

    private fun serverLog(
        run: ServerRun,
        text: String,
        type: RunOutputType = RunOutputType.STDOUT,
    ) {
        run.output = run.output.appendOutputLine(RunOutputLine(text, type))
        if (currentState.outputConfigurationId == run.config.id) updateState { copy(executionOutput = run.output) }
    }

    private fun showServer(id: ConfigurationId) {
        val run = servers[id] ?: return
        updateState {
            copy(
                runningServers = servers.keys.toList(),
                isRunning = true,
                runningConfigurationId = id,
                outputConfigurationId = id,
                executionOutput = run.output,
                lastExecutionExitCode = null,
            )
        }
    }

    private fun redeploy() {
        val run = servers[currentState.runningConfigurationId] ?: return
        val settings = run.config.settings as? TomcatLocalSettings ?: return
        if (run.update?.isActive == true) return
        run.update =
            run.scope.launch {
                try {
                    beforeLaunch(run.config, { serverLog(run, it) })
                    run.runner.redeploy(settings)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    serverLog(run, error.message ?: "Redeploy failed", RunOutputType.ERROR)
                }
            }
    }

    private suspend fun stopConfiguration() {
        servers[currentState.runningConfigurationId]?.let {
            it.job.cancelAndJoin()
            return
        }
        gradleExecutionService.cancel()
        executionSessionId?.let(executionOrchestrator::stop)
        executionSessionId = null
        executionJob?.cancel(CancellationException("Run configuration stopped"))
        debugSessionId?.let { sessionId ->
            stopDebug(sessionId)
            debugSessionId = null
        }
        updateState {
            copy(
                runningConfigurationId = null,
                isRunning = false,
            )
        }
    }

    private suspend fun persistConfiguration(
        configuration: RunConfiguration,
        isNew: Boolean,
        closeAfterSave: Boolean? = null,
    ) {
        val result =
            if (isNew) {
                configurationManager.addConfiguration(configuration)
            } else {
                configurationManager.updateConfiguration(configuration)
            }
        result
            .onSuccess { saved ->
                updateState {
                    copy(
                        configurations = saved.configurations,
                        activeConfigurationId = saved.activeConfigurationId,
                        recentConfigurationIds = saved.recentConfigurationIds,
                        isDialogOpen = isDialogOpen && closeAfterSave != true,
                        editingConfiguration =
                            when (closeAfterSave) {
                                null -> editingConfiguration
                                true -> null
                                false -> configuration
                            },
                        dialogError = null,
                    )
                }
                emitEffect(ConfigurationEffect.ConfigurationSaved(configuration))
            }.onFailure { error ->
                val message = "Could not save configuration. ${error.message.orEmpty()}"
                if (closeAfterSave == null) {
                    updateState { copy(error = message) }
                    emitEffect(ConfigurationEffect.ShowError(message))
                } else {
                    updateState { copy(dialogError = message) }
                }
            }
    }

    private suspend fun deleteConfiguration(id: ConfigurationId) {
        if (id in servers) {
            updateState { copy(dialogError = "Stop this server before deleting it.") }
            return
        }
        configurationManager
            .deleteConfiguration(id)
            .onSuccess { state ->
                updateState {
                    copy(
                        configurations = state.configurations,
                        editingConfiguration = editingConfiguration?.takeUnless { it.id == id },
                        dialogError = null,
                        activeConfigurationId = state.activeConfigurationId,
                        recentConfigurationIds = state.recentConfigurationIds,
                    )
                }
            }.onFailure { error ->
                updateState {
                    if (isDialogOpen) copy(dialogError = error.message) else copy(error = error.message)
                }
            }
    }

    private suspend fun duplicateConfiguration(id: ConfigurationId) {
        configurationManager
            .duplicateConfiguration(id)
            .onSuccess { duplicated ->
                updateState {
                    copy(
                        configurations = configurationManager.getState().configurations,
                        activeConfigurationId = duplicated.id,
                        recentConfigurationIds = configurationManager.getState().recentConfigurationIds,
                        editingConfiguration = if (isDialogOpen) duplicated else editingConfiguration,
                        dialogError = null,
                    )
                }
                emitEffect(ConfigurationEffect.ConfigurationSaved(duplicated))
            }.onFailure { error ->
                updateState {
                    if (isDialogOpen) copy(dialogError = error.message) else copy(error = error.message)
                }
            }
    }

    private suspend fun makePermanent(id: ConfigurationId) {
        configurationManager
            .makePermanent(id)
            .onSuccess { state ->
                updateState { copy(configurations = state.configurations) }
            }
    }

    private suspend fun moveToFolder(
        id: ConfigurationId,
        folderName: String?,
    ) {
        configurationManager
            .moveToFolder(id, folderName)
            .onSuccess { state ->
                updateState { copy(configurations = state.configurations) }
            }
    }

    private fun openDialog(configuration: RunConfiguration? = null) {
        updateState {
            copy(
                isDialogOpen = true,
                dialogError = null,
                editingConfiguration = configuration,
                poetryPlugins = emptySet(),
            )
        }
        val settings = configuration?.settings as? ConfigurationSettings.Poetry ?: return
        viewModelScope.launch {
            val result =
                processExecutor
                    .executeRaw(
                        ProcessConfig(
                            listOf("poetry", "--no-ansi", "--no-interaction", "list"),
                            settings.workingDirectory ?: projectPath,
                            timeoutMillis = 5000,
                        ),
                    ).getOrNull()
            val plugins = poetryPlugins(result?.takeIf { it.isSuccess }?.stdout.orEmpty())
            updateState {
                if (editingConfiguration?.id == configuration.id) copy(poetryPlugins = plugins) else this
            }
        }
    }

    private fun editConfiguration(id: ConfigurationId) {
        val config = currentState.configurations.find { it.id == id }
        openDialog(config)
    }

    private fun createNewConfiguration(type: ConfigurationType) {
        val template = currentState.configurations.firstOrNull { it.type == type && it.useAsTemplate }
        val newConfig =
            template?.copy(
                id = ConfigurationId.generate(),
                name = defaultNameForType(type),
                useAsTemplate = false,
                isTemporary = false,
            ) ?: createConfigurationForType(type, defaultNameForType(type))
        openDialog(newConfig)
    }

    private suspend fun createRecommendedConfiguration() {
        val recommendedType = detectRecommendedType()
        if (recommendedType == null) {
            val suggested = pythonTargets().firstOrNull()
            if (suggested != null) {
                val existing = currentState.configurations.firstOrNull { it.id == suggested.id }
                return openDialog(existing ?: suggested.copy(id = ConfigurationId.generate()))
            }
            return openDialog()
        }
        val recommendedConfig = createConfigurationForType(recommendedType, recommendedNameForType(recommendedType))
        openDialog(recommendedConfig)
    }

    private fun detectRecommendedType(): ConfigurationType? {
        if (projectPath.isBlank()) return null
        val root = File(projectPath)

        fun exists(name: String): Boolean = File(root, name).exists()

        val hasGradleSettings = exists("settings.gradle.kts") || exists("settings.gradle")
        val hasGradleBuild = exists("build.gradle.kts") || exists("build.gradle")
        if (hasGradleSettings || hasGradleBuild) {
            return if (isJavaProject(root)) ConfigurationType.JAVA_RUN else ConfigurationType.GRADLE
        }
        if (exists("pom.xml") && isJavaProject(root)) return ConfigurationType.JAVA_RUN
        if (exists("Cargo.toml")) return ConfigurationType.CARGO_RUN
        if (exists("go.mod")) return ConfigurationType.GO_RUN
        if (exists("package.json")) return ConfigurationType.NODE_RUN
        if (dotNet().startup != null) return ConfigurationType.DOTNET_RUN
        if (dotNet().entry != null) return ConfigurationType.DOTNET_BUILD
        if (exists("meson.build")) return ConfigurationType.MESON_BUILD
        if (exists("CMakeLists.txt")) return ConfigurationType.CMAKE_BUILD
        return null
    }

    private fun createConfigurationForType(
        type: ConfigurationType,
        name: String,
    ): RunConfiguration =
        when (type) {
            ConfigurationType.GRADLE -> {
                configurationManager.createGradleConfiguration(
                    name = name,
                    taskPath = "build",
                )
            }

            ConfigurationType.MESON_BUILD -> {
                configurationManager.createMesonBuildConfiguration(
                    name = name,
                )
            }

            ConfigurationType.CMAKE_BUILD -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.CMAKE_BUILD,
                    settings = ConfigurationSettings.CMakeBuild(),
                )
            }

            ConfigurationType.MESON_RUN -> {
                configurationManager.createMesonRunConfiguration(
                    name = name,
                    executable = "",
                )
            }

            ConfigurationType.APPLICATION -> {
                configurationManager.createApplicationConfiguration(
                    name = name,
                    executablePath = "",
                )
            }

            ConfigurationType.SHELL_SCRIPT -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.SHELL_SCRIPT,
                    settings = ConfigurationSettings.ShellScript(script = ""),
                )
            }

            ConfigurationType.COMPOUND -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.COMPOUND,
                    settings = ConfigurationSettings.Compound(configurationIds = emptyList()),
                )
            }

            ConfigurationType.PYTHON -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.PYTHON,
                    settings = ConfigurationSettings.Python(scriptPath = ""),
                )
            }

            ConfigurationType.POETRY -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.POETRY,
                    settings =
                        ConfigurationSettings.Poetry(
                            command = PoetryCommand.RUN,
                        ),
                )
            }

            ConfigurationType.UV -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.UV,
                    settings = ConfigurationSettings.Uv(command = su.kidoz.jetaprog.configuration.UvCommand.RUN),
                )
            }

            ConfigurationType.CARGO_BUILD -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.CARGO_BUILD,
                    settings = ConfigurationSettings.CargoBuild(),
                )
            }

            ConfigurationType.CARGO_RUN -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.CARGO_RUN,
                    settings = ConfigurationSettings.CargoRun(),
                )
            }

            ConfigurationType.CARGO_TEST -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.CARGO_TEST,
                    settings = ConfigurationSettings.CargoTest(),
                )
            }

            ConfigurationType.CARGO_CLIPPY -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.CARGO_CLIPPY,
                    settings = ConfigurationSettings.CargoClippy(),
                )
            }

            ConfigurationType.GO_BUILD,
            ConfigurationType.GO_RUN,
            ConfigurationType.GO_TEST,
            -> {
                val command =
                    when (type) {
                        ConfigurationType.GO_BUILD -> GoCommand.BUILD
                        ConfigurationType.GO_RUN -> GoCommand.RUN
                        ConfigurationType.GO_TEST -> GoCommand.TEST
                    }
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = type,
                    settings =
                        ConfigurationSettings.Go(
                            command = command,
                            packagePattern = if (command == GoCommand.RUN) "." else "./...",
                            arguments = if (command == GoCommand.TEST) listOf("-json") else emptyList(),
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.GO_DEBUG -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.GO_DEBUG,
                    settings =
                        ConfigurationSettings.GoDebug(
                            program = ".",
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.NODE_RUN,
            ConfigurationType.NODE_BUILD,
            ConfigurationType.NODE_TEST,
            -> {
                val script =
                    when (type) {
                        ConfigurationType.NODE_RUN -> "start"
                        ConfigurationType.NODE_BUILD -> "build"
                        ConfigurationType.NODE_TEST -> "test"
                    }
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = type,
                    settings =
                        ConfigurationSettings.Node(
                            packageManager = detectNodePackageManager(),
                            script = script,
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.JAVA_RUN,
            ConfigurationType.JAVA_DEBUG,
            ConfigurationType.JAVA_TEST,
            -> {
                val command =
                    when (type) {
                        ConfigurationType.JAVA_RUN -> JavaCommand.RUN
                        ConfigurationType.JAVA_DEBUG -> JavaCommand.DEBUG
                        ConfigurationType.JAVA_TEST -> JavaCommand.TEST
                    }
                val buildTool = detectJavaBuildTool()
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = type,
                    settings =
                        ConfigurationSettings.Java(
                            command = command,
                            buildTool = buildTool,
                            task =
                                when {
                                    command == JavaCommand.TEST -> "test"
                                    buildTool == JavaBuildTool.GRADLE -> "run"
                                    else -> "compile exec:java"
                                },
                            executable = detectJavaBuildExecutable(buildTool),
                            mainClass = detectJavaMainClass(buildTool),
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.DOTNET_BUILD -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOTNET_BUILD,
                    settings =
                        ConfigurationSettings.DotNetBuild(
                            targetPath = dotNet().entry,
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.DOTNET_RUN -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOTNET_RUN,
                    settings =
                        ConfigurationSettings.DotNetRun(
                            projectPath = dotNet().startup?.path,
                            targetFramework = dotNet().startup?.framework,
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.DOTNET_TEST -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOTNET_TEST,
                    settings =
                        ConfigurationSettings.DotNetTest(
                            targetPath = dotNet().entry,
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.DOTNET_DEBUG -> {
                val startup = dotNet().startup
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOTNET_DEBUG,
                    settings =
                        ConfigurationSettings.DotNetDebug(
                            projectPath = startup?.path,
                            targetFramework = startup?.framework,
                            assemblyName = startup?.assembly,
                            workingDirectory = projectPath.ifBlank { null },
                        ),
                )
            }

            ConfigurationType.TOMCAT_LOCAL -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.TOMCAT_LOCAL,
                    storeAsProjectFile = false,
                    settings =
                        TomcatLocalSettings(
                            tomcatHome = "",
                            deploymentSource =
                                su.kidoz.jetaprog.configuration.DeploymentSource
                                    .WarFile(""),
                        ),
                )
            }

            ConfigurationType.TOMCAT_REMOTE -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.TOMCAT_REMOTE,
                    storeAsProjectFile = false,
                    settings =
                        TomcatRemoteSettings(
                            host = "localhost",
                            username = "",
                            password = "",
                            deploymentSource =
                                su.kidoz.jetaprog.configuration.DeploymentSource
                                    .WarFile(""),
                        ),
                )
            }

            ConfigurationType.SPRING_BOOT -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.SPRING_BOOT,
                    settings = SpringBootSettings(mainClass = ""),
                )
            }

            ConfigurationType.DOCKER_BUILD -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOCKER_BUILD,
                    settings = DockerBuildSettings(imageName = ""),
                )
            }

            ConfigurationType.DOCKER_RUN -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOCKER_RUN,
                    settings = DockerRunSettings(imageName = ""),
                )
            }

            ConfigurationType.DOCKER_COMPOSE -> {
                RunConfiguration(
                    id = ConfigurationId.generate(),
                    name = name,
                    type = ConfigurationType.DOCKER_COMPOSE,
                    settings = DockerComposeSettings(),
                )
            }
        }

    private fun defaultNameForType(type: ConfigurationType): String =
        when (type) {
            ConfigurationType.GRADLE -> "New Gradle Configuration"
            ConfigurationType.MESON_BUILD -> "New Meson Build"
            ConfigurationType.CMAKE_BUILD -> "New CMake Build"
            ConfigurationType.MESON_RUN -> "New Meson Run"
            ConfigurationType.APPLICATION -> "New Application"
            ConfigurationType.SHELL_SCRIPT -> "New Shell Script"
            ConfigurationType.COMPOUND -> "New Compound"
            ConfigurationType.PYTHON -> "New Python Script"
            ConfigurationType.POETRY -> "New Poetry Command"
            ConfigurationType.UV -> "New uv Command"
            ConfigurationType.CARGO_BUILD -> "New Cargo Build"
            ConfigurationType.CARGO_RUN -> "New Cargo Run"
            ConfigurationType.CARGO_TEST -> "New Cargo Test"
            ConfigurationType.CARGO_CLIPPY -> "New Cargo Clippy"
            ConfigurationType.GO_BUILD -> "New Go Build"
            ConfigurationType.GO_RUN -> "New Go Run"
            ConfigurationType.GO_TEST -> "New Go Test"
            ConfigurationType.GO_DEBUG -> "New Go Debug"
            ConfigurationType.NODE_RUN -> "New Node.js Run"
            ConfigurationType.NODE_BUILD -> "New Node.js Build"
            ConfigurationType.NODE_TEST -> "New Node.js Test"
            ConfigurationType.JAVA_RUN -> "New Java Run"
            ConfigurationType.JAVA_DEBUG -> "New Java Debug"
            ConfigurationType.JAVA_TEST -> "New Java Test"
            ConfigurationType.DOTNET_BUILD -> "New .NET Build"
            ConfigurationType.DOTNET_RUN -> "New .NET Run"
            ConfigurationType.DOTNET_TEST -> "New .NET Test"
            ConfigurationType.DOTNET_DEBUG -> "New .NET Debug"
            ConfigurationType.TOMCAT_LOCAL -> "New Tomcat Local"
            ConfigurationType.TOMCAT_REMOTE -> "New Tomcat Remote"
            ConfigurationType.SPRING_BOOT -> "New Spring Boot"
            ConfigurationType.DOCKER_BUILD -> "New Docker Build"
            ConfigurationType.DOCKER_RUN -> "New Docker Run"
            ConfigurationType.DOCKER_COMPOSE -> "New Docker Compose"
        }

    private fun recommendedNameForType(type: ConfigurationType): String =
        when (type) {
            ConfigurationType.GRADLE -> "Gradle Build"
            ConfigurationType.MESON_BUILD -> "Meson Build"
            ConfigurationType.CMAKE_BUILD -> "CMake Build"
            ConfigurationType.MESON_RUN -> "Meson Run"
            ConfigurationType.APPLICATION -> "Application"
            ConfigurationType.SHELL_SCRIPT -> "Shell Script"
            ConfigurationType.COMPOUND -> "Compound"
            ConfigurationType.PYTHON -> "Python"
            ConfigurationType.POETRY -> "Poetry Run"
            ConfigurationType.UV -> "uv Run"
            ConfigurationType.CARGO_BUILD -> "Cargo Build"
            ConfigurationType.CARGO_RUN -> "Cargo Run"
            ConfigurationType.CARGO_TEST -> "Cargo Test"
            ConfigurationType.CARGO_CLIPPY -> "Cargo Clippy"
            ConfigurationType.GO_BUILD -> "Go Build"
            ConfigurationType.GO_RUN -> "Go Run"
            ConfigurationType.GO_TEST -> "Go Test"
            ConfigurationType.GO_DEBUG -> "Go Debug"
            ConfigurationType.NODE_RUN -> "Node.js Run"
            ConfigurationType.NODE_BUILD -> "Node.js Build"
            ConfigurationType.NODE_TEST -> "Node.js Test"
            ConfigurationType.JAVA_RUN -> "Java Run"
            ConfigurationType.JAVA_DEBUG -> "Java Debug"
            ConfigurationType.JAVA_TEST -> "Java Test"
            ConfigurationType.DOTNET_BUILD -> ".NET Build"
            ConfigurationType.DOTNET_RUN -> ".NET Run"
            ConfigurationType.DOTNET_TEST -> ".NET Test"
            ConfigurationType.DOTNET_DEBUG -> ".NET Debug"
            ConfigurationType.TOMCAT_LOCAL -> "Tomcat Local"
            ConfigurationType.TOMCAT_REMOTE -> "Tomcat Remote"
            ConfigurationType.SPRING_BOOT -> "Spring Boot"
            ConfigurationType.DOCKER_BUILD -> "Docker Build"
            ConfigurationType.DOCKER_RUN -> "Docker Run"
            ConfigurationType.DOCKER_COMPOSE -> "Docker Compose"
        }

    private fun detectNodePackageManager(): NodePackageManager {
        if (projectPath.isBlank()) return NodePackageManager.NPM
        val root = File(projectPath)
        return when {
            File(root, "pnpm-lock.yaml").exists() -> NodePackageManager.PNPM
            File(root, "yarn.lock").exists() -> NodePackageManager.YARN
            File(root, "bun.lock").exists() || File(root, "bun.lockb").exists() -> NodePackageManager.BUN
            else -> NodePackageManager.NPM
        }
    }

    private fun isJavaProject(root: File): Boolean {
        if (File(root, "src/main/java").exists()) return true
        val buildFile =
            File(root, "build.gradle.kts").takeIf(File::exists)
                ?: File(root, "build.gradle").takeIf(File::exists)
                ?: File(root, "pom.xml").takeIf(File::exists)
                ?: return false
        return runCatching {
            val content = buildFile.readText()
            content.contains("maven-compiler-plugin") ||
                content.contains("maven.compiler.source") ||
                JAVA_BUILD_PLUGIN_PATTERN.containsMatchIn(content)
        }.getOrDefault(false)
    }

    private fun detectJavaBuildTool(): JavaBuildTool =
        if (projectPath.isNotBlank() && File(projectPath, "pom.xml").exists()) {
            JavaBuildTool.MAVEN
        } else {
            JavaBuildTool.GRADLE
        }

    private fun detectJavaBuildExecutable(buildTool: JavaBuildTool): String? {
        if (projectPath.isBlank() || buildTool == JavaBuildTool.GRADLE) return null
        val root = File(projectPath)
        return su.kidoz.jetaprog.build.maven
            .mavenLauncher(root)
            .takeUnless { it == "mvn" }
    }

    private fun detectJavaMainClass(buildTool: JavaBuildTool): String? {
        if (projectPath.isBlank()) return null
        val root = File(projectPath)
        val buildFile =
            when (buildTool) {
                JavaBuildTool.GRADLE -> {
                    File(root, "build.gradle.kts").takeIf(File::exists)
                        ?: File(root, "build.gradle").takeIf(File::exists)
                }

                JavaBuildTool.MAVEN -> {
                    File(root, "pom.xml").takeIf(File::exists)
                }
            } ?: return null
        val pattern = if (buildTool == JavaBuildTool.GRADLE) JAVA_GRADLE_MAIN_PATTERN else JAVA_MAVEN_MAIN_PATTERN
        return runCatching {
            pattern
                .find(buildFile.readText())
                ?.groupValues
                ?.get(1)
                ?.trim()
        }.getOrNull()
    }

    private fun closeDialog() {
        updateState { copy(isDialogOpen = false, dialogError = null, editingConfiguration = null) }
    }

    private suspend fun saveFromDialog(
        configuration: RunConfiguration,
        closeAfterSave: Boolean,
    ) {
        val configurations = currentState.configurations
        val problem = configuration.nameProblem(configurations) ?: configuration.validationProblem
        if (problem != null) {
            updateState { copy(dialogError = problem) }
            return
        }
        persistConfiguration(configuration, configurations.none { it.id == configuration.id }, closeAfterSave)
    }

    private fun clearError() {
        updateState { copy(error = null) }
    }

    private fun clearExecutionOutput() {
        servers[currentState.outputConfigurationId]?.output = emptyList()
        updateState {
            val keepOutputSelected = isRunning && runningConfigurationId == outputConfigurationId
            copy(
                outputConfigurationId = if (keepOutputSelected) outputConfigurationId else null,
                executionOutput = emptyList(),
                lastExecutionExitCode = if (keepOutputSelected) lastExecutionExitCode else null,
            )
        }
    }

    private fun prepareExecutionOutput(configurationId: ConfigurationId) {
        updateState {
            copy(
                outputConfigurationId = configurationId,
                executionOutput = emptyList(),
                lastExecutionExitCode = null,
            )
        }
    }

    private fun appendExecutionOutput(line: RunOutputLine) {
        updateState {
            copy(executionOutput = executionOutput.appendOutputLine(line))
        }
    }

    private fun ExecutionOutput.toRunOutputLine(): RunOutputLine =
        when (this) {
            is ExecutionOutput.Stdout -> {
                RunOutputLine(line, RunOutputType.STDOUT)
            }

            is ExecutionOutput.Stderr -> {
                RunOutputLine(line, RunOutputType.STDERR)
            }

            is ExecutionOutput.Status -> {
                RunOutputLine(message, RunOutputType.INFO)
            }

            is ExecutionOutput.TaskStarted -> {
                RunOutputLine("Starting: $taskDescription", RunOutputType.INFO)
            }

            is ExecutionOutput.TaskCompleted -> {
                val type = if (success) RunOutputType.SUCCESS else RunOutputType.ERROR
                val action = if (success) "Finished" else "Failed"
                RunOutputLine("$action: $taskDescription", type)
            }

            is ExecutionOutput.MainExecutionStarted -> {
                RunOutputLine("Starting: $configurationName", RunOutputType.INFO)
            }

            is ExecutionOutput.ExecutionFinished -> {
                when (val executionResult = result) {
                    is ExecutionResult.Success -> {
                        RunOutputLine(
                            "Process finished with exit code ${executionResult.exitCode}",
                            RunOutputType.SUCCESS,
                        )
                    }

                    is ExecutionResult.Failure -> {
                        RunOutputLine(executionResult.message, RunOutputType.ERROR)
                    }

                    is ExecutionResult.Cancelled -> {
                        RunOutputLine("Process cancelled", RunOutputType.ERROR)
                    }
                }
            }
        }

    private fun GradleOutput.toRunOutputLine(): RunOutputLine =
        when (this) {
            is GradleOutput.Stdout -> {
                RunOutputLine(line, RunOutputType.STDOUT)
            }

            is GradleOutput.Stderr -> {
                RunOutputLine(line, RunOutputType.STDERR)
            }

            is GradleOutput.TaskStarted -> {
                RunOutputLine("Starting task: $taskPath", RunOutputType.INFO)
            }

            is GradleOutput.TaskCompleted -> {
                val success =
                    outcome != su.kidoz.jetaprog.build.gradle.TaskOutcome.FAILED &&
                        outcome != su.kidoz.jetaprog.build.gradle.TaskOutcome.CANCELLED
                RunOutputLine(
                    "$taskPath $outcome",
                    if (success) RunOutputType.INFO else RunOutputType.ERROR,
                )
            }

            is GradleOutput.BuildFinished -> {
                RunOutputLine(
                    if (success) "BUILD SUCCESSFUL" else "BUILD FAILED (exit code $exitCode)",
                    if (success) RunOutputType.SUCCESS else RunOutputType.ERROR,
                )
            }
        }

    private suspend fun pythonTargets(): List<RunConfiguration> =
        if (discoverPython()) configurationDiscovery.pythonConfigurations(projectPath) else emptyList()

    private suspend fun refreshPython() {
        if (projectPath.isBlank()) return
        val newState = configurationManager.refreshPython(pythonTargets())
        updateState {
            copy(configurations = newState.configurations, activeConfigurationId = newState.activeConfigurationId)
        }
    }

    private suspend fun refreshDotNet() {
        val next = configurationManager.refreshDotNet(configurationDiscovery.dotNetConfigurations(projectPath))
        updateState {
            val current = editingConfiguration
            val editing =
                if (current?.id?.value?.startsWith("dotnet:") == true) {
                    next.configurations.find { it.id == current.id } ?: next.activeConfiguration
                } else {
                    current
                }
            copy(
                configurations = next.configurations,
                activeConfigurationId = next.activeConfigurationId,
                editingConfiguration = editing,
            )
        }
    }

    private suspend fun discoverConfigurations(projectPath: String) {
        val existingNames = currentState.configurations.map { it.name }.toSet()

        // Use the configuration discovery service to detect project types and create configs
        val discoveredConfigs =
            configurationDiscovery.discoverConfigurations(
                projectPath = projectPath,
                existingNames = existingNames,
                // Generated Python targets are reconciled exactly once below.
                includePython = false,
            )

        // Add all discovered configurations
        for (config in discoveredConfigs) {
            if (!config.id.value.startsWith("python:") && !config.id.value.startsWith("dotnet:")) {
                configurationManager.addConfiguration(config)
            }
        }
        refreshPython()
        refreshDotNet()

        // Update state with new configurations
        val newState = configurationManager.getState()
        updateState {
            copy(
                configurations = newState.configurations,
                activeConfigurationId = newState.activeConfigurationId,
            )
        }

        if (discoveredConfigs.isNotEmpty()) {
            emitEffect(
                ConfigurationEffect.ShowSuccess(
                    "Discovered ${discoveredConfigs.size} configuration(s)",
                ),
            )
        }
    }
}

private val JAVA_BUILD_PLUGIN_PATTERN =
    Regex("""(?m)(\bjava\b|id\s*\(\s*["']java(?:-library)?["']\s*\)|id\s+["']java(?:-library)?["'])""")
private val JAVA_GRADLE_MAIN_PATTERN = Regex("""mainClass(?:\.set\s*\(|\s*=\s*)["']([^"']+)["']""")
private val JAVA_MAVEN_MAIN_PATTERN = Regex("""<mainClass>\s*([^<]+)\s*</mainClass>""")
