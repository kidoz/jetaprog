package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.configuration.ConfigurationId
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.ConfigurationType
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.configuration.defaultPythonInterpreter

@Immutable
internal data class PythonRunToolsState(
    val host: String = "127.0.0.1",
    val portText: String = "5678",
    val busy: Boolean = false,
    val launchJsonAvailable: Boolean = false,
    val message: String? = null,
    val djangoManagePath: String = "",
    val djangoSettingsModule: String = "",
    val djangoCommand: String = "runserver",
    val djangoCommandArgs: String = "",
    val djangoNoReload: Boolean = true,
    val celeryAppTarget: String = "",
    val flaskAppModule: String = "",
    val flaskHost: String = "127.0.0.1",
    val flaskPortText: String = "8000",
) : State

internal sealed interface PythonRunToolsIntent : Intent {
    data class HostChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class PortChange(
        val value: String,
    ) : PythonRunToolsIntent

    data object Refresh : PythonRunToolsIntent

    data object ImportLaunchJson : PythonRunToolsIntent

    data object AttachRemote : PythonRunToolsIntent

    data class DjangoManageChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class DjangoSettingsChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class DjangoCommandChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class DjangoArgsChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class DjangoNoReloadChange(
        val value: Boolean,
    ) : PythonRunToolsIntent

    data class CeleryAppChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class FlaskAppChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class FlaskHostChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class FlaskPortChange(
        val value: String,
    ) : PythonRunToolsIntent

    data class RunDjango(
        val commandOverride: String? = null,
        val debug: Boolean = false,
    ) : PythonRunToolsIntent

    data class RunCelery(
        val mode: String,
    ) : PythonRunToolsIntent

    data class RunFlask(
        val flaskDebug: Boolean,
    ) : PythonRunToolsIntent
}

internal class PythonRunToolsModel(
    private val root: String,
    private val pythonFor: suspend () -> String?,
    private val readLaunchJson: suspend () -> String?,
    private val saveConfigurations: (List<RunConfiguration>) -> Unit,
    private val launchConfiguration: (RunConfiguration, Boolean) -> Unit,
) : MviViewModel<PythonRunToolsIntent, PythonRunToolsState, Effect>(PythonRunToolsState()) {
    init {
        dispatch(PythonRunToolsIntent.Refresh)
    }

    override suspend fun handleIntent(intent: PythonRunToolsIntent) {
        when (intent) {
            is PythonRunToolsIntent.HostChange -> {
                updateState { copy(host = intent.value) }
            }

            is PythonRunToolsIntent.PortChange -> {
                updateState { copy(portText = intent.value) }
            }

            PythonRunToolsIntent.Refresh -> {
                val text = readLaunchJson()
                val discovery = withContext(Dispatchers.IO) { scanPythonFrameworks(root) }
                updateState {
                    copy(
                        launchJsonAvailable = text != null,
                        djangoManagePath = discovery.managePyPath ?: djangoManagePath,
                        djangoSettingsModule = discovery.settingsModule ?: djangoSettingsModule,
                        celeryAppTarget = discovery.celeryAppTarget ?: celeryAppTarget,
                        flaskAppModule = discovery.flaskAppModule ?: flaskAppModule,
                    )
                }
            }

            PythonRunToolsIntent.ImportLaunchJson -> {
                val text = readLaunchJson()
                if (text == null) {
                    updateState { copy(message = "No .vscode/launch.json found in project root") }
                    return
                }
                val configs = LaunchJsonImport.parse(text, root)
                if (configs.isEmpty()) {
                    updateState { copy(message = "No importable Python debugpy configurations found in launch.json") }
                    return
                }
                saveConfigurations(configs)
                updateState { copy(message = "Imported ${configs.size} run configuration(s) from launch.json") }
            }

            PythonRunToolsIntent.AttachRemote -> {
                val port = currentState.portText.trim().toIntOrNull()
                if (port == null || port !in 1..65535) {
                    updateState { copy(message = "Enter a valid TCP port between 1 and 65535") }
                    return
                }
                val python = pythonFor() ?: defaultPythonInterpreter()
                val config =
                    RunConfiguration(
                        ConfigurationId.generate(),
                        "Python: Remote Attach (${currentState.host.trim()}:$port)",
                        ConfigurationType.PYTHON,
                        settings =
                            ConfigurationSettings.Python(
                                scriptPath = "",
                                pythonInterpreter = python,
                                workingDirectory = root,
                                attachHost = currentState.host.trim().ifBlank { "127.0.0.1" },
                                attachPort = port,
                            ),
                    )
                launchConfiguration(config, true)
                updateState { copy(message = "Connecting to debugpy at ${currentState.host.trim()}:$port…") }
            }

            is PythonRunToolsIntent.DjangoManageChange -> {
                updateState { copy(djangoManagePath = intent.value) }
            }

            is PythonRunToolsIntent.DjangoSettingsChange -> {
                updateState { copy(djangoSettingsModule = intent.value) }
            }

            is PythonRunToolsIntent.DjangoCommandChange -> {
                updateState { copy(djangoCommand = intent.value) }
            }

            is PythonRunToolsIntent.DjangoArgsChange -> {
                updateState { copy(djangoCommandArgs = intent.value) }
            }

            is PythonRunToolsIntent.DjangoNoReloadChange -> {
                updateState { copy(djangoNoReload = intent.value) }
            }

            is PythonRunToolsIntent.CeleryAppChange -> {
                updateState { copy(celeryAppTarget = intent.value) }
            }

            is PythonRunToolsIntent.FlaskAppChange -> {
                updateState { copy(flaskAppModule = intent.value) }
            }

            is PythonRunToolsIntent.FlaskHostChange -> {
                updateState { copy(flaskHost = intent.value) }
            }

            is PythonRunToolsIntent.FlaskPortChange -> {
                updateState { copy(flaskPortText = intent.value) }
            }

            is PythonRunToolsIntent.RunDjango -> {
                val manage = currentState.djangoManagePath.trim()
                if (manage.isEmpty()) {
                    updateState { copy(message = "No manage.py path configured for Django command") }
                    return
                }
                val command = intent.commandOverride ?: currentState.djangoCommand.trim()
                val extra =
                    currentState.djangoCommandArgs
                        .trim()
                        .split(Regex("\\s+"))
                        .filter { it.isNotBlank() }
                val config =
                    djangoManageRunConfig(
                        managePyPath = manage,
                        command = command,
                        extraArgs = extra,
                        pythonExe = pythonFor(),
                        workingDir = java.io.File(manage).parent ?: root,
                        settingsModule = currentState.djangoSettingsModule.trim().ifBlank { null },
                        noReload = currentState.djangoNoReload,
                    )
                launchConfiguration(config, intent.debug)
                updateState { copy(message = "Launched Django $command") }
            }

            is PythonRunToolsIntent.RunCelery -> {
                val app = currentState.celeryAppTarget.trim()
                if (app.isEmpty()) {
                    updateState { copy(message = "Enter Celery app target, e.g. myapp.tasks:app") }
                    return
                }
                val config = celeryRunConfig(app, intent.mode, pythonFor(), root)
                launchConfiguration(config, false)
                updateState { copy(message = "Launched Celery ${intent.mode} for $app") }
            }

            is PythonRunToolsIntent.RunFlask -> {
                val port = currentState.flaskPortText.trim().toIntOrNull() ?: 8000
                val config =
                    flaskRunConfig(
                        appModule = currentState.flaskAppModule.trim().ifBlank { null },
                        host = currentState.flaskHost.trim().ifBlank { "127.0.0.1" },
                        port = port,
                        flaskDebug = intent.flaskDebug,
                        pythonExe = pythonFor(),
                        workingDir = root,
                    )
                launchConfiguration(config, intent.flaskDebug)
                updateState { copy(message = "Launched Flask on ${currentState.flaskHost}:$port") }
            }
        }
    }
}
