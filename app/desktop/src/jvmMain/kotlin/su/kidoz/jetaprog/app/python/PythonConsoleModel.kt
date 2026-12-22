package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import java.util.UUID

@Immutable
internal data class PythonConsoleEntry(
    val id: String,
    val command: String,
    val stdout: String = "",
    val stderr: String = "",
    val pending: Boolean = false,
    val isSystem: Boolean = false,
)

@Immutable
internal data class PythonConsoleState(
    val root: String,
    val entries: List<PythonConsoleEntry> = emptyList(),
    val input: String = "",
    val history: List<String> = emptyList(),
    val historyIndex: Int = -1,
    val interpreterRunning: Boolean = false,
    val starting: Boolean = false,
) : State {
    val busy: Boolean get() = entries.any { it.pending }
}

internal sealed interface PythonConsoleIntent : Intent {
    data class InputChange(
        val value: String,
    ) : PythonConsoleIntent

    data object RunInput : PythonConsoleIntent

    data class RunCode(
        val code: String,
    ) : PythonConsoleIntent

    data object RunFromEditor : PythonConsoleIntent

    data object Clear : PythonConsoleIntent

    data object Restart : PythonConsoleIntent

    data object Stop : PythonConsoleIntent

    data object HistoryPrevious : PythonConsoleIntent

    data object HistoryNext : PythonConsoleIntent
}

internal class PythonConsoleModel(
    root: String,
    private val pythonFor: suspend () -> String?,
    private val session: PythonReplSession,
    private val externalInputs: Flow<String>,
    private val requestFromEditor: suspend () -> Unit,
) : MviViewModel<PythonConsoleIntent, PythonConsoleState, Effect>(PythonConsoleState(root = root)) {
    private val startMutex = Mutex()
    private var runJob: Job? = null

    init {
        viewModelScope.launch {
            session.events.collect { event -> handleSessionEvent(event) }
        }
        viewModelScope.launch {
            externalInputs.collect { code -> runSnippet(code) }
        }
        ensureStarted()
    }

    override suspend fun handleIntent(intent: PythonConsoleIntent) {
        when (intent) {
            is PythonConsoleIntent.InputChange -> {
                updateState { copy(input = intent.value, historyIndex = -1) }
            }

            PythonConsoleIntent.RunInput -> {
                val code = currentState.input.trimEnd()
                if (code.isBlank()) return
                updateState {
                    val nextHistory = (history.filter { it != code } + code).takeLast(100)
                    copy(input = "", history = nextHistory, historyIndex = nextHistory.size)
                }
                runSnippet(code)
            }

            is PythonConsoleIntent.RunCode -> {
                runSnippet(intent.code)
            }

            PythonConsoleIntent.RunFromEditor -> {
                viewModelScope.launch { requestFromEditor() }
            }

            PythonConsoleIntent.Clear -> {
                updateState { copy(entries = emptyList()) }
            }

            PythonConsoleIntent.Restart -> {
                runJob?.cancel()
                session.stop()
                updateState { copy(interpreterRunning = false) }
                ensureStarted(force = true)
            }

            PythonConsoleIntent.Stop -> {
                session.stop()
                updateState {
                    copy(
                        interpreterRunning = false,
                        entries =
                            entries.map {
                                if (it.pending) {
                                    it.copy(
                                        pending = false,
                                        stderr =
                                            it.stderr + "[Stopped]\n",
                                    )
                                } else {
                                    it
                                }
                            },
                    )
                }
            }

            PythonConsoleIntent.HistoryPrevious -> {
                val h = currentState.history
                if (h.isEmpty()) return
                val next =
                    if (currentState.historyIndex <
                        0
                    ) {
                        h.lastIndex
                    } else {
                        (currentState.historyIndex - 1).coerceAtLeast(0)
                    }
                updateState { copy(historyIndex = next, input = h[next]) }
            }

            PythonConsoleIntent.HistoryNext -> {
                val h = currentState.history
                if (h.isEmpty() || currentState.historyIndex < 0) return
                val next = currentState.historyIndex + 1
                if (next >= h.size) {
                    updateState { copy(historyIndex = h.size, input = "") }
                } else {
                    updateState { copy(historyIndex = next, input = h[next]) }
                }
            }
        }
    }

    private fun runSnippet(code: String) {
        runJob =
            viewModelScope.launch {
                ensureStarted()
                val id = UUID.randomUUID().toString()
                updateState {
                    copy(
                        entries =
                            entries.takeLast(199) +
                                PythonConsoleEntry(id = id, command = code, pending = true),
                    )
                }
                session.execute(id, code)
            }
    }

    private fun ensureStarted(force: Boolean = false) {
        viewModelScope.launch {
            startMutex.withLock {
                if (!force && session.isRunning) {
                    updateState { copy(interpreterRunning = true, starting = false) }
                    return@withLock
                }
                updateState { copy(starting = true) }
                try {
                    val python = pythonFor()
                    if (python == null) {
                        updateState { copy(starting = false, interpreterRunning = false) }
                        return@withLock
                    }
                    session.start(python, currentState.root)
                    updateState { copy(starting = false, interpreterRunning = true) }
                } catch (error: Exception) {
                    updateState { copy(starting = false, interpreterRunning = false) }
                    appendSystemEntry("Could not start Python console: ${error.message}")
                }
            }
        }
    }

    private suspend fun handleSessionEvent(event: PythonReplEvent) {
        when (event) {
            is PythonReplEvent.Ready -> {
                updateState {
                    copy(
                        entries =
                            entries.filterNot { it.isSystem && it.command.startsWith("Python ") } +
                                PythonConsoleEntry(
                                    id = UUID.randomUUID().toString(),
                                    command = "Python ${event.version} console ready",
                                    isSystem = true,
                                ),
                    )
                }
            }

            is PythonReplEvent.Reply -> {
                updateState {
                    copy(
                        entries =
                            entries.map { entry ->
                                if (entry.id != event.entryId) {
                                    entry
                                } else {
                                    entry.copy(
                                        stdout = event.stdout.takeLast(60_000),
                                        stderr =
                                            (
                                                event.stderr +
                                                    if (event.incomplete) {
                                                        "Incomplete statement — include the full block.\n"
                                                    } else {
                                                        ""
                                                    }
                                            ).takeLast(30_000),
                                        pending = false,
                                    )
                                }
                            },
                    )
                }
            }

            is PythonReplEvent.Stderr -> {
                appendSystemEntry(event.text, error = true)
            }

            is PythonReplEvent.Closed -> {
                updateState {
                    copy(
                        interpreterRunning = false,
                        entries =
                            entries.map {
                                if (it.pending) {
                                    it.copy(
                                        pending = false,
                                        stderr =
                                            it.stderr + "[Console process exited]\n",
                                    )
                                } else {
                                    it
                                }
                            },
                    )
                }
            }
        }
    }

    private fun appendSystemEntry(
        text: String,
        error: Boolean = false,
    ) {
        if (text.isBlank()) return
        updateState {
            copy(
                entries =
                    entries.takeLast(199) +
                        PythonConsoleEntry(
                            id = UUID.randomUUID().toString(),
                            command = if (error) "console stderr" else "console",
                            stderr = text.takeLast(20_000),
                            isSystem = true,
                        ),
            )
        }
    }

    override fun dispose() {
        runJob?.cancel()
        session.close()
        super.dispose()
    }
}
