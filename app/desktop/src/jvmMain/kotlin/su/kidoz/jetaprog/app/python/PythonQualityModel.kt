package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import java.io.File

@Immutable
internal data class PythonQualityState(
    val coverageSource: String = ".",
    val coverageArgs: String = "",
    val coverage: CoverageSummary? = null,
    val coverageTestExit: Int? = null,
    val coverageOutput: String = "",
    val selectedCoveragePath: String? = null,
    val coverageBusy: Boolean = false,
    val profileScript: String = "",
    val profileArgs: String = "",
    val profileRows: List<ProfileRow> = emptyList(),
    val profileBusy: Boolean = false,
    val auditBusy: Boolean = false,
    val vulnerablePackages: List<VulnerablePackage> = emptyList(),
    val auditMessage: String? = null,
    val targetKind: String = "local",
    val dockerContainers: List<DockerContainerInfo> = emptyList(),
    val selectedContainer: String = "",
    val containerWorkdir: String = "",
    val sshHost: String = "",
    val sshUser: String = "",
    val sshPortText: String = "",
    val sshWorkdir: String = "",
    val targetCommand: String = "python -m pytest -q",
    val targetOutput: String = "",
    val targetBusy: Boolean = false,
    val devcontainerSummary: String? = null,
    val message: String? = null,
) : State

internal sealed interface PythonQualityIntent : Intent {
    data class CoverageSourceChange(
        val value: String,
    ) : PythonQualityIntent

    data class CoverageArgsChange(
        val value: String,
    ) : PythonQualityIntent

    data class SelectCoverageFile(
        val path: String?,
    ) : PythonQualityIntent

    data class ProfileScriptChange(
        val value: String,
    ) : PythonQualityIntent

    data class ProfileArgsChange(
        val value: String,
    ) : PythonQualityIntent

    data class TargetKindChange(
        val value: String,
    ) : PythonQualityIntent

    data class SelectedContainerChange(
        val value: String,
    ) : PythonQualityIntent

    data class ContainerWorkdirChange(
        val value: String,
    ) : PythonQualityIntent

    data class SshHostChange(
        val value: String,
    ) : PythonQualityIntent

    data class SshUserChange(
        val value: String,
    ) : PythonQualityIntent

    data class SshPortChange(
        val value: String,
    ) : PythonQualityIntent

    data class SshWorkdirChange(
        val value: String,
    ) : PythonQualityIntent

    data class TargetCommandChange(
        val value: String,
    ) : PythonQualityIntent

    data object RunCoverage : PythonQualityIntent

    data object RunProfile : PythonQualityIntent

    data object RunAudit : PythonQualityIntent

    data object RefreshDocker : PythonQualityIntent

    data object RunTargetCommand : PythonQualityIntent

    data class OpenFile(
        val path: String,
        val line: Int,
    ) : PythonQualityIntent
}

internal class PythonQualityModel(
    private val root: String,
    private val pythonFor: suspend () -> String?,
    private val runner: PythonQualityRunner,
    private val activePythonPath: () -> String? = { null },
    private val openFileAt: (String, Int) -> Unit,
) : MviViewModel<PythonQualityIntent, PythonQualityState, Effect>(PythonQualityState()) {
    init {
        // Detect devcontainer config without running any process, and prefill active script.
        viewModelScope.launch {
            val summary =
                withContext(Dispatchers.IO) {
                    val file = File(root, ".devcontainer/devcontainer.json")
                    if (file.isFile) {
                        parseDevcontainerJsonc(file.readText())?.let { info ->
                            listOfNotNull(
                                info.name?.let { "name=$it" },
                                info.image?.let { "image=$it" },
                                info.service?.let { "service=$it" },
                                info.composeFiles.takeIf { it.isNotEmpty() }?.joinToString(prefix = "compose="),
                            ).joinToString(" · ").ifBlank { ".devcontainer/devcontainer.json found" }
                        }
                    } else {
                        null
                    }
                }
            updateState {
                copy(
                    devcontainerSummary = summary,
                    profileScript =
                        profileScript.ifBlank {
                            activePythonPath()
                                ?.takeIf {
                                    it.endsWith(
                                        ".py",
                                    )
                                }.orEmpty()
                        },
                )
            }
        }
    }

    override suspend fun handleIntent(intent: PythonQualityIntent) {
        when (intent) {
            is PythonQualityIntent.CoverageSourceChange -> {
                updateState { copy(coverageSource = intent.value) }
            }

            is PythonQualityIntent.CoverageArgsChange -> {
                updateState { copy(coverageArgs = intent.value) }
            }

            is PythonQualityIntent.SelectCoverageFile -> {
                updateState { copy(selectedCoveragePath = intent.path) }
            }

            is PythonQualityIntent.ProfileScriptChange -> {
                updateState { copy(profileScript = intent.value) }
            }

            is PythonQualityIntent.ProfileArgsChange -> {
                updateState { copy(profileArgs = intent.value) }
            }

            is PythonQualityIntent.TargetKindChange -> {
                updateState { copy(targetKind = intent.value) }
            }

            is PythonQualityIntent.SelectedContainerChange -> {
                updateState { copy(selectedContainer = intent.value) }
            }

            is PythonQualityIntent.ContainerWorkdirChange -> {
                updateState { copy(containerWorkdir = intent.value) }
            }

            is PythonQualityIntent.SshHostChange -> {
                updateState { copy(sshHost = intent.value) }
            }

            is PythonQualityIntent.SshUserChange -> {
                updateState { copy(sshUser = intent.value) }
            }

            is PythonQualityIntent.SshPortChange -> {
                updateState { copy(sshPortText = intent.value) }
            }

            is PythonQualityIntent.SshWorkdirChange -> {
                updateState { copy(sshWorkdir = intent.value) }
            }

            is PythonQualityIntent.TargetCommandChange -> {
                updateState { copy(targetCommand = intent.value) }
            }

            PythonQualityIntent.RunCoverage -> {
                if (currentState.coverageBusy) return
                viewModelScope.launch {
                    val python = pythonFor()
                    if (python == null) {
                        updateState { copy(message = "No Python interpreter found for coverage run") }
                        return@launch
                    }
                    updateState { copy(coverageBusy = true, message = "Running pytest under coverage.py…") }
                    try {
                        val result =
                            runner.runCoverage(
                                python,
                                root,
                                currentState.coverageSource,
                                splitCommandLine(currentState.coverageArgs),
                            )
                        val worstFile =
                            result.summary
                                ?.files
                                ?.firstOrNull { it.missingLines.isNotEmpty() }
                                ?.path
                                ?: result.summary
                                    ?.files
                                    ?.firstOrNull()
                                    ?.path
                        updateState {
                            copy(
                                coverageBusy = false,
                                coverage = result.summary,
                                coverageTestExit = result.testExitCode,
                                coverageOutput = result.testOutput,
                                selectedCoveragePath =
                                    selectedCoveragePath?.takeIf { p ->
                                        result.summary?.files?.any { it.path == p } ==
                                            true
                                    }
                                        ?: worstFile,
                                message =
                                    if (result.summary ==
                                        null
                                    ) {
                                        "coverage.json was not produced; see output below"
                                    } else {
                                        null
                                    },
                            )
                        }
                    } catch (error: Exception) {
                        updateState { copy(coverageBusy = false, message = error.message ?: "Coverage run failed") }
                    }
                }
            }

            PythonQualityIntent.RunProfile -> {
                if (currentState.profileBusy) return
                val script =
                    currentState.profileScript.trim().ifBlank {
                        activePythonPath()
                            ?.takeIf {
                                it.endsWith(
                                    ".py",
                                )
                            }.orEmpty()
                    }
                if (script.isBlank() || !File(script).isFile) {
                    if (currentState.profileRows.isEmpty()) {
                        updateState {
                            copy(message = "Enter an existing Python script path to profile")
                        }
                    }
                    return
                }
                viewModelScope.launch {
                    val python = pythonFor()
                    if (python == null) {
                        updateState { copy(message = "No Python interpreter found for profiling") }
                        return@launch
                    }
                    updateState { copy(profileBusy = true, message = "Profiling $script with cProfile…") }
                    try {
                        val result = runner.runProfile(python, script, splitCommandLine(currentState.profileArgs), root)
                        updateState {
                            copy(
                                profileBusy = false,
                                profileRows = result.rows,
                                message =
                                    if (result.rows.isEmpty()) {
                                        "cProfile exited ${result.scriptExitCode}: ${result.scriptOutput.take(400)}"
                                    } else {
                                        "Profiled script (exit ${result.scriptExitCode}); showing ${result.rows.size} hottest functions"
                                    },
                            )
                        }
                    } catch (error: Exception) {
                        updateState { copy(profileBusy = false, message = error.message ?: "Profiling failed") }
                    }
                }
            }

            PythonQualityIntent.RunAudit -> {
                if (currentState.auditBusy) return
                viewModelScope.launch {
                    val python = pythonFor()
                    if (python == null) return@launch
                    updateState { copy(auditBusy = true, auditMessage = "Running pip-audit vulnerability scan…") }
                    try {
                        val raw = runner.runPipAudit(python, root).getOrThrow()
                        val packages = parsePipAuditJson(raw).orEmpty()
                        updateState {
                            copy(
                                auditBusy = false,
                                vulnerablePackages = packages,
                                auditMessage =
                                    if (packages.isEmpty()) {
                                        "pip-audit: no known vulnerabilities found"
                                    } else {
                                        "pip-audit: ${packages.size} package(s) with known vulnerabilities"
                                    },
                            )
                        }
                    } catch (error: Exception) {
                        updateState { copy(auditBusy = false, auditMessage = error.message ?: "pip-audit failed") }
                    }
                }
            }

            PythonQualityIntent.RefreshDocker -> {
                viewModelScope.launch {
                    val result = runner.listDockerContainers()
                    if (result.isSuccess) {
                        val containers = result.getOrThrow()
                        updateState {
                            copy(
                                dockerContainers = containers,
                                selectedContainer =
                                    selectedContainer.ifBlank {
                                        containers.firstOrNull()?.id.orEmpty()
                                    },
                                targetOutput = "Found ${containers.size} running Docker container(s)",
                            )
                        }
                    } else {
                        updateState {
                            copy(
                                targetOutput = result.exceptionOrNull()?.message ?: "Could not query Docker",
                            )
                        }
                    }
                }
            }

            PythonQualityIntent.RunTargetCommand -> {
                if (currentState.targetBusy) return
                val baseCmd = splitCommandLine(currentState.targetCommand)
                if (baseCmd.isEmpty()) {
                    updateState { copy(targetOutput = "Enter a command to run on the target") }
                    return
                }
                val target =
                    when (currentState.targetKind) {
                        "docker" -> {
                            val container = currentState.selectedContainer.trim()
                            if (container.isEmpty()) {
                                updateState { copy(targetOutput = "Select or enter a Docker container first") }
                                return
                            }
                            PythonExecTarget.DockerExec(
                                container,
                                currentState.containerWorkdir.trim().ifBlank { null },
                            )
                        }

                        "ssh" -> {
                            val host = currentState.sshHost.trim()
                            if (host.isEmpty()) {
                                updateState { copy(targetOutput = "Enter an SSH host first") }
                                return
                            }
                            val port = currentState.sshPortText.trim().toIntOrNull()
                            PythonExecTarget.SshRemote(
                                host,
                                currentState.sshUser.trim(),
                                port,
                                currentState.sshWorkdir.trim().ifBlank { null },
                            )
                        }

                        else -> {
                            PythonExecTarget.Local
                        }
                    }
                viewModelScope.launch {
                    updateState { copy(targetBusy = true, targetOutput = "Running…") }
                    try {
                        val fullCommand = target.wrapCommand(baseCmd)
                        val res = runner.runTargetCommand(target, baseCmd, root)
                        updateState {
                            copy(
                                targetBusy = false,
                                targetOutput =
                                    buildString {
                                        appendLine("$ ${fullCommand.joinToString(" ")}")
                                        appendLine("Exit code: ${res.exitCode}")
                                        if (res.stdout.isNotBlank()) appendLine(res.stdout.takeLast(12_000))
                                        if (res.stderr.isNotBlank()) appendLine(res.stderr.takeLast(4_000))
                                    },
                            )
                        }
                    } catch (error: Exception) {
                        updateState { copy(targetBusy = false, targetOutput = error.message ?: "Target run failed") }
                    }
                }
            }

            is PythonQualityIntent.OpenFile -> {
                openFileAt(intent.path, intent.line)
            }
        }
    }
}
