package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.FeatureLifecycleManager
import su.kidoz.jetaprog.app.debug.BreakpointHistory
import su.kidoz.jetaprog.app.debug.DebugPrefs
import su.kidoz.jetaprog.app.debug.DebugPrefsStore
import su.kidoz.jetaprog.app.debug.remapBreakpoints
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.app.ui.debug.DebugIntent
import su.kidoz.jetaprog.app.ui.debug.DebugStatus
import su.kidoz.jetaprog.app.ui.debug.DebugUiState
import su.kidoz.jetaprog.app.ui.debug.FrameView
import su.kidoz.jetaprog.app.ui.debug.QuickEvaluation
import su.kidoz.jetaprog.app.ui.debug.SourceLocation
import su.kidoz.jetaprog.app.ui.debug.ThreadView
import su.kidoz.jetaprog.app.ui.debug.VarView
import su.kidoz.jetaprog.app.ui.debug.WatchEvaluation
import su.kidoz.jetaprog.app.ui.debug.WatchView
import su.kidoz.jetaprog.app.ui.debug.restoreTrigger
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.service.DebugService
import su.kidoz.jetaprog.dap.service.DebugSession
import su.kidoz.jetaprog.dap.service.DebugState
import su.kidoz.jetaprog.dap.service.DotNetBreakpoints
import su.kidoz.jetaprog.dap.service.UserBreakpoint
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.util.Collections
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

private const val EVALUATION_HISTORY_LIMIT = 20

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
public class DebugViewModel internal constructor(
    internal val debugService: DebugService,
    private val projectPath: String,
    fileSystem: FileSystem,
    saved: DebugUiState?,
    private val ownsService: Boolean,
) : Disposable {
    /** Standalone debugger using a caller-owned service. */
    public constructor(debugService: DebugService, projectPath: String, fileSystem: FileSystem) :
        this(debugService, projectPath, fileSystem, null, false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefsStore = DebugPrefsStore(fileSystem, projectPath)
    private val prefsMutex = Mutex()
    private val relocationMutex = Mutex()

    private val _state = MutableStateFlow(saved ?: DebugUiState())
    internal val pending = MutableStateFlow(1)

    /** The observable debugger state. */
    public val state: StateFlow<DebugUiState> = _state.asStateFlow()

    private var active: DebugSession? = null
    private var sessionJob: Job? = null
    private var rawFrames: List<DapStackFrame> = emptyList()
    private var rootVars: List<DapVariable> = emptyList()
    private var tree = DebugVariables(emptyList())
    private var evaluationTree: DebugVariables? = null
    private var inspectionId = -1L
    private var watchJob: Job? = null
    private val watchTrees = mutableMapOf<String, DebugVariables>()

    private val restore =
        scope.launch {
            try {
                if (saved != null) return@launch
                val prefs = prefsStore.load()
                _state.update {
                    it.copy(
                        breakpoints = prefs.breakpoints,
                        breakpointFilters = prefs.breakpointFilters,
                        favoriteBreakpointFilters = prefs.favoriteBreakpointFilters,
                        dotNetExceptions = prefs.dotNetExceptions,
                        watches =
                            prefs.watches.distinct().map { expr ->
                                WatchView(expr, expr, "—", error = false, enabled = expr !in prefs.disabledWatches)
                            },
                        showInlineValues = prefs.showInlineValues,
                    )
                }
            } finally {
                pending.update { it - 1 }
            }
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
                    UserBreakpoint(
                        it.file,
                        it.line,
                        it.condition,
                        hitCondition = it.hitCount?.toString(),
                        logMessage = it.logMessage,
                        enabled = it.enabled && !breakpointsMuted,
                        temporaryId = it.temporaryId,
                        triggerKey = it.triggerKey,
                        dependsOn = it.dependsOn,
                    )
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
        pending.update { it + 1 }
        try {
            restore.join()
            applyIntent(intent)
        } finally {
            pending.update { it - 1 }
        }
    }

    private suspend fun applyIntent(intent: DebugIntent) {
        val session = active
        when (intent) {
            is DebugIntent.RunToCursor -> {
                if (session == null || state.value.status != DebugStatus.PAUSED) return
                execute(session, "Running to line ${intent.line}…") {
                    val target = SourceLocation(intent.file, intent.line)
                    _state.update { it.copy(cursorTarget = target) }
                    session.runToCursor(intent.file, intent.line).onFailure {
                        if (session === active) _state.update { it.copy(cursorTarget = null) }
                    }
                }
            }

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
                toggleVariable(intent.reference, { tree }) { copy(variables = it) }
            }

            is DebugIntent.ToggleEvaluationVariable -> {
                val evaluation = state.value.quickEvaluation
                if (state.value.canEvaluate &&
                    evaluation?.variables?.any { it.expandable && it.reference == intent.reference } == true
                ) {
                    toggleVariable(intent.reference, { evaluationTree }) {
                        copy(quickEvaluation = quickEvaluation?.copy(variables = it))
                    }
                }
            }

            is DebugIntent.OpenQuickEvaluate -> {
                if (state.value.canEvaluate) {
                    setEvaluation(QuickEvaluation(intent.expression.trim()))
                }
            }

            is DebugIntent.EvaluateExpression -> {
                if (session != null) quickEvaluate(session, intent.expression.trim())
            }

            is DebugIntent.SetEvaluationHistoryPinned -> {
                _state.update { it.setHistoryPinned(intent.expression, intent.pinned) }
            }

            is DebugIntent.SwapPinnedEvaluations -> {
                _state.update { current ->
                    val pins = current.pinnedEvaluationHistory
                    val from = pins.indexOf(intent.earlier)
                    val to = pins.indexOf(intent.later)
                    if (from < 0 || to <= from) return@update current
                    val reordered = pins.toMutableList().apply { Collections.swap(this, from, to) }
                    current.copy(pinnedEvaluationHistory = reordered)
                }
            }

            is DebugIntent.MovePinnedEvaluation -> {
                _state.update { it.movePinnedEvaluation(intent) }
            }

            is DebugIntent.RemoveEvaluationHistoryEntry -> {
                _state.update {
                    it.copy(
                        evaluationHistory = it.evaluationHistory - intent.expression,
                        pinnedEvaluationHistory = it.pinnedEvaluationHistory - intent.expression,
                    )
                }
            }

            DebugIntent.ClearUnpinnedEvaluationHistory -> {
                _state.update { it.copy(evaluationHistory = emptyList()) }
            }

            DebugIntent.ClearEvaluationHistory -> {
                _state.update { it.copy(evaluationHistory = emptyList(), pinnedEvaluationHistory = emptyList()) }
            }

            DebugIntent.CloseQuickEvaluate -> {
                setEvaluation(null)
            }

            is DebugIntent.AddVariableWatch -> {
                val row = intent.variable
                val expression = row.evaluateName?.takeIf { it.isNotBlank() } ?: return
                val snapshot = state.value
                if (snapshot.canRefreshWatches && session?.inspectionId == inspectionId &&
                    (
                        row in snapshot.variables || row in snapshot.quickEvaluation?.variables.orEmpty() ||
                            snapshot.watches.any { row in it.variables }
                    )
                ) {
                    saveWatch(expression, initiallyEnabled = intent.enabled, source = row)
                }
            }

            is DebugIntent.AddWatch -> {
                saveWatch(intent.expr, initiallyEnabled = intent.enabled)
            }

            is DebugIntent.EditWatch -> {
                saveWatch(intent.expr, intent.id)
            }

            is DebugIntent.ToggleWatchVariable -> {
                val watch = state.value.watches.firstOrNull { it.id == intent.id }
                if (state.value.pendingCommand == null &&
                    watch?.variables?.any { it.expandable && it.reference == intent.reference } == true
                ) {
                    toggleVariable(intent.reference, { watchTrees[intent.id] }) { rows ->
                        copy(watches = watches.map { if (it.id == intent.id) it.copy(variables = rows) else it })
                    }
                }
            }

            is DebugIntent.MoveWatch -> {
                moveWatch(intent.id, intent.targetId)
            }

            is DebugIntent.RefreshWatch -> {
                if (session != null) refreshWatch(session, intent.id)
            }

            is DebugIntent.SetWatchEnabled -> {
                setWatchEnabled(intent.id, intent.enabled)
            }

            is DebugIntent.RemoveWatch -> {
                removeWatch(intent.id)
            }

            is DebugIntent.ToggleBreakpoint -> {
                toggleBreakpoint(intent.file, intent.line)
            }

            is DebugIntent.ToggleLineBreakpoint -> {
                val bp = state.value.breakpoints.firstOrNull { it.file == intent.file && it.line == intent.line }
                when {
                    bp == null -> {
                        addBreakpoint(intent.file, intent.line)
                    }

                    !bp.enabled || !bp.isPlain || bp.isTrigger(state.value.breakpoints) -> {
                        setBreakpointEnabled(bp.id, !bp.enabled)
                    }

                    else -> {
                        removeBreakpoint(bp)
                    }
                }
            }

            is DebugIntent.RemoveBreakpoint -> {
                val bp = state.value.breakpoints.firstOrNull { it.id == intent.id }
                if (bp != null) removeBreakpoint(bp)
            }

            is DebugIntent.SaveBreakpointFilter -> {
                val name = intent.name.trim()
                if (name.isEmpty() || !intent.filter.active || intent.filter == intent.previous) return
                _state.update { current ->
                    val saved = current.breakpointFilters
                    if (saved[name] != intent.previous) return
                    if (intent.previous == null && saved.keys.any { it.equals(name, ignoreCase = true) }) return
                    current.copy(breakpointFilters = saved + (name to intent.filter))
                }
                persist()
            }

            is DebugIntent.RenameBreakpointFilter -> {
                val name = intent.newName.trim()
                if (name.isEmpty() || name == intent.name) return
                _state.update { current ->
                    val saved = current.breakpointFilters
                    if (saved[intent.name] != intent.previous) return
                    if (saved.keys.any { it != intent.name && it.equals(name, ignoreCase = true) }) return
                    current.copy(
                        breakpointFilters = saved - intent.name + (name to intent.previous),
                        favoriteBreakpointFilters =
                            current.favoriteBreakpointFilters.map {
                                if (it == intent.name) name else it
                            },
                    )
                }
                persist()
            }

            is DebugIntent.SetBreakpointFilterFavorite -> {
                _state.update { current ->
                    val favorites = current.favoriteBreakpointFilters
                    if (current.breakpointFilters[intent.name] != intent.previous) return
                    if ((intent.name in favorites) == intent.favorite) return
                    current.copy(
                        favoriteBreakpointFilters =
                            if (intent.favorite) favorites + intent.name else favorites - intent.name,
                    )
                }
                persist()
            }

            is DebugIntent.MoveBreakpointFilterFavorite -> {
                _state.update { current ->
                    val favorites = current.favoriteBreakpointFilters
                    if (favorites != intent.favorites) return
                    val from = favorites.indexOf(intent.name)
                    val to = favorites.indexOf(intent.target)
                    if (from < 0 || to < 0 || from == to) return
                    val reordered = favorites.toMutableList().apply { add(to, removeAt(from)) }
                    current.copy(favoriteBreakpointFilters = reordered)
                }
                persist()
            }

            is DebugIntent.RemoveBreakpointFilter -> {
                _state.update { current ->
                    if (current.breakpointFilters[intent.name] != intent.previous) return
                    current.copy(
                        breakpointFilters = current.breakpointFilters - intent.name,
                        favoriteBreakpointFilters = current.favoriteBreakpointFilters - intent.name,
                    )
                }
                persist()
            }

            DebugIntent.UndoTrigger, DebugIntent.RedoTrigger -> {
                _state.update { it.restoreTrigger(forward = intent == DebugIntent.RedoTrigger) ?: return }
                syncBreakpoints()
                persist()
            }

            is DebugIntent.SetBreakpointProperties -> {
                setBreakpointProperties(intent)
            }

            is DebugIntent.SetBreakpointHitCount -> {
                val count = intent.hitCount
                if (count != null && count <= 0) return
                val current = state.value
                val bp = current.breakpoints.firstOrNull { it.file == intent.file && it.line == intent.line }
                if (bp?.logMessage != null || bp?.hitCount == count) return
                if (bp == null) {
                    addBreakpoint(intent.file, intent.line, hitCount = count)
                } else {
                    val edit = bp.copy(hitCount = count)
                    applyBreakpoints(DebugIntent.ApplyBreakpoints(listOf(edit), current.dotNetExceptions))
                }
            }

            is DebugIntent.SetTemporaryBreakpoint -> {
                val current = state.value
                val bp = current.breakpoints.firstOrNull { it.file == intent.file && it.line == intent.line }
                if (bp?.logMessage != null || bp?.temporary == intent.temporary) return
                val token = if (intent.temporary) UUID.randomUUID().toString() else null
                if (bp == null) {
                    if (token != null) addBreakpoint(intent.file, intent.line, temporaryId = token)
                } else {
                    val edit = bp.copy(temporaryId = token)
                    applyBreakpoints(DebugIntent.ApplyBreakpoints(listOf(edit), current.dotNetExceptions))
                }
            }

            is DebugIntent.SetLogpoint -> {
                if (intent.message.isBlank()) return
                val current = state.value
                val bp = current.breakpoints.firstOrNull { it.file == intent.file && it.line == intent.line }
                if (bp?.hitCount != null || bp?.dependsOn != null) return
                if (bp == null) {
                    addBreakpoint(intent.file, intent.line, logMessage = intent.message)
                } else {
                    val edit = bp.copy(logMessage = intent.message, condition = null, temporaryId = null)
                    applyBreakpoints(DebugIntent.ApplyBreakpoints(listOf(edit), current.dotNetExceptions))
                }
            }

            is DebugIntent.SetBreakpointCondition -> {
                val current = state.value
                val bp = current.breakpoints.firstOrNull { it.file == intent.file && it.line == intent.line }
                val condition = intent.condition.trim().ifEmpty { null }
                if (bp == null) {
                    addBreakpoint(intent.file, intent.line, condition)
                } else {
                    val edit = bp.copy(condition = condition)
                    applyBreakpoints(DebugIntent.ApplyBreakpoints(listOf(edit), current.dotNetExceptions))
                }
            }

            is DebugIntent.ApplyBreakpoints -> {
                applyBreakpoints(intent)
            }

            is DebugIntent.SetBreakpointGroupEnabled -> {
                val current = state.value
                val members =
                    current.breakpoints.filter {
                        it.group == intent.group && it.enabled != intent.enabled &&
                            (intent.ids == null || it.id in intent.ids)
                    }
                if (members.isEmpty()) return
                val changes = members.map { it.copy(enabled = intent.enabled) }
                applyBreakpoints(DebugIntent.ApplyBreakpoints(changes, current.dotNetExceptions))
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
        evaluationTree = null
        watchJob?.cancel()
        watchTrees.clear()
        _state.update {
            it.copy(
                status = DebugStatus.TERMINATED,
                hasSession = session != null,
                console = session?.output?.value ?: it.console,
                dotNetSession = session?.isDotNet == true,
                exceptionError = null,
                pausedException = null,
                conditionError = null,
                breakpoints = it.breakpoints.map { bp -> bp.copy(verified = false, message = null, activated = false) },
                threads = emptyList(),
                selectedThreadId = null,
                frames = emptyList(),
                selectedFrameId = null,
                variables = emptyList(),
                variableValues = emptyMap(),
                variableTypes = emptyMap(),
                quickEvaluation = null,
                evaluationHistory = emptyList(),
                pinnedEvaluationHistory = emptyList(),
                stoppedAt = null,
                cursorTarget = null,
                commandError = null,
                pendingCommand = null,
                watches = it.resetWatches(paused = false),
            )
        }
        if (session == null) return
        scope.launch {
            _state.value.breakpoints.forEach { bp ->
                if (bp.id in session.breakpointManager.breakpoints.value) return@forEach
                // A previous request may have suspended while this source was edited.
                if (state.value.breakpoints.none { it.id == bp.id }) return@forEach
                session.breakpointManager.addBreakpoint(
                    bp.file,
                    bp.line,
                    bp.condition,
                    hitCondition = bp.hitCount?.toString(),
                    logMessage = bp.logMessage,
                    enabled = bp.enabled && !_state.value.breakpointsMuted,
                    temporaryId = bp.temporaryId,
                    triggerKey = bp.triggerKey,
                    dependsOn = bp.dependsOn,
                )
            }
        }

        sessionJob =
            scope.launch {
                launch {
                    session.output.collect { lines -> _state.update { it.copy(console = lines) } }
                }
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
                                    st.breakpoints.mapNotNull { bp ->
                                        val token = bp.temporaryId
                                        if (token != null && session.breakpointManager.wasConsumed(token)) {
                                            return@mapNotNull null
                                        }
                                        val value = managed[bp.id]
                                        val dependency = value?.userBreakpoint?.dependsOn
                                        bp.copy(
                                            verified = value?.verified == true,
                                            message = value?.errorMessage,
                                            activated =
                                                value != null && !value.waiting &&
                                                    dependency != null && dependency == bp.dependsOn,
                                        )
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
        if (changed) {
            evaluationTree = null
            watchJob?.cancel()
            watchTrees.clear()
        }
        val top = frames.firstOrNull()
        _state.update { previous ->
            previous.copy(
                status = status,
                frames = if (framesChanged) frames.map { it.toView(selected?.id) } else previous.frames,
                selectedFrameId = selected?.id,
                pausedException = if (paused) session.pausedException else null,
                conditionError = if (paused && session.isDotNet) session.conditionError else null,
                stoppedAt = top?.source?.path?.let { SourceLocation(it, top.line) },
                cursorTarget = previous.cursorTarget.takeUnless { changed && status != DebugStatus.RUNNING },
                variables = if (rowsChanged) tree.rows() else previous.variables,
                variableValues = if (rowsChanged) roots.associate { it.name to it.value } else previous.variableValues,
                variableTypes =
                    if (rowsChanged) {
                        roots.associate { it.name to it.type.orEmpty() }
                    } else {
                        previous.variableTypes
                    },
                watches = if (changed) previous.resetWatches(selected != null) else previous.watches,
                quickEvaluation = if (changed) null else previous.quickEvaluation,
                evaluationHistory = if (status == DebugStatus.TERMINATED) emptyList() else previous.evaluationHistory,
                pinnedEvaluationHistory =
                    if (status == DebugStatus.TERMINATED) emptyList() else previous.pinnedEvaluationHistory,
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

    private suspend fun toggleVariable(
        reference: Int,
        currentTree: () -> DebugVariables?,
        publish: DebugUiState.(List<VarView>) -> DebugUiState,
    ) {
        val session = active ?: return
        val current = currentTree() ?: return
        if (_state.value.status != DebugStatus.PAUSED || session.inspectionId != inspectionId) return
        if (current.toggle(reference)) {
            _state.update { it.publish(current.rows()) }
            val result = session.client.variables(reference)
            if (currentTree() !== current || session.inspectionId != inspectionId) return
            current.complete(reference, result)
        }
        _state.update { it.publish(current.rows()) }
    }

    private fun setEvaluation(
        evaluation: QuickEvaluation?,
        variables: DebugVariables? = null,
    ) {
        evaluationTree = variables
        _state.update { it.copy(quickEvaluation = evaluation) }
    }

    private fun DebugUiState.recentWith(expression: String): List<String> =
        (listOf(expression) + (evaluationHistory - expression)).take(EVALUATION_HISTORY_LIMIT)

    private fun DebugUiState.movePinnedEvaluation(move: DebugIntent.MovePinnedEvaluation): DebugUiState {
        val visible = move.visiblePins
        val from = visible.indexOf(move.expression)
        val to = visible.indexOf(move.target)
        if (from < 0 || to < 0 || from == to) return this

        // Reject stale drops and rewrite only the slots occupied by the filtered pins.
        val included = visible.toSet()
        if (pinnedEvaluationHistory.filter { it in included } != visible) return this
        val reordered = visible.toMutableList().apply { add(to, removeAt(from)) }.iterator()
        val pins = pinnedEvaluationHistory.map { if (it in included) reordered.next() else it }
        return copy(pinnedEvaluationHistory = pins)
    }

    private fun DebugUiState.setHistoryPinned(
        expression: String,
        pinned: Boolean,
    ): DebugUiState =
        when {
            pinned && expression in evaluationHistory -> {
                copy(
                    evaluationHistory = evaluationHistory - expression,
                    pinnedEvaluationHistory = listOf(expression) + pinnedEvaluationHistory,
                )
            }

            !pinned && expression in pinnedEvaluationHistory -> {
                copy(
                    evaluationHistory = recentWith(expression),
                    pinnedEvaluationHistory = pinnedEvaluationHistory - expression,
                )
            }

            else -> {
                this
            }
        }

    private suspend fun quickEvaluate(
        session: DebugSession,
        expression: String,
    ) {
        val snapshot = state.value
        val frame = snapshot.selectedFrameId ?: return
        val inspection = inspectionId
        if (!snapshot.canEvaluate || snapshot.quickEvaluation?.loading != false ||
            expression.isEmpty() || session.inspectionId != inspection
        ) {
            return
        }
        val pending = QuickEvaluation(expression, loading = true)
        // Remember only requests sent to the adapter, including attempts the user may want to correct.
        evaluationTree = null
        _state.update { current ->
            val recent =
                if (expression in current.pinnedEvaluationHistory) {
                    current.evaluationHistory
                } else {
                    current.recentWith(expression)
                }
            current.copy(quickEvaluation = pending, evaluationHistory = recent)
        }
        val response = session.quickEvaluate(expression, frame)
        if (active !== session || inspection != session.inspectionId || state.value.quickEvaluation !== pending) return
        val body =
            response.getOrElse {
                setEvaluation(QuickEvaluation(expression, error = it.message ?: "Evaluation failed"))
                return
            }
        val variables = body.variableTree(expression)
        setEvaluation(
            QuickEvaluation(
                expression,
                result = body.result,
                type = body.type,
                variables = variables?.rows().orEmpty(),
            ),
            variables,
        )
    }

    private suspend fun saveWatch(
        expr: String,
        replaceId: String? = null,
        initiallyEnabled: Boolean = true,
        source: VarView? = null,
    ) {
        val trimmed = expr.trim()
        val snapshot = state.value
        if (trimmed.isEmpty() || snapshot.watches.any { it.expr == trimmed }) return
        val previous = replaceId?.let { id -> snapshot.watches.firstOrNull { it.id == id } ?: return }
        val enabled = previous?.enabled ?: initiallyEnabled
        if (replaceId != null) watchTrees.remove(replaceId)
        // Saving an evaluated expression must not run a method or getter a second time.
        val evaluation =
            snapshot.quickEvaluation?.takeIf {
                source == null && enabled && it.expression == trimmed && snapshot.canEvaluate &&
                    active?.inspectionId == inspectionId
            }
        val cachedVariable = source?.takeIf { enabled }
        val value = cachedVariable?.value ?: evaluation?.result ?: evaluation?.error
        val variables =
            when {
                cachedVariable?.expandable == true -> DebugVariables(cachedVariable, trimmed)
                evaluation?.result != null -> evaluationTree?.collapsedCopy()
                else -> null
            }
        if (variables != null) watchTrees[trimmed] = variables
        val watch =
            if (value == null) {
                WatchView(trimmed, trimmed, "—", error = false, enabled = enabled)
                    .reset(evaluate = enabled && snapshot.selectedFrameId != null)
            } else {
                WatchView(
                    trimmed,
                    trimmed,
                    value,
                    error = evaluation?.error != null,
                    variables = variables?.rows().orEmpty(),
                    evaluation = WatchEvaluation.COMPLETE,
                )
            }
        _state.update { current ->
            val watches =
                if (replaceId == null) {
                    current.watches + watch
                } else {
                    current.watches.map { if (it.id == replaceId) watch else it }
                }
            current.copy(watches = watches)
        }
        persist()
        if (watch.evaluation == WatchEvaluation.PENDING) active?.let { evaluateWatch(it, watch, inspectionId) }
    }

    private suspend fun moveWatch(
        id: String,
        targetId: String,
    ) {
        val watches = state.value.watches
        val from = watches.indexOfFirst { it.id == id }
        val to = watches.indexOfFirst { it.id == targetId }
        if (from < 0 || to < 0 || from == to) return

        // Keep the original instances so pending evaluations and expanded children follow the watch.
        val reordered = watches.toMutableList().apply { add(to, removeAt(from)) }
        _state.update { it.copy(watches = reordered) }
        persist()
    }

    private suspend fun refreshWatch(
        session: DebugSession,
        id: String,
    ) {
        val snapshot = state.value
        if (!snapshot.canRefreshWatches || session.inspectionId != inspectionId) return
        val watch = snapshot.watches.firstOrNull { it.id == id } ?: return
        if (watch.evaluation == WatchEvaluation.PENDING) return

        val pending = watch.reset(evaluate = true)
        replaceWatch(watch, pending)
        evaluateWatch(session, pending, inspectionId)
    }

    private suspend fun setWatchEnabled(
        id: String,
        enabled: Boolean,
    ) {
        val snapshot = state.value
        val watch = snapshot.watches.firstOrNull { it.id == id } ?: return
        if (watch.enabled == enabled) return

        val updated = watch.copy(enabled = enabled).reset(evaluate = enabled && snapshot.selectedFrameId != null)
        replaceWatch(watch, updated)
        persist()
        if (enabled) active?.let { evaluateWatch(it, updated, inspectionId) }
    }

    private fun replaceWatch(
        watch: WatchView,
        updated: WatchView,
    ) {
        // Replacing both the watch and its tree invalidates outstanding evaluation and expansion replies.
        watchTrees.remove(watch.id)
        _state.update { current ->
            current.copy(watches = current.watches.map { if (it === watch) updated else it })
        }
    }

    private suspend fun removeWatch(id: String) {
        watchTrees.remove(id)
        _state.update { it.copy(watches = it.watches.filterNot { w -> w.id == id }) }
        persist()
    }

    private fun WatchView.reset(evaluate: Boolean): WatchView =
        copy(
            value = if (evaluate) "Evaluating…" else "—",
            evaluation = if (evaluate) WatchEvaluation.PENDING else WatchEvaluation.IDLE,
            error = false,
            variables = emptyList(),
        )

    private fun DebugUiState.resetWatches(paused: Boolean): List<WatchView> =
        watches.map { it.reset(evaluate = it.enabled && paused) }

    private fun refreshWatches(session: DebugSession) {
        val watches = _state.value.watches.filter { it.enabled }
        if (_state.value.selectedFrameId == null || watches.isEmpty()) return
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
        if (watch.evaluation != WatchEvaluation.PENDING) return
        val frame = state.value.selectedFrameId ?: return
        if (session !== active || request != session.inspectionId || state.value.watches.none { it === watch }) return
        val result = session.evaluateWatch(watch.expr, frame)
        if (session !== active || request != session.inspectionId || state.value.watches.none { it === watch }) return
        val completed = watch.copy(evaluation = WatchEvaluation.COMPLETE)
        val evaluated =
            result.fold(
                onSuccess = { body ->
                    val variables = body.variableTree(watch.expr)
                    if (variables != null) watchTrees[watch.id] = variables
                    completed.copy(value = body.result, error = false, variables = variables?.rows().orEmpty())
                },
                onFailure = { completed.copy(value = it.message ?: "Evaluation failed", error = true) },
            )
        _state.update { state ->
            state.copy(watches = state.watches.map { if (it === watch) evaluated else it })
        }
    }

    // ------------------------------------------------------------------------
    // Breakpoints (project-level, persisted)
    // ------------------------------------------------------------------------

    /** Apply committed buffer changes in order, even during startup preference restoration. */
    internal fun sourceEdited(
        file: String,
        before: String,
        after: String,
        history: BreakpointHistory?,
    ) {
        if (!restore.isCompleted) {
            scope.launch {
                restore.join()
                sourceEdited(file, before, after, history)
            }
            return
        }
        // Keep the next undo snapshot in sync even for edits performed outside the UI dispatcher.
        _state.update { current ->
            val moved = remapBreakpoints(file, before, after, current.breakpoints, history) ?: return
            current.copy(breakpoints = moved)
        }
        pending.update { it + 1 }
        scope.launch {
            try {
                relocationMutex.withLock {
                    val session = active
                    if (session != null) {
                        val settings = state.value.breakpointSettings()
                        val lines = settings.lines.filter { it.filePath == file }
                        session.breakpointManager.replaceFileBreakpoints(file, lines)
                    }
                    persist()
                }
            } finally {
                pending.update { it - 1 }
            }
        }
    }

    private suspend fun setBreakpointProperties(intent: DebugIntent.SetBreakpointProperties) {
        if (intent.line < 1 || (intent.hitCount != null && intent.hitCount < 1)) return
        val current = state.value
        val bp = current.breakpoints.firstOrNull { it.file == intent.file && it.line == intent.line }
        if (intent.create != (bp == null) || bp?.logMessage != null) return
        val condition =
            if (intent.file.endsWith(".cs", ignoreCase = true)) {
                intent.condition?.trim()?.ifEmpty { null }
            } else {
                bp?.condition
            }
        if (intent.temporary && bp?.isTrigger(current.breakpoints) == true) return
        val target = bp ?: BreakpointView(intent.file, intent.line, intent.enabled, false, condition)
        val trigger =
            intent.triggerId?.let { id ->
                target.triggerOptions(current.breakpoints).singleOrNull { it.id == id } ?: return
            }
        val key = trigger?.let { it.triggerKey ?: UUID.randomUUID().toString() }
        val group = intent.group?.trim()?.ifEmpty { null }
        val token = if (intent.temporary) bp?.temporaryId ?: UUID.randomUUID().toString() else null
        val edit =
            target.copy(
                enabled = intent.enabled,
                condition = condition,
                hitCount = intent.hitCount,
                temporaryId = token,
                group = group,
                triggerKey =
                    if (target.dependsOn != key && target.triggerKey == null) {
                        UUID.randomUUID().toString()
                    } else {
                        target.triggerKey
                    },
                dependsOn = key,
                activated = key == target.dependsOn && target.activated,
            )
        if (edit == bp) return
        if (bp == null && trigger == null) return addBreakpoint(edit)
        _state.update { state ->
            val markers =
                state.breakpoints.map {
                    when (it.id) {
                        trigger?.id -> it.copy(triggerKey = key)
                        bp?.id -> edit
                        else -> it
                    }
                }
            state.copy(
                breakpoints = if (bp == null) markers + edit else markers,
                triggerHistory = state.triggerHistory.record(target.dependsOn, edit),
            )
        }
        syncBreakpoints(if (bp == null) setOf(intent.file) else emptySet())
        persist()
    }

    private suspend fun applyBreakpoints(intent: DebugIntent.ApplyBreakpoints) {
        if (intent.lines.any { it.hitCount != null && (it.hitCount <= 0 || it.logMessage != null) }) return
        val markers = state.value.breakpoints
        if (intent.lines.any { (it.temporary || it.logMessage != null) && it.isTrigger(markers) }) return
        val edits = intent.lines.associateBy { it.id }
        val removedFiles =
            state.value.breakpoints
                .filter { it.id in intent.removedIds }
                .mapTo(mutableSetOf()) { it.file }
        _state.update { current ->
            val lines =
                current.breakpoints.mapNotNull { bp ->
                    if (bp.id in intent.removedIds) return@mapNotNull null
                    val edit = edits[bp.id] ?: return@mapNotNull bp
                    val condition = edit.condition?.trim()?.takeIf { it.isNotEmpty() }
                    val message = edit.logMessage?.takeIf { it.isNotBlank() } ?: bp.logMessage
                    bp.copy(
                        enabled = edit.enabled,
                        condition = condition,
                        logMessage = message,
                        temporaryId = edit.temporaryId,
                        hitCount = edit.hitCount,
                        group = edit.group?.trim()?.ifEmpty { null },
                    )
                }
            current.copy(breakpoints = lines, dotNetExceptions = intent.exceptions)
        }
        syncBreakpoints(removedFiles)
        persist()
    }

    private suspend fun syncBreakpoints(replacedFiles: Set<String> = emptySet()) {
        val session = active ?: return
        // DAP replaces a whole file. Send its remaining markers once, even when the last one was removed.
        for (file in replacedFiles) {
            val remaining =
                state.value
                    .breakpointSettings()
                    .lines
                    .filter { it.filePath == file }
            session.breakpointManager.replaceFileBreakpoints(file, remaining)
        }
        val settings = state.value.breakpointSettings()
        session.breakpointManager.editBreakpoints(settings.lines.filterNot { it.filePath in replacedFiles })
        session.setDotNetExceptions(settings.exceptions)
    }

    private suspend fun toggleBreakpoint(
        file: String,
        line: Int,
    ) {
        val existing = state.value.breakpoints.firstOrNull { it.file == file && it.line == line }
        if (existing == null) addBreakpoint(file, line) else removeBreakpoint(existing)
    }

    private suspend fun addBreakpoint(
        file: String,
        line: Int,
        condition: String? = null,
        logMessage: String? = null,
        temporaryId: String? = null,
        hitCount: Int? = null,
    ) = addBreakpoint(
        BreakpointView(
            file,
            line,
            true,
            false,
            condition,
            logMessage = logMessage,
            temporaryId = temporaryId,
            hitCount = hitCount,
        ),
    )

    private suspend fun addBreakpoint(bp: BreakpointView) {
        _state.update { it.copy(breakpoints = it.breakpoints + bp) }
        active?.breakpointManager?.addBreakpoint(
            bp.file,
            bp.line,
            bp.condition,
            hitCondition = bp.hitCount?.toString(),
            logMessage = bp.logMessage,
            enabled = bp.enabled && !state.value.breakpointsMuted,
            temporaryId = bp.temporaryId,
            triggerKey = bp.triggerKey,
            dependsOn = bp.dependsOn,
        )
        persist()
    }

    private suspend fun removeBreakpoint(bp: BreakpointView) {
        _state.update { it.copy(breakpoints = it.breakpoints.filterNot { b -> b.id == bp.id }) }
        active?.breakpointManager?.removeBreakpoint(bp.file, bp.line)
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

    // Rapid keyboard moves must never let an earlier write overwrite the most recent order.
    private suspend fun persist() =
        prefsMutex.withLock {
            val st = _state.value
            prefsStore.save(
                DebugPrefs(
                    breakpoints = st.breakpoints,
                    breakpointFilters = st.breakpointFilters,
                    favoriteBreakpointFilters = st.favoriteBreakpointFilters,
                    watches = st.watches.map { it.expr },
                    showInlineValues = st.showInlineValues,
                    dotNetExceptions = st.dotNetExceptions,
                    disabledWatches =
                        st.watches
                            .filterNot { it.enabled }
                            .map { it.expr }
                            .toSet(),
                ),
            )
        }

    internal fun idleState(): DebugUiState {
        val current = state.value
        return DebugUiState(
            breakpoints = current.breakpoints.map { it.copy(verified = false, message = null, activated = false) },
            breakpointsMuted = current.breakpointsMuted,
            triggerHistory = current.triggerHistory,
            breakpointFilters = current.breakpointFilters,
            favoriteBreakpointFilters = current.favoriteBreakpointFilters,
            dotNetExceptions = current.dotNetExceptions,
            watches = current.resetWatches(paused = false),
            showInlineValues = current.showInlineValues,
        )
    }

    override fun dispose() {
        scope.cancel()
        if (ownsService) debugService.dispose()
    }
}

/** Observe every adapter, including background sessions and adapters that terminate naturally. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun debuggerFeature(
    scope: CoroutineScope,
    projectPath: String,
    fileSystem: FileSystem,
    service: () -> DebugService,
) = FeatureLifecycleManager(
    scope = scope,
    create = { saved: DebugUiState? -> DebugViewModel(service(), projectPath, fileSystem, saved, true) },
    save = { it.idleState() },
    changes = { model ->
        model.debugService.sessions.flatMapLatest { sessions ->
            (listOf(model.pending) + sessions.values.map { it.state }).merge()
        }
    },
    busy = { model ->
        model.pending.value > 0 ||
            model.debugService.sessions.value.values
                .any { it.state.value != DebugState.STOPPED }
    },
    idleDelay = 5.minutes,
)
