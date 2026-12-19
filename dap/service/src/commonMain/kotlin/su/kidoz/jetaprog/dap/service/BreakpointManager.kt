package su.kidoz.jetaprog.dap.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.dap.client.DapClient
import su.kidoz.jetaprog.dap.protocol.DapBreakpoint
import su.kidoz.jetaprog.dap.protocol.DapSource
import su.kidoz.jetaprog.dap.protocol.DapSourceBreakpoint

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
                lines.associate { bp ->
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
                    val updated = previous.copy(enabled = edit.enabled, condition = edit.condition)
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
     * @return The created breakpoint.
     */
    public suspend fun addBreakpoint(
        filePath: String,
        line: Int,
        condition: String? = null,
        hitCondition: String? = null,
        logMessage: String? = null,
        enabled: Boolean = true,
    ): BreakpointState {
        val breakpoint =
            UserBreakpoint(
                filePath = filePath,
                line = line,
                condition = condition,
                hitCondition = hitCondition,
                logMessage = logMessage,
                enabled = enabled,
            )

        val state = BreakpointState(userBreakpoint = breakpoint)
        _breakpoints.update { it + (breakpoint.id to state) }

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
    private suspend fun syncBreakpointsForFile(filePath: String) {
        val enabled = getBreakpointsForFile(filePath).filter { it.userBreakpoint.enabled }
        val conditions = client.adapterCapabilities?.supportsConditionalBreakpoints == true
        val (fileBreakpoints, unsupported) = enabled.partition { it.userBreakpoint.condition == null || conditions }
        if (unsupported.isNotEmpty()) {
            val ids = unsupported.map { it.userBreakpoint.id }.toSet()
            _breakpoints.update { current ->
                current.mapValues { (id, state) ->
                    if (id in ids) {
                        state.copy(verified = false, errorMessage = "The adapter does not support conditions.")
                    } else {
                        state
                    }
                }
            }
        }

        val source =
            DapSource(
                path = filePath,
                name = filePath.substringAfterLast('/'),
            )

        val sourceBreakpoints =
            fileBreakpoints.map { state ->
                DapSourceBreakpoint(
                    line = state.userBreakpoint.line,
                    condition = state.userBreakpoint.condition,
                    hitCondition = state.userBreakpoint.hitCondition,
                    logMessage = state.userBreakpoint.logMessage,
                )
            }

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
