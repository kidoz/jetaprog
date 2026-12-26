package su.kidoz.jetaprog.plugins.dotnet

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import su.kidoz.jetaprog.build.dotnet.DotNetConfiguration
import su.kidoz.jetaprog.build.dotnet.DotNetFormatRunner
import su.kidoz.jetaprog.build.dotnet.DotNetProject
import su.kidoz.jetaprog.build.dotnet.DotNetRunner
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.JvmDotNetRunner
import su.kidoz.jetaprog.build.dotnet.MsBuildDiagnostic
import su.kidoz.jetaprog.build.dotnet.MsBuildDiagnostics
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.FormattingProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig
import su.kidoz.jetaprog.plugins.api.services.TextEdit

private val logger = KotlinLogging.logger {}

/**
 * C# and .NET command support. The desktop supplies a passive solution model and
 * observes editor demand separately from CLI commands and dependent plugins.
 */
public class DotNetPlugin(
    private val tools: () -> DotNetToolchain = { DotNetToolchain() },
    private val selection: (() -> DotNetWorkspace)? = null,
) : BasePlugin(
        manifest = descriptor(),
    ) {
    /** Observe the selected workspace and open C# documents for the lifetime of this plugin. */
    public constructor(
        workspace: StateFlow<DotNetWorkspace>,
        tools: () -> DotNetToolchain,
        buildFinished: (List<MsBuildDiagnostic>) -> Unit = {},
        observeRoslyn: (DotNetPlugin) -> Job,
    ) : this(tools, { workspace.value }) {
        this.buildFinished = buildFinished
        this.observeRoslyn = observeRoslyn
    }

    private var observeRoslyn: ((DotNetPlugin) -> Job)? = null
    private var observation: Job? = null
    private var buildFinished: (List<MsBuildDiagnostic>) -> Unit = {}

    @Volatile private var active = false
    private var runner: DotNetRunner? = null

    /**
     * The .NET CLI runner for this workspace.
     */
    public val dotNetRunner: DotNetRunner
        get() =
            synchronized(this) {
                check(active) { ".NET plugin not activated" }
                runner ?: JvmDotNetRunner(JvmProcessExecutor(), tools = tools).also { runner = it }
            }

    /**
     * The detected .NET project for this workspace, if available.
     */
    public val dotNetProject: DotNetProject?
        get() = if (selection == null) detected else selection.invoke().project(context.workspace.rootPath.orEmpty())

    private var detected: DotNetProject? = null
    private val serverLock = Mutex()
    private var client: LanguageClient? = null
    private var opened: Pair<String, DotNetToolchain>? = null

    override suspend fun onActivate() {
        logger.info { "Activating .NET plugin" }

        if (selection == null) detected = context.workspace.rootPath?.let { detectProject(it) }
        if (observeRoslyn == null) registerLanguages()
        active = true
        registerDotNetCommands()
        DotNetEditing(context.workspace.rootPath, selection).register(context)
        registerEditorAssists()
        observation = observeRoslyn?.invoke(this)

        logger.info { ".NET plugin activated" }
    }

    override suspend fun onDeactivate() {
        synchronized(this) {
            active = false
            runner?.cancel()
            runner = null
        }
        observation?.cancelAndJoin()
        observation = null
        detected = null
        serverLock.withLock { stopRoslyn() }
        logger.info { "Deactivating .NET plugin" }
    }

    private suspend fun detectProject(workspacePath: String): DotNetProject? {
        val solutionPath =
            context.workspace.findFiles("*.sln", maxResults = 1).firstOrNull()
                ?: context.workspace.findFiles("*.slnx", maxResults = 1).firstOrNull()
        val projectPath =
            context.workspace.findFiles("*.csproj", maxResults = 1).firstOrNull()
                ?: context.workspace.findFiles("*.dplproj", maxResults = 1).firstOrNull()

        return if (solutionPath != null || projectPath != null) {
            DotNetProject(
                rootPath = workspacePath,
                solutionPath = solutionPath,
                projectPath = projectPath,
            )
        } else {
            null
        }
    }

    private fun registerLanguages() {
        for (language in LANGUAGES) {
            val config =
                LanguageConfiguration(
                    id = LanguageId(language.id),
                    extensions = language.extensions,
                    aliases = language.aliases,
                )
            context.subscriptions.add(context.languages.registerLanguage(config))
        }
    }

    /** Start Roslyn for a trusted selection with editor demand. Passing null releases it. */
    public suspend fun synchronize(
        workspace: DotNetWorkspace?,
        documentScope: String? = null,
    ) {
        serverLock.withLock {
            if (!active) return
            val file = workspace?.entry
            if (file == null || !workspace.evaluated ||
                file.substringAfterLast('.').lowercase() !in ROSLYN_ENTRIES
            ) {
                stopRoslyn()
                return
            }
            val host = tools()
            val requested = file to host
            if (requested == opened) return
            stopRoslyn()
            try {
                val logDir =
                    host.logDirectory?.let { dir ->
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            java.io
                                .File(dir)
                                .apply { mkdirs() }
                                .absolutePath
                        }
                    }
                val config =
                    LanguageServerConfig(
                        name = "roslyn-language-server",
                        command = listOf(host.roslyn),
                        environment = host.environment,
                        args =
                            buildList {
                                add("--stdio")
                                add("--telemetryLevel")
                                add("off")
                                add("--logLevel")
                                add(host.roslynLogLevel.ifBlank { "Warning" })
                                logDir?.let { addAll(listOf("--extensionLogDirectory", it)) }
                            },
                        pullDiagnostics = true,
                        documentScope = documentScope,
                        documentSelector =
                            DocumentSelector(
                                languages = listOf(LanguageId.CSHARP, LanguageId.RAZOR),
                            ),
                        workingDirectory = workspace.project(file)?.rootPath,
                        initializationOptions = mapOf("autoLoadProjects" to 0),
                        settings = roslynWorkspaceSettings(host.inlayHintsEnabled),
                    )
                val server = context.languages.startLanguageServer(config)
                client = server
                val uri = JsonPrimitive(fileUri(file))
                if (file.endsWith(".csproj", true)) {
                    server.sendNotification("project/open", buildJsonObject { put("projects", JsonArray(listOf(uri))) })
                } else {
                    server.sendNotification("solution/open", buildJsonObject { put("solution", uri) })
                }
                opened = requested
            } catch (cancelled: CancellationException) {
                stopRoslyn()
                throw cancelled
            } catch (error: Exception) {
                logger.warn { "Roslyn unavailable. Check Languages & Frameworks → .NET in Settings. ${error.message}" }
                stopRoslyn()
            }
        }
    }

    private suspend fun stopRoslyn() {
        val previous = client ?: return
        client = null
        opened = null
        withContext(NonCancellable) { previous.stop() }
    }

    private fun registerEditorAssists() {
        val subscriptions = context.subscriptions
        subscriptions.add(
            context.languages.registerCompletionProvider(
                DocumentSelector(languages = listOf(LanguageId.RAZOR)),
                CompletionProvider { document, position, _ ->
                    CSharpCodeAssist.razorCompletion(document, position)
                },
                triggerCharacters = listOf('@', '<'),
            ),
        )
        subscriptions.add(
            context.languages.registerCodeActionProvider(
                DocumentSelector(languages = listOf(LanguageId.CSHARP)),
                CodeActionProvider { document, range, _ ->
                    CSharpCodeAssist.addUsingAction(document, range.start)
                },
            ),
        )
        subscriptions.add(
            context.languages.registerDocumentFormattingProvider(
                DocumentSelector(languages = listOf(LanguageId.CSHARP)),
                FormattingProvider { document, _ ->
                    val csPath = document.uri.value.filePath()
                    val text = document.getText()
                    val formatted =
                        if (csPath.endsWith(".cs", ignoreCase = true)) {
                            DotNetFormatRunner(
                                JvmProcessExecutor(),
                                tools(),
                            ).formatCSharpier(csPath, text).getOrNull()
                        } else {
                            null
                        }
                    if (formatted == null) {
                        emptyList()
                    } else {
                        val end = document.positionAt(text.length)
                        listOf(TextEdit(TextRange(TextPosition(0, 0), end), formatted))
                    }
                },
            ),
        )
    }

    private fun registerDotNetCommands() {
        context.commands
            .registerCommand("dotnet.restore") {
                val project = dotNetProject ?: return@registerCommand "No .NET project or solution found"
                executeDotNetCommand { dotNetRunner.restore(project) }
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("dotnet.build") { args ->
                val project = dotNetProject ?: return@registerCommand "No .NET project or solution found"
                val configuration = args.toConfiguration()
                val output = executeDotNetCommand { dotNetRunner.build(project, configuration = configuration) }
                val diagnostics = output.lineSequence().mapNotNull { MsBuildDiagnostics.parse(it, project.rootPath) }
                buildFinished(diagnostics.distinct().take(500).toList())
                output
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("dotnet.run") { args ->
                if (selection != null && selection.invoke().startup == null) {
                    return@registerCommand "Select a .NET startup project and framework in Run Configurations"
                }
                val project = dotNetProject ?: return@registerCommand "No .NET project found"
                val configuration = args.toConfiguration()
                val runArgs = args.filterIsInstance<String>().filterNot { it.isConfigurationArgument() }
                executeDotNetCommand {
                    dotNetRunner.run(project, configuration = configuration, arguments = runArgs)
                }
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("dotnet.test") { args ->
                val project = dotNetProject ?: return@registerCommand "No .NET project or solution found"
                val configuration = args.toConfiguration()
                val filter =
                    args
                        .filterIsInstance<String>()
                        .dropWhile { it != "--filter" }
                        .drop(1)
                        .firstOrNull()
                executeDotNetCommand {
                    dotNetRunner.test(project, configuration = configuration, filter = filter)
                }
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("dotnet.publish") { args ->
                val project = dotNetProject ?: return@registerCommand "No .NET project or solution found"
                val configuration = args.toConfiguration(default = DotNetConfiguration.RELEASE)
                executeDotNetCommand { dotNetRunner.publish(project, configuration = configuration) }
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("dotnet.pack") { args ->
                val project = dotNetProject ?: return@registerCommand "No .NET project or solution found"
                val configuration = args.toConfiguration(default = DotNetConfiguration.RELEASE)
                executeDotNetCommand { dotNetRunner.pack(project, configuration = configuration) }
            }.also { context.subscriptions.add(it) }

        context.commands
            .registerCommand("dotnet.info") {
                dotNetRunner.info().getOrElse { error -> "Command failed: ${error.message}" }
            }.also { context.subscriptions.add(it) }
    }

    private fun List<Any?>.toConfiguration(
        default: DotNetConfiguration = DotNetConfiguration.DEBUG,
    ): DotNetConfiguration {
        val values = filterIsInstance<String>()
        return when {
            values.any { it.equals("release", ignoreCase = true) || it.equals("--release", ignoreCase = true) } -> {
                DotNetConfiguration.RELEASE
            }

            values.any { it.equals("debug", ignoreCase = true) || it.equals("--debug", ignoreCase = true) } -> {
                DotNetConfiguration.DEBUG
            }

            else -> {
                default
            }
        }
    }

    private fun String.isConfigurationArgument(): Boolean =
        equals("debug", ignoreCase = true) ||
            equals("release", ignoreCase = true) ||
            equals("--debug", ignoreCase = true) ||
            equals("--release", ignoreCase = true)

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = ".NET Language Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = ".NET support with Roslyn LSP and dotnet CLI integration",
                activationEvents = LANGUAGES.map { "onLanguage:${it.id}" } + COMMANDS.map { "onCommand:${it.command}" },
                contributes = Contributions(commands = COMMANDS, languages = LANGUAGES),
            )

        private val LANGUAGES =
            listOf(
                LanguageContribution("csharp", listOf(".cs", ".csx"), aliases = listOf("C#", "csharp")),
                LanguageContribution(
                    "msbuild",
                    listOf(".csproj", ".fsproj", ".vbproj", ".dplproj", ".props", ".targets"),
                    aliases = listOf("MSBuild", ".NET Project"),
                ),
                LanguageContribution("sln", listOf(".sln"), aliases = listOf("Visual Studio Solution")),
                LanguageContribution("slnx", listOf(".slnx"), aliases = listOf("XML Solution")),
                LanguageContribution("slnf", listOf(".slnf"), aliases = listOf("Solution Filter")),
                LanguageContribution("razor", listOf(".razor", ".cshtml"), aliases = listOf("Razor")),
                LanguageContribution("vb", listOf(".vb"), aliases = listOf("Visual Basic", "VB")),
                LanguageContribution("fsharp", listOf(".fs", ".fsx", ".fsi"), aliases = listOf("F#", "FSharp")),
            )

        /**
         * Workspace configuration sections consumed by Roslyn on initialized (`csharp|inlay_hints.*`).
         * Roslyn parses each configuration result via `JsonNode.ToString()`, so values are strings.
         */
        public fun roslynWorkspaceSettings(inlayHintsEnabled: Boolean): Map<String, Any?> {
            val options =
                mapOf(
                    "completion" to mapOf("dotnet_show_completion_items_from_unimported_namespaces" to "true"),
                    "navigation" to
                        mapOf(
                            "dotnet_navigate_to_source_link_and_embedded_sources" to "true",
                            "dotnet_navigate_to_decompiled_sources" to "true",
                        ),
                )
            if (!inlayHintsEnabled) return options
            return options +
                mapOf(
                    "inlay_hints" to
                        mapOf(
                            "csharp_enable_inlay_hints_for_types" to "true",
                            "csharp_enable_inlay_hints_for_implicit_variable_types" to "true",
                            "csharp_enable_inlay_hints_for_lambda_parameter_types" to "true",
                            "csharp_enable_inlay_hints_for_implicit_object_creation" to "true",
                            "dotnet_enable_inlay_hints_for_parameters" to "true",
                            "dotnet_enable_inlay_hints_for_literal_parameters" to "true",
                            "dotnet_enable_inlay_hints_for_other_parameters" to "true",
                        ),
                )
        }

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.dotnet"

        private val ROSLYN_ENTRIES = setOf("csproj", "sln", "slnx", "vbproj")
        private val COMMANDS =
            listOf(
                CommandContribution("dotnet.restore", "Restore Packages", ".NET"),
                CommandContribution("dotnet.build", "Build", ".NET"),
                CommandContribution("dotnet.run", "Run", ".NET"),
                CommandContribution("dotnet.test", "Test", ".NET"),
                CommandContribution("dotnet.publish", "Publish", ".NET"),
                CommandContribution("dotnet.pack", "Pack", ".NET"),
                CommandContribution("dotnet.info", "Show SDK Information", ".NET"),
            )
    }
}
