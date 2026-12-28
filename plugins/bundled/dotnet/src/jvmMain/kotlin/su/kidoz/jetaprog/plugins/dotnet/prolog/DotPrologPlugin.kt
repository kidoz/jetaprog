package su.kidoz.jetaprog.plugins.dotnet.prolog

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.build.dotnet.DotNetProject
import su.kidoz.jetaprog.build.dotnet.DotNetRunner
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.build.dotnet.JvmDotNetRunner
import su.kidoz.jetaprog.build.dotnet.ProjectFileParser
import su.kidoz.jetaprog.platform.process.JvmProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.LanguageContribution
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.executeDotNetCommand
import java.io.File

/** Desktop operations that use the current editor, terminal or debug session. */
public enum class DotPrologAction(
    /** Command ID used by keymaps and the command palette. */
    public val id: String,
    /** Command title within the DotProlog group. */
    public val title: String,
) {
    RUN_FILE("dotprolog.runFile", "Run Current File"),
    DEBUG_FILE("dotprolog.debugFile", "Debug Current File"),
    DEBUG_PROJECT("dotprolog.debugProject", "Debug Project Sources"),
    REPL("dotprolog.repl", "Open REPL"),
    CONSULT("dotprolog.consult", "Consult Current File"),
    RESTART("dotprolog.restartServer", "Restart Language Server"),
}

/**
 * Project commands for DotProlog. File recognition, highlighting and symbol extraction
 * are built into the editor and remain available while this plugin is idle.
 */
public class DotPrologPlugin internal constructor(
    private val createRunner: () -> DotNetRunner,
    private val workspace: StateFlow<DotNetWorkspace>?,
    private val desktop: (suspend (DotPrologAction) -> String)? = null,
) : BasePlugin(manifest = descriptor()) {
    /** Use the desktop's current .NET model and toolchain, or discover projects on demand in a standalone host. */
    public constructor(
        workspace: StateFlow<DotNetWorkspace>? = null,
        tools: () -> DotNetToolchain = { DotNetToolchain() },
    ) : this({ JvmDotNetRunner(JvmProcessExecutor(), tools = tools) }, workspace)

    /** Use the desktop's trust-guarded process executor and editor actions. */
    public constructor(
        workspace: StateFlow<DotNetWorkspace>,
        processes: ProcessExecutor,
        tools: () -> DotNetToolchain,
        desktop: suspend (DotPrologAction) -> String,
    ) : this({ JvmDotNetRunner(processes, tools = tools) }, workspace, desktop)

    private val execution = Mutex()
    private var runner: DotNetRunner? = null

    override suspend fun onActivate() {
        for (command in COMMANDS) {
            val registration =
                context.commands.registerCommand(command.command) { args ->
                    execution.withLock { execute(command.command, args) }
                }
            context.subscriptions.add(registration)
        }
    }

    override suspend fun onDeactivate() {
        runner?.cancel()
        runner = null
    }

    private suspend fun execute(
        id: String,
        args: List<Any?>,
    ): String {
        DotPrologAction.entries.firstOrNull { it.id == id }?.let {
            return desktop?.invoke(it) ?: "This command requires a desktop session"
        }
        val current = workspace?.value
        if (current != null && (current.loading || current.problem != null)) return REFRESH_PROJECT
        val projects = detectProjects(current)
        if (workspace?.value != current) return REFRESH_PROJECT
        if (id == LIST_PROJECTS_COMMAND) {
            if (projects.isEmpty()) return "No DotProlog projects detected"
            return projects.joinToString("\n") { "${it.path}: ${it.description}" }
        }
        if (projects.isEmpty()) return NO_PROJECT_MESSAGE
        val requested = args.filterIsInstance<String>().firstOrNull()
        val testPaths =
            current
                ?.targets
                .orEmpty()
                .filter { it.test }
                .map { it.path }
                .toSet()
        val suites = projects.filter { it.absolutePath in testPaths }
        val selected =
            if (requested != null) {
                projects.singleOrNull { it.path == requested || it.absolutePath == requested }
                    ?: return "Unknown DotProlog project: $requested"
            } else if (id == TEST_COMMAND && suites.isNotEmpty()) {
                suites.singleOrNull() ?: return "Select a DotProlog test project in Test Explorer"
            } else {
                projects.singleOrNull { it.absolutePath == current?.startup?.path }
                    ?: projects.singleOrNull() ?: return "Select a DotProlog startup project or specify a project path"
            }
        val framework = current?.startup?.takeIf { it.path == selected.absolutePath }?.framework
        val target =
            DotNetProject(
                rootPath = File(selected.absolutePath).parent ?: return NO_PROJECT_MESSAGE,
                projectPath = selected.absolutePath,
                targetFramework = framework,
            )
        return launch(id, target)
    }

    private suspend fun launch(
        id: String,
        target: DotNetProject,
    ): String {
        val cli = runner ?: createRunner().also { runner = it }
        return try {
            executeDotNetCommand {
                when (id) {
                    RESTORE_COMMAND -> cli.restore(target)
                    PUBLISH_COMMAND -> cli.publish(target)
                    BUILD_COMMAND -> cli.build(target)
                    RUN_COMMAND -> cli.run(target)
                    TEST_COMMAND -> cli.test(target)
                    else -> error("Unknown DotProlog command $id")
                }
            }
        } finally {
            if (cli.isRunning) cli.cancel()
        }
    }

    private suspend fun detectProjects(current: DotNetWorkspace?): List<DotPrologProject> {
        val root = context.workspace.rootPath ?: return emptyList()
        val paths =
            when {
                current == null -> context.workspace.findFiles("*.dplproj", maxResults = MAX_PROJECT_FILES)
                current.entry != null -> current.targets.map { it.path }.distinct()
                else -> current.entries
            }
        val packages =
            current
                ?.targets
                .orEmpty()
                .filter { target ->
                    target.packages.any { isDotPrologPackage(it.id) }
                }.mapTo(mutableSetOf()) { it.path }
        return paths
            .mapNotNull { path ->
                if (!path.endsWith(".dplproj", ignoreCase = true) && path !in packages) return@mapNotNull null
                val content = context.workspace.readFile(path).getOrNull() ?: return@mapNotNull null
                val description = describeProject(content, path in packages) ?: return@mapNotNull null
                DotPrologProject(File(path).relativeToOrSelf(File(root)).path, path, description)
            }.sortedBy { it.path }
    }

    private fun describeProject(
        content: String,
        hasPackage: Boolean,
    ): String? {
        if (content.isBlank()) return null
        if (DotPrologProjectFile.isDotPrologProject(content)) {
            return DotPrologProjectFile.sdkVersion(content)?.let { "DotProlog.Sdk $it" } ?: "DotProlog.Sdk"
        }
        val referenced =
            hasPackage || ProjectFileParser.parsePackageReferences(content).any { isDotPrologPackage(it.id) }
        return if (referenced) "DotProlog package" else null
    }

    private fun isDotPrologPackage(id: String): Boolean =
        id.equals("DotProlog", ignoreCase = true) || id.startsWith("DotProlog.", ignoreCase = true)

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "DotProlog Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Analyze, run, debug and test Prolog files and .NET projects",
                activationEvents = COMMANDS.map { "onCommand:${it.command}" },
                contributes =
                    Contributions(
                        commands = COMMANDS,
                        languages =
                            listOf(
                                LanguageContribution(
                                    id = "dotprolog",
                                    extensions = listOf(".pl", ".pro", ".dpli", ".dplmap"),
                                    aliases = listOf("DotProlog", "Prolog"),
                                ),
                            ),
                    ),
                dependencies = mapOf(DotNetPlugin.PLUGIN_ID to "*"),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.dotnet.prolog"

        internal const val LIST_PROJECTS_COMMAND = "dotprolog.projects.list"
        internal const val RESTORE_COMMAND = "dotprolog.restore"
        internal const val PUBLISH_COMMAND = "dotprolog.publish"
        internal const val BUILD_COMMAND = "dotprolog.build"
        internal const val RUN_COMMAND = "dotprolog.run"
        internal const val TEST_COMMAND = "dotprolog.test"

        private val COMMANDS =
            listOf(
                CommandContribution(LIST_PROJECTS_COMMAND, "List Projects", "DotProlog"),
                CommandContribution(BUILD_COMMAND, "Build Project", "DotProlog"),
                CommandContribution(RUN_COMMAND, "Run Project", "DotProlog"),
                CommandContribution(TEST_COMMAND, "Test Project", "DotProlog"),
                CommandContribution(RESTORE_COMMAND, "Restore Project", "DotProlog"),
                CommandContribution(PUBLISH_COMMAND, "Publish Project", "DotProlog"),
            ) + DotPrologAction.entries.map { CommandContribution(it.id, it.title, "DotProlog") }
        private const val MAX_PROJECT_FILES = 64
        private const val NO_PROJECT_MESSAGE = "No DotProlog project found"
        private const val REFRESH_PROJECT = "Refresh the .NET project before running DotProlog commands"
    }
}

private data class DotPrologProject(
    val path: String,
    val absolutePath: String,
    val description: String,
)
