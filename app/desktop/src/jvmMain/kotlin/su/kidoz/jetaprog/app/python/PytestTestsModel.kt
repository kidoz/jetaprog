package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State

@Immutable
internal data class PytestTestsState(
    val root: String,
    val cases: List<PytestTestCase> = emptyList(),
    val results: Map<String, PytestCaseResult> = emptyMap(),
    val running: Boolean = false,
    val discovering: Boolean = false,
    val query: String = "",
    val failedOnly: Boolean = false,
    val collapsedFiles: Set<String> = emptySet(),
    val selectedNodeId: String? = null,
    val output: String = "",
    val error: String? = null,
) : State {
    val passedCount: Int get() = results.values.count { it.outcome == PytestOutcome.PASSED }
    val failedCount: Int get() = results.values.count { it.outcome == PytestOutcome.FAILED }
    val skippedCount: Int get() = results.values.count { it.outcome == PytestOutcome.SKIPPED }
}

internal sealed interface PytestTestsIntent : Intent {
    data object Discover : PytestTestsIntent

    data object RunAll : PytestTestsIntent

    data object RerunFailed : PytestTestsIntent

    data object Stop : PytestTestsIntent

    data object ToggleFailed : PytestTestsIntent

    data object ClearOutput : PytestTestsIntent

    data class Query(
        val value: String,
    ) : PytestTestsIntent

    data class ToggleFile(
        val path: String,
    ) : PytestTestsIntent

    data class Select(
        val nodeId: String?,
    ) : PytestTestsIntent

    data class RunNodes(
        val nodeIds: List<String>,
    ) : PytestTestsIntent

    data class DebugNodes(
        val nodeIds: List<String>,
    ) : PytestTestsIntent

    data class OpenFile(
        val path: String,
        val line: Int,
    ) : PytestTestsIntent
}

internal sealed interface PytestTreeRow {
    data class FileHeader(
        val path: String,
        val label: String,
        val total: Int,
        val failed: Int,
        val collapsed: Boolean,
    ) : PytestTreeRow

    data class TestCaseRow(
        val case: PytestTestCase,
        val result: PytestCaseResult?,
    ) : PytestTreeRow
}

/** Groups filtered tests by file in sorted order with search and failed-only filters applied. */
internal fun buildPytestRows(state: PytestTestsState): List<PytestTreeRow> {
    val query = state.query.trim().lowercase()
    val filtered =
        state.cases.filter { test ->
            if (state.failedOnly && state.results[test.nodeId]?.outcome != PytestOutcome.FAILED) return@filter false
            query.isEmpty() || test.nodeId.lowercase().contains(query) || test.filePath.lowercase().contains(query)
        }
    return buildList {
        for ((file, tests) in filtered.groupBy { it.filePath }.entries.sortedBy { it.key }) {
            val collapsed = file in state.collapsedFiles
            add(
                PytestTreeRow.FileHeader(
                    path = file,
                    label = tests.first().let { relativePathFor(it.filePath, state.root) },
                    total = tests.size,
                    failed = tests.count { state.results[it.nodeId]?.outcome == PytestOutcome.FAILED },
                    collapsed = collapsed,
                ),
            )
            if (!collapsed) {
                for (test in tests) {
                    add(PytestTreeRow.TestCaseRow(test, state.results[test.nodeId]))
                }
            }
        }
    }
}

internal fun relativePathFor(
    path: String,
    root: String,
): String {
    val normalizedRoot = root.trimEnd('/', '\\') + java.io.File.separator
    val normalizedPath = path.replace('\\', '/')
    val normalizedRootSlashes = normalizedRoot.replace('\\', '/')
    return if (normalizedPath.startsWith(normalizedRootSlashes)) {
        normalizedPath.removePrefix(normalizedRootSlashes)
    } else {
        java.io.File(path).name
    }
}

internal class PytestTestsModel(
    root: String,
    private val pythonFor: suspend (String) -> String?,
    private val runner: PytestRunner,
    private val debugPytestNodes: (args: List<String>, workingDir: String) -> Unit,
    private val openFileAt: (path: String, line: Int) -> Unit,
) : MviViewModel<PytestTestsIntent, PytestTestsState, Effect>(PytestTestsState(root = root)) {
    private var runJob: Job? = null
    private var discoverJob: Job? = null

    init {
        dispatch(PytestTestsIntent.Discover)
    }

    override suspend fun handleIntent(intent: PytestTestsIntent) {
        when (intent) {
            PytestTestsIntent.Discover -> {
                discover()
            }

            PytestTestsIntent.RunAll -> {
                launchRun(listOf("--tb=short"))
            }

            PytestTestsIntent.RerunFailed -> {
                val failed =
                    currentState.cases.map { it.nodeId }.filter {
                        currentState.results[it]?.outcome ==
                            PytestOutcome.FAILED
                    }
                if (failed.isNotEmpty()) launchRun(listOf("--tb=short") + failed) else launchRun(listOf("--tb=short"))
            }

            PytestTestsIntent.Stop -> {
                runJob?.cancel()
                runner.stop()
                updateState {
                    copy(
                        running = false,
                        results =
                            results.mapValues { (_, r) ->
                                if (r.outcome ==
                                    PytestOutcome.RUNNING
                                ) {
                                    r.copy(outcome = PytestOutcome.NOT_RUN, message = "Stopped")
                                } else {
                                    r
                                }
                            },
                    )
                }
            }

            PytestTestsIntent.ToggleFailed -> {
                updateState { copy(failedOnly = !failedOnly) }
            }

            PytestTestsIntent.ClearOutput -> {
                updateState { copy(output = "", error = null) }
            }

            is PytestTestsIntent.Query -> {
                updateState { copy(query = intent.value) }
            }

            is PytestTestsIntent.ToggleFile -> {
                updateState {
                    copy(
                        collapsedFiles =
                            if (intent.path in
                                collapsedFiles
                            ) {
                                collapsedFiles - intent.path
                            } else {
                                collapsedFiles + intent.path
                            },
                    )
                }
            }

            is PytestTestsIntent.Select -> {
                updateState { copy(selectedNodeId = intent.nodeId) }
            }

            is PytestTestsIntent.RunNodes -> {
                if (intent.nodeIds.isNotEmpty()) launchRun(listOf("--tb=short") + intent.nodeIds)
            }

            is PytestTestsIntent.DebugNodes -> {
                if (intent.nodeIds.isEmpty()) return
                runJob?.cancel()
                runner.stop()
                debugPytestNodes(intent.nodeIds, currentState.root)
            }

            is PytestTestsIntent.OpenFile -> {
                openFileAt(intent.path, intent.line)
            }
        }
    }

    private fun discover() {
        if (currentState.discovering) return
        val root = currentState.root
        discoverJob =
            viewModelScope.launch {
                updateState { copy(discovering = true, error = null) }
                try {
                    val python = pythonFor(root)
                    if (python == null) {
                        updateState { copy(discovering = false, error = "No Python interpreter found for $root") }
                        return@launch
                    }
                    val found = runner.discover(python, root)
                    updateState {
                        val keepResults = results.filterKeys { id -> found.cases.any { it.nodeId == id } }
                        copy(
                            discovering = false,
                            cases = found.cases,
                            results = keepResults,
                            error =
                                found.errors.firstOrNull()
                                    ?: if (found.cases.isEmpty()) found.output.take(1500) else null,
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    updateState { copy(discovering = false, error = error.message ?: "Test discovery failed") }
                }
            }
    }

    private fun launchRun(pytestArgs: List<String>) {
        runJob?.cancel()
        runner.stop()
        val root = currentState.root
        runJob =
            viewModelScope.launch {
                val python = pythonFor(root)
                if (python == null) {
                    updateState { copy(error = "No Python interpreter found", running = false) }
                    return@launch
                }
                updateState { copy(running = true, error = null) }
                try {
                    runner.run(
                        python = python,
                        root = root,
                        args = pytestArgs + "-q",
                        onEvent = { event ->
                            if (event is PytestRunnerEvent.Result) {
                                updateState { copy(results = results + (event.result.nodeId to event.result)) }
                            } else if (event is PytestRunnerEvent.CollectError) {
                                updateState { copy(error = event.message) }
                            } else if (event is PytestRunnerEvent.Done) {
                                updateState { copy(running = false) }
                            }
                        },
                        onLog = { chunk -> updateState { copy(output = (output + chunk).takeLast(80_000)) } },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    updateState { copy(error = error.message ?: "pytest run failed") }
                } finally {
                    updateState { copy(running = false) }
                }
            }
    }

    override fun dispose() {
        runJob?.cancel()
        runner.stop()
        super.dispose()
    }
}
