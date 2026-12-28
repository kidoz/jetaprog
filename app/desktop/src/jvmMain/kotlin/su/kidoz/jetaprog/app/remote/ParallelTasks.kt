package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import java.util.UUID

@Serializable
internal enum class TaskPhase(
    val label: String,
) {
    QUEUED("Queued"),
    RUNNING("Running"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
}

@Immutable
@Serializable
internal data class WorktreeTask(
    val branch: String,
    val base: String,
    val phase: TaskPhase = TaskPhase.QUEUED,
    val reason: String? = null,
    val id: String = UUID.randomUUID().toString(),
    val queuedAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
) {
    val active get() = phase == TaskPhase.QUEUED || phase == TaskPhase.RUNNING
}

internal data class TaskReview(
    val task: WorktreeTask,
    val detail: HistoryDetail? = null,
    val diff: HistoryDiff? = null,
) {
    fun query(
        row: WorktreeEntry,
        file: String = "",
    ) = GitRequest(
        GitAction.HISTORY,
        history = HistoryQuery(anchor = row.head, revision = row.head, base = task.base, file = file),
    )
}

internal data class TaskAssignment(
    val copy: SavedWorkspace,
    val row: WorktreeEntry,
    val prompt: String,
    val adapter: String,
    private val mode: String,
    private val chatKey: UUID?,
    val keepText: Boolean = false,
) {
    fun matches(chat: RemoteChatState): Boolean =
        chat.adapter == adapter && chat.taskMode == mode && chat.chatKey == chatKey
}

internal fun RemoteChatState.assignment(
    copy: SavedWorkspace,
    row: WorktreeEntry,
    prompt: String,
) = TaskAssignment(copy, row, prompt, adapter, taskMode, chatKey)

internal val RemoteChatState.taskMode get() =
    when {
        status == ChatStatus.READY -> "Use connected chat"
        canResume -> "Resume chat"
        else -> "Start chat"
    }

internal fun RemoteChatState.acceptsTask(): Boolean =
    status in setOf(ChatStatus.READY, ChatStatus.OFFLINE) && task?.active != true &&
        adapter.isNotBlank() && draft.isEmpty() && approval == null

internal fun WorktreeEntry.taskProblem(): String? =
    when {
        !available -> "Worktree unavailable"
        locked -> "Worktree locked"
        ref.isEmpty() || !gitObject.matches(head) -> "Choose a committed branch"
        changes != 0 -> "Commit or stash changes first"
        else -> null
    }

internal fun DashboardSessions.taskProblem(
    row: WorktreeEntry,
    copies: List<SavedWorkspace>,
): String? {
    row.taskProblem()?.let { return it }
    val open = copies.filter { it.path in chats }
    if (open.size > 1) return "Close duplicate copies of this checkout"
    val copy = open.singleOrNull() ?: return "Open a local copy first"
    if (!copy.available) return "Local copy missing"
    if (copies.any { it.pending > 0 }) return "Resolve pending sync first"
    if (terminals[copy.path].orEmpty().isNotEmpty()) return "An agent terminal is running"
    val chat = chats[copy.path] ?: return "Loading chat…"
    if (chat.draft.isNotEmpty()) return "Finish the chat draft first"
    if (!chat.acceptsTask()) return "Chat unavailable or busy"
    return null
}

/** Resolve every destination before reserving any chats. All reservations happen on the UI thread. */
internal fun launchWorktreeTasks(
    assignments: List<TaskAssignment>,
    resolve: (SavedWorkspace) -> RemoteChat?,
    reporter: TaskReporter? = null,
    verify: suspend (TaskAssignment) -> Boolean,
): String? {
    if (assignments.isEmpty() || assignments.distinctBy { it.copy.checkout() }.size != assignments.size) {
        return "Choose separate worktrees for each task."
    }
    val jobs =
        assignments.map { entry ->
            val chat = resolve(entry.copy) ?: return "A project or agent changed. Check the open worktrees."
            val state = chat.state.value
            if (entry.prompt.isBlank() || entry.row.taskProblem() != null || entry.row.path != entry.copy.resolved ||
                chat.target != entry.copy.target || !state.acceptsTask() ||
                !entry.matches(state)
            ) {
                return "A chat or worktree changed. Check your assignments."
            }
            chat to entry
        }
    val permits = Semaphore(3)
    for ((chat, entry) in jobs) {
        chat.enqueue(entry, permits, reporter) { verify(entry) && resolve(entry.copy) === chat }
    }
    return null
}

internal fun ProjectWindow.launchBatch(
    source: SavedWorkspace,
    workspaces: List<SavedWorkspace>,
    assignments: List<TaskAssignment>,
): String? {
    val copies = app.remoteCopies

    fun resolve(copy: SavedWorkspace): RemoteChat? {
        val aliases = workspaces.filter { it.checkout() == copy.checkout() }.map { it.path }
        val project =
            workspaceWindows.mapNotNull { it.app.session.value }.singleOrNull { it.projectPath in aliases }
                ?: return null
        if (project.projectPath != copy.path ||
            project.currentTerminal
                ?.state
                ?.value
                ?.agentTerminals()
                ?.isNotEmpty() == true
        ) {
            return null
        }
        return project.currentRemoteChat.value
    }
    return launchWorktreeTasks(assignments, ::resolve, TaskReporter(taskJournal, app.notificationCenter)) { entry ->
        copies.verifyTask(source, entry)
    }
}

internal suspend fun RemoteCopies.verifyTask(
    source: SavedWorkspace,
    entry: TaskAssignment,
): Boolean {
    val target = entry.copy.checkout()
    if (source.checkout(entry.row.path) != target) return false
    val known = overview().filter { it.checkout() == target }
    if (known.none { it.target == entry.copy.target && it.available } || known.any { it.pending != 0 }) return false
    val fresh = git(source.target, source.resolved, GitRequest(GitAction.WORKTREES)).worktrees
    val row = fresh?.entries?.singleOrNull { it.path == entry.row.path } ?: return false
    if (row.taskProblem() != null || row.ref != entry.row.ref || row.head != entry.row.head) return false
    val status = git(entry.copy.target, row.path, GitRequest(GitAction.STATUS))
    return status.head == row.head && status.branch == row.branch && status.entries.isEmpty() &&
        status.skipped == 0 && status.pendingReplay == null
}
