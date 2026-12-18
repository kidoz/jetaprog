package su.kidoz.jetaprog.plugins.dotnet

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.services.LanguageClient
import su.kidoz.jetaprog.plugins.api.services.LanguageConfiguration
import su.kidoz.jetaprog.plugins.api.services.LanguageServerConfig

private val logger = KotlinLogging.logger {}

/**
 * .NET language and build support plugin for JetaProg.
 *
 * Provides:
 * - C# language registration
 * - Roslyn language server startup when available
 * - .NET CLI build, run, test, restore, publish, and pack commands
 */
public class DotNetPlugin(
    private val tools: () -> DotNetToolchain = { DotNetToolchain() },
    private val selection: (() -> DotNetWorkspace)? = null,
) : BasePlugin(
        manifest = descriptor(),
    ) {
    private val processExecutor = JvmProcessExecutor()
    private var _dotNetRunner: DotNetRunner? = null

    /**
     * The .NET CLI runner for this workspace.
     */
    public val dotNetRunner: DotNetRunner
        get() = _dotNetRunner ?: error(".NET plugin not activated")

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

        val workspacePath = context.workspace.rootPath ?: return
        _dotNetRunner = JvmDotNetRunner(processExecutor, tools = tools)
        if (selection == null) detected = detectProject(workspacePath)

        registerLanguages()
        selection?.invoke()?.let { synchronize(it) }
        registerDotNetCommands()

        logger.info { ".NET plugin activated" }
    }

    override suspend fun onDeactivate() {
        _dotNetRunner?.cancel()
        _dotNetRunner = null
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

    /** Load the trusted selection explicitly, keeping Roslyn out of unrelated projects. */
    public suspend fun synchronize(workspace: DotNetWorkspace) {
        serverLock.withLock {
            if (_dotNetRunner == null) return
            val file = workspace.entry
            val host = tools()
            val requested = file?.let { it to host }
            if (opened != null && opened != requested) stopRoslyn()
            if (file == null || !workspace.evaluated || requested == opened) return
            if (!file.endsWith(".csproj", true) && !file.endsWith(".sln", true) && !file.endsWith(".slnx", true)) return
            try {
                val config =
                    LanguageServerConfig(
                        name = "roslyn-language-server",
                        command = listOf(host.roslyn),
                        environment = host.environment,
                        args = listOf("--stdio"),
                        pullDiagnostics = true,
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
                throw cancelled
            } catch (error: Exception) {
                logger.warn { "Roslyn unavailable. Check Languages & Frameworks → .NET in Settings. ${error.message}" }
                stopRoslyn()
            }
        }
    }

    private suspend fun stopRoslyn() {
        client?.stop()
        client = null
        opened = null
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
                activationEvents =
                    listOf(
                        "onLanguage:csharp",
                        "workspaceContains:*.sln",
                        "workspaceContains:*.slnx",
                        "workspaceContains:*.csproj",
                        "workspaceContains:*.dplproj",
                    ),
                contributes =
                    Contributions(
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
    }
}
