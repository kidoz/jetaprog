package su.kidoz.jetaprog.plugins.rust

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.cargo.CargoMetadata
import su.kidoz.jetaprog.build.cargo.CargoOutput
import su.kidoz.jetaprog.build.cargo.CargoProfile
import su.kidoz.jetaprog.build.cargo.CargoProject
import su.kidoz.jetaprog.build.cargo.CargoRunner
import su.kidoz.jetaprog.build.cargo.JvmCargoRunner
import su.kidoz.jetaprog.build.cargo.RustDiagnostic
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.InputBoxOptions
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import java.io.File

private val logger = KotlinLogging.logger {}

/**
 * Rust language support plugin for JetaProg.
 *
 * Provides:
 * - rust-analyzer Language Server integration
 * - Cargo build system integration
 * - Code completion with type inference
 * - Go to definition and references
 * - Hover information with type details
 * - Diagnostics and error checking
 * - Inlay hints for types and parameters
 * - Code actions and quick fixes
 */
public class RustPlugin(
    private val startProjectServers: (() -> Job)? = null,
    private val processExecutor: ProcessExecutor = JvmProcessExecutor(),
    private val saveBeforeLaunch: suspend () -> Boolean = { true },
    private val importWorkspace: suspend (CargoMetadata) -> Unit = {},
    private val clearDiagnostics: () -> Unit = {},
    private val reportDiagnostic: (RustDiagnostic) -> Unit = {},
) : BasePlugin(
        manifest = descriptor(),
    ) {
    private var _cargoRunner: CargoRunner? = null

    /**
     * The Cargo runner for this workspace.
     */
    public val cargoRunner: CargoRunner
        get() = _cargoRunner ?: error("Rust plugin not activated")

    /**
     * The Cargo project for this workspace, if available.
     */
    public var cargoProject: CargoProject? = null
        private set

    private var projectServers: Job? = null
    private var client: LanguageClient? = null

    override suspend fun onActivate() {
        logger.info { "Activating Rust plugin" }

        val workspacePath = context.workspace.rootPath ?: return

        // Initialize Cargo runner
        _cargoRunner = JvmCargoRunner(processExecutor)

        // Check if this is a Cargo project
        val cargoTomlExists = context.workspace.exists("$workspacePath/Cargo.toml")
        if (cargoTomlExists) {
            cargoProject = CargoProject(rootPath = workspacePath)
            logger.info { "Detected Cargo project at $workspacePath" }
        }

        // Register language configuration for Rust
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.RUST,
                    extensions = listOf(".rs"),
                    aliases = listOf("Rust"),
                ),
            ).also { context.subscriptions.add(it) }

        // Register Cargo.toml as TOML language
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.TOML,
                    extensions = listOf(".toml"),
                    filenames = listOf("Cargo.toml", "Cargo.lock"),
                    aliases = listOf("TOML"),
                ),
            ).also { context.subscriptions.add(it) }

        val selector = DocumentSelector(languages = listOf(LanguageId.RUST))
        context.languages
            .registerDocumentFormattingProvider(selector) { document, options ->
                processExecutor.rustFormatting(workspacePath, document, options)
            }.also { context.subscriptions.add(it) }

        registerCargoCommands()
        projectServers = startProjectServers?.invoke()
        if (projectServers == null && context.editor.activeEditor
                ?.document
                ?.languageId == LanguageId.RUST
        ) {
            startStandaloneServer(workspacePath)
        }
    }

    private suspend fun startStandaloneServer(workspacePath: String) {
        val selector = DocumentSelector(languages = listOf(LanguageId.RUST))

        try {
            val lspConfig =
                LanguageServerConfig(
                    name = DEFAULT_COMMAND,
                    command = listOf(DEFAULT_COMMAND),
                    documentSelector = selector,
                    workingDirectory = workspacePath,
                )
            client = context.languages.startLanguageServer(lspConfig)
            logger.info { "rust-analyzer started" }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            logger.warn { "Failed to start rust-analyzer: ${e.message}" }
            logger.info { "Install rust-analyzer: rustup component add rust-analyzer" }
        }
    }

    private suspend fun selectedProject(): CargoProject? {
        val workspace = context.workspace.rootPath ?: return null
        val uri =
            context.editor.activeEditor
                ?.document
                ?.uri
        val file = uri?.value?.filePath()?.let(::File)
        val selected = file?.takeIf { it.extension == "rs" || it.name == "Cargo.toml" || it.name == "Cargo.lock" }
        return withContext(Dispatchers.IO) {
            val path = selected?.path ?: "$workspace/Cargo.toml"
            RustProjects.packageRoot(workspace, path)?.let { CargoProject(rootPath = it) }
        }
    }

    private fun registerCargoCommands() {
        context.commands
            .registerCommand("cargo.refresh") {
                val project = selectedProject() ?: return@registerCommand "No Cargo project found"
                check(saveBeforeLaunch()) { "Cargo import cancelled." }
                val metadata = CargoMetadata.load(processExecutor, project.rootPath)
                importWorkspace(metadata)
                metadata.crates.joinToString("\n") { member ->
                    "${member.name} (Rust ${member.edition})  " +
                        member.targets.joinToString { "${it.kind.firstOrNull()} ${it.name}" }
                }
            }.also { context.subscriptions.add(it) }
        register("cargo.add") { project, args ->
            val spec = dependency(args, add = true) ?: return@register null
            cargoRunner.add(project, spec.substringBefore('@'), version = spec.substringAfter('@', "").ifEmpty { null })
        }
        register("cargo.remove") { project, args ->
            val name = dependency(args, add = false) ?: return@register null
            cargoRunner.remove(project, name)
        }
        register("cargo.fetch") { project, _ -> cargoRunner.fetch(project) }
        register("cargo.tree") { project, _ -> cargoRunner.tree(project) }
        register(
            "cargo.bench",
        ) { project, args -> cargoRunner.bench(project, benchName = args.firstOrNull() as? String) }
        register("cargo.update") { project, _ -> cargoRunner.update(project) }
        register("cargo.fmtCheck") { project, _ -> cargoRunner.fmt(project, check = true) }
        register("cargo.build") { project, args ->
            val profile = if (args.firstOrNull() == "release") CargoProfile.RELEASE else CargoProfile.DEBUG
            cargoRunner.build(project, profile = profile)
        }
        register("cargo.run") { project, args ->
            val profile = if ("--release" in args) CargoProfile.RELEASE else CargoProfile.DEBUG
            val runArgs = args.filterIsInstance<String>().filter { it != "--release" }
            cargoRunner.run(project, profile = profile, args = runArgs)
        }
        register("cargo.test") { project, args -> cargoRunner.test(project, testName = args.firstOrNull() as? String) }
        register("cargo.check") { project, _ -> cargoRunner.check(project) }
        register("cargo.clippy") { project, args -> cargoRunner.clippy(project, fix = "--fix" in args) }
        register("cargo.fmt") { project, args -> cargoRunner.fmt(project, check = "--check" in args) }
        register("cargo.doc") { project, args -> cargoRunner.doc(project, open = "--open" in args) }
        register("cargo.clean") { project, _ -> cargoRunner.clean(project) }
    }

    private suspend fun dependency(
        args: List<Any?>,
        add: Boolean,
    ): String? {
        val options =
            InputBoxOptions(
                title = if (add) "Add Cargo dependency" else "Remove Cargo dependency",
                prompt = if (add) "Crate name with an optional version" else "Dependency name in Cargo.toml",
                placeHolder = if (add) "serde@1" else "serde",
            )
        val input =
            (args.firstOrNull() as? String ?: context.notifications.showInputBox(options))?.trim() ?: return null
        val valid = if (add) dependencySpec else dependencyName
        require(valid.matches(input)) { "Enter a crate name${if (add) " or name@version" else ""}." }
        return input
    }

    private fun register(
        id: String,
        run: suspend (CargoProject, List<Any?>) -> Result<Flow<CargoOutput>>?,
    ) {
        context.commands
            .registerCommand(id) { args ->
                val project = selectedProject() ?: return@registerCommand "No Cargo project found"
                check(saveBeforeLaunch()) { "Cargo command cancelled." }
                val output = StringBuilder()
                if (id in compilerCommands) clearDiagnostics()
                val events = run(project, args) ?: return@registerCommand "Cancelled"
                events.getOrThrow().collect { event ->
                    if (event is CargoOutput.Error || event is CargoOutput.Warning) {
                        reportProblem(project.rootPath, event)
                    }
                    output.appendLine(formatCargoOutput(event))
                    if (output.length > MAX_OUTPUT) output.delete(0, MAX_OUTPUT / 2)
                }
                output.toString().trimEnd()
            }.also { context.subscriptions.add(it) }
    }

    private suspend fun reportProblem(
        directory: String,
        event: CargoOutput,
    ) {
        val diagnostic =
            when (event) {
                is CargoOutput.Error -> {
                    val point = event.range?.start ?: return
                    RustDiagnostic(
                        "error",
                        event.code,
                        event.message,
                        event.file ?: return,
                        point.line + 1,
                        point.column + 1,
                    )
                }

                is CargoOutput.Warning -> {
                    val point = event.range?.start ?: return
                    RustDiagnostic(
                        "warning",
                        event.code,
                        event.message,
                        event.file ?: return,
                        point.line + 1,
                        point.column + 1,
                    )
                }

                else -> {
                    return
                }
            }
        val root = context.workspace.rootPath ?: return
        val path =
            withContext(Dispatchers.IO) {
                val base = File(root).canonicalFile
                generateSequence(File(directory).canonicalFile) { it.parentFile }
                    .takeWhile { it.startsWith(base) }
                    .map { it.resolve(diagnostic.path).canonicalFile }
                    .firstOrNull { it.startsWith(base) && it.isFile }
            }
        if (path != null) reportDiagnostic(diagnostic.copy(path = path.path))
    }

    /**
     * Formats a CargoOutput for display.
     */
    @Suppress("CyclomaticComplexMethod")
    private fun formatCargoOutput(output: CargoOutput): String =
        when (output) {
            is CargoOutput.Stdout -> {
                output.line
            }

            is CargoOutput.Stderr -> {
                "[stderr] ${output.line}"
            }

            is CargoOutput.CommandStarted -> {
                "Running: ${output.command} ${output.args.joinToString(" ")}"
            }

            is CargoOutput.Compiling -> {
                "Compiling ${output.crateName}${output.version?.let { " v$it" } ?: ""}"
            }

            is CargoOutput.Downloading -> {
                "Downloading ${output.crateName} v${output.version}"
            }

            is CargoOutput.Downloaded -> {
                "Downloaded ${output.crateName} v${output.version}"
            }

            is CargoOutput.Building -> {
                "Building ${output.crateName}${output.progress?.let { " ($it)" } ?: ""}"
            }

            is CargoOutput.Checking -> {
                "Checking ${output.crateName}${output.version?.let { " v$it" } ?: ""}"
            }

            is CargoOutput.Running -> {
                "Running ${output.target}"
            }

            is CargoOutput.Documenting -> {
                "Documenting ${output.crateName}"
            }

            is CargoOutput.Fresh -> {
                "Fresh ${output.crateName}${output.version?.let { " v$it" } ?: ""}"
            }

            is CargoOutput.Finished -> {
                "Finished ${output.profile}${output.duration?.let { " in $it" } ?: ""}"
            }

            is CargoOutput.Warning -> {
                formatDiagnostic("warning", output.message, output.file, output.code)
            }

            is CargoOutput.Error -> {
                formatDiagnostic("error", output.message, output.file, output.code)
            }

            is CargoOutput.ClippyLint -> {
                formatClippyLint(output)
            }

            is CargoOutput.TestResult -> {
                formatTestResult(output)
            }

            is CargoOutput.TestSummary -> {
                formatTestSummary(output)
            }

            is CargoOutput.DependencyAdded -> {
                "Added ${output.name} v${output.version}"
            }

            is CargoOutput.DependencyRemoved -> {
                "Removed ${output.name}"
            }

            is CargoOutput.LockfileUpdated -> {
                "Updated ${output.path}"
            }

            is CargoOutput.CommandCompleted -> {
                val status = if (output.success) "SUCCESS" else "FAILED"
                "Command $status (exit code: ${output.exitCode})"
            }
        }

    /**
     * Formats a compiler diagnostic (warning or error).
     */
    private fun formatDiagnostic(
        level: String,
        message: String,
        file: String?,
        code: String?,
    ): String =
        buildString {
            append("[$level")
            code?.let { append(" $it") }
            append("] ")
            file?.let { append("$it: ") }
            append(message)
        }

    /**
     * Formats a Clippy lint.
     */
    private fun formatClippyLint(lint: CargoOutput.ClippyLint): String =
        buildString {
            append("[${lint.level}")
            lint.lintName?.let { append(" $it") }
            append("] ")
            lint.file?.let { append("$it: ") }
            append(lint.message)
            lint.suggestion?.let {
                appendLine()
                append("  suggestion: $it")
            }
        }

    /**
     * Formats a test result.
     */
    private fun formatTestResult(result: CargoOutput.TestResult): String =
        buildString {
            append("test ${result.name} ... ")
            append(
                when (result.outcome) {
                    su.kidoz.jetaprog.build.cargo.TestOutcome.PASSED -> "ok"
                    su.kidoz.jetaprog.build.cargo.TestOutcome.FAILED -> "FAILED"
                    su.kidoz.jetaprog.build.cargo.TestOutcome.IGNORED -> "ignored"
                    su.kidoz.jetaprog.build.cargo.TestOutcome.MEASURED -> "measured"
                },
            )
            result.duration?.let { append(" (${it}ms)") }
            result.message?.let {
                appendLine()
                append("  $it")
            }
        }

    /**
     * Formats a test summary.
     */
    private fun formatTestSummary(summary: CargoOutput.TestSummary): String =
        buildString {
            appendLine()
            append("test result: ")
            append(if (summary.failed == 0) "ok" else "FAILED")
            append(". ${summary.passed} passed; ${summary.failed} failed; ${summary.ignored} ignored; ")
            append("${summary.measured} measured; ${summary.filteredOut} filtered out; ")
            append("finished in ${summary.duration}ms")
        }

    override suspend fun onDeactivate() {
        projectServers?.cancelAndJoin()
        projectServers = null
        client?.stop()
        client = null
        logger.info { "Deactivating Rust plugin" }
        _cargoRunner?.cancel()
        _cargoRunner = null
        cargoProject = null
    }

    public companion object {
        private val dependencyName = Regex("[a-zA-Z0-9_][a-zA-Z0-9_-]*")
        private val dependencySpec = Regex("${dependencyName.pattern}(@[a-zA-Z0-9.*^~+=<>,-]+)?")
        private val compilerCommands = setOf("cargo.build", "cargo.check", "cargo.clippy", "cargo.run", "cargo.test")
        private const val MAX_OUTPUT = 512 * 1024
        private val commands =
            listOf(
                "cargo.refresh" to "Refresh Workspace Targets",
                "cargo.add" to "Add Dependency",
                "cargo.remove" to "Remove Dependency",
                "cargo.fetch" to "Fetch Dependencies",
                "cargo.tree" to "Show Dependency Tree",
                "cargo.update" to "Update Dependencies",
                "cargo.bench" to "Run Benchmarks",
                "cargo.fmtCheck" to "Check Formatting",
                "cargo.build" to "Build",
                "cargo.run" to "Run",
                "cargo.test" to "Test",
                "cargo.check" to "Check",
                "cargo.clippy" to "Clippy",
                "cargo.fmt" to "Format",
                "cargo.doc" to "Generate Documentation",
                "cargo.clean" to "Clean",
            )

        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = "su.kidoz.jetaprog.rust",
                name = "Rust Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Rust language support with rust-analyzer and Cargo integration",
                activationEvents = listOf("onLanguage:rust"),
                contributes =
                    Contributions(
                        commands =
                            commands.map { (id, title) ->
                                CommandContribution(command = id, title = title, category = "Cargo")
                            },
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "rust",
                                    extensions = listOf(".rs"),
                                    aliases = listOf("Rust", "rust"),
                                ),
                            ),
                    ),
            )

        /** Default command to start rust-analyzer. */
        public const val DEFAULT_COMMAND: String = "rust-analyzer"
    }
}
