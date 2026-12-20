package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.python.PythonBuildTool
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationIntent
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.PoetryCommand
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.UvCommand
import su.kidoz.jetaprog.configuration.defaultPythonInterpreter
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.io.File

@Immutable
internal data class PythonToolsState(
    val path: String? = null,
    val environment: PythonEnvironment? = null,
    val open: Boolean = false,
    val busy: Boolean = false,
    val output: String = "",
    val tests: List<String> = emptyList(),
) : State

internal sealed interface PythonIntent : Intent {
    data class Focus(
        val path: String?,
    ) : PythonIntent

    data class Show(
        val visible: Boolean,
    ) : PythonIntent

    data class Select(
        val tool: PythonBuildTool?,
        val executable: String?,
    ) : PythonIntent

    data class Execute(
        val operation: PythonOperation,
    ) : PythonIntent

    data class Launch(
        val node: String? = null,
        val debug: Boolean = false,
        val inline: Boolean = false,
    ) : PythonIntent

    data object Refresh : PythonIntent

    data object Cancel : PythonIntent
}

internal fun poetryPlugins(listing: String): Set<PoetryCommand> {
    val commands = listing.lineSequence().map { it.trim().substringBefore(' ') }.toSet()
    return setOf(PoetryCommand.EXPORT, PoetryCommand.SHELL).filterTo(mutableSetOf()) { it.value in commands }
}

internal data class PythonOperation(
    val label: String,
    val args: List<String>,
    val collect: Boolean = false,
)

internal fun PythonEnvironment.operations(
    dependency: String,
    group: String,
    extra: String,
): List<PythonOperation> =
    buildList {
        val tool = manifest.project.buildTool
        val uv = tool == PythonBuildTool.UV
        val poetry = tool == PythonBuildTool.POETRY
        val member = manifest.member?.let { listOf("--package", it) }.orEmpty()
        val groups = if (group.isBlank()) emptyList() else listOf("--group", group)
        val extras = if (extra.isBlank()) emptyList() else listOf(if (uv) "--extra" else "--extras", extra)
        val locked = if (manifest.locked) listOf("--locked") else emptyList()

        fun action(
            label: String,
            vararg args: String,
        ) {
            add(PythonOperation(label, args.toList()))
        }
        when {
            uv -> {
                if (executable == null) action("Create environment", "uv", "venv", "--no-python-downloads")
                action("Check lock", "uv", "lock", "--check")
                add(PythonOperation("Check environment", listOf("uv", "sync", "--check") + member))
                action("Lock", "uv", "lock")
                action("Upgrade lock", "uv", "lock", "--upgrade")
                add(PythonOperation("Sync", listOf("uv", "sync") + member + locked + groups + extras))
            }

            poetry -> {
                action("Check lock", "poetry", "check", "--lock")
                action("Lock", "poetry", "lock")
                action("Regenerate lock", "poetry", "lock", "--regenerate")
                action("Show packages", "poetry", "show")
                val options = (if (group.isBlank()) emptyList() else listOf("--with", group)) + extras
                add(PythonOperation("Install", listOf("poetry", "install") + options))
                add(PythonOperation("Sync", listOf("poetry", "sync") + options))
            }

            else -> {
                if (executable == defaultPythonInterpreter()) {
                    action("Create .venv", executable, "-m", "venv", ".venv")
                }
            }
        }
        if (executable != null) {
            add(PythonOperation("Discover tests", listOf(executable, "-m", "pytest", "--collect-only", "-q"), true))
        }
        if ((uv || poetry) && dependency.isNotBlank() && !dependency.startsWith("-")) {
            val manager = if (uv) "uv" else "poetry"
            val options = member + groups + dependency
            add(PythonOperation("Add", listOf(manager, "add") + options))
            add(PythonOperation("Remove", listOf(manager, "remove") + options))
        }
    }

internal class PythonTools(
    private val environments: PythonEnvironments,
    private val executor: ProcessExecutor,
    private val refreshServers: () -> Unit,
    private val dispatchConfiguration: (ConfigurationIntent) -> Unit,
) : MviViewModel<PythonIntent, PythonToolsState, Effect>(PythonToolsState()) {
    private var operation: Job? = null
    private var resolution: Job? = null

    override suspend fun handleIntent(intent: PythonIntent) {
        when (intent) {
            is PythonIntent.Focus -> {
                updateState {
                    copy(
                        path = intent.path,
                        environment = null,
                        tests = emptyList(),
                        output = "",
                        open = false,
                    )
                }
                refresh(onFocus = true)
            }

            is PythonIntent.Show -> {
                updateState { copy(open = intent.visible) }
            }

            is PythonIntent.Select -> {
                val root = currentState.environment?.manifest?.workspaceRoot ?: return
                withContext(Dispatchers.IO) { environments.select(root, intent.tool, intent.executable) }
                updateState { copy(output = "", tests = emptyList()) }
                refresh()
                dispatchConfiguration(ConfigurationIntent.RefreshPython)
            }

            is PythonIntent.Launch -> {
                launchTarget(intent)
            }

            is PythonIntent.Execute -> {
                execute(intent.operation)
            }

            PythonIntent.Refresh -> {
                refresh()
            }

            PythonIntent.Cancel -> {
                operation?.cancel()
            }
        }
    }

    private fun refresh(onFocus: Boolean = false) {
        if (!onFocus) refreshServers()
        resolution?.cancel()
        val path = currentState.path ?: return
        resolution =
            viewModelScope.launch {
                try {
                    val env = environments.resolve(environments.locate(path))
                    updateState { copy(environment = env) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    updateState { copy(output = error.message ?: "Cannot read Python settings.") }
                }
            }
    }

    private fun execute(action: PythonOperation) {
        val env = currentState.environment ?: return
        val path = currentState.path
        if (operation?.isActive == true || env.manifest.errors.isNotEmpty()) return
        val heading = action.args.joinToString(" ")
        updateState { copy(busy = true, output = heading, tests = emptyList()) }
        operation =
            viewModelScope.launch {
                try {
                    val before = if (action.collect) emptyMap() else env.packageFiles()
                    val variables =
                        if (action.collect) {
                            emptyMap()
                        } else {
                            env.managerVariables(
                                env.manifest.project.buildTool,
                            )
                        }
                    val config =
                        ProcessConfig(
                            command = action.args,
                            workingDirectory = env.root,
                            timeoutMillis = 300000,
                            unsetEnvironment = PythonEnvironments.inheritedEnvironments,
                            environment = variables + mapOf("POETRY_NO_INTERACTION" to "1", "UV_NO_PROGRESS" to "1"),
                        )
                    val result = executor.executeRaw(config).getOrThrow()
                    val changes = if (action.collect) "" else packageChanges(before, env.packageFiles())
                    val tests =
                        if (action.collect && result.isSuccess) {
                            result.stdout.lines().filter { ".py::" in it && !it.startsWith("-") }
                        } else {
                            emptyList()
                        }
                    if (path == currentState.path) {
                        val message =
                            listOf(heading, result.stdout, result.stderr, changes, "Exit code ${result.exitCode}")
                                .filter { it.isNotBlank() }
                                .joinToString("\n")
                        updateState { copy(output = message.takeLast(12000), tests = tests) }
                    }
                } catch (cancelled: CancellationException) {
                    updateState { copy(output = "Cancelled $heading") }
                    throw cancelled
                } catch (error: Exception) {
                    updateState { copy(output = error.message ?: "Could not run $heading") }
                } finally {
                    updateState { copy(busy = false) }
                    dispatchConfiguration(ConfigurationIntent.RefreshPython)
                    refresh()
                }
            }
    }

    private fun launchTarget(intent: PythonIntent.Launch) {
        val path = currentState.path ?: return
        val env = currentState.environment ?: return
        val settings =
            when {
                intent.inline -> {
                    ConfigurationSettings.Uv(UvCommand.RUN, listOf("--script", path), workingDirectory = env.root)
                }

                intent.node != null -> {
                    ConfigurationSettings.Python(
                        "",
                        module = "pytest",
                        scriptArguments = listOf(intent.node).filter { it.isNotBlank() },
                        workingDirectory = env.root,
                    )
                }

                else -> {
                    ConfigurationSettings.Python(path, workingDirectory = env.root)
                }
            }
        val config =
            RunConfiguration(
                ConfigurationId.generate(),
                intent.node?.ifBlank { "pytest" } ?: File(path).name,
                if (intent.inline) ConfigurationType.UV else ConfigurationType.PYTHON,
                settings = settings,
            )
        dispatchConfiguration(ConfigurationIntent.EditorTarget(config, intent.debug))
        updateState { copy(open = false) }
    }
}
