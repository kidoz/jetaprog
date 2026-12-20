package su.kidoz.jetaprog.app.ui.debug

private const val HISTORY_LIMIT = 100

/** A change between stable marker keys. A null endpoint means immediate activation. */
internal data class TriggerChange(
    val source: String,
    val from: String?,
    val to: String?,
)

/** Bounded, in-memory history of breakpoint dependencies for one open project. */
@ConsistentCopyVisibility
public data class TriggerHistory internal constructor(
    internal val undo: List<TriggerChange> = emptyList(),
    internal val redo: List<TriggerChange> = emptyList(),
) {
    internal fun record(
        before: String?,
        marker: BreakpointView,
    ): TriggerHistory {
        if (before == marker.dependsOn) return this
        val change = TriggerChange(checkNotNull(marker.triggerKey), marker.dependsOn, before)
        return TriggerHistory(undo = (undo + change).takeLast(HISTORY_LIMIT))
    }

    // Skip removed or consumed markers. A replacement at the same location has a different key.
    internal fun next(
        markers: List<BreakpointView>,
        forward: Boolean,
    ): TriggerChange? {
        val stack = if (forward) redo else undo
        if (stack.isEmpty()) return null
        val byKey = markers.filter { it.triggerKey != null }.associateBy { it.triggerKey }
        return stack.lastOrNull { change ->
            val bp = byKey[change.source] ?: return@lastOrNull false
            if (bp.logMessage != null || bp.dependsOn != change.from) return@lastOrNull false
            val key = change.to ?: return@lastOrNull true
            val trigger = byKey[key] ?: return@lastOrNull false
            bp.acceptsTrigger(trigger, byKey)
        }
    }

    internal fun advance(
        change: TriggerChange,
        forward: Boolean,
    ): TriggerHistory {
        val inverse = change.copy(from = change.to, to = change.from)
        return if (forward) {
            TriggerHistory(undo + inverse, redo.take(redo.lastIndexOf(change)))
        } else {
            TriggerHistory(undo.take(undo.lastIndexOf(change)), redo + inverse)
        }
    }
}

internal fun DebugUiState.restoreTrigger(forward: Boolean): DebugUiState? {
    val change = triggerHistory.next(breakpoints, forward) ?: return null
    return copy(
        breakpoints =
            breakpoints.map { bp ->
                if (bp.triggerKey == change.source) bp.copy(dependsOn = change.to, activated = false) else bp
            },
        triggerHistory = triggerHistory.advance(change, forward),
    )
}
