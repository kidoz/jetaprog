package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.dap.client.DapClient
import su.kidoz.jetaprog.dap.protocol.DapBreakpoint
import su.kidoz.jetaprog.dap.protocol.DapSource
import su.kidoz.jetaprog.dap.protocol.DapSourceBreakpoint
import su.kidoz.jetaprog.dap.protocol.StoppedEventBody
import su.kidoz.jetaprog.dap.protocol.StoppedReason

/**
 * A breakpoint set by the user.
 */
public data class UserBreakpoint(
    /** The file path. */
    val filePath: String,
    /** The line number (1-based). */
    val line: Int,
    /** Optional condition expression. */
    val condition: String? = null,
    /** Optional hit condition. */
    val hitCondition: String? = null,
    /** Optional log message (logpoint). */
    val logMessage: String? = null,
    /** Whether the breakpoint is enabled. */
    val enabled: Boolean = true,
    /** Unique lifetime of a temporary stop, retained when the source line moves. */
    val temporaryId: String? = null,
) {
    /**
     * Unique identifier for this breakpoint.
     */
    val id: String get() = "$filePath:$line"
}

/**
 * State of a breakpoint after being set in the debug adapter.
 */
public data class BreakpointState(
    /** The user breakpoint. */
    val userBreakpoint: UserBreakpoint,
    /** The DAP breakpoint information (if set). */
    val dapBreakpoint: DapBreakpoint? = null,
    /** Whether the breakpoint has been verified by the adapter. */
    val verified: Boolean = false,
    /** Error message if the breakpoint could not be set. */
    val errorMessage: String? = null,
)

/**
 * Manages breakpoints for a debug session.
 */
public class BreakpointManager(
    private val client: DapClient,
    initial: List<UserBreakpoint> = emptyList(),
) {
    private val _breakpoints = MutableStateFlow(initial.associate { it.id to BreakpointState(it) })

    // DAP replaces a whole source file at once. Keep the one-run target out of saved markers
    // and include it in every replacement until the next stop, even during editor changes.
    private val sourceLock = Mutex()
    private val cursor = MutableStateFlow<UserBreakpoint?>(null)

    internal suspend fun armCursor(target: UserBreakpoint): Result<Unit> {
        if (!cursor.compareAndSet(null, target)) {
            return Result.failure(IllegalStateException("Run to Cursor is already active."))
        }
        return syncBreakpointsForFile(target.filePath).mapCatching { bp ->
            check(bp?.verified == true && (bp.line == null || bp.line == target.line)) {
                bp?.message ?: "Cannot run to line ${target.line}. Choose an executable line in loaded code."
            }
        }
    }

    internal suspend fun clearCursor(owner: UserBreakpoint? = null) {
        val target = cursor.value ?: return
        if (owner != null && target !== owner) return
        if (cursor.compareAndSet(target, null)) syncBreakpointsForFile(target.filePath)
    }

    internal fun forgetCursor() {
        cursor.value = null
    }

    // A hit can arrive before launch returns and the editor binds to this session.
    private val consumed = MutableStateFlow(emptySet<String>())

    /** True if this temporary marker has already stopped execution in this session. */
    public fun wasConsumed(temporaryId: String): Boolean = temporaryId in consumed.value

    /** Disarm the matched requests before Resume can run, leaving the current stop intact. */
    internal suspend fun consumeTemporary(stopped: StoppedEventBody) {
        if (stopped.reason != StoppedReason.BREAKPOINT) return
        val candidates =
            _breakpoints.value.values.filter {
                val bp = it.userBreakpoint
                bp.enabled && bp.logMessage == null
            }
        if (candidates.none { it.userBreakpoint.temporaryId != null }) return
        val ids = stopped.hitBreakpointIds
        val hits =
            if (!ids.isNullOrEmpty()) {
                candidates.filter { it.dapBreakpoint?.id in ids }
            } else {
                // Some adapters report only a thread. Never use a selected caller frame.
                val thread = stopped.threadId ?: return
                val frames = client.stackTrace(thread, levels = 1).getOrNull() ?: return
                val top = frames.firstOrNull() ?: return
                val path = top.source?.path ?: return
                val hit =
                    candidates.singleOrNull { state ->
                        val file = state.dapBreakpoint?.source?.path ?: state.userBreakpoint.filePath
                        val line = state.dapBreakpoint?.line ?: state.userBreakpoint.line
                        state.verified && line == top.line && file.replace('\\', '/') == path.replace('\\', '/')
                    } ?: return
                // Without IDs an unconditional cursor stop does not prove a separate filter matched.
                val marker = hit.userBreakpoint
                if (marker.id == cursor.value?.id && (marker.condition != null || marker.hitCondition != null)) return
                listOf(hit)
            }
        val tokens = hits.mapNotNull { it.userBreakpoint.temporaryId }.toSet()
        if (tokens.isEmpty()) return
        consumed.update { it + tokens }
        val removed =
            _breakpoints.getAndUpdate { current ->
                current.filterValues { it.userBreakpoint.temporaryId !in tokens }
            }
        removed.values
            .map { it.userBreakpoint }
            .filter { it.temporaryId in tokens }
            .map { it.filePath }
            .distinct()
            .forEach { syncBreakpointsForFile(it) }
    }

    /**
     * All breakpoints and their states.
     */
    public val breakpoints: StateFlow<Map<String, BreakpointState>> = _breakpoints.asStateFlow()

    /**
     * Get all breakpoints for a file.
     */
    public fun getBreakpointsForFile(filePath: String): List<BreakpointState> =
        _breakpoints.value.values.filter { it.userBreakpoint.filePath == filePath }

    /** Move or remove source lines together, including adjacent breakpoints whose old and new IDs overlap. */
    public suspend fun replaceFileBreakpoints(
        filePath: String,
        lines: List<UserBreakpoint>,
    ) {
        require(lines.all { it.filePath == filePath })
        _breakpoints.update { current ->
            val otherFiles = current.filterValues { it.userBreakpoint.filePath != filePath }
            val replacements =
                lines.filterNot { it.temporaryId in consumed.value }.associate { bp ->
                    val same = current[bp.id]?.takeIf { it.userBreakpoint == bp }
                    bp.id to (same ?: BreakpointState(bp))
                }
            otherFiles + replacements
        }
        syncBreakpointsForFile(filePath)
    }

    /** Apply enabled flags and conditions, synchronizing each changed source file once. */
    public suspend fun editBreakpoints(edits: List<UserBreakpoint>) {
        val existing = _breakpoints.value
        val changed =
            edits
                .mapNotNull { edit ->
                    val previous = existing[edit.id]?.userBreakpoint ?: return@mapNotNull null
                    val updated =
                        previous.copy(
                            enabled = edit.enabled,
                            condition = edit.condition,
                            hitCondition = edit.hitCondition,
                            logMessage = edit.logMessage,
                            temporaryId = edit.temporaryId,
                        )
                    updated.takeIf { it != previous }
                }.associateBy { it.id }
        if (changed.isEmpty()) return
        _breakpoints.update { current ->
            current.mapValues { (id, state) ->
                changed[id]?.let { BreakpointState(it) } ?: state
            }
        }
        changed.values
            .map { it.filePath }
            .distinct()
            .forEach { syncBreakpointsForFile(it) }
    }

    /**
     * Add a breakpoint.
     *
     * @param filePath The file path.
     * @param line The line number (1-based).
     * @param condition Optional condition expression.
     * @param hitCondition Optional hit condition.
     * @param logMessage Optional log message (logpoint).
     * @param enabled Whether the adapter should initially stop at this location.
     * @param temporaryId Identity for removal on the first hit, or null for a permanent marker.
     * @return The created breakpoint.
     */
    public suspend fun addBreakpoint(
        filePath: String,
        line: Int,
        condition: String? = null,
        hitCondition: String? = null,
        logMessage: String? = null,
        enabled: Boolean = true,
        temporaryId: String? = null,
    ): BreakpointState {
        val breakpoint =
            UserBreakpoint(
                filePath = filePath,
                line = line,
                condition = condition,
                hitCondition = hitCondition,
                logMessage = logMessage,
                enabled = enabled,
                temporaryId = temporaryId,
            )

        val state = BreakpointState(userBreakpoint = breakpoint)
        _breakpoints.update { current ->
            if (temporaryId in consumed.value) return state
            current + (breakpoint.id to state)
        }

        // Sync with debug adapter
        syncBreakpointsForFile(filePath)

        return _breakpoints.value[breakpoint.id] ?: state
    }

    /**
     * Remove a breakpoint.
     *
     * @param filePath The file path.
     * @param line The line number.
     */
    public suspend fun removeBreakpoint(
        filePath: String,
        line: Int,
    ) {
        val id = "$filePath:$line"
        _breakpoints.update { it - id }

        // Sync with debug adapter
        syncBreakpointsForFile(filePath)
    }

    /**
     * Toggle a breakpoint.
     *
     * @param filePath The file path.
     * @param line The line number.
     * @return The new state, or null if the breakpoint was removed.
     */
    public suspend fun toggleBreakpoint(
        filePath: String,
        line: Int,
    ): BreakpointState? {
        val id = "$filePath:$line"
        val existing = _breakpoints.value[id]

        return if (existing != null) {
            removeBreakpoint(filePath, line)
            null
        } else {
            addBreakpoint(filePath, line)
        }
    }

    /**
     * Enable or disable a breakpoint.
     *
     * @param filePath The file path.
     * @param line The line number.
     * @param enabled Whether to enable the breakpoint.
     */
    public suspend fun setBreakpointEnabled(
        filePath: String,
        line: Int,
        enabled: Boolean,
    ) {
        val bp = _breakpoints.value["$filePath:$line"]?.userBreakpoint ?: return
        editBreakpoints(listOf(bp.copy(enabled = enabled)))
    }

    /**
     * Update breakpoint condition.
     *
     * @param filePath The file path.
     * @param line The line number.
     * @param condition The new condition (null to remove).
     */
    public suspend fun updateBreakpointCondition(
        filePath: String,
        line: Int,
        condition: String?,
    ) {
        val bp = _breakpoints.value["$filePath:$line"]?.userBreakpoint ?: return
        editBreakpoints(listOf(bp.copy(condition = condition)))
    }

    /**
     * Clear all breakpoints.
     */
    public suspend fun clearAll() {
        val files =
            _breakpoints.value.values
                .map { it.userBreakpoint.filePath }
                .distinct()
        _breakpoints.value = emptyMap()

        // Sync each file
        files.forEach { filePath ->
            syncBreakpointsForFile(filePath)
        }
    }

    /**
     * Synchronize all breakpoints with the debug adapter.
     */
    public suspend fun syncAllBreakpoints() {
        val files =
            _breakpoints.value.values
                .map { it.userBreakpoint.filePath }
                .distinct()
        files.forEach { filePath ->
            syncBreakpointsForFile(filePath)
        }
    }

    /**
     * Sync breakpoints for a specific file with the debug adapter.
     */
    private suspend fun syncBreakpointsForFile(filePath: String): Result<DapBreakpoint?> =
        sourceLock.withLock { sendBreakpoints(filePath) }

    private suspend fun sendBreakpoints(filePath: String): Result<DapBreakpoint?> {
        val enabled = getBreakpointsForFile(filePath).filter { it.userBreakpoint.enabled }
        val capabilities = client.adapterCapabilities
        val unsupported = mutableMapOf<String, String>()
        val fileBreakpoints =
            enabled.filter { state ->
                val bp = state.userBreakpoint
                val reason =
                    when {
                        bp.logMessage != null && capabilities?.supportsLogPoints != true -> {
                            "The adapter does not support logpoints."
                        }

                        bp.hitCondition != null && capabilities?.supportsHitConditionalBreakpoints != true -> {
                            "The adapter does not support hit counts."
                        }

                        bp.condition != null && capabilities?.supportsConditionalBreakpoints != true -> {
                            "The adapter does not support conditions."
                        }

                        else -> {
                            return@filter true
                        }
                    }
                unsupported[bp.id] = reason
                false
            }
        if (unsupported.isNotEmpty()) {
            _breakpoints.update { current ->
                current.mapValues { (id, state) ->
                    val reason = unsupported[id] ?: return@mapValues state
                    BreakpointState(state.userBreakpoint, errorMessage = reason)
                }
            }
        }

        val source =
            DapSource(
                path = filePath,
                name = filePath.substringAfterLast('/'),
            )

        val sourceBreakpoints =
            fileBreakpoints.mapTo(mutableListOf()) { state ->
                DapSourceBreakpoint(
                    line = state.userBreakpoint.line,
                    condition = state.userBreakpoint.condition,
                    hitCondition = state.userBreakpoint.hitCondition,
                    logMessage = state.userBreakpoint.logMessage,
                )
            }

        val target = cursor.value?.takeIf { it.filePath == filePath }?.let { DapSourceBreakpoint(line = it.line) }
        if (target != null && target !in sourceBreakpoints) sourceBreakpoints.add(target)
        val result = client.setBreakpoints(source, sourceBreakpoints)

        result
            .onSuccess { dapBreakpoints ->
                // Update states with DAP breakpoint info
                _breakpoints.update { current ->
                    val updated = current.toMutableMap()

                    // Match up DAP breakpoints with user breakpoints
                    fileBreakpoints.forEachIndexed { index, state ->
                        if (current[state.userBreakpoint.id]?.userBreakpoint != state.userBreakpoint) {
                            return@forEachIndexed
                        }
                        val dapBp = dapBreakpoints.getOrNull(index)
                        updated[state.userBreakpoint.id] =
                            state.copy(
                                dapBreakpoint = dapBp,
                                verified = dapBp?.verified ?: false,
                                errorMessage = dapBp?.message,
                            )
                    }

                    updated
                }
            }.onFailure { error ->
                // Mark all breakpoints as unverified with error
                _breakpoints.update { current ->
                    val updated = current.toMutableMap()

                    fileBreakpoints.forEach { state ->
                        if (current[state.userBreakpoint.id]?.userBreakpoint != state.userBreakpoint) return@forEach
                        updated[state.userBreakpoint.id] =
                            state.copy(
                                verified = false,
                                errorMessage = error.message,
                            )
                    }

                    updated
                }
            }
        return result.map { replies ->
            target?.let { replies.getOrNull(sourceBreakpoints.indexOf(it)) }
        }
    }

    /**
     * Handle breakpoint event from the debug adapter.
     */
    internal fun handleBreakpointEvent(
        dapBreakpoint: DapBreakpoint,
        reason: String,
    ) {
        val source = dapBreakpoint.source ?: return
        val path = source.path ?: return
        val line = dapBreakpoint.line ?: return

        val id = "$path:$line"
        if (cursor.value?.id == id && id !in _breakpoints.value) return

        when (reason) {
            "changed", "new" -> {
                _breakpoints.update { current ->
                    val existing = current[id]
                    if (existing != null) {
                        current + (
                            id to
                                existing.copy(
                                    dapBreakpoint = dapBreakpoint,
                                    verified = dapBreakpoint.verified,
                                    errorMessage = dapBreakpoint.message,
                                )
                        )
                    } else {
                        // Breakpoint created by adapter (not user)
                        val userBp = UserBreakpoint(filePath = path, line = line)
                        current + (
                            id to
                                BreakpointState(
                                    userBreakpoint = userBp,
                                    dapBreakpoint = dapBreakpoint,
                                    verified = dapBreakpoint.verified,
                                    errorMessage = dapBreakpoint.message,
                                )
                        )
                    }
                }
            }

            "removed" -> {
                _breakpoints.update { current ->
                    val existing = current[id] ?: return@update current
                    current + (
                        id to
                            existing.copy(
                                dapBreakpoint = null,
                                verified = false,
                            )
                    )
                }
            }
        }
    }
}
