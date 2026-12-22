package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import su.kidoz.jetaprog.plugins.python.RuffBatchMode
import su.kidoz.jetaprog.plugins.python.RuffBatchResult

@Immutable
internal data class PythonEnvPanelState(
    val currentPython: String? = null,
    val currentLabel: String = "Python",
    val versionRequest: String? = null,
    val candidates: List<PythonInterpreterCandidate> = emptyList(),
    val packages: List<PythonPackageInfo> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false,
    val packageFilter: String = "",
    val installInput: String = "",
    val useUv: Boolean = true,
    val message: String? = null,
    val draftSettings: PythonAnalysisSettings = PythonAnalysisSettings(),
) : State

internal sealed interface PythonEnvIntent : Intent {
    data object Refresh : PythonEnvIntent

    data class SelectInterpreter(
        val path: String,
    ) : PythonEnvIntent

    data object CreateVenv : PythonEnvIntent

    data object Install : PythonEnvIntent

    data class Uninstall(
        val name: String,
    ) : PythonEnvIntent

    data class PackageFilter(
        val value: String,
    ) : PythonEnvIntent

    data class InstallInput(
        val value: String,
    ) : PythonEnvIntent

    data class UseUv(
        val value: Boolean,
    ) : PythonEnvIntent

    data class Ruff(
        val mode: RuffBatchMode,
    ) : PythonEnvIntent

    data class DraftAnalysisSettings(
        val value: PythonAnalysisSettings,
    ) : PythonEnvIntent

    data object ApplyAnalysisSettings : PythonEnvIntent
}

internal data class PythonEnvInfo(
    val label: String,
    val pythonPath: String?,
    val versionRequest: String?,
    val projectRoot: String,
)

internal class PythonEnvPanelModel(
    private val root: String,
    private val currentMeta: suspend () -> PythonEnvInfo,
    private val catalog: PythonInterpreterCatalog,
    private val selectInterpreter: suspend (String) -> Unit,
    private val createVenv: suspend (String, Boolean) -> Result<String>,
    private val runRuff: suspend (RuffBatchMode) -> RuffBatchResult,
    private val analysisSettings: () -> PythonAnalysisSettings,
    private val saveAnalysisSettings: (PythonAnalysisSettings) -> Unit,
) : MviViewModel<PythonEnvIntent, PythonEnvPanelState, Effect>(PythonEnvPanelState()) {
    private var job: Job? = null

    init {
        dispatch(PythonEnvIntent.Refresh)
    }

    override suspend fun handleIntent(intent: PythonEnvIntent) {
        when (intent) {
            PythonEnvIntent.Refresh -> {
                refreshAsync()
            }

            is PythonEnvIntent.SelectInterpreter -> {
                runBusy("Switching interpreter…") {
                    selectInterpreter(intent.path)
                    refreshNow()
                    "Interpreter selected: ${intent.path}"
                }
            }

            PythonEnvIntent.CreateVenv -> {
                val base = currentState.currentPython ?: return
                runBusy("Creating virtual environment…") {
                    val newPython = createVenv(base, currentState.useUv).getOrThrow()
                    selectInterpreter(newPython)
                    refreshNow()
                    "Created and selected $newPython"
                }
            }

            PythonEnvIntent.Install -> {
                val spec = currentState.installInput.trim()
                val python = currentState.currentPython
                if (spec.isEmpty() || python == null) return
                runBusy("Installing $spec…") {
                    val summary =
                        catalog.changePackage(python, spec, install = true, useUv = currentState.useUv).getOrThrow()
                    val packages = catalog.listPackages(python)
                    updateState { copy(packages = packages, installInput = "") }
                    summary.lineSequence().lastOrNull { it.isNotBlank() } ?: "Installed $spec"
                }
            }

            is PythonEnvIntent.Uninstall -> {
                val python = currentState.currentPython ?: return
                runBusy("Uninstalling ${intent.name}…") {
                    val summary =
                        catalog
                            .changePackage(
                                python,
                                intent.name,
                                install = false,
                                useUv = currentState.useUv,
                            ).getOrThrow()
                    val packages = catalog.listPackages(python)
                    updateState { copy(packages = packages) }
                    summary.lineSequence().lastOrNull { it.isNotBlank() } ?: "Uninstalled ${intent.name}"
                }
            }

            is PythonEnvIntent.PackageFilter -> {
                updateState { copy(packageFilter = intent.value) }
            }

            is PythonEnvIntent.InstallInput -> {
                updateState { copy(installInput = intent.value) }
            }

            is PythonEnvIntent.UseUv -> {
                updateState { copy(useUv = intent.value) }
            }

            is PythonEnvIntent.DraftAnalysisSettings -> {
                updateState { copy(draftSettings = intent.value) }
            }

            PythonEnvIntent.ApplyAnalysisSettings -> {
                saveAnalysisSettings(currentState.draftSettings)
                updateState { copy(message = "Python settings applied; Python language server restarting") }
            }

            is PythonEnvIntent.Ruff -> {
                viewModelScope.launch {
                    updateState { copy(message = "Running Ruff…") }
                    try {
                        val result = runRuff(intent.mode)
                        updateState { copy(message = result.summary) }
                    } catch (error: Exception) {
                        updateState { copy(message = error.message ?: "Ruff failed") }
                    }
                }
            }
        }
    }

    private fun refreshAsync() {
        job?.cancel()
        job =
            viewModelScope.launch {
                updateState { copy(loading = true) }
                try {
                    refreshNow()
                } catch (error: Exception) {
                    updateState { copy(loading = false, message = error.message ?: "Could not load environments") }
                }
            }
    }

    private suspend fun refreshNow() {
        val info = currentMeta()
        val candidates = catalog.discover(root, info.pythonPath, info.versionRequest)
        val packages = info.pythonPath?.let { catalog.listPackages(it) }.orEmpty()
        updateState {
            copy(
                currentPython = info.pythonPath,
                currentLabel = info.label,
                versionRequest = info.versionRequest,
                candidates = candidates,
                packages = packages,
                loading = false,
                draftSettings = analysisSettings(),
            )
        }
    }

    private fun runBusy(
        progressText: String,
        block: suspend () -> String,
    ) {
        if (currentState.busy) return
        job =
            viewModelScope.launch {
                updateState { copy(busy = true, message = progressText) }
                try {
                    val message = block()
                    updateState { copy(busy = false, message = message) }
                } catch (error: Exception) {
                    updateState { copy(busy = false, message = error.message ?: "Action failed") }
                }
            }
    }
}
