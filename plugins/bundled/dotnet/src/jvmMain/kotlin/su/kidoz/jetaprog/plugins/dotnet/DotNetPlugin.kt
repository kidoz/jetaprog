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
import su.kidoz.jetaprog.build.dotnet.DotNetProject
import su.kidoz.jetaprog.build.dotnet.DotNetRunner
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.JvmDotNetRunner
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig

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
        observeRoslyn: (DotNetPlugin) -> Job,
    ) : this(tools, { workspace.value }) {
        this.observeRoslyn = observeRoslyn
    }

    private var observeRoslyn: ((DotNetPlugin) -> Job)? = null
    private var observation: Job? = null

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
        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.CSHARP,
                    extensions = listOf(".cs", ".csx"),
                    aliases = listOf("C#", "csharp"),
                ),
            ).also { context.subscriptions.add(it) }

        context.languages
            .registerLanguage(
                LanguageConfiguration(
                    id = LanguageId.MSBUILD,
                    extensions = listOf(".csproj", ".fsproj", ".vbproj", ".dplproj", ".props", ".targets", ".slnx"),
                    aliases = listOf("MSBuild", ".NET Project"),
                ),
            ).also { context.subscriptions.add(it) }
    }

    /** Start Roslyn for a trusted selection with editor demand. Passing null releases it. */
    public suspend fun synchronize(
        workspace: DotNetWorkspace?,
        documentScope: String? = null,
    ) {
        serverLock.withLock {
            if (!active) return
            val file = workspace?.entry
            if (file == null || !workspace.evaluated || workspace.problem != null ||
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
                val config =
                    LanguageServerConfig(
                        name = "roslyn-language-server",
                        command = listOf(host.roslyn),
                        environment = host.environment,
                        args = listOf("--stdio"),
                        pullDiagnostics = true,
                        documentScope = documentScope,
                        documentSelector = DocumentSelector(languages = listOf(LanguageId.CSHARP)),
                        workingDirectory = workspace.project(file)?.rootPath,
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
                executeDotNetCommand { dotNetRunner.build(project, configuration = configuration) }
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
                description = ".NET support with Roslyn LSP and dotnet CLI integration",
                activationEvents = listOf("onLanguage:csharp") + COMMANDS.map { "onCommand:${it.command}" },
                contributes =
                    Contributions(
                        commands = COMMANDS,
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "csharp",
                                    extensions = listOf(".cs", ".csx"),
                                    aliases = listOf("C#", "csharp"),
                                ),
                                LanguageContribution(
                                    id = "msbuild",
                                    extensions =
                                        listOf(
                                            ".csproj",
                                            ".fsproj",
                                            ".vbproj",
                                            ".dplproj",
                                            ".props",
                                            ".targets",
                                            ".slnx",
                                        ),
                                    aliases = listOf("MSBuild", ".NET Project"),
                                ),
                            ),
                    ),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.dotnet"

        private val ROSLYN_ENTRIES = setOf("csproj", "sln", "slnx")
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
