package su.kidoz.jetaprog.configuration.execution

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.configuration.CargoProfileType
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.DockerBuildSettings
import su.kidoz.jetaprog.configuration.DockerComposeSettings
import su.kidoz.jetaprog.configuration.DockerRunSettings
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.PYTHON_ENTRY_POINT
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.SpringBootDevServerSettings
import su.kidoz.jetaprog.configuration.SpringBootSettings
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.gradleCommand
import su.kidoz.jetaprog.configuration.launchEnvironment
import su.kidoz.jetaprog.configuration.mavenLaunch
import su.kidoz.jetaprog.configuration.pythonProblem
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessOutput
import su.kidoz.jetaprog.platform.process.RunningProcess
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrates the execution of run configurations.
 *
 * Coordinates before-launch tasks and main execution, providing output streaming
 * and lifecycle management for execution sessions.
 */
public data class NativeBuildToolPaths(
    val cmake: String = "cmake",
    val meson: String = "meson",
)

public class ExecutionOrchestrator(
    private val processExecutor: ProcessExecutor,
    private val scope: CoroutineScope,
    private val buildTools: () -> NativeBuildToolPaths = { NativeBuildToolPaths() },
    private val onBuildDiagnostic: (CompilerDiagnostic) -> Unit = {},
    private val onBuildStart: (String) -> Unit = {},
    private val dotNetTools: () -> DotNetToolchain = { DotNetToolchain() },
) : Disposable {
    private val taskExecutor = TaskExecutor(processExecutor)
    private val activeSessions = ConcurrentHashMap<String, ExecutionSession>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeProcesses = ConcurrentHashMap<String, RunningProcess>()

    @Volatile
    private var disposed = false

    /**
     * Execute a run configuration.
     *
     * @param configuration The configuration to execute.
     * @param workspacePath The workspace root path.
     * @param onOutput Receives every event in order on the execution coroutine before the result is published.
     * @return The execution session.
     */
    public fun execute(
        configuration: RunConfiguration,
        workspacePath: String,
        onOutput: ((ExecutionOutput) -> Unit)? = null,
    ): ExecutionSession {
        check(!disposed) { "ExecutionOrchestrator has been disposed" }

        val session =
            ExecutionSession(
                id = ExecutionSession.generateId(),
                configuration = configuration,
            )

        session.onOutput = onOutput
        activeSessions[session.id] = session
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                val result =
                    try {
                        executeInternal(session, workspacePath)
                    } catch (_: CancellationException) {
                        ExecutionResult.Cancelled
                    } catch (error: Exception) {
                        ExecutionResult.Failure(error.message ?: "Unknown error", phase = ExecutionPhase.MAIN)
                    }
                try {
                    withContext(NonCancellable) {
                        session.emitOutput(ExecutionOutput.ExecutionFinished(result))
                    }
                } finally {
                    session.setResult(result)
                }
            }
        activeJobs[session.id] = job
        job.invokeOnCompletion {
            // A stop can race dispatch of the very first instruction.
            if (!session.isCompleted) session.setResult(ExecutionResult.Cancelled)
            session.onOutput = null
            cleanup(session.id)
        }
        job.start()

        return session
    }

    /**
     * Stop an execution session.
     *
     * @param sessionId The session ID to stop.
     */
    public fun stop(sessionId: String) {
        activeSessions[sessionId]?.stop()
        activeProcesses[sessionId]?.kill()
        activeJobs[sessionId]?.cancel()
    }

    /**
     * Get an active session by ID.
     */
    public fun getSession(sessionId: String): ExecutionSession? = activeSessions[sessionId]

    /**
     * Get all active sessions.
     */
    public fun getActiveSessions(): List<ExecutionSession> = activeSessions.values.filter { !it.isCompleted }

    private suspend fun executeInternal(
        session: ExecutionSession,
        workspacePath: String,
    ): ExecutionResult {
        session.configuration.settings.pythonProblem?.let {
            return ExecutionResult.Failure(it)
        }
        // Execute before-launch tasks
        val beforeLaunchTasks = session.configuration.beforeLaunch
        if (beforeLaunchTasks.isNotEmpty()) {
            session.updateState(ExecutionState.RUNNING_TASKS)
            for ((index, task) in beforeLaunchTasks.withIndex()) {
                if (session.isStopRequested) {
                    return ExecutionResult.Cancelled
                }
                val description = taskExecutor.getTaskDescription(task)
                session.emitOutput(
                    ExecutionOutput.TaskStarted(
                        taskIndex = index,
                        taskDescription = description,
                    ),
                )
                val result = taskExecutor.execute(task, workspacePath)
                val success = result is TaskResult.Success
                session.emitOutput(
                    ExecutionOutput.TaskCompleted(
                        taskIndex = index,
                        taskDescription = description,
                        success = success,
                    ),
                )
                if (!success) {
                    val failure = result as TaskResult.Failure
                    return ExecutionResult.Failure(
                        message = "Before-launch task failed: ${failure.message}",
                        exitCode = failure.exitCode,
                        phase = ExecutionPhase.BEFORE_LAUNCH,
                    )
                }
            }
        }
        // Check for stop request before main execution
        if (session.isStopRequested) {
            return ExecutionResult.Cancelled
        }
        // Execute main configuration
        session.updateState(ExecutionState.RUNNING)
        session.emitOutput(
            ExecutionOutput.MainExecutionStarted(session.configuration.name),
        )
        return executeMainConfiguration(session, workspacePath)
    }

    private suspend fun executeMainConfiguration(
        session: ExecutionSession,
        workspacePath: String,
    ): ExecutionResult {
        val settings = session.configuration.settings

        return when (settings) {
            is ConfigurationSettings.CMakeBuild -> {
                executeCMakeBuild(session, settings, workspacePath)
            }

            is ConfigurationSettings.MesonBuild -> {
                executeMesonBuild(session, settings, workspacePath)
            }

            else -> {
                val processConfig =
                    buildProcessConfig(settings, workspacePath)
                        ?: return ExecutionResult.Failure("Unsupported configuration type")
                executeProcessConfig(session, processConfig)
            }
        }
    }

    private suspend fun executeCMakeBuild(
        session: ExecutionSession,
        settings: ConfigurationSettings.CMakeBuild,
        workspacePath: String,
    ): ExecutionResult {
        onBuildStart("cmake")
        val cmake = settings.cmakeExecutable.ifBlank { buildTools().cmake }
        val cache =
            if (settings.preset != null) {
                null
            } else {
                java.io.File(settings.buildDirectory).let { dir ->
                    val abs = if (dir.isAbsolute) dir else java.io.File(workspacePath, settings.buildDirectory)
                    abs.resolve("CMakeCache.txt")
                }
            }
        if (settings.preset != null || cache?.isFile != true) {
            val configureCommand =
                buildList {
                    add(cmake)
                    if (settings.preset != null) {
                        add("--preset")
                        add(settings.preset)
                    } else {
                        add("-S")
                        add(workspacePath)
                        add("-B")
                        add(settings.buildDirectory)
                        if (NativeExecutablePaths.isNinjaAvailable()) {
                            add("-G")
                            add("Ninja")
                        }
                        add("-DCMAKE_BUILD_TYPE=${settings.buildType}")
                    }
                    add("-DCMAKE_EXPORT_COMPILE_COMMANDS=ON")
                }
            val configured =
                executeProcessConfig(
                    session,
                    ProcessConfig(
                        command = configureCommand,
                        workingDirectory = workspacePath,
                        environment = settings.environment,
                    ),
                )
            if (configured !is ExecutionResult.Success) return configured
            if (session.isStopRequested) return ExecutionResult.Cancelled
        }
        val buildConfig = buildCMakeBuildConfig(settings, workspacePath)
        return executeProcessConfig(session, buildConfig)
    }

    private suspend fun executeMesonBuild(
        session: ExecutionSession,
        settings: ConfigurationSettings.MesonBuild,
        workspacePath: String,
    ): ExecutionResult {
        onBuildStart("meson")
        val meson = settings.mesonExecutable.ifBlank { buildTools().meson }
        val buildDir =
            java.io.File(settings.buildDirectory).let { dir ->
                if (dir.isAbsolute) dir else java.io.File(workspacePath, settings.buildDirectory)
            }
        if (!java.io.File(buildDir, "meson-private/coredata.dat").isFile) {
            val configured =
                executeProcessConfig(
                    session,
                    ProcessConfig(
                        command =
                            listOf(
                                meson,
                                "setup",
                                settings.buildDirectory,
                                "--buildtype=${settings.buildType.value}",
                            ),
                        workingDirectory = workspacePath,
                    ),
                )
            if (configured !is ExecutionResult.Success) return configured
            if (session.isStopRequested) return ExecutionResult.Cancelled
        }
        return executeProcessConfig(session, buildMesonBuildConfig(settings, workspacePath))
    }

    private suspend fun executeProcessConfig(
        session: ExecutionSession,
        processConfig: ProcessConfig,
    ): ExecutionResult =
        processExecutor.start(processConfig).fold(
            onSuccess = { process ->
                activeProcesses[session.id] = process
                val baseDir = processConfig.workingDirectory ?: ""
                process.output.collect { output ->
                    if (session.isStopRequested) {
                        process.kill()
                        return@collect
                    }

                    when (output) {
                        is ProcessOutput.Stdout -> {
                            CompilerDiagnosticParser.parse(output.line, baseDir)?.let(onBuildDiagnostic)
                            session.emitOutput(ExecutionOutput.Stdout(output.line))
                        }

                        is ProcessOutput.Stderr -> {
                            CompilerDiagnosticParser.parse(output.line, baseDir)?.let(onBuildDiagnostic)
                            session.emitOutput(ExecutionOutput.Stderr(output.line))
                        }

                        is ProcessOutput.Exited -> {
                            // Exit is handled after collection
                        }
                    }
                }

                if (session.isStopRequested) {
                    ExecutionResult.Cancelled
                } else {
                    val exitCode = process.waitFor()
                    if (exitCode == 0) {
                        ExecutionResult.Success(exitCode)
                    } else {
                        ExecutionResult.Failure(
                            message = "Process exited with code $exitCode",
                            exitCode = exitCode,
                        )
                    }
                }
            },
            onFailure = { error ->
                ExecutionResult.Failure(error.message ?: "Failed to start process")
            },
        )

    private fun buildProcessConfig(
        settings: ConfigurationSettings,
        workspacePath: String,
    ): ProcessConfig? =
        when (settings) {
            is ConfigurationSettings.Gradle -> buildGradleConfig(settings, workspacePath)

            is ConfigurationSettings.MesonBuild -> buildMesonBuildConfig(settings, workspacePath)

            is ConfigurationSettings.CMakeBuild -> buildCMakeBuildConfig(settings, workspacePath)

            is ConfigurationSettings.MesonRun -> buildMesonRunConfig(settings, workspacePath)

            is ConfigurationSettings.Python -> buildPythonConfig(settings, workspacePath)

            is ConfigurationSettings.Poetry -> buildPoetryConfig(settings, workspacePath)

            is ConfigurationSettings.Uv -> buildUvConfig(settings, workspacePath)

            is ConfigurationSettings.CargoBuild -> buildCargoBuildConfig(settings, workspacePath)

            is ConfigurationSettings.CargoRun -> buildCargoRunConfig(settings, workspacePath)

            is ConfigurationSettings.CargoTest -> buildCargoTestConfig(settings, workspacePath)

            is ConfigurationSettings.CargoClippy -> buildCargoClippyConfig(settings, workspacePath)

            is ConfigurationSettings.Go -> buildGoConfig(settings, workspacePath)

            is ConfigurationSettings.GoDebug -> null

            is ConfigurationSettings.Node -> buildNodeConfig(settings, workspacePath)

            is ConfigurationSettings.Java -> buildJavaConfig(settings, workspacePath)

            is ConfigurationSettings.DotNetBuild -> buildDotNetBuildConfig(settings, workspacePath)

            is ConfigurationSettings.DotNetRun -> buildDotNetRunConfig(settings, workspacePath)

            is ConfigurationSettings.DotNetTest -> buildDotNetTestConfig(settings, workspacePath)

            is ConfigurationSettings.DotNetDebug -> null

            is ConfigurationSettings.Application -> buildApplicationConfig(settings, workspacePath)

            is ConfigurationSettings.ShellScript -> buildShellScriptConfig(settings, workspacePath)

            is ConfigurationSettings.Compound -> null

            // Compound requires special handling
            // Server configurations require their own managers
            is TomcatLocalSettings -> null

            is TomcatRemoteSettings -> null

            is SpringBootSettings -> buildSpringBootConfig(settings, workspacePath)

            is SpringBootDevServerSettings -> buildSpringBootConfig(settings.baseSettings, workspacePath)

            is DockerBuildSettings -> null

            // Docker requires DockerManager
            is DockerRunSettings -> null

            is DockerComposeSettings -> null
        }

    private fun buildGradleConfig(
        settings: ConfigurationSettings.Gradle,
        workspacePath: String,
    ): ProcessConfig {
        val workingDirectory = settings.workingDirectory ?: workspacePath
        val command =
            buildList {
                add(gradleCommand(workingDirectory))
                add(settings.taskPath)
                addAll(settings.arguments)
                settings.jvmArguments.forEach { add("-D$it") }
            }

        return ProcessConfig(
            killDescendants = false, // A Gradle daemon can serve multiple projects.
            command = command,
            workingDirectory = workingDirectory,
            environment = settings.environment,
        )
    }

    private fun buildMesonBuildConfig(
        settings: ConfigurationSettings.MesonBuild,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add(settings.mesonExecutable.ifBlank { buildTools().meson })
                add("compile")
                add("-C")
                add(settings.buildDirectory)
                settings.target?.let { add(it) }
                addAll(settings.arguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = workspacePath,
        )
    }

    private fun buildCMakeBuildConfig(
        settings: ConfigurationSettings.CMakeBuild,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add(settings.cmakeExecutable.ifBlank { buildTools().cmake })
                add("--build")
                val preset = settings.buildPreset ?: settings.preset
                if (preset != null) {
                    add("--preset")
                    add(preset)
                } else {
                    add(settings.buildDirectory)
                }
                add("--config")
                add(settings.buildType)
                for (target in settings.targets) {
                    add("--target")
                    add(target)
                }
            }

        return ProcessConfig(
            command = command,
            workingDirectory = workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildMesonRunConfig(
        settings: ConfigurationSettings.MesonRun,
        workspacePath: String,
    ): ProcessConfig {
        val executablePath =
            NativeExecutablePaths.resolveMesonExecutable(
                workspacePath = workspacePath,
                buildDirectory = settings.buildDirectory,
                executable = settings.executable,
                executablePath = settings.executablePath,
            )

        val command =
            buildList {
                add(executablePath)
                addAll(settings.programArguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildPythonConfig(
        settings: ConfigurationSettings.Python,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add(settings.pythonInterpreter)
                addAll(settings.interpreterArguments)
                val module = settings.module?.takeIf { it.isNotBlank() }
                val script = settings.consoleScript
                if (!script.isNullOrBlank()) {
                    add("-c")
                    add(PYTHON_ENTRY_POINT)
                    add(script)
                } else if (module != null) {
                    add("-m")
                    add(module)
                } else {
                    add(settings.scriptPath)
                }
                addAll(settings.scriptArguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.launchEnvironment(),
        )
    }

    private fun buildPoetryConfig(
        settings: ConfigurationSettings.Poetry,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add("poetry")
                add(settings.command.value)
                addAll(settings.arguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
            unsetEnvironment = setOf("VIRTUAL_ENV", "CONDA_PREFIX", "CONDA_DEFAULT_ENV", "POETRY_ACTIVE"),
        )
    }

    private fun buildUvConfig(
        settings: ConfigurationSettings.Uv,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add("uv")
                settings.command.value
                    .split(" ")
                    .forEach { add(it) }
                addAll(settings.arguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildCargoBuildConfig(
        settings: ConfigurationSettings.CargoBuild,
        workspacePath: String,
    ): ProcessConfig {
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

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildCargoRunConfig(
        settings: ConfigurationSettings.CargoRun,
        workspacePath: String,
    ): ProcessConfig {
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

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildCargoTestConfig(
        settings: ConfigurationSettings.CargoTest,
        workspacePath: String,
    ): ProcessConfig {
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

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildCargoClippyConfig(
        settings: ConfigurationSettings.CargoClippy,
        workspacePath: String,
    ): ProcessConfig {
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

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildGoConfig(
        settings: ConfigurationSettings.Go,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add("go")
                add(settings.command.value)
                addAll(settings.arguments)
                add(settings.packagePattern)
                if (settings.command == su.kidoz.jetaprog.configuration.GoCommand.RUN) {
                    addAll(settings.programArguments)
                }
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildNodeConfig(
        settings: ConfigurationSettings.Node,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add(settings.packageManager.executable)
                add("run")
                add(settings.script)
                if (settings.arguments.isNotEmpty()) {
                    if (settings.packageManager != su.kidoz.jetaprog.configuration.NodePackageManager.YARN) {
                        add("--")
                    }
                    addAll(settings.arguments)
                }
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildJavaConfig(
        settings: ConfigurationSettings.Java,
        workspacePath: String,
    ): ProcessConfig {
        val workingDirectory = settings.workingDirectory ?: workspacePath
        if (settings.buildTool == JavaBuildTool.MAVEN) return settings.mavenLaunch(workspacePath)
        return ProcessConfig(
            command = buildGradleJavaCommand(settings, workingDirectory),
            workingDirectory = workingDirectory,
            environment = settings.environment,
        )
    }

    private fun buildGradleJavaCommand(
        settings: ConfigurationSettings.Java,
        workingDirectory: String,
    ): List<String> =
        buildList {
            add(gradleCommand(workingDirectory, settings.executable))
            addAll(settings.task.split(' ').filter(String::isNotBlank))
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

    private fun buildDotNetBuildConfig(
        settings: ConfigurationSettings.DotNetBuild,
        workspacePath: String,
    ): ProcessConfig {
        val host = dotNetTools()
        val command =
            buildList {
                add(host.cli)
                add("build")
                settings.targetPath?.let { add(it) }
                add("--configuration")
                add(settings.configuration.value)
                settings.targetFramework?.takeIf { it.isNotBlank() }?.let {
                    add("--framework")
                    add(it)
                }
                if (settings.noRestore) add("--no-restore")
                addAll(settings.arguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = host.environment + dotNetEnvironment(settings.environment),
        )
    }

    private fun buildDotNetRunConfig(
        settings: ConfigurationSettings.DotNetRun,
        workspacePath: String,
    ): ProcessConfig {
        val host = dotNetTools()
        val command =
            buildList {
                add(host.cli)
                add("run")
                settings.projectPath?.let {
                    add("--project")
                    add(it)
                }
                add("--configuration")
                add(settings.configuration.value)
                settings.targetFramework?.takeIf { it.isNotBlank() }?.let {
                    add("--framework")
                    add(it)
                }
                settings.launchProfile?.let {
                    add("--launch-profile")
                    add(it)
                }
                if (settings.noRestore) add("--no-restore")
                if (settings.programArguments.isNotEmpty()) {
                    add("--")
                    addAll(settings.programArguments)
                }
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = host.environment + dotNetEnvironment(settings.environment),
        )
    }

    private fun buildDotNetTestConfig(
        settings: ConfigurationSettings.DotNetTest,
        workspacePath: String,
    ): ProcessConfig {
        val host = dotNetTools()
        val command =
            buildList {
                add(host.cli)
                add("test")
                settings.targetPath?.let {
                    if (it.endsWith(".dplproj", true)) add("--project")
                    add(it)
                }
                add("--configuration")
                add(settings.configuration.value)
                settings.targetFramework?.takeIf { it.isNotBlank() }?.let {
                    add("--framework")
                    add(it)
                }
                settings.filter?.takeIf { it.isNotBlank() }?.let {
                    add("--filter")
                    add(it)
                }
                if (settings.noBuild) add("--no-build")
                addAll(settings.arguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = host.environment + dotNetEnvironment(settings.environment),
        )
    }

    private fun dotNetEnvironment(environment: Map<String, String>): Map<String, String> =
        mapOf("DOTNET_CLI_UI_LANGUAGE" to "en") + environment

    private fun buildApplicationConfig(
        settings: ConfigurationSettings.Application,
        workspacePath: String,
    ): ProcessConfig {
        val command =
            buildList {
                add(settings.executablePath)
                addAll(settings.programArguments)
            }

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildShellScriptConfig(
        settings: ConfigurationSettings.ShellScript,
        workspacePath: String,
    ): ProcessConfig {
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

        return ProcessConfig(
            command = command,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )
    }

    private fun buildSpringBootConfig(
        settings: SpringBootSettings,
        workspacePath: String,
    ): ProcessConfig {
        val workingDirectory = settings.workingDirectory ?: workspacePath
        // If using Gradle task, delegate to Gradle
        if (settings.useGradleTask) {
            val command =
                buildList {
                    add(gradleCommand(workingDirectory))
                    add(settings.gradleTask)
                    if (settings.activeProfiles.isNotEmpty()) {
                        add("-Dspring.profiles.active=${settings.activeProfiles.joinToString(",")}")
                    }
                }

            return ProcessConfig(
                command = command,
                workingDirectory = workingDirectory,
                environment = settings.environment,
            )
        }

        // Direct Java launch
        val command =
            buildList {
                add("java")

                // Add VM options
                if (settings.vmOptions.isNotBlank()) {
                    settings.vmOptions.split(" ").forEach { add(it) }
                }

                // Add debug options
                if (settings.enableDebug) {
                    add(settings.buildDebugArgs())
                }

                // Add Spring properties
                settings.springProperties.forEach { (key, value) ->
                    add("-D$key=$value")
                }

                // Server port override
                if (settings.serverPort > 0) {
                    add("-Dserver.port=${settings.serverPort}")
                }

                // Config file
                settings.configFile?.let {
                    add("-Dspring.config.location=$it")
                }

                // Main class
                add("-cp")
                val module = File(workspacePath).resolve(settings.modulePath)
                val paths = listOf("classes/java/main", "classes/kotlin/main", "resources/main")
                val outputs = paths.map { module.resolve("build/$it").absolutePath }
                add((outputs + settings.runtimeClasspath).distinct().joinToString(File.pathSeparator))
                add(settings.mainClass)
                settings.buildProfilesArg()?.let { add(it) }

                // Program arguments
                if (settings.programArguments.isNotBlank()) {
                    settings.programArguments.split(" ").forEach { add(it) }
                }
            }

        return ProcessConfig(
            command = command,
            workingDirectory = workingDirectory,
            environment = settings.environment,
        )
    }

    private fun cleanup(sessionId: String) {
        activeProcesses.remove(sessionId)
        activeJobs.remove(sessionId)
        // Keep session in activeSessions for result retrieval
    }

    override fun dispose() {
        disposed = true
        activeSessions.keys.toList().forEach { stop(it) }
        activeSessions.clear()
        activeJobs.clear()
        activeProcesses.clear()
    }
}
