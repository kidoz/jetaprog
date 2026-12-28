package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.viewmodel.TerminalState

internal data class AgentTerminal(
    val tab: Int,
    val navigationId: String,
    val agent: String,
)

internal fun TerminalState.agentTerminals(): List<AgentTerminal> =
    tabs.mapNotNull { tab ->
        if (tab.remote && tab.isRunning && tab.sshAgent != null) {
            AgentTerminal(tab.id, tab.navigationId, tab.sshAgent)
        } else {
            null
        }
    }

internal val RemoteChatState.canResumeOffline get() = status == ChatStatus.OFFLINE && canResume

internal data class DashboardSessions(
    val chats: Map<String, RemoteChatState?>,
    val terminals: Map<String, List<AgentTerminal>> = emptyMap(),
) {
    fun agentCount(copies: List<SavedWorkspace>): Int =
        copies.sumOf { copy ->
            val status = chats[copy.path]?.status
            val active = status != null && status != ChatStatus.LOADING && status != ChatStatus.OFFLINE
            terminals[copy.path].orEmpty().size + if (active) 1 else 0
        }
}

internal fun SavedWorkspace.checkout(path: String = resolved): SshEndpoint = target.copy(folder = path)

@Immutable
internal data class CoordinationState(
    val source: SavedWorkspace,
    val list: WorktreeList? = null,
    val selected: WorktreeEntry? = null,
    val status: GitStatus? = null,
    val drafts: Map<String, TaskAssignment>? = null,
    val result: TaskReview? = null,
    val retry: TaskRecord? = null,
    val keepText: Boolean = false,
    val templatesFor: TaskAssignment? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

internal sealed interface CoordinationIntent : DashboardIntent {
    data class Open(
        val target: SshEndpoint,
    ) : CoordinationIntent

    data object Refresh : CoordinationIntent

    data object Assign : CoordinationIntent

    data class Edit(
        val assignment: TaskAssignment,
    ) : CoordinationIntent

    data class Templates(
        val assignment: TaskAssignment?,
    ) : CoordinationIntent

    data class Remember(
        val enabled: Boolean,
    ) : CoordinationIntent

    data object Launch : CoordinationIntent

    data class Review(
        val path: String,
        val task: WorktreeTask,
    ) : CoordinationIntent

    data class CommittedDiff(
        val path: String,
    ) : CoordinationIntent

    data class Changes(
        val path: String,
    ) : CoordinationIntent

    data class Diff(
        val path: String,
        val staged: Boolean,
    ) : CoordinationIntent

    data object Back : CoordinationIntent
}

/** Read-only Git navigation. Leaving a screen invalidates any queued or in-flight reply. */
internal class WorktreeCoordination(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dashboard: MutableStateFlow<DashboardState>,
    private val launchTasks: (SavedWorkspace, List<SavedWorkspace>, List<TaskAssignment>) -> String?,
) {
    private var reading: Job? = null

    fun restore(
        record: TaskRecord,
        retryWith: RemoteChatState?,
    ) {
        val state = dashboard.value
        if (state.coordination != null || state.history == null || record.task.active) return
        val source =
            state.workspaces.singleOrNull { it.target == record.target && it.resolved == record.resolved } ?: return
        val initial = CoordinationState(source)
        read(initial) {
            val git = copies.git(source.target, source.resolved, GitRequest(GitAction.WORKTREES))
            val list = checkNotNull(git.worktrees)
            val row = list.active
            check(row.path == record.resolved && row.branch == record.task.branch) {
                "This checkout has changed. Open the original task branch first."
            }
            if (retryWith == null) {
                initial.review(list, row, record.task)
            } else {
                check(record.retryable && retryWith.acceptsTask()) { "Open an idle SSH chat before retrying." }
                check(row.taskProblem() == null) { row.taskProblem().orEmpty() }
                val draft = retryWith.assignment(source, row, record.retryText)
                initial.copy(list = list, retry = record, drafts = mapOf(row.path to draft))
            }
        }
    }

    private suspend fun CoordinationState.review(
        list: WorktreeList,
        row: WorktreeEntry,
        task: WorktreeTask,
    ): CoordinationState {
        val status = inspect(row, GitRequest(GitAction.STATUS))
        val result = TaskReview(task)
        val detail = if (row.head == task.base) null else inspect(row, result.query(row)).history?.detail
        return CoordinationState(source, list, row, status, result = result.copy(detail = detail))
    }

    fun dispatch(intent: CoordinationIntent) {
        val current = dashboard.value.coordination
        if (intent is CoordinationIntent.Open) {
            if (current != null) return
            val item = dashboard.value.workspaces.singleOrNull { it.target == intent.target } ?: return
            dashboard.update { it.copy(coordination = CoordinationState(item), error = null) }
            return
        }
        if (current == null) return
        if (intent == CoordinationIntent.Back) {
            reading?.cancel()
            val parent =
                when {
                    current.templatesFor != null -> current.copy(templatesFor = null)
                    current.drafts != null && current.retry != null -> null
                    current.drafts != null -> current.copy(drafts = null, keepText = false)
                    current.result?.diff != null -> current.copy(result = current.result.copy(diff = null))
                    current.status?.diff != null -> current.copy(status = current.status.copy(diff = null))
                    dashboard.value.history != null -> null
                    current.selected != null -> current.copy(selected = null, status = null, result = null)
                    else -> null
                }
            dashboard.update { it.copy(coordination = parent?.copy(busy = false, error = null), error = null) }
            return
        }
        if (current.busy) return
        when (intent) {
            is CoordinationIntent.Templates -> {
                if (current.drafts != null) {
                    dashboard.update { it.copy(coordination = current.copy(templatesFor = intent.assignment)) }
                }
            }

            is CoordinationIntent.Remember -> {
                if (current.drafts == null) return
                dashboard.update { it.copy(coordination = current.copy(keepText = intent.enabled)) }
            }

            CoordinationIntent.Assign -> {
                if (current.list == null || current.selected != null || current.drafts != null) return
                dashboard.update { it.copy(coordination = current.copy(drafts = emptyMap(), error = null)) }
            }

            is CoordinationIntent.Edit -> {
                val drafts = current.drafts ?: return
                val entry = intent.assignment
                val path = entry.row.path
                if (current.list?.entries?.contains(entry.row) != true) return
                val next = if (entry.prompt.isEmpty()) drafts - path else drafts + (path to entry)
                dashboard.update { it.copy(coordination = current.copy(drafts = next, error = null)) }
            }

            CoordinationIntent.Launch -> {
                val drafts = current.drafts ?: return
                val tasks = drafts.values.filter { it.prompt.isNotBlank() }.map { it.copy(keepText = current.keepText) }
                if (current.retry != null && tasks.any { it.copy != current.source }) return
                if (current.templatesFor != null ||
                    tasks.any { it.keepText && it.prompt.length > TASK_TEXT_LIMIT }
                ) {
                    return
                }
                val copies = dashboard.value.workspaces
                if (tasks.isEmpty() ||
                    tasks.any { it.copy !in copies || it.copy.checkout() != current.source.checkout(it.row.path) }
                ) {
                    return
                }
                val error = launchTasks(current.source, copies, tasks)
                dashboard.update {
                    val next =
                        if (error != null) {
                            current.copy(error = error)
                        } else {
                            current.copy(drafts = null, retry = null, keepText = false, error = null)
                        }
                    it.copy(coordination = next)
                }
            }

            is CoordinationIntent.Review -> {
                val task = intent.task
                if (task.active || current.list?.entries?.none { it.path == intent.path } != false) return
                read(current) {
                    val source = current.source
                    val git = copies.git(source.target, source.resolved, GitRequest(GitAction.WORKTREES))
                    val list = checkNotNull(git.worktrees)
                    val row = list.entries.singleOrNull { it.path == intent.path }
                    check(row != null && row.available && row.branch == task.branch) {
                        "Task branch changed. Refresh worktrees and check the original branch."
                    }
                    current.review(list, row, task)
                }
            }

            is CoordinationIntent.CommittedDiff -> {
                val result = current.result ?: return
                val row = current.selected ?: return
                if (result.detail?.files?.none { it.path == intent.path } != false) return
                read(current) {
                    val diff = current.inspect(row, result.query(row, intent.path)).history?.comparison
                    current.copy(result = result.copy(diff = checkNotNull(diff)))
                }
            }

            CoordinationIntent.Refresh -> {
                read(current.copy(status = null, selected = null)) {
                    val source = current.source
                    val git = copies.git(source.target, source.resolved, GitRequest(GitAction.WORKTREES))
                    val list = checkNotNull(git.worktrees)
                    check(list.current == source.resolved)
                    CoordinationState(source, list)
                }
            }

            is CoordinationIntent.Changes -> {
                val row = current.list?.entries?.singleOrNull { it.path == intent.path && it.available } ?: return
                read(current.copy(selected = row, status = null)) {
                    current.copy(selected = row, status = current.inspect(row, GitRequest(GitAction.STATUS)))
                }
            }

            is CoordinationIntent.Diff -> {
                val row = current.selected ?: return
                val status = current.status ?: return
                if (status.diff != null ||
                    status.entries.none { it.path == intent.path && it.reviewable(intent.staged) }
                ) {
                    return
                }
                read(current) {
                    val request = GitRequest(GitAction.REVIEW, intent.path, intent.staged)
                    current.copy(status = current.inspect(row, request))
                }
            }
        }
    }

    private suspend fun CoordinationState.inspect(
        row: WorktreeEntry,
        request: GitRequest,
    ): GitStatus {
        val fresh = copies.git(source.target, source.resolved, GitRequest(GitAction.WORKTREES)).worktrees
        check(
            fresh?.entries?.any {
                it.path == row.path && it.available && it.head == row.head && it.ref == row.ref
            } == true,
        ) { "Worktree changed. Go back and refresh worktrees." }
        val target = source.checkout(row.path)
        val result = copies.git(target, row.path, request)
        check(result.branch == row.branch.ifEmpty { "(detached)" } && result.head == row.head) {
            "Worktree changed. Go back and refresh worktrees."
        }
        return result
    }

    private fun read(
        before: CoordinationState,
        fetch: suspend () -> CoordinationState,
    ) {
        val waiting = before.copy(busy = true, error = null)
        dashboard.update { it.copy(coordination = waiting) }
        reading =
            scope.launch {
                val result =
                    try {
                        fetch().copy(error = null)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val message =
                            (failure as? IllegalStateException)?.message
                                ?: "Unable to read worktree. Check Git and SSH."
                        before.copy(error = message)
                    }
                dashboard.update { if (it.coordination === waiting) it.copy(coordination = result) else it }
            }
    }
}
