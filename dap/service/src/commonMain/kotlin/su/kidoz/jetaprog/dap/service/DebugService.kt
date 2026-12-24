package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.JavaBuildTool
import su.kidoz.jetaprog.configuration.PYTHON_ENTRY_POINT
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.TomcatLocalSettings
import su.kidoz.jetaprog.configuration.TomcatRemoteSettings
import su.kidoz.jetaprog.configuration.launchEnvironment
import su.kidoz.jetaprog.configuration.mavenLaunch
import su.kidoz.jetaprog.dap.client.DapClient
import su.kidoz.jetaprog.dap.protocol.AttachRequestArguments
import su.kidoz.jetaprog.dap.protocol.InitializeRequestArguments
import su.kidoz.jetaprog.dap.protocol.LaunchRequestArguments
import su.kidoz.jetaprog.platform.process.CommandResolver
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

/**
 * Debug adapter configuration.
 */
public data class DebugAdapterConfig(
    /** The command to start the debug adapter. */
    val command: List<String>,
    /** Working directory for the adapter. */
    val workingDirectory: String? = null,
    /** Environment variables. */
    val environment: Map<String, String> = emptyMap(),
    /** Adapter-specific launch arguments. */
    val launchArgs: Map<String, Any> = emptyMap(),
    val isNative: Boolean = false,
)

/** Exception filters provided by the .NET debug adapter. */
public enum class DotNetExceptionFilter(
    /** Adapter filter identifier. */
    public val id: String,
) {
    /** Stop when an exception is thrown, including exceptions caught by user code. */
    THROWN("all"),

    /** Stop when user code does not handle an exception. */
    USER_UNHANDLED("user-unhandled"),
}

/** Source markers for all adapters and optional exception filters for .NET sessions. */
public data class DotNetBreakpoints(
    /** Source breakpoints, including disabled ones. */
    val lines: List<UserBreakpoint> = emptyList(),
    /** Additional exception stops requested by the user. */
    val exceptions: Set<DotNetExceptionFilter> = emptySet(),
)

/**
 * Service for managing debug sessions.
 */
public class DebugService(
    private val processExecutor: ProcessExecutor,
    private val scope: CoroutineScope,
    private val dotNetBreakpoints: suspend () -> DotNetBreakpoints = { DotNetBreakpoints() },
    private val nativeDebugOptions: () -> NativeDebugOptions = { NativeDebugOptions() },
    private val dotNetTools: () -> DotNetToolchain = { DotNetToolchain() },
) : Disposable {
    internal var findNativeExecutable: (String) -> String? =
        {
            su.kidoz.jetaprog.platform.process.CommandResolver
                .find(it)
        }

    private val _sessions = MutableStateFlow<Map<String, DebugSession>>(emptyMap())
    private var disposed = false

    /**
     * All active debug sessions.
     */
    public val sessions: StateFlow<Map<String, DebugSession>> = _sessions.asStateFlow()

    /**
     * Start a debug session for a configuration.
     *
     * @param configuration The configuration to debug.
     * @param workspacePath The workspace root path.
     * @return The created debug session.
     */
    public suspend fun startDebugSession(
        configuration: RunConfiguration,
        workspacePath: String,
    ): Result<DebugSession> {
        val settings = configuration.settings
        if (settings is ConfigurationSettings.Python && settings.attachPort != null) {
            return startPythonTcpAttach(configuration, settings)
        }
        return start(configuration, workspacePath, null)
    }

    /**
     * Connect DAP directly over TCP to a process that called `debugpy.listen((host, port))`.
     * Bypasses the stdio adapter relay, which only proxies attach when configured externally.
     */
    private suspend fun startPythonTcpAttach(
        configuration: RunConfiguration,
        settings: ConfigurationSettings.Python,
    ): Result<DebugSession> {
        check(!disposed) { "DebugService has been disposed" }
        val host = settings.attachHost?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val port = settings.attachPort ?: return Result.failure(IllegalArgumentException("Missing debugpy attach port"))

        var socket: java.net.Socket? = null

        fun closeSocketQuietly() {
            socket?.let { sock ->
                try {
                    sock.close()
                } catch (_: java.io.IOException) {
                    // Socket already closed.
                }
            }
        }
        return try {
            val connected =
                withContext(Dispatchers.IO) {
                    java.net.Socket().apply {
                        tcpNoDelay = true
                        connect(java.net.InetSocketAddress(host, port), 10_000)
                    }
                }
            socket = connected
            val input =
                connected.getInputStream()
            val output = connected.getOutputStream()
            val client = DapClient(input, output, scope)
            client.start()
            val breakpoints = dotNetBreakpoints()
            val session =
                DebugSession(
                    id = DebugSession.generateId(),
                    configuration = configuration,
                    client = client,
                    scope = scope,
                    adapterProcess = null,
                    initialBreakpoints = breakpoints.lines,
                    stopHost = {
                        try {
                            connected.close()
                        } catch (_: java.io.IOException) {
                            // Socket already closed.
                        }
                    },
                    initialExceptions = breakpoints.exceptions,
                )
            val initParams =
                InitializeRequestArguments(
                    clientID = "jetaprog",
                    clientName = "JetaProg IDE",
                    adapterID = "debugpy",
                    supportsRunInTerminalRequest = false,
                    supportsProgressReporting = true,
                )
            client.initialize(initParams).getOrThrow().let { }
            client
                .attach(
                    AttachRequestArguments(port = port, host = host),
                    onSent = session::startEventListener,
                ).getOrThrow()
                .let {
                }
            session.setRunning()
            _sessions.update { it + (session.id to session) }
            Result.success(session)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            closeSocketQuietly()
            throw cancelled
        } catch (failure: Throwable) {
            closeSocketQuietly()
            Result.failure(failure)
        }
    }

    /** Attach to a test host waiting for the debugger, before it executes the selected test. */
    public suspend fun attachDotNetTestHost(
        workspacePath: String,
        processId: Int,
        breakpoints: List<UserBreakpoint>,
        exceptions: Set<DotNetExceptionFilter> = emptySet(),
        stopHost: () -> Unit,
    ): AutoCloseable {
        val configuration =
            RunConfiguration(
                ConfigurationId.generate(),
                ".NET Test",
                ConfigurationType.DOTNET_DEBUG,
                settings = ConfigurationSettings.DotNetDebug(),
            )
        val host = TestHost(processId, DotNetBreakpoints(breakpoints, exceptions), stopHost)
        val session = start(configuration, workspacePath, host).getOrThrow()
        return AutoCloseable { release(session) }
    }

    private data class TestHost(
        val pid: Int,
        val breakpoints: DotNetBreakpoints,
        val stop: () -> Unit,
    )

    private suspend fun start(
        configuration: RunConfiguration,
        workspacePath: String,
        host: TestHost?,
    ): Result<DebugSession> {
        check(!disposed) { "DebugService has been disposed" }

        val adapterConfig =
            getDebugAdapterConfig(configuration, workspacePath)
                ?: return Result.failure(
                    IllegalArgumentException("No debug adapter available for this configuration type"),
                )

        // The adapter can start executing as soon as configurationDone is sent.
        // Capture line settings before launch for every adapter, including the bundled JVM adapter.
        val breakpoints = host?.breakpoints ?: dotNetBreakpoints()

        // Start the debug adapter process
        val processConfig =
            ProcessConfig(
                command = adapterConfig.command,
                workingDirectory = adapterConfig.workingDirectory ?: workspacePath,
                environment = adapterConfig.environment,
            )

        return processExecutor.start(processConfig).fold(
            onFailure = { failure ->
                if (adapterConfig.isNative) {
                    Result.failure(
                        IllegalStateException(
                            "Could not start native debug adapter '${adapterConfig.command.first()}'. " +
                                "Install LLVM (lldb-dap) or GDB, or set its path in Settings > Tools. ${failure.message}",
                            failure,
                        ),
                    )
                } else {
                    Result.failure(failure)
                }
            },
            onSuccess = { process ->
                var pending: DebugSession? = null
                try {
                    val inputStream =
                        process.inputStream
                            ?: error("Debug adapter process does not expose stdout stream")
                    val outputStream =
                        process.outputStream
                            ?: error("Debug adapter process does not expose stdin stream")

                    val client = DapClient(inputStream, outputStream, scope)
                    client.start()

                    val attachPid =
                        (configuration.settings as? ConfigurationSettings.DotNetDebug)?.attachProcessId
                            ?: (configuration.settings as? ConfigurationSettings.Application)?.attachProcessId
                    val session =
                        DebugSession(
                            id = DebugSession.generateId(),
                            configuration = configuration,
                            client = client,
                            scope = scope,
                            adapterProcess = process,
                            initialBreakpoints = breakpoints.lines,
                            initialExceptions = breakpoints.exceptions,
                            stopHost = host?.stop,
                            attachOnly = host != null || attachPid != null,
                        )
                    pending = session

                    // Initialize the debug adapter
                    val initParams =
                        InitializeRequestArguments(
                            clientID = "jetaprog",
                            clientName = "JetaProg IDE",
                            adapterID = getAdapterId(configuration),
                            supportsRunInTerminalRequest = false,
                            supportsProgressReporting = true,
                        )

                    client.initialize(initParams).getOrThrow().also { /* Capabilities are retained by the client. */ }

                    // Some adapters emit initialized early, others await configurationDone before responding.
                    if (host == null && attachPid == null) {
                        val launchArgs = buildLaunchArgs(configuration, workspacePath).getOrThrow()
                        client.launch(launchArgs, onSent = session::startEventListener).getOrThrow()
                    } else {
                        val args = AttachRequestArguments(processId = host?.pid ?: attachPid)
                        client.attach(args, onSent = session::startEventListener).getOrThrow()
                    }
                    session.setRunning()
                    _sessions.update { it + (session.id to session) }
                    Result.success(session)
                } catch (failure: Throwable) {
                    pending?.dispose() ?: process.kill()
                    throw failure
                }
            },
        )
    }

    /**
     * Get an active session by ID.
     */
    public fun getSession(sessionId: String): DebugSession? = _sessions.value[sessionId]

    /**
     * Stop a debug session.
     */
    public suspend fun stopSession(sessionId: String) {
        val session = _sessions.value[sessionId] ?: return
        session.stop()
        release(session)
    }

    private fun release(session: DebugSession) {
        _sessions.update { it - session.id }
        session.dispose()
    }

    /**
     * Stop all debug sessions.
     */
    public suspend fun stopAllSessions() {
        _sessions.value.keys
            .toList()
            .forEach { stopSession(it) }
    }

    internal fun getDebugAdapterConfig(
        configuration: RunConfiguration,
        workspacePath: String,
    ): DebugAdapterConfig? =
        when (val settings = configuration.settings) {
            is ConfigurationSettings.Python -> {
                getPythonDebugAdapter(settings, workspacePath)
            }

            is ConfigurationSettings.CargoRun,
            is ConfigurationSettings.CargoBuild,
            is ConfigurationSettings.CargoTest,
            -> {
                getRustDebugAdapter(workspacePath)
            }

            is ConfigurationSettings.Gradle -> {
                getJvmDebugAdapter(workspacePath)
            }

            is ConfigurationSettings.Java, is TomcatLocalSettings, is TomcatRemoteSettings -> {
                getJvmDebugAdapter(
                    workspacePath,
                )
            }

            is ConfigurationSettings.Application,
            is ConfigurationSettings.CMakeBuild,
            is ConfigurationSettings.MesonRun,
            -> {
                resolveNativeDebug(nativeDebugOptions(), workspacePath, findNativeExecutable).adapter
            }

            is ConfigurationSettings.DotNetDebug -> {
                getDotNetDebugAdapter(settings, workspacePath)
            }

            is ConfigurationSettings.GoDebug -> {
                getGoDebugAdapter(settings, workspacePath)
            }

            else -> {
                null
            }
        }

    /**
     * The bundled JDI-based adapter, launched as a child JVM reusing this
     * process's runtime and classpath.
     */
    private fun getJvmDebugAdapter(workspacePath: String): DebugAdapterConfig {
        val javaBinary = File(File(System.getProperty("java.home"), "bin"), "java").absolutePath
        return DebugAdapterConfig(
            command =
                listOf(
                    javaBinary,
                    "-cp",
                    System.getProperty("java.class.path"),
                    JVM_ADAPTER_MAIN_CLASS,
                ),
            workingDirectory = workspacePath,
        )
    }

    internal fun buildPythonLaunchArgs(
        settings: ConfigurationSettings.Python,
        workspacePath: String,
    ): LaunchRequestArguments {
        val script = settings.consoleScript?.takeIf { it.isNotBlank() }
        val module = settings.module?.takeIf { it.isNotBlank() && script == null }
        return LaunchRequestArguments(
            python = listOf(settings.pythonInterpreter) + settings.interpreterArguments,
            module = module,
            code = PYTHON_ENTRY_POINT.takeIf { script != null },
            program = settings.scriptPath.takeIf { module == null && script == null },
            args = listOfNotNull(script) + settings.scriptArguments,
            cwd = settings.workingDirectory ?: workspacePath,
            env = settings.launchEnvironment(),
            console = "internalConsole",
        )
    }

    private fun getPythonDebugAdapter(
        settings: ConfigurationSettings.Python,
        workspacePath: String,
    ): DebugAdapterConfig =
        DebugAdapterConfig(
            command = listOf(settings.pythonInterpreter, "-m", "debugpy.adapter"),
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.launchEnvironment(),
        )

    private fun getRustDebugAdapter(workspacePath: String): DebugAdapterConfig =
        DebugAdapterConfig(
            command = listOf("codelldb", "--port", "0"),
            workingDirectory = workspacePath,
        )

    internal fun getDotNetDebugAdapter(
        settings: ConfigurationSettings.DotNetDebug,
        workspacePath: String,
    ): DebugAdapterConfig {
        val tools = dotNetTools()
        if (settings.dotPrologSource) {
            val command = requireNotNull(tools.dotPrologCommand) { "Configure dotprolog-lsp in .NET settings." }
            return DebugAdapterConfig(
                command = command + "--debug-adapter",
                environment = tools.dotPrologEnvironment,
                workingDirectory = settings.workingDirectory ?: workspacePath,
            )
        }
        val adapter = settings.adapterCommand.takeUnless { it.isBlank() || it == "netcoredbg" } ?: tools.debugger
        return DebugAdapterConfig(
            command = listOf(adapter) + settings.adapterArguments,
            environment = tools.environment,
            workingDirectory = settings.workingDirectory ?: workspacePath,
        )
    }

    private fun getGoDebugAdapter(
        settings: ConfigurationSettings.GoDebug,
        workspacePath: String,
    ): DebugAdapterConfig =
        DebugAdapterConfig(
            command = listOf(settings.adapterCommand) + settings.adapterArguments,
            workingDirectory = settings.workingDirectory ?: workspacePath,
            environment = settings.environment,
        )

    private fun getAdapterId(configuration: RunConfiguration): String =
        when (val settings = configuration.settings) {
            is ConfigurationSettings.Gradle -> {
                "jetaprog-jvm"
            }

            is ConfigurationSettings.Java, is TomcatLocalSettings, is TomcatRemoteSettings -> {
                "jetaprog-jvm"
            }

            is ConfigurationSettings.Python -> {
                "debugpy"
            }

            is ConfigurationSettings.CargoRun,
            is ConfigurationSettings.CargoBuild,
            is ConfigurationSettings.CargoTest,
            -> {
                "codelldb"
            }

            is ConfigurationSettings.DotNetDebug -> {
                if (settings.dotPrologSource) "dotprolog" else "coreclr"
            }

            is ConfigurationSettings.GoDebug -> {
                "delve"
            }

            is ConfigurationSettings.Application,
            is ConfigurationSettings.CMakeBuild,
            is ConfigurationSettings.MesonRun,
            -> {
                resolveNativeDebug(
                    nativeDebugOptions(),
                    workspacePath = "",
                    findExecutable = findNativeExecutable,
                ).adapterId
            }

            else -> {
                "generic"
            }
        }

    private fun buildLaunchArgs(
        configuration: RunConfiguration,
        workspacePath: String,
    ): Result<LaunchRequestArguments> {
        val settings = configuration.settings

        return when (settings) {
            is ConfigurationSettings.Gradle -> {
                buildGradleLaunchArgs(settings, workspacePath)
            }

            is TomcatLocalSettings, is TomcatRemoteSettings -> {
                val remote = settings as? TomcatRemoteSettings
                Result.success(
                    LaunchRequestArguments(
                        attachHost = remote?.debugHost ?: "127.0.0.1",
                        attachPort = remote?.debugPort ?: (settings as TomcatLocalSettings).debugPort,
                        attachTimeoutMs = 15000L,
                        sourceRoots = discoverSourceRoots(workspacePath),
                    ),
                )
            }

            is ConfigurationSettings.Java -> {
                buildJavaLaunchArgs(settings, workspacePath)
            }

            is ConfigurationSettings.Python -> {
                Result.success(buildPythonLaunchArgs(settings, workspacePath))
            }

            is ConfigurationSettings.CargoRun -> {
                Result.success(
                    LaunchRequestArguments(
                        program = "$workspacePath/target/debug/${configuration.name}",
                        args = settings.programArguments,
                        cwd = settings.workingDirectory ?: workspacePath,
                        env = settings.environment,
                        stopOnEntry = false,
                    ),
                )
            }

            is ConfigurationSettings.Application -> {
                Result.success(
                    LaunchRequestArguments(
                        program = settings.executablePath,
                        args = settings.programArguments,
                        cwd = settings.workingDirectory ?: workspacePath,
                        env = settings.environment,
                        stopOnEntry = false,
                    ),
                )
            }

            is ConfigurationSettings.MesonRun -> {
                Result.success(
                    LaunchRequestArguments(
                        program =
                            su.kidoz.jetaprog.configuration.execution.NativeExecutablePaths.resolveMesonExecutable(
                                workspacePath = workspacePath,
                                buildDirectory = settings.buildDirectory,
                                executable = settings.executable,
                                executablePath = settings.executablePath,
                            ),
                        args = settings.programArguments,
                        cwd = settings.workingDirectory ?: workspacePath,
                        env = settings.environment,
                        stopOnEntry = false,
                    ),
                )
            }

            is ConfigurationSettings.CMakeBuild -> {
                Result.failure(
                    IllegalArgumentException(
                        "CMake Build is a build task. Select a CMake executable target configuration to debug.",
                    ),
                )
            }

            is ConfigurationSettings.DotNetDebug -> {
                buildDotNetLaunchArgs(settings, workspacePath)
            }

            is ConfigurationSettings.GoDebug -> {
                Result.success(
                    LaunchRequestArguments(
                        program = settings.program,
                        args = settings.programArguments,
                        cwd = settings.workingDirectory ?: workspacePath,
                        env = settings.environment,
                        stopOnEntry = settings.stopOnEntry,
                        mode = settings.mode.value,
                        buildFlags = settings.buildFlags.takeIf { it.isNotBlank() },
                    ),
                )
            }

            else -> {
                Result.success(
                    LaunchRequestArguments(
                        stopOnEntry = false,
                    ),
                )
            }
        }
    }

    /**
     * Launches the Gradle task with `--debug-jvm` so the forked JVM waits on
     * the default JDWP port, then lets the adapter attach to it.
     */
    private fun buildGradleLaunchArgs(
        settings: ConfigurationSettings.Gradle,
        workspacePath: String,
    ): Result<LaunchRequestArguments> {
        val wrapper = File(workspacePath, "gradlew")
        val gradleCommand = if (wrapper.canExecute()) wrapper.absolutePath else "gradle"
        return Result.success(
            LaunchRequestArguments(
                program = gradleCommand,
                args =
                    listOf(settings.taskPath, "--debug-jvm") +
                        settings.arguments +
                        settings.jvmArguments.map { "-D$it" },
                cwd = workspacePath,
                attachPort = GRADLE_JDWP_PORT,
                attachHost = "127.0.0.1",
                attachTimeoutMs = GRADLE_ATTACH_TIMEOUT_MS,
                sourceRoots = discoverSourceRoots(workspacePath),
            ),
        )
    }

    internal fun buildJavaLaunchArgs(
        settings: ConfigurationSettings.Java,
        workspacePath: String,
    ): Result<LaunchRequestArguments> =
        when (settings.buildTool) {
            JavaBuildTool.GRADLE -> buildJavaGradleLaunchArgs(settings, workspacePath)
            JavaBuildTool.MAVEN -> buildJavaMavenLaunchArgs(settings, workspacePath)
        }

    private fun buildJavaGradleLaunchArgs(
        settings: ConfigurationSettings.Java,
        workspacePath: String,
    ): Result<LaunchRequestArguments> {
        val cwd = settings.workingDirectory ?: workspacePath
        val wrapper = File(cwd, if (isWindows()) "gradlew.bat" else "gradlew")
        val gradleCommand = settings.executable ?: wrapper.takeIf(File::exists)?.absolutePath ?: "gradle"
        return Result.success(
            LaunchRequestArguments(
                program = gradleCommand,
                args =
                    buildList {
                        addAll(settings.task.split(' ').filter(String::isNotBlank))
                        add("--debug-jvm")
                        addAll(settings.buildArguments)
                        settings.testFilter?.takeIf { it.isNotBlank() }?.let {
                            add("--tests")
                            add(it)
                        }
                        if (settings.programArguments.isNotEmpty()) {
                            add("--args=${settings.programArguments.joinToString(" ")}")
                        }
                        settings.jvmArguments.forEach { add("-D$it") }
                    },
                cwd = cwd,
                env = settings.environment,
                attachPort = GRADLE_JDWP_PORT,
                attachHost = "127.0.0.1",
                attachTimeoutMs = GRADLE_ATTACH_TIMEOUT_MS,
                sourceRoots = discoverSourceRoots(cwd),
            ),
        )
    }

    private fun buildJavaMavenLaunchArgs(
        settings: ConfigurationSettings.Java,
        workspacePath: String,
    ): Result<LaunchRequestArguments> {
        val cwd = settings.workingDirectory ?: workspacePath
        val process = settings.mavenLaunch(workspacePath, GRADLE_JDWP_PORT)
        return Result.success(
            LaunchRequestArguments(
                program = CommandResolver.resolve(process.command.first()),
                args = process.command.drop(1),
                cwd = cwd,
                env = process.environment,
                attachPort = GRADLE_JDWP_PORT,
                attachHost = "127.0.0.1",
                attachTimeoutMs = GRADLE_ATTACH_TIMEOUT_MS,
                sourceRoots = discoverSourceRoots(cwd),
            ),
        )
    }

    private fun isWindows(): Boolean = System.getProperty("os.name").lowercase().contains("win")

    /**
     * Collects conventional JVM source roots (`src/<sourceSet>/kotlin|java`)
     * so the adapter can map compiled locations back to files.
     */
    private fun discoverSourceRoots(workspacePath: String): List<String> {
        val root = File(workspacePath)
        return root
            .walkTopDown()
            .onEnter { directory ->
                directory == root ||
                    (directory.name !in EXCLUDED_DIRECTORIES && !directory.name.startsWith("."))
            }.maxDepth(SOURCE_ROOT_SCAN_DEPTH)
            .filter { it.isDirectory && it.name in SOURCE_ROOT_NAMES && it.parentFile?.parentFile?.name == "src" }
            .map { it.absolutePath }
            .toList()
    }

    internal fun buildDotNetLaunchArgs(
        settings: ConfigurationSettings.DotNetDebug,
        workspacePath: String,
    ): Result<LaunchRequestArguments> {
        val cwd = settings.workingDirectory ?: workspacePath
        if (settings.dotPrologSource) {
            return Result.success(
                LaunchRequestArguments(
                    program = settings.programPath,
                    project = settings.projectPath,
                    configuration = settings.projectPath?.let { settings.configuration.value },
                    mode = if (settings.projectPath == null) dotNetTools().dotPrologMode else null,
                    cwd = cwd,
                    stopOnEntry = settings.stopAtEntry,
                ),
            )
        }
        val program =
            settings.programPath?.takeIf { it.isNotBlank() }
                ?: inferDotNetProgramPath(settings)
                ?: return Result.failure(
                    IllegalArgumentException(
                        ".NET debug requires a program path or a project path with a target framework",
                    ),
                )

        return Result.success(
            LaunchRequestArguments(
                program = program,
                args = settings.programArguments,
                cwd = cwd,
                env = settings.environment,
                stopOnEntry = settings.stopAtEntry,
                stopAtEntry = settings.stopAtEntry,
                console = settings.console.ifBlank { "internalConsole" },
            ),
        )
    }

    private fun inferDotNetProgramPath(settings: ConfigurationSettings.DotNetDebug): String? {
        val projectPath = settings.projectPath?.takeIf { it.isNotBlank() } ?: return null
        val projectFile = File(projectPath)
        val targetFramework =
            settings.targetFramework?.takeIf { it.isNotBlank() }
                ?: readTargetFramework(projectFile)
                ?: return null
        val outputDirectory =
            projectFile.parentFile
                ?: return null
        val assemblyName = settings.assemblyName?.takeIf { it.isNotBlank() } ?: projectFile.nameWithoutExtension

        return File(
            outputDirectory,
            "bin/${settings.configuration.value}/$targetFramework/$assemblyName.dll",
        ).path
    }

    private fun readTargetFramework(projectFile: File): String? =
        runCatching {
            val content = projectFile.readText()
            targetFrameworkRegex.find(content)?.groupValues?.get(1)
                ?: targetFrameworksRegex
                    .find(content)
                    ?.groupValues
                    ?.get(1)
                    ?.substringBefore(";")
        }.getOrNull()

    override fun dispose() {
        if (disposed) return
        disposed = true

        _sessions.value.values.forEach { it.dispose() }
        _sessions.value = emptyMap()
    }

    private companion object {
        private val targetFrameworkRegex = Regex("<TargetFramework>\\s*([^<\\s]+)\\s*</TargetFramework>")
        private val targetFrameworksRegex = Regex("<TargetFrameworks>\\s*([^<\\s]+)\\s*</TargetFrameworks>")

        private const val JVM_ADAPTER_MAIN_CLASS = "su.kidoz.jetaprog.dap.jvm.JvmDebugAdapterMainKt"

        /** Default port used by Gradle's `--debug-jvm`. */
        private const val GRADLE_JDWP_PORT = 5005

        /** Gradle may compile before the debugged JVM starts listening. */
        private const val GRADLE_ATTACH_TIMEOUT_MS = 300_000L

        private const val SOURCE_ROOT_SCAN_DEPTH = 5
        private val SOURCE_ROOT_NAMES = setOf("kotlin", "java")
        private val EXCLUDED_DIRECTORIES = setOf("build", "node_modules", "out", "target")
    }
}
