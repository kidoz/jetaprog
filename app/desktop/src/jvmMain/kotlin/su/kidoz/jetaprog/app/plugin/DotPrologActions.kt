package su.kidoz.jetaprog.app.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.build.dotnet.DotNetToolchain
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.plugins.dotnet.prolog.DotPrologAction
import su.kidoz.jetaprog.settings.model.TerminalProfile
import java.io.File

/** Source launches use argument vectors and share the editor's save and workspace trust checks. */
internal class DotPrologActions(
    private val root: String,
    private val activePath: () -> String?,
    private val workspace: StateFlow<DotNetWorkspace>,
    private val tools: () -> DotNetToolchain,
    private val save: suspend () -> Boolean,
    private val terminal: (TerminalIntent.CreateTerminal) -> Unit,
    private val debug: (RunConfiguration) -> Unit,
    private val restart: () -> Unit,
) {
    suspend fun execute(action: DotPrologAction): String {
        if (action == DotPrologAction.RESTART) {
            restart()
            return "DotProlog server restart requested"
        }
        val host = withContext(Dispatchers.IO) { tools() }
        val server = host.dotPrologCommand
        if (server == null && action != DotPrologAction.RUN_FILE) return "Configure dotprolog-lsp in .NET settings."
        if (action == DotPrologAction.DEBUG_PROJECT) {
            val model = workspace.value
            val project = model.dotPrologProject() ?: return "Select a .dplproj in the .NET workspace"
            if (model.loading || model.problem != null) return "Refresh the .NET project before debugging"
            return launchDebugger(File(project), project = true)
        }
        val file =
            if (action == DotPrologAction.REPL) {
                null
            } else {
                activePath()?.let(::File)?.takeIf { it.isAbsolute && it.extension.lowercase() in setOf("pl", "pro") }
                    ?: return "Open a Prolog source file (.pl or .pro)"
            }
        if (action == DotPrologAction.DEBUG_FILE) return launchDebugger(requireNotNull(file), project = false)
        if (!save()) return "DotProlog launch cancelled"
        val options = host.prologOptions(null)
        val command =
            when (action) {
                DotPrologAction.RUN_FILE -> {
                    val path = requireNotNull(file).path
                    if (server == null) {
                        listOf(host.cli, "prolog", "run") + options + path
                    } else {
                        server + listOf("--run-file", path) + options
                    }
                }

                DotPrologAction.CONSULT -> {
                    requireNotNull(server) + listOf("--repl", "--file", requireNotNull(file).path) +
                        options
                }

                DotPrologAction.REPL -> {
                    requireNotNull(server) + "--repl" + options
                }
            }
        val env = host.dotPrologEnvironment
        if ((command + env.values).any { '\r' in it || '\n' in it }) return "Terminal arguments must be single lines"
        val profile =
            TerminalProfile(
                id = "dotprolog",
                name = "DotProlog",
                executable = command.first(),
                arguments = command.drop(1).joinToString("\n"),
                environment = env.entries.joinToString("\n") { "${it.key}=${it.value}" },
            )
        terminal(TerminalIntent.CreateTerminal("DotProlog", file?.parent ?: root, profile))
        return "Opened DotProlog terminal"
    }

    private fun launchDebugger(
        target: File,
        project: Boolean,
    ): String {
        val settings =
            ConfigurationSettings.DotNetDebug(
                projectPath = target.path.takeIf { project },
                programPath = target.path.takeUnless { project },
                workingDirectory = target.parent,
                dotPrologSource = true,
            )
        debug(
            RunConfiguration(
                id = ConfigurationId.generate(),
                name = "DotProlog · ${target.name}",
                type = ConfigurationType.DOTNET_DEBUG,
                isTemporary = true,
                settings = settings,
            ),
        )
        return "Requested source debugging for ${target.name}"
    }
}
