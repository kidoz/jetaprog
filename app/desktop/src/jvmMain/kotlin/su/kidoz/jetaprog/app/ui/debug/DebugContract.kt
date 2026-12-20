package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.dap.service.DebugOutput
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter

/** High-level status of the debug session, as presented by the UI. */
public enum class DebugStatus {
    /** No session, or the session terminated. */
    TERMINATED,

    /** The debuggee is running. */
    RUNNING,

    /** The debuggee is paused at a breakpoint or step. */
    PAUSED,
}

/** The presentation kind of a variable value, driving its icon and color. */
public enum class VarKind {
    /** An object/reference value. */
    OBJECT,

    /** An array/collection value. */
    ARRAY,

    /** A string value. */
    STRING,

    /** A numeric value. */
    NUMBER,

    /** Any other primitive value. */
    PRIMITIVE,
}

/** A thread shown in the thread selector. */
@Immutable
public data class ThreadView(
    /** DAP thread id. */
    val id: Int,
    /** Display name. */
    val name: String,
)

/** A stack frame in the call-stack list. */
@Immutable
public data class FrameView(
    /** DAP frame id. */
    val id: Int,
    /** Method/function display name. */
    val method: String,
    /** `Class:line` location label. */
    val location: String,
    /** Whether this is the current (top/selected) frame. */
    val isCurrent: Boolean,
    /** Source to reveal when the frame is chosen. */
    val source: SourceLocation? = null,
)

/** A node in the variables/watches tree. */
@Immutable
public data class VarView(
    /** DAP variablesReference for lazy children (0 if not expandable). */
    val reference: Int,
    /** Variable name. */
    val name: String,
    /** Rendered value. */
    val value: String,
    /** Nesting depth. */
    val depth: Int,
    /** Whether children can be fetched. */
    val expandable: Boolean,
    /** Whether currently expanded. */
    val expanded: Boolean,
    /** Presentation kind. */
    val kind: VarKind,
    /** Whether the adapter is still loading children. */
    val loading: Boolean = false,
    /** A failed expansion can be retried from this row. */
    val failure: String? = null,
    /** Adapter-provided expression for watching this row, when available. */
    val evaluateName: String? = null,
)

/** Evaluation state of a saved expression in the current frame. */
public enum class WatchEvaluation {
    /** No evaluation requested in this frame. */
    IDLE,

    /** Queued or waiting for the debug adapter. */
    PENDING,

    /** A value or error is available. */
    COMPLETE,
}

/** A watch expression and its evaluated value. */
@Immutable
public data class WatchView(
    /** Stable id (the expression). */
    val id: String,
    /** The watch expression. */
    val expr: String,
    /** The evaluated value or error text. */
    val value: String,
    /** Whether [value] is an error. */
    val error: Boolean,
    /** Expandable result and visible descendants for this frame only. */
    val variables: List<VarView> = emptyList(),
    /** Whether to evaluate this expression automatically in the selected frame. */
    val enabled: Boolean = true,
    /** Transient evaluation state, independent of automatic evaluation. */
    val evaluation: WatchEvaluation = WatchEvaluation.IDLE,
)

/** A user breakpoint shown in the Breakpoints panel and editor gutter. */
@Immutable
public data class BreakpointView(
    /** Absolute file path. */
    val file: String,
    /** 1-based line number. */
    val line: Int,
    /** Whether the breakpoint is enabled. */
    val enabled: Boolean,
    /** Whether the adapter verified the breakpoint. */
    val verified: Boolean,
    /** Optional condition expression. */
    val condition: String?,
    /** Adapter explanation when this breakpoint has not been verified. */
    val message: String? = null,
    /** Template printed instead of stopping. Null denotes a regular breakpoint. */
    val logMessage: String? = null,
    /** Unique identity of this temporary stop, or null for a persistent marker. */
    val temporaryId: String? = null,
    /** Positive visit number to stop on. Null allows every hit. */
    val hitCount: Int? = null,
    /** Project-local group name. Null means this marker is ungrouped. */
    val group: String? = null,
    /** Persistent identity assigned when the marker first participates in a dependency. */
    val triggerKey: String? = null,
    /** Identity of the required trigger, independent of file and line changes. */
    val dependsOn: String? = null,
    /** Whether the trigger has fired in the current debug session. */
    val activated: Boolean = false,
) {
    /** Whether a breakpoint hit will remove this marker. */
    val temporary: Boolean get() = temporaryId != null

    internal val isPlain: Boolean get() =
        condition == null && logMessage == null && !temporary && hitCount == null &&
            group == null && dependsOn == null

    internal fun isTrigger(markers: List<BreakpointView>): Boolean =
        triggerKey != null && markers.any { it.dependsOn == triggerKey }

    internal val location: SourceLocation get() = SourceLocation(file, line)

    internal fun dependents(markers: List<BreakpointView>): List<BreakpointView> =
        if (triggerKey == null) emptyList() else markers.filter { it.dependsOn == triggerKey }

    internal fun trigger(markers: List<BreakpointView>): BreakpointView? =
        dependsOn?.let { key -> markers.singleOrNull { it.triggerKey == key } }

    // Only permanent stops with a complete chain can trigger another marker.
    internal fun triggerOptions(markers: List<BreakpointView>): List<BreakpointView> {
        val byKey = markers.filter { it.triggerKey != null }.associateBy { it.triggerKey }
        return markers.filter { acceptsTrigger(it, byKey) }
    }

    internal fun acceptsTrigger(
        candidate: BreakpointView,
        byKey: Map<String?, BreakpointView>,
    ): Boolean {
        var current = candidate
        val visited = mutableSetOf(id)
        while (visited.add(current.id) && current.logMessage == null && !current.temporary) {
            val key = current.dependsOn ?: return true
            current = byKey[key] ?: return false
        }
        return false
    }

    /** Stable id. */
    val id: String get() = "$file:$line"

    /** `File.kt:line` display label. */
    val where: String get() = "${file.substringAfterLast('/').substringAfterLast('\\')}:$line"
}

/** A transient expression and its adapter response, scoped to one paused frame. */
@Immutable
public data class QuickEvaluation(
    /** Expression initially selected or most recently submitted. */
    val expression: String,
    /** Whether the adapter is still evaluating. */
    val loading: Boolean = false,
    /** Full formatted result, including empty strings. */
    val result: String? = null,
    /** Runtime type when supplied by the adapter. */
    val type: String? = null,
    /** Adapter error, shown without changing the execution status. */
    val error: String? = null,
    /** Expandable result and its visible descendants. Scalar results use [result] directly. */
    val variables: List<VarView> = emptyList(),
)

/** A source location, used to drive the editor's current-line decoration. */
@Immutable
public data class SourceLocation(
    /** Absolute file path. */
    val path: String,
    /** 1-based line number. */
    val line: Int,
)

/**
 * Immutable state of the debugger.
 *
 * @property status The session status.
 * @property threads All debuggee threads.
 * @property selectedThreadId The focused thread, if any.
 * @property frames The selected thread's call stack.
 * @property selectedFrameId The selected frame, if any.
 * @property variables The (lazy, flattened) variable tree for the selected frame.
 * @property watches Watch expressions and their values.
 * @property breakpoints Project markers, including temporary stops kept only in memory.
 * @property stoppedAt The current execution location while paused.
 * @property variableValues Top-level locals (name → value) for inline editor hints.
 * @property showInlineValues Whether inline value hints are enabled.
 * @property hasSession Whether a debug session currently exists.
 */
@Immutable
public data class DebugUiState(
    val status: DebugStatus = DebugStatus.TERMINATED,
    val threads: List<ThreadView> = emptyList(),
    val selectedThreadId: Int? = null,
    val frames: List<FrameView> = emptyList(),
    val selectedFrameId: Int? = null,
    val variables: List<VarView> = emptyList(),
    val watches: List<WatchView> = emptyList(),
    val breakpoints: List<BreakpointView> = emptyList(),
    val stoppedAt: SourceLocation? = null,
    /** Session-only destination, cleared on the next stop. */
    val cursorTarget: SourceLocation? = null,
    val variableValues: Map<String, String> = emptyMap(),
    val showInlineValues: Boolean = true,
    val hasSession: Boolean = false,
    val breakpointsMuted: Boolean = false,
    /** Transient execution command waiting for the adapter. */
    val pendingCommand: String? = null,
    /** Failed execution command or frame request. */
    val commandError: String? = null,
    /** .NET exception stops saved for this project. */
    val dotNetExceptions: Set<DotNetExceptionFilter> = emptySet(),
    /** Whether the active adapter is debugging a .NET program. */
    val dotNetSession: Boolean = false,
    /** Exception description supplied by the adapter while paused. */
    val pausedException: String? = null,
    /** Adapter error evaluating a condition at the current stop. */
    val conditionError: String? = null,
    /** Failure configuring the selected exception filters. */
    val exceptionError: String? = null,
    /** Types of the current frame's locals for passive inspection. */
    val variableTypes: Map<String, String> = emptyMap(),
    /** Open Quick Evaluate dialog, or null when closed. */
    val quickEvaluation: QuickEvaluation? = null,
    /** Unpinned expressions for this debug session, most recent first. */
    val evaluationHistory: List<String> = emptyList(),
    /** Expressions pinned above recent history in the chosen order for this session. */
    val pinnedEvaluationHistory: List<String> = emptyList(),
    /** Recent output from the current or most recently finished debug session. */
    val console: List<DebugOutput> = emptyList(),
    /** Project-local undo and redo for trigger links, independent of editor history. */
    val triggerHistory: TriggerHistory = TriggerHistory(),
    /** Named searches shared between breakpoint views in the current project. */
    val breakpointFilters: Map<String, BreakpointFilter> = emptyMap(),
    /** Favorite preset names in the project’s preferred shortcut order. */
    val favoriteBreakpointFilters: List<String> = emptyList(),
) {
    /** Whether the adapter has a paused frame for on-demand watch evaluation. */
    public val canRefreshWatches: Boolean
        get() = status == DebugStatus.PAUSED && selectedFrameId != null && pendingCommand == null

    /** True when a .NET frame is selected and ready for an explicit evaluation. */
    public val canEvaluate: Boolean
        get() = dotNetSession && canRefreshWatches
}

/** User intents for the debugger. */
public sealed interface DebugIntent {
    /** Resume to this one-based source line or until an earlier stop. */
    public data class RunToCursor(
        val file: String,
        val line: Int,
    ) : DebugIntent

    /** Resume execution. */
    public data object Resume : DebugIntent

    /** Pause execution. */
    public data object Pause : DebugIntent

    /** Stop the session. */
    public data object Stop : DebugIntent

    /** Step over the current line. */
    public data object StepOver : DebugIntent

    /** Step into the call. */
    public data object StepInto : DebugIntent

    /** Step out of the current function. */
    public data object StepOut : DebugIntent

    /** Focus a thread. */
    public data class SelectThread(
        val threadId: Int,
    ) : DebugIntent

    /** Select a stack frame. */
    public data class SelectFrame(
        val frameId: Int,
    ) : DebugIntent

    /** Expand/collapse a variable node (lazily fetching children). */
    public data class ToggleVariable(
        val reference: Int,
    ) : DebugIntent

    /** Open Quick Evaluate without executing the selected source. */
    public data class OpenQuickEvaluate(
        val expression: String = "",
    ) : DebugIntent

    /** Evaluate an expression once in the current frame. */
    public data class EvaluateExpression(
        val expression: String,
    ) : DebugIntent

    /** Expand or collapse a row in the current Quick Evaluate result. */
    public data class ToggleEvaluationVariable(
        val reference: Int,
    ) : DebugIntent

    /** Move an existing expression between pinned and recent history without evaluating it. */
    public data class SetEvaluationHistoryPinned(
        val expression: String,
        val pinned: Boolean,
    ) : DebugIntent

    /** Swap two pins if [earlier] still precedes [later], leaving hidden entries in place. */
    public data class SwapPinnedEvaluations(
        val earlier: String,
        val later: String,
    ) : DebugIntent

    /** Move [expression] to the position of [target] within the displayed order of [visiblePins]. */
    public data class MovePinnedEvaluation(
        val expression: String,
        val target: String,
        val visiblePins: List<String>,
    ) : DebugIntent

    /** Remove one exact expression from session history without changing the open evaluation. */
    public data class RemoveEvaluationHistoryEntry(
        val expression: String,
    ) : DebugIntent

    /** Forget recent expressions while keeping pins and the current evaluation intact. */
    public data object ClearUnpinnedEvaluationHistory : DebugIntent

    /** Forget all expressions, including pins, without changing the current evaluation. */
    public data object ClearEvaluationHistory : DebugIntent

    /** Close Quick Evaluate and discard any pending reply. */
    public data object CloseQuickEvaluate : DebugIntent

    /** Save the adapter expression for [variable]. Only an [enabled] watch reuses the current value. */
    public data class AddVariableWatch(
        val variable: VarView,
        val enabled: Boolean = true,
    ) : DebugIntent

    /** Save [expr] with automatic evaluation controlled by [enabled] from the first frame. */
    public data class AddWatch(
        val expr: String,
        val enabled: Boolean = true,
    ) : DebugIntent

    /** Replace a saved expression in place, keeping the order of the other watches. */
    public data class EditWatch(
        val id: String,
        val expr: String,
    ) : DebugIntent

    /** Expand or collapse one result within a saved watch. */
    public data class ToggleWatchVariable(
        val id: String,
        val reference: Int,
    ) : DebugIntent

    /** Move a watch to the current position of another saved expression, including its whole subtree. */
    public data class MoveWatch(
        val id: String,
        val targetId: String,
    ) : DebugIntent

    /** Evaluate one saved expression in the current frame without changing its preferences. */
    public data class RefreshWatch(
        val id: String,
    ) : DebugIntent

    /** Enable or disable automatic evaluation of one saved expression. */
    public data class SetWatchEnabled(
        val id: String,
        val enabled: Boolean,
    ) : DebugIntent

    /** Remove a watch expression. */
    public data class RemoveWatch(
        val id: String,
    ) : DebugIntent

    /** Toggle a breakpoint at a file/line. */
    public data class ToggleBreakpoint(
        val file: String,
        val line: Int,
    ) : DebugIntent

    /** Activate the editor marker, preserving disabled breakpoints and saved conditions. */
    public data class ToggleLineBreakpoint(
        val file: String,
        val line: Int,
    ) : DebugIntent

    /** Remove an existing marker even if it is disabled or conditional. */
    public data class RemoveBreakpoint(
        val id: String,
    ) : DebugIntent

    /** Create a named search or replace the exact preset the user reviewed. */
    public data class SaveBreakpointFilter(
        val name: String,
        val filter: BreakpointFilter,
        val previous: BreakpointFilter? = null,
    ) : DebugIntent

    /** Rename the reviewed preset and keep its place among favorites. */
    public data class RenameBreakpointFilter(
        val name: String,
        val newName: String,
        val previous: BreakpointFilter,
    ) : DebugIntent

    /** Add a preset to the end of the favorites or remove its star. */
    public data class SetBreakpointFilterFavorite(
        val name: String,
        val favorite: Boolean,
        val previous: BreakpointFilter,
    ) : DebugIntent

    /** Move [name] to [target]'s slot if the displayed [favorites] still match the project. */
    public data class MoveBreakpointFilterFavorite(
        val name: String,
        val target: String,
        val favorites: List<String>,
    ) : DebugIntent

    /** Remove a preset only if it still matches the confirmation. */
    public data class RemoveBreakpointFilter(
        val name: String,
        val previous: BreakpointFilter,
    ) : DebugIntent

    /** Reverse the most recent applicable trigger change without reverting other properties. */
    public data object UndoTrigger : DebugIntent

    /** Reapply a reversed trigger change. */
    public data object RedoTrigger : DebugIntent

    /** Save one gutter draft. An edit cannot recreate a marker removed while the popup was open. */
    public data class SetBreakpointProperties(
        val file: String,
        val line: Int,
        val enabled: Boolean,
        val temporary: Boolean,
        val condition: String?,
        val hitCount: Int?,
        val create: Boolean,
        /** A blank or absent name leaves the marker ungrouped. */
        val group: String? = null,
        /** Current source location of the chosen trigger. Null means immediate activation. */
        val triggerId: String? = null,
    ) : DebugIntent

    /** Set the visit number on a line breakpoint. Null clears an existing count. */
    public data class SetBreakpointHitCount(
        val file: String,
        val line: Int,
        val hitCount: Int?,
    ) : DebugIntent

    /** Add a temporary stop or change an existing breakpoint's lifetime. */
    public data class SetTemporaryBreakpoint(
        val file: String,
        val line: Int,
        val temporary: Boolean,
    ) : DebugIntent

    /** Add or edit a non-stopping logpoint. Blank messages are ignored. */
    public data class SetLogpoint(
        val file: String,
        val line: Int,
        val message: String,
    ) : DebugIntent

    /** Create or edit a C# line breakpoint without changing other project settings. */
    public data class SetBreakpointCondition(
        val file: String,
        val line: Int,
        val condition: String,
    ) : DebugIntent

    /** Enable or disable all current members of a named group without changing the global mute setting. */
    public data class SetBreakpointGroupEnabled(
        val group: String,
        val enabled: Boolean,
        /** Limit the change to the matching rows when the panel is filtered. */
        val ids: Set<String>? = null,
    ) : DebugIntent

    /** Apply the edited markers, group removals and exception filters together. */
    public data class ApplyBreakpoints(
        val lines: List<BreakpointView>,
        val exceptions: Set<DotNetExceptionFilter>,
        /** Only the members selected for removal when the user edited the dialog. */
        val removedIds: Set<String> = emptySet(),
    ) : DebugIntent

    /** Enable/disable a breakpoint. */
    public data class SetBreakpointEnabled(
        val id: String,
        val enabled: Boolean,
    ) : DebugIntent

    /** Toggle the inline-values editor decoration. */
    public data object ToggleInlineValues : DebugIntent

    /**
     * Mute or unmute all breakpoints. While muted, every breakpoint is
     * disabled in the debug session and new sessions skip enabled ones.
     */
    public data class SetBreakpointsMuted(
        val muted: Boolean,
    ) : DebugIntent
}

private const val PREVIEW_LIMIT = 160

/** Bound text shaping on every step, preserving the original value for inspection. */
internal fun String.debugPreview(): String {
    val end =
        when {
            length <= PREVIEW_LIMIT -> length
            this[PREVIEW_LIMIT - 1].isHighSurrogate() -> PREVIEW_LIMIT - 1
            else -> PREVIEW_LIMIT
        }
    val line = take(end).replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
    return if (end < length) "$line…" else line
}
