package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.configuration.ConfigurationSettings
import su.kidoz.jetaprog.configuration.RunConfiguration
import su.kidoz.jetaprog.dap.client.DapClient
import su.kidoz.jetaprog.dap.protocol.BreakpointEventBody
import su.kidoz.jetaprog.dap.protocol.ContinuedEventBody
import su.kidoz.jetaprog.dap.protocol.DapStackFrame
import su.kidoz.jetaprog.dap.protocol.DapThread
import su.kidoz.jetaprog.dap.protocol.DapVariable
import su.kidoz.jetaprog.dap.protocol.EvaluateContext
import su.kidoz.jetaprog.dap.protocol.EvaluateResponseBody
import su.kidoz.jetaprog.dap.protocol.ExitedEventBody
import su.kidoz.jetaprog.dap.protocol.OutputCategory
import su.kidoz.jetaprog.dap.protocol.OutputEventBody
import su.kidoz.jetaprog.dap.protocol.StoppedEventBody
import su.kidoz.jetaprog.dap.protocol.StoppedReason
import su.kidoz.jetaprog.dap.protocol.ThreadEventBody
import su.kidoz.jetaprog.platform.process.RunningProcess

/**
 * State of a debug session.
 */
public enum class DebugState {
    /** Session is initializing. */
    INITIALIZING,

    /** Debuggee is running. */
    RUNNING,

    /** Debuggee is paused (at breakpoint, exception, etc.). */
    PAUSED,

    /** Session is stopped/terminated. */
    STOPPED,
}

/**
 * Debug output from the debuggee.
 */
public data class DebugOutput(
    /** The category of output. */
    val category: String,
    /** The output text. */
    val output: String,
    /** Source file (if available). */
    val source: String? = null,
    /** Line number (if available). */
    val line: Int? = null,
    /** Timestamp. */
    val timestamp: Long = System.currentTimeMillis(),
)

/**
 * Represents an active debug session.
 */
public class DebugSession(
    /** Unique session identifier. */
    public val id: String,
    /** The configuration being debugged. */
    public val configuration: RunConfiguration,
    /** The DAP client for this session. */
    public val client: DapClient,
    private val scope: CoroutineScope,
    private val adapterProcess: RunningProcess? = null,
    initialBreakpoints: List<UserBreakpoint> = emptyList(),
    private val stopHost: (() -> Unit)? = null,
    initialExceptions: Set<DotNetExceptionFilter> = emptySet(),
    /** When true, stopping disconnects without terminating the debuggee. */
    private val attachOnly: Boolean = false,
) : Disposable {
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(DebugState.INITIALIZING)
    private val _currentThread = MutableStateFlow<Int?>(null)
    private val _threads = MutableStateFlow<List<DapThread>>(emptyList())
    private val _stackFrames = MutableStateFlow<List<DapStackFrame>>(emptyList())
    private val _selectedFrame = MutableStateFlow<DapStackFrame?>(null)
    private val _variables = MutableStateFlow<List<DapVariable>>(emptyList())
    private val _output = MutableStateFlow<List<DebugOutput>>(emptyList())
    private val _exitCode = MutableStateFlow<Int?>(null)

    private val exceptionLock = Mutex()
    private var initialized = false
    private var requestedExceptions = initialExceptions
    private var configuredExceptions: Set<DotNetExceptionFilter> = emptySet()
    private val exceptionFailure = MutableStateFlow<String?>(null)

    /** Last failure configuring exception stops for the current adapter. */
    public val exceptionError: StateFlow<String?> = exceptionFailure.asStateFlow()

    /** Whether .NET exception filter preferences apply to this session. */
    public val isDotNet: Boolean
        get() = (configuration.settings as? ConfigurationSettings.DotNetDebug)?.dotPrologSource == false

    /** Adapter description for a pause caused by an exception. */
    @Volatile
    public var pausedException: String? = null
        private set

    /** netcoredbg reports condition failures on stderr just before pausing at the breakpoint. */
    @Volatile
    public var conditionError: String? = null
        private set

    private val inspectionLock = Any()

    /** Changes whenever adapter references for the inspected frame become invalid. */
    @Volatile
    public var inspectionId: Long = 0
        private set

    private var eventJob: Job? = null
    private var stopJob: Job? = null
    private var disposed = false

    /**
     * Breakpoint manager for this session.
     */
    public val breakpointManager: BreakpointManager = BreakpointManager(client, initialBreakpoints)

    /**
     * Current state of the debug session.
     */
    public val state: StateFlow<DebugState> = _state.asStateFlow()

    /**
     * The currently focused thread.
     */
    public val currentThread: StateFlow<Int?> = _currentThread.asStateFlow()

    /**
     * All threads in the debuggee.
     */
    public val threads: StateFlow<List<DapThread>> = _threads.asStateFlow()

    /**
     * Stack frames for the current thread.
     */
    public val stackFrames: StateFlow<List<DapStackFrame>> = _stackFrames.asStateFlow()

    /**
     * The currently selected stack frame.
     */
    public val selectedFrame: StateFlow<DapStackFrame?> = _selectedFrame.asStateFlow()

    /**
     * Variables in the current scope.
     */
    public val variables: StateFlow<List<DapVariable>> = _variables.asStateFlow()

    /**
     * Debug output.
     */
    public val output: StateFlow<List<DebugOutput>> = _output.asStateFlow()

    /**
     * Exit code of the debuggee (if exited).
     */
    public val exitCode: StateFlow<Int?> = _exitCode.asStateFlow()

    /**
     * Start listening for events.
     */
    internal fun startEventListener() {
        eventJob =
            scope.launch {
                // Host startup can emit many thread/module events before responding to a request.
                // Keep the transport free to read responses while this listener awaits one.
                client.events.buffer(Channel.UNLIMITED).collect { event ->
                    handleEvent(event.event, event.body)
                }
            }
    }

    /** Resume to an exact executable source line, respecting any intervening stops. */
    public suspend fun runToCursor(
        filePath: String,
        line: Int,
    ): Result<Unit> {
        val version = inspectionId
        if (_state.value != DebugState.PAUSED || filePath.isBlank() || line < 1) {
            return Result.failure(IllegalStateException("Run to Cursor requires a paused session and a source line."))
        }
        val target = UserBreakpoint(filePath, line)
        var resumed = false
        try {
            val result = breakpointManager.armCursor(target)
            if (result.isFailure) return result
            if (version != inspectionId || state.value != DebugState.PAUSED) {
                return Result.failure(IllegalStateException("The selected frame changed."))
            }
            return continueExecution().also { resumed = it.isSuccess }
        } finally {
            if (!resumed) withContext(NonCancellable) { breakpointManager.clearCursor(target) }
        }
    }

    /**
     * Continue execution.
     */
    public suspend fun continueExecution(): Result<Unit> {
        val thread =
            _currentThread.value ?: return Result.failure(
                IllegalStateException("No current thread"),
            )
        return client.continueExecution(thread).map { }
    }

    /**
     * Step over (next line).
     */
    public suspend fun stepOver(): Result<Unit> {
        val thread =
            _currentThread.value ?: return Result.failure(
                IllegalStateException("No current thread"),
            )
        return client.next(thread)
    }

    /**
     * Step into (enter function).
     */
    public suspend fun stepInto(): Result<Unit> {
        val thread =
            _currentThread.value ?: return Result.failure(
                IllegalStateException("No current thread"),
            )
        return client.stepIn(thread)
    }

    /**
     * Step out (exit function).
     */
    public suspend fun stepOut(): Result<Unit> {
        val thread =
            _currentThread.value ?: return Result.failure(
                IllegalStateException("No current thread"),
            )
        return client.stepOut(thread)
    }

    /**
     * Pause execution.
     */
    public suspend fun pause(): Result<Unit> {
        val thread =
            _currentThread.value ?: _threads.value.firstOrNull()?.id
                ?: return Result.failure(IllegalStateException("No thread to pause"))
        return client.pause(thread)
    }

    /**
     * Stop the debug session.
     */
    public suspend fun stop(): Result<Unit> {
        clearInspection(DebugState.STOPPED)
        if (stopHost != null) {
            stopHost.invoke()
            return Result.success(Unit)
        }
        return client.disconnect(terminateDebuggee = !attachOnly)
    }

    /**
     * Select a stack frame.
     */
    public suspend fun selectFrame(frame: DapStackFrame) {
        val request =
            synchronized(inspectionLock) {
                if (_state.value != DebugState.PAUSED || frame !in _stackFrames.value) return
                beginFrame(frame)
            }
        refreshVariables(frame.id, request)
    }

    /** Fetch the selected thread's stack and locals while paused. */
    public suspend fun selectThread(threadId: Int) {
        synchronized(inspectionLock) {
            if (_state.value != DebugState.PAUSED || _threads.value.none { it.id == threadId }) return
            if (threadId == _currentThread.value && _stackFrames.value.isNotEmpty()) return
            clearInspection(DebugState.PAUSED)
            _currentThread.value = threadId
        }
        refreshStackTrace()
    }

    private fun clearInspection(state: DebugState) {
        synchronized(inspectionLock) {
            inspectionId++
            stopJob?.cancel()
            stopJob = null
            if (state != DebugState.PAUSED) {
                pausedException = null
                conditionError = null
            }
            _state.value = state
            _variables.value = emptyList()
            _selectedFrame.value = null
            _stackFrames.value = emptyList()
        }
    }

    private fun beginFrame(frame: DapStackFrame): Long {
        inspectionId++
        _variables.value = emptyList()
        _selectedFrame.value = frame
        return inspectionId
    }

    /**
     * Evaluate an expression in the current context.
     */
    public suspend fun evaluate(expression: String): Result<String> {
        val frameId = _selectedFrame.value?.id
        return client.evaluate(expression, frameId).map { it.result }
    }

    /** Evaluate an explicit user request only in the selected, suspended frame. */
    public suspend fun quickEvaluate(
        expression: String,
        frameId: Int,
    ): Result<EvaluateResponseBody> = evaluateInFrame(expression, frameId, EvaluateContext.REPL)

    /** Evaluate a saved watch in the selected paused frame, retaining child references. */
    public suspend fun evaluateWatch(
        expression: String,
        frameId: Int,
    ): Result<EvaluateResponseBody> = evaluateInFrame(expression, frameId, EvaluateContext.WATCH)

    private suspend fun evaluateInFrame(
        expression: String,
        frameId: Int,
        context: EvaluateContext,
    ): Result<EvaluateResponseBody> {
        if (_state.value != DebugState.PAUSED || _selectedFrame.value?.id != frameId) {
            return Result.failure(IllegalStateException("Select a paused stack frame to evaluate an expression."))
        }
        return client.evaluate(expression, frameId, context)
    }

    /**
     * Refresh threads list.
     */
    public suspend fun refreshThreads() {
        client.threads().onSuccess { threads ->
            _threads.value = threads
        }
    }

    /**
     * Refresh stack trace for the current thread.
     */
    public suspend fun refreshStackTrace() {
        val request = inspectionId
        val thread = _currentThread.value ?: return
        val frames = client.stackTrace(thread).getOrNull() ?: return
        val (frame, generation) =
            synchronized(inspectionLock) {
                if (request != inspectionId || thread != _currentThread.value ||
                    _state.value != DebugState.PAUSED
                ) {
                    return
                }
                val selected = frames.firstOrNull { it.id == _selectedFrame.value?.id } ?: frames.firstOrNull()
                if (selected == null) {
                    clearInspection(DebugState.PAUSED)
                    return
                }
                _stackFrames.value = frames
                selected to beginFrame(selected)
            }
        refreshVariables(frame.id, generation)
    }

    private suspend fun refreshVariables(
        frameId: Int,
        request: Long,
    ) {
        val allVariables = mutableListOf<DapVariable>()
        for (scope in client.scopes(frameId).getOrNull().orEmpty()) {
            if (request != inspectionId) return
            client.variables(scope.variablesReference).onSuccess { allVariables.addAll(it) }
        }
        synchronized(inspectionLock) {
            if (request == inspectionId) _variables.value = allVariables
        }
    }

    /** Update exception stops live, or queue them for the adapter's configuration phase. */
    public suspend fun setDotNetExceptions(filters: Set<DotNetExceptionFilter>) {
        if (!isDotNet) return
        exceptionLock.withLock {
            requestedExceptions = filters
            if (initialized) syncExceptions()
        }
    }

    private suspend fun syncExceptions() {
        val supported =
            client.adapterCapabilities
                ?.exceptionBreakpointFilters
                .orEmpty()
                .map { it.filter }
        val requested = requestedExceptions.filterTo(mutableSetOf()) { it.id in supported }
        val unsupported = requestedExceptions - requested
        exceptionFailure.value =
            if (unsupported.isEmpty()) {
                null
            } else {
                "Unsupported exception filters: ${unsupported.joinToString { it.id }}"
            }
        if (requested == configuredExceptions) return
        client
            .setExceptionBreakpoints(requested.map { it.id })
            .onSuccess { configuredExceptions = requested }
            .onFailure { exceptionFailure.value = it.message ?: "Cannot set exception breakpoints." }
    }

    private suspend fun handleEvent(
        eventType: String,
        body: kotlinx.serialization.json.JsonElement?,
    ) {
        when (eventType) {
            "initialized" -> {
                breakpointManager.syncAllBreakpoints()
                if (isDotNet) {
                    exceptionLock.withLock {
                        initialized = true
                        syncExceptions()
                    }
                }
                client.configurationDone()
            }

            "stopped" -> {
                body?.let {
                    val stopped = json.decodeFromJsonElement<StoppedEventBody>(it)
                    pausedException =
                        if (stopped.reason == StoppedReason.EXCEPTION) {
                            stopped.text ?: stopped.description ?: "Exception"
                        } else {
                            null
                        }
                    if (conditionError == null) breakpointManager.handleBreakpointStop(stopped)
                    breakpointManager.clearCursor()
                    // Adapters can reuse frame and variable IDs on consecutive stops.
                    clearInspection(DebugState.PAUSED)
                    _currentThread.value = stopped.threadId
                    val request = inspectionId
                    // A slow scopes request must not block a subsequent continued event.
                    stopJob =
                        scope.launch {
                            refreshThreads()
                            synchronized(inspectionLock) {
                                if (inspectionId != request) return@launch
                                if (_currentThread.value == null) {
                                    _currentThread.value = _threads.value.firstOrNull()?.id
                                }
                            }
                            refreshStackTrace()
                        }
                }
            }

            "continued" -> {
                body?.let {
                    val continued = json.decodeFromJsonElement<ContinuedEventBody>(it)
                    if (continued.allThreadsContinued || continued.threadId == _currentThread.value) {
                        clearInspection(DebugState.RUNNING)
                    }
                }
            }

            "thread" -> {
                body?.let {
                    val thread = json.decodeFromJsonElement<ThreadEventBody>(it)
                    if (_state.value != DebugState.STOPPED) {
                        refreshThreads()
                    }
                }
            }

            "output" -> {
                body?.let {
                    val output = json.decodeFromJsonElement<OutputEventBody>(it)
                    if (isDotNet && output.category == OutputCategory.STDERR &&
                        output.output.startsWith("Breakpoint error:")
                    ) {
                        conditionError = output.output.trim()
                    }
                    val debugOutput =
                        DebugOutput(
                            category = output.category.name.lowercase(),
                            output = output.output,
                            source = output.source?.path,
                            line = output.line,
                        )
                    val previous = _output.value
                    val start = (previous.size - MAX_OUTPUT_EVENTS + 1).coerceAtLeast(0)
                    _output.value = previous.subList(start, previous.size) + debugOutput
                }
            }

            "breakpoint" -> {
                body?.let {
                    val event = json.decodeFromJsonElement<BreakpointEventBody>(it)
                    breakpointManager.handleBreakpointEvent(
                        event.breakpoint,
                        event.reason.name.lowercase(),
                    )
                }
            }

            "exited" -> {
                breakpointManager.forgetCursor()
                body?.let {
                    val exited = json.decodeFromJsonElement<ExitedEventBody>(it)
                    _exitCode.value = exited.exitCode
                }
            }

            "terminated" -> {
                breakpointManager.forgetCursor()
                clearInspection(DebugState.STOPPED)
            }
        }
    }

    /**
     * Mark session as running (after launch/attach).
     */
    internal fun setRunning() {
        _state.compareAndSet(DebugState.INITIALIZING, DebugState.RUNNING)
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        breakpointManager.forgetCursor()

        eventJob?.cancel()
        stopJob?.cancel()
        client.dispose()
        adapterProcess?.kill()
    }

    public companion object {
        private const val MAX_OUTPUT_EVENTS = 2000

        /**
         * Generate a unique session ID.
         */
        public fun generateId(): String {
            val chars = "0123456789abcdef"
            return "debug-" + (1..12).map { chars.random() }.joinToString("")
        }
    }
}
