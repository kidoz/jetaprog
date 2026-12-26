package su.kidoz.jetaprog.plugins.dotnet.ef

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
import su.kidoz.jetaprog.plugins.api.BasePlugin
import su.kidoz.jetaprog.plugins.api.CommandContribution
import su.kidoz.jetaprog.plugins.api.Contributions
import su.kidoz.jetaprog.plugins.api.PluginManifest
import su.kidoz.jetaprog.plugins.dotnet.DotNetPlugin
import su.kidoz.jetaprog.plugins.dotnet.executeDotNetCommand
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Entity Framework commands resolve their target only when invoked. */
public class EntityFrameworkPlugin internal constructor(
    private val createRunner: () -> DotNetRunner,
    private val workspace: StateFlow<DotNetWorkspace>?,
    private val selection: (() -> DotNetProject?)? = null,
) : BasePlugin(manifest = descriptor()) {
    /** Use the desktop's current solution, startup project and evaluated package references. */
    public constructor(workspace: StateFlow<DotNetWorkspace>, tools: () -> DotNetToolchain) :
        this({ JvmDotNetRunner(JvmProcessExecutor(), tools = tools) }, workspace)

    /** Standalone hosts can supply a project or let the plugin locate a single C# project. */
    public constructor(
        tools: () -> DotNetToolchain = { DotNetToolchain() },
        selection: (() -> DotNetProject?)? = null,
    ) : this({ JvmDotNetRunner(JvmProcessExecutor(), tools = tools) }, null, selection)

    private val execution = Mutex()
    private var runner: DotNetRunner? = null

    override suspend fun onActivate() {
        for (command in EfCommand.entries) {
            val registration =
                context.commands.registerCommand(command.id) { args ->
                    execution.withLock { execute(command, args) }
                }
            context.subscriptions.add(registration)
        }
    }

    override suspend fun onDeactivate() {
        runner?.cancel()
        runner = null
    }

    private suspend fun execute(
        command: EfCommand,
        args: List<Any?>,
    ): String {
        val current = workspace?.value
        val project =
            if (current == null) {
                val selected = standaloneProject() ?: return SELECT_PROJECT
                val path = selected.projectPath ?: return SELECT_PROJECT
                val text = context.workspace.readFile(path).getOrNull() ?: return "Cannot read project $path"
                if (ProjectFileParser.parsePackageReferences(text).none { isEfPackage(it.id) }) return NO_EF
                selected
            } else {
                if (current.loading || current.problem != null) return REFRESH_PROJECT
                if (current.entry == null) return SELECT_PROJECT
                val candidates = current.targets.filter { target -> target.packages.any { isEfPackage(it.id) } }
                if (candidates.isEmpty()) return NO_EF
                val target = current.startup ?: candidates.singleOrNull() ?: return SELECT_PROJECT
                if (target !in candidates) return SELECT_PROJECT
                DotNetProject(
                    rootPath = File(target.path).parent ?: return SELECT_PROJECT,
                    projectPath = target.path,
                    targetFramework = target.framework,
                )
            }
        val cli = runner ?: createRunner().also { runner = it }
        val arguments =
            buildList {
                addAll(command.arguments(args))
                project.targetFramework?.let {
                    add("--framework")
                    add(it)
                }
            }
        return try {
            executeDotNetCommand { cli.ef(project, arguments) }
        } finally {
            if (cli.isRunning) cli.cancel()
        }
    }

    private suspend fun standaloneProject(): DotNetProject? {
        if (selection != null) return selection.invoke()
        val root = context.workspace.rootPath ?: return null
        val path = context.workspace.findFiles("*.csproj", maxResults = 2).singleOrNull() ?: return null
        return DotNetProject(rootPath = root, projectPath = path)
    }

    private fun isEfPackage(id: String): Boolean =
        id.equals(EF_CORE, ignoreCase = true) || id.startsWith("$EF_CORE.", ignoreCase = true)

    public companion object {
        /** Metadata available before a project creates this plugin. */
        public fun descriptor(): PluginManifest =
            PluginManifest(
                id = PLUGIN_ID,
                name = "Entity Framework Core Support",
                version = "1.0.0",
                license = "Apache-2.0",
                description = "Entity Framework Core migrations, database updates and DbContext inspection",
                activationEvents = EfCommand.entries.map { "onCommand:${it.id}" },
                contributes =
                    Contributions(
                        commands =
                            EfCommand.entries.map {
                                CommandContribution(command = it.id, title = it.title, category = "Entity Framework")
                            },
                    ),
                dependencies = mapOf(DotNetPlugin.PLUGIN_ID to "*"),
            )

        /** Plugin identifier used by the bundled plugin manager. */
        public const val PLUGIN_ID: String = "su.kidoz.jetaprog.dotnet.ef"

        private const val EF_CORE = "Microsoft.EntityFrameworkCore"
        private const val NO_EF = "No Entity Framework Core reference found in the selected .NET project or solution"
        private const val REFRESH_PROJECT = "Refresh the .NET project before running Entity Framework commands"
        private const val SELECT_PROJECT = "Select an Entity Framework Core project and target framework"
        private val MIGRATION_NAME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

        internal fun defaultMigrationName(now: LocalDateTime = LocalDateTime.now()): String =
            "Migration_${MIGRATION_NAME_FORMAT.format(now)}"
    }
}

private enum class EfCommand(
    val title: String,
    val group: String,
    val action: String,
) {
    ADD("Add Migration", "migrations", "add"),
    LIST("List Migrations", "migrations", "list"),
    REMOVE("Remove Migration", "migrations", "remove"),
    UPDATE("Update Database", "database", "update"),
    CONTEXTS("List DbContexts", "dbcontext", "list"),
    INFO("Show DbContext Info", "dbcontext", "info"),
    ;

    val id = "dotnet.ef.$group.$action"

    fun arguments(args: List<Any?>): List<String> {
        val value = args.filterIsInstance<String>().firstOrNull()
        return when (this) {
            ADD -> listOf(group, action, value ?: EntityFrameworkPlugin.defaultMigrationName())
            UPDATE -> listOfNotNull(group, action, value)
            else -> listOf(group, action)
        }
    }
}
