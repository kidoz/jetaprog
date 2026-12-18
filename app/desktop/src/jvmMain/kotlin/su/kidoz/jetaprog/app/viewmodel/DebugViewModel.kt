package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.debug.DebugPrefs
import su.kidoz.jetaprog.app.debug.DebugPrefsStore
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.DebugUiState
import su.kidoz.jetaprog.app.ui.debug.FrameView
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.debug.ThreadView
import su.kidoz.jetaprog.app.ui.debug.WatchView
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugSession
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.dap.service.DotNetBreakpoints
import su.kidoz.jetaprog.dap.service.UserBreakpoint
import su.kidoz.jetaprog.platform.filesystem.FileSystem

/**
 * Drives the debugger UI from the live [DebugService].
 *
 * Tracks the active [DebugSession], maps its threads / call stack / variables /
 * output into [DebugUiState], evaluates watch expressions, owns a project-level
 * (session-independent, persisted) breakpoint set that is replayed into each new
 * session, and lazily fetches variable children on expand.
 *
 * @param debugService the global debug service exposing active sessions.
 * @param projectPath the workspace root.
 * @param fileSystem the file system used for preference persistence.
 */
public class DebugViewModel(
    private val debugService: DebugService,
    private val projectPath: String,
    fileSystem: FileSystem,
) : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefsStore = DebugPrefsStore(fileSystem, projectPath)

    private val _state = MutableStateFlow(DebugUiState())

    /** The observable debugger state. */
    public val state: StateFlow<DebugUiState> = _state.asStateFlow()

    private var active: DebugSession? = null
    private var sessionJob: Job? = null
    private var rawFrames: List<DapStackFrame> = emptyList()
    private var rootVars: List<DapVariable> = emptyList()
    private var tree = DebugVariables(emptyList())
    private var inspectionId = -1L
    private var watchJob: Job? = null

    private val restore =
        scope.launch {
            val prefs = prefsStore.load()
            _state.update {
                it.copy(
                    breakpoints = prefs.breakpoints,
                    dotNetExceptions = prefs.dotNetExceptions,
                    watches = prefs.watches.distinct().map { expr -> WatchView(expr, expr, "—", error = false) },
                    showInlineValues = prefs.showInlineValues,
                )
            }
            active?.let { refreshWatches(it) }
        }

    init {
        scope.launch {
            restore.join()
            debugService.sessions.collect { sessions ->
                val session = sessions.values.lastOrNull()
                if (session !== active) {
                    active = session
                    bindSession(session)
                }
            }
        }
    }

    internal suspend fun attachTestHost(
        pid: Int,
        stop: () -> Unit,
    ): AutoCloseable {
        val settings = dotNetBreakpoints()
        return debugService.attachDotNetTestHost(projectPath, pid, settings.lines, settings.exceptions, stop)
    }

    internal suspend fun dotNetBreakpoints(): DotNetBreakpoints {
        restore.join()
        return state.value.breakpointSettings()
    }

    private fun DebugUiState.breakpointSettings() =
        DotNetBreakpoints(
            lines =
                breakpoints.map {
                    UserBreakpoint(it.file, it.line, it.condition, enabled = it.enabled && !breakpointsMuted)
                },
            exceptions = if (breakpointsMuted) emptySet() else dotNetExceptions,
        )

    /** Dispatches a user [intent]. */
    public fun dispatch(intent: DebugIntent) {
        scope.launch { handle(intent) }
    }

    /**
     * Applies [intent] and returns the debugger state once that change is stored.
     * A later debug-adapter event can still update the state.
     */
    public suspend fun perform(intent: DebugIntent): DebugUiState =
        withContext(Dispatchers.Main.immediate) {
            handle(intent)
            _state.value
        }

    private suspend fun handle(intent: DebugIntent) {
        restore.join()
        val session = active
        when (intent) {
            DebugIntent.Resume -> {
                if (session != null) execute(session, "Resuming…") { session.continueExecution() }
            }

            DebugIntent.Pause -> {
                if (session != null) execute(session, "Pausing…") { session.pause() }
            }

            DebugIntent.Stop -> {
                session?.let { debugService.stopSession(it.id) }
            }

            DebugIntent.StepOver -> {
                if (session != null) execute(session, "Stepping…") { session.stepOver() }
            }

            DebugIntent.StepInto -> {
                if (session != null) execute(session, "Stepping…") { session.stepInto() }
            }

            DebugIntent.StepOut -> {
                if (session != null) execute(session, "Stepping…") { session.stepOut() }
            }

            is DebugIntent.SelectThread -> {
                session?.selectThread(intent.threadId)
            }

            is DebugIntent.SelectFrame -> {
                rawFrames.firstOrNull { it.id == intent.frameId }?.let { session?.selectFrame(it) }
            }

            is DebugIntent.ToggleVariable -> {
                toggleVariable(intent.reference)
            }

            is DebugIntent.AddWatch -> {
                addWatch(intent.expr)
            }

            is DebugIntent.RemoveWatch -> {
                removeWatch(intent.id)
            }

            is DebugIntent.ToggleBreakpoint -> {
                toggleBreakpoint(intent.file, intent.line)
            }

            is DebugIntent.ApplyBreakpoints -> {
                applyBreakpoints(intent)
            }

            is DebugIntent.SetBreakpointEnabled -> {
                setBreakpointEnabled(intent.id, intent.enabled)
            }

            DebugIntent.ToggleInlineValues -> {
                _state.update { it.copy(showInlineValues = !it.showInlineValues) }
                persist()
            }

            is DebugIntent.SetBreakpointsMuted -> {
                setBreakpointsMuted(intent.muted)
            }
        }
    }

    // ------------------------------------------------------------------------
    // Session binding
    // ------------------------------------------------------------------------

    private fun bindSession(session: DebugSession?) {
        sessionJob?.cancel()
        sessionJob = null
        rawFrames = emptyList()
        rootVars = emptyList()
        inspectionId = -1L
        tree = DebugVariables(emptyList())
        watchJob?.cancel()
        _state.update {
            it.copy(
                status = DebugStatus.TERMINATED,
                hasSession = session != null,
                dotNetSession = session?.isDotNet == true,
                exceptionError = null,
                pausedException = null,
                conditionError = null,
                breakpoints = it.breakpoints.map { bp -> bp.copy(verified = false, message = null) },
                threads = emptyList(),
                selectedThreadId = null,
                frames = emptyList(),
                selectedFrameId = null,
                variables = emptyList(),
                variableValues = emptyMap(),
                stoppedAt = null,
                commandError = null,
                pendingCommand = null,
                watches = it.watches.map { w -> w.copy(value = "—", error = false) },
            )
        }
        if (session == null) return
        scope.launch {
            _state.value.breakpoints.forEach { bp ->
                if (bp.id in session.breakpointManager.breakpoints.value) return@forEach
                session.breakpointManager.addBreakpoint(
                    bp.file,
                    bp.line,
                    bp.condition,
                    enabled = bp.enabled && !_state.value.breakpointsMuted,
                )
            }
        }

        sessionJob =
            scope.launch {
                launch {
                    session.threads.collect { ts ->
                        _state.update { st -> st.copy(threads = ts.map { ThreadView(it.id, it.name) }) }
                    }
                }
                launch { session.currentThread.collect { id -> _state.update { it.copy(selectedThreadId = id) } } }
                launch {
                    combine(
                        session.state,
                        session.stackFrames,
                        session.selectedFrame,
                        session.variables,
                    ) { _, _, _, _ ->
                        Unit
                    }.collect { syncInspection(session) }
                }
                launch {
                    session.breakpointManager.breakpoints.collect { managed ->
                        _state.update { st ->
                            st.copy(
                                breakpoints =
                                    st.breakpoints.map { bp ->
                                        val value = managed[bp.id]
                                        bp.copy(verified = value?.verified == true, message = value?.errorMessage)
                                    },
                            )
                        }
                    }
                }
                if (session.isDotNet) {
                    session.exceptionError.collect { error ->
                        _state.update { it.copy(exceptionError = error) }
                    }
                }
            }
    }

    private suspend fun execute(
        session: DebugSession,
        label: String,
        action: suspend () -> Result<Unit>,
    ) {
        if (_state.value.pendingCommand != null) return
        val request = inspectionId
        _state.update { it.copy(pendingCommand = label, commandError = null) }
        try {
            val error = action().exceptionOrNull()
            if (error != null && active === session && request == inspectionId) {
                _state.update { it.copy(commandError = error.message ?: "Command failed") }
            }
        } finally {
            if (active === session && request == inspectionId) _state.update { it.copy(pendingCommand = null) }
        }
    }

    /** Read the latest adapter values together, even if several flows changed during a step. */
    private fun syncInspection(session: DebugSession) {
        if (session !== active) return
        val version = session.inspectionId
        val status =
            when (session.state.value) {
                DebugState.PAUSED -> DebugStatus.PAUSED
                DebugState.STOPPED -> DebugStatus.TERMINATED
                else -> DebugStatus.RUNNING
            }
        val paused = status == DebugStatus.PAUSED
        val frames = if (paused) session.stackFrames.value else emptyList()
        val selected = if (paused) session.selectedFrame.value else null
        val roots = if (selected != null) session.variables.value else emptyList()
        if (version != session.inspectionId) return
        val changed =
            inspectionId != version ||
                selected?.id != _state.value.selectedFrameId || status != _state.value.status
        inspectionId = version
        val rowsChanged = changed || roots !== rootVars
        val framesChanged = changed || rawFrames !== frames
        rawFrames = frames
        rootVars = roots
        if (rowsChanged) tree = DebugVariables(roots)
        val top = frames.firstOrNull()
        _state.update { previous ->
            previous.copy(
                status = status,
                frames = if (framesChanged) frames.map { it.toView(selected?.id) } else previous.frames,
                selectedFrameId = selected?.id,
                pausedException = if (paused) session.pausedException else null,
                conditionError = if (paused && session.isDotNet) session.conditionError else null,
                stoppedAt = top?.source?.path?.let { SourceLocation(it, top.line) },
                variables = if (rowsChanged) tree.rows() else previous.variables,
                variableValues = if (rowsChanged) roots.associate { it.name to it.value } else previous.variableValues,
                pendingCommand = if (changed) null else previous.pendingCommand,
                commandError = if (changed) null else previous.commandError,
            )
        }
        if (changed) refreshWatches(session)
    }

    private fun DapStackFrame.toView(selected: Int?): FrameView =
        FrameView(
            id = id,
            method = name,
            location = "${source?.name ?: "?"}:$line",
            isCurrent = id == selected,
            source = source?.path?.let { SourceLocation(it, line) },
        )

    private suspend fun toggleVariable(reference: Int) {
        val session = active ?: return
        val current = tree
        if (_state.value.status != DebugStatus.PAUSED || session.inspectionId != inspectionId) return
        if (current.toggle(reference)) {
            _state.update { it.copy(variables = current.rows()) }
            val result = session.client.variables(reference)
            if (tree !== current || session.inspectionId != inspectionId) return
            current.complete(reference, result)
        }
        _state.update { it.copy(variables = current.rows()) }
    }

    private suspend fun addWatch(expr: String) {
        val trimmed = expr.trim()
        if (trimmed.isEmpty() || _state.value.watches.any { it.expr == trimmed }) return
        val watch = WatchView(trimmed, trimmed, "—", error = false)
        _state.update { it.copy(watches = it.watches + watch) }
        persist()
        active?.let { evaluateWatch(it, watch, inspectionId) }
    }

    private suspend fun removeWatch(id: String) {
        _state.update { it.copy(watches = it.watches.filterNot { w -> w.id == id }) }
        persist()
    }

    private fun refreshWatches(session: DebugSession) {
        watchJob?.cancel()
        val paused = _state.value.selectedFrameId != null
        val pending = if (paused) "Evaluating…" else "—"
        _state.update { it.copy(watches = it.watches.map { w -> w.copy(value = pending, error = false) }) }
        val watches = _state.value.watches
        if (!paused || watches.isEmpty()) return
        val request = inspectionId
        watchJob =
            scope.launch {
                for (watch in watches) evaluateWatch(session, watch, request)
            }
    }

    private suspend fun evaluateWatch(
        session: DebugSession,
        watch: WatchView,
        request: Long,
    ) {
        if (session !== active || request != session.inspectionId || _state.value.selectedFrameId == null) return
        if (_state.value.watches.none { it === watch }) return
        val result = session.evaluate(watch.expr)
        if (session !== active || request != session.inspectionId) return
        val evaluated =
            result.fold(
                onSuccess = { watch.copy(value = it, error = false) },
                onFailure = { watch.copy(value = it.message ?: "Evaluation failed", error = true) },
            )
        _state.update { state ->
            state.copy(watches = state.watches.map { if (it === watch) evaluated else it })
        }
    }

    // ------------------------------------------------------------------------
    // Breakpoints (project-level, persisted)
    // ------------------------------------------------------------------------

    private suspend fun applyBreakpoints(intent: DebugIntent.ApplyBreakpoints) {
        val edits = intent.lines.associateBy { it.id }
        _state.update { current ->
            val lines =
                current.breakpoints.map { bp ->
                    val edit = edits[bp.id] ?: return@map bp
                    val condition = edit.condition?.trim()?.takeIf { it.isNotEmpty() }
                    bp.copy(enabled = edit.enabled, condition = condition)
                }
            current.copy(breakpoints = lines, dotNetExceptions = intent.exceptions)
        }
        syncBreakpoints()
        persist()
    }

    private suspend fun syncBreakpoints() {
        val session = active ?: return
        val settings = state.value.breakpointSettings()
        session.breakpointManager.editBreakpoints(settings.lines)
        session.setDotNetExceptions(settings.exceptions)
    }

    private suspend fun toggleBreakpoint(
        file: String,
        line: Int,
    ) {
        val id = "$file:$line"
        val existing = _state.value.breakpoints.firstOrNull { it.id == id }
        if (existing != null) {
            _state.update { it.copy(breakpoints = it.breakpoints.filterNot { b -> b.id == id }) }
            active?.breakpointManager?.removeBreakpoint(file, line)
        } else {
            _state.update {
                it.copy(
                    breakpoints =
                        it.breakpoints + BreakpointView(file, line, enabled = true, verified = false, condition = null),
                )
            }
            active?.breakpointManager?.addBreakpoint(file, line, enabled = !state.value.breakpointsMuted)
        }
        persist()
    }

    /**
     * Mutes or unmutes every breakpoint. Muting disables all breakpoints in the
     * active session; unmuting re-enables exactly the user-enabled ones.
     */
    private suspend fun setBreakpointsMuted(muted: Boolean) {
        _state.update { it.copy(breakpointsMuted = muted) }
        syncBreakpoints()
    }

    private suspend fun setBreakpointEnabled(
        id: String,
        enabled: Boolean,
    ) {
        val bp = _state.value.breakpoints.firstOrNull { it.id == id } ?: return
        _state.update {
            it.copy(breakpoints = it.breakpoints.map { b -> if (b.id == id) b.copy(enabled = enabled) else b })
        }
        active?.breakpointManager?.setBreakpointEnabled(bp.file, bp.line, enabled && !state.value.breakpointsMuted)
        persist()
    }

    private suspend fun persist() {
        val st = _state.value
        prefsStore.save(
            DebugPrefs(st.breakpoints, st.watches.map { it.expr }, st.showInlineValues, st.dotNetExceptions),
        )
    }

    override fun dispose() {
        scope.cancel()
    }
}
