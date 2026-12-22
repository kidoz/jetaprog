package su.kidoz.jetaprog.app.python

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.common.mvi.Effect
import su.kidoz.jetaprog.common.mvi.Intent
import su.kidoz.jetaprog.common.mvi.MviViewModel
import su.kidoz.jetaprog.common.mvi.State
import java.io.File
import java.util.UUID

@Immutable
internal data class NotebookState(
    val path: String = "",
    val pathInput: String = "",
    val cells: List<NotebookCell> = emptyList(),
    val dirty: Boolean = false,
    val runningCellIds: Set<String> = emptySet(),
    val kernelRunning: Boolean = false,
    val message: String? = null,
) : State

internal sealed interface NotebookIntent : Intent {
    data class PathInputChange(
        val value: String,
    ) : NotebookIntent

    data class Load(
        val path: String? = null,
    ) : NotebookIntent

    data class RunCell(
        val cellId: String,
    ) : NotebookIntent

    data object RunAll : NotebookIntent

    data object InterruptKernel : NotebookIntent

    data object RestartKernel : NotebookIntent

    data class EditCellSource(
        val cellId: String,
        val source: String,
    ) : NotebookIntent

    data class AddCell(
        val afterCellId: String? = null,
        val type: NotebookCellType = NotebookCellType.Code,
    ) : NotebookIntent

    data class DeleteCell(
        val cellId: String,
    ) : NotebookIntent

    data object Save : NotebookIntent

    data object OpenActiveFile : NotebookIntent
}

internal class NotebookModel(
    private val root: String,
    private val pythonFor: suspend () -> String?,
    private val session: NotebookKernelSession,
    private val activeEditorPath: () -> String? = { null },
) : MviViewModel<NotebookIntent, NotebookState, Effect>(NotebookState()) {
    private var metadata: JsonObject = NotebookCodec.defaultMetadata()
    private var execCounter = 1
    private val kernelMutex = Mutex()
    private var runJob: Job? = null

    init {
        session.onKernelClosed = {
            viewModelScope.launch {
                updateState {
                    copy(
                        kernelRunning = false,
                        runningCellIds = emptySet(),
                        message = "Notebook kernel stopped",
                    )
                }
            }
        }
    }

    override suspend fun handleIntent(intent: NotebookIntent) {
        when (intent) {
            is NotebookIntent.PathInputChange -> {
                updateState { copy(pathInput = intent.value) }
            }

            is NotebookIntent.Load -> {
                loadNotebook(intent.path ?: currentState.pathInput)
            }

            NotebookIntent.OpenActiveFile -> {
                val active = activeEditorPath()
                if (active == null || !active.endsWith(".ipynb", ignoreCase = true)) {
                    updateState { copy(message = "Active editor is not a .ipynb notebook") }
                    return
                }
                loadNotebook(active)
            }

            is NotebookIntent.RunCell -> {
                runJob =
                    viewModelScope.launch {
                        runCellNow(intent.cellId)
                        updateState { copy(kernelRunning = session.isRunning) }
                    }
            }

            NotebookIntent.RunAll -> {
                if (currentState.runningCellIds.isNotEmpty()) return
                runJob =
                    viewModelScope.launch {
                        val codeIds = currentState.cells.filter { it.type == NotebookCellType.Code }.map { it.id }
                        for (id in codeIds) {
                            runCellNow(id)
                        }
                        updateState {
                            copy(
                                kernelRunning = session.isRunning,
                                message = "Executed ${codeIds.size} code cells",
                            )
                        }
                    }
            }

            NotebookIntent.InterruptKernel -> {
                session.stop()
                updateState { copy(kernelRunning = false, runningCellIds = emptySet(), message = "Kernel interrupted") }
            }

            NotebookIntent.RestartKernel -> {
                session.stop()
                updateState { copy(kernelRunning = false, runningCellIds = emptySet()) }
                ensureKernel()
                execCounter = 1
                updateState { copy(message = "Kernel restarted with fresh namespace") }
            }

            is NotebookIntent.EditCellSource -> {
                updateState {
                    copy(
                        cells = cells.map { if (it.id == intent.cellId) it.copy(source = intent.source) else it },
                        dirty = true,
                    )
                }
            }

            is NotebookIntent.AddCell -> {
                val newCell = NotebookCell(UUID.randomUUID().toString(), intent.type, "")
                updateState {
                    val mutable = cells.toMutableList()
                    val insertIdx =
                        intent.afterCellId?.let { id -> mutable.indexOfFirst { it.id == id } }?.let {
                            if (it >=
                                0
                            ) {
                                it + 1
                            } else {
                                mutable.size
                            }
                        }
                            ?: mutable.size
                    mutable.add(insertIdx.coerceIn(0, mutable.size), newCell)
                    copy(cells = mutable, dirty = true)
                }
            }

            is NotebookIntent.DeleteCell -> {
                updateState {
                    copy(cells = cells.filterNot { it.id == intent.cellId }, dirty = true)
                }
            }

            NotebookIntent.Save -> {
                saveNotebook()
            }
        }
    }

    private suspend fun loadNotebook(rawPath: String) {
        val path = rawPath.trim()
        if (path.isEmpty()) return
        try {
            val doc =
                withContext(Dispatchers.IO) {
                    NotebookCodec.decode(File(path).readText())
                }
            metadata = doc.metadata
            execCounter = (doc.cells.mapNotNull { it.executionCount }.maxOrNull() ?: 0) + 1
            updateState {
                copy(
                    path = path,
                    pathInput = path,
                    cells = doc.cells,
                    dirty = false,
                    runningCellIds = emptySet(),
                    message = "Loaded ${doc.cells.size} cells from ${File(path).name}",
                )
            }
        } catch (error: Exception) {
            updateState { copy(message = "Could not load notebook: ${error.message}") }
        }
    }

    private suspend fun saveNotebook() {
        val path = currentState.path
        if (path.isEmpty()) {
            updateState { copy(message = "Open a notebook file before saving") }
            return
        }
        try {
            val snapshot = currentState.cells
            val meta = metadata
            withContext(Dispatchers.IO) {
                File(path).writeText(NotebookCodec.encode(snapshot, meta))
            }
            updateState { copy(dirty = false, message = "Saved ${File(path).name}") }
        } catch (error: Exception) {
            updateState { copy(message = "Save failed: ${error.message}") }
        }
    }

    private suspend fun ensureKernel(): Boolean =
        kernelMutex.withLock {
            if (session.isRunning) {
                updateState { copy(kernelRunning = true) }
                return true
            }
            try {
                val python = pythonFor()
                if (python == null) {
                    updateState { copy(message = "No Python interpreter found for notebook kernel") }
                    return false
                }
                session.start(python, File(currentState.path).parent ?: root)
                updateState { copy(kernelRunning = true) }
                true
            } catch (error: Exception) {
                updateState { copy(kernelRunning = false, message = "Could not start kernel: ${error.message}") }
                false
            }
        }

    private suspend fun runCellNow(cellId: String) {
        val cell = currentState.cells.firstOrNull { it.id == cellId } ?: return
        if (cell.type != NotebookCellType.Code) return
        if (!ensureKernel()) return
        val execNumber = execCounter++
        updateState {
            copy(
                runningCellIds = runningCellIds + cellId,
                cells = cells.map { if (it.id == cellId) it.copy(executionCount = execNumber) else it },
            )
        }
        val outputs = session.execute(cell.source)
        updateState {
            copy(
                runningCellIds = runningCellIds - cellId,
                cells =
                    cells.map {
                        if (it.id ==
                            cellId
                        ) {
                            it.copy(outputs = outputs, executionCount = execNumber)
                        } else {
                            it
                        }
                    },
                dirty = true,
                kernelRunning = session.isRunning,
            )
        }
    }

    override fun dispose() {
        runJob?.cancel()
        session.close()
        super.dispose()
    }
}
