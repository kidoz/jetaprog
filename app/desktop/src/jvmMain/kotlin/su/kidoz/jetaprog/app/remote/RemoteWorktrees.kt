package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

private const val MAX_WORKTREES = 64
private const val MAX_BRANCHES = 5000

internal val GitAction.isWorktree get() =
    this == GitAction.WORKTREES || this == GitAction.ADD_WORKTREE || this == GitAction.REMOVE_WORKTREE

private fun String.validWorktreePath(): Boolean =
    startsWith('/') && drop(1).split('/').all { it.isNotEmpty() && it != "." && it != ".." } && none(Char::isISOControl)

@Serializable
internal data class WorktreeChange(
    val path: String,
    val branch: String,
    val start: String,
    val token: String,
) {
    fun valid(): Boolean =
        path.validWorktreePath() && "refs/heads/$branch".localRef() && gitObject.matches(start) &&
            gitToken.matches(token)
}

@Serializable
internal data class WorktreeEntry(
    val path: String,
    val head: String,
    val ref: String,
    val main: Boolean,
    val locked: Boolean,
    val prunable: Boolean,
    val available: Boolean,
    val changes: Int,
    val ignored: Boolean,
    val blocked: String,
) {
    val branch get() = ref.removePrefix("refs/heads/")
    val label get() = branch.ifEmpty { "Detached HEAD" }

    fun removable(current: String): Boolean =
        available && !main && !locked && !prunable && !ignored && changes == 0 && blocked.isEmpty() &&
            path != current && ref.localRef() && gitObject.matches(head)
}

@Serializable
internal data class WorktreeList(
    val current: String,
    val entries: List<WorktreeEntry>,
    val branches: Map<String, String>,
    val token: String,
    val action: GitAction,
) {
    val primary get() = entries.first()
    val active get() = entries.single { it.path == current }

    fun validate(
        request: GitRequest,
        branch: String,
        head: String,
    ) {
        check(action == request.action && gitToken.matches(token))
        check(entries.size in 1..MAX_WORKTREES && entries.distinctBy { it.path }.size == entries.size)
        check(primary.main && entries.count { it.main } == 1 && entries.any { it.path == current })
        check(active.available && active.head == head)
        check(if (active.ref.isEmpty()) branch == "(detached)" else active.ref == "refs/heads/$branch")
        check(branches.size <= MAX_BRANCHES)
        branches.forEach { (name, oid) -> check("refs/heads/$name".localRef() && gitObject.matches(oid)) }
        entries.forEach {
            check(it.path.validWorktreePath() && it.changes >= 0 && it.blocked.none(Char::isISOControl))
            check(it.ref.isEmpty() || it.ref.localRef())
            check(!it.prunable || !it.available)
            check(gitObject.matches(it.head) || it.head == "(initial)" || (!it.available && it.head.isEmpty()))
            if (it.available && it.ref.isNotEmpty() && it.head != "(initial)") check(branches[it.branch] == it.head)
        }
        val change = request.worktree ?: return
        val row = entries.find { it.path == change.path }
        check(change.path != current && branches[change.branch] == change.start)
        if (action == GitAction.ADD_WORKTREE) {
            check(row != null && !row.main && row.available && row.head == change.start && row.branch == change.branch)
        } else {
            check(action == GitAction.REMOVE_WORKTREE && row == null)
        }
    }
}

@Immutable
internal data class WorktreeState(
    val list: WorktreeList,
    val watching: Boolean = false,
    val creating: Boolean = false,
    val folder: String = "",
    val branch: String = "",
    val review: WorktreeChange? = null,
) {
    val canCreate get() = list.primary.available && list.entries.size < MAX_WORKTREES
    val title get() =
        when {
            review != null && !creating -> "Remove worktree"
            review != null -> "Review worktree"
            creating -> "New worktree"
            else -> "Git worktrees"
        }
    val backLabel get() =
        when {
            creating && review != null -> "Back to setup"
            creating || review != null -> "Back to worktrees"
            else -> "Back to Git"
        }
    val parent get() = list.primary.path.substringBeforeLast('/') + "/"
    val destination get() = parent + folder
    val existing get() = list.branches[branch]
    val problem get() =
        when {
            !allowedSegment(folder) || folder.isBlank() -> "Enter one folder name beside the main worktree."
            list.entries.any { it.path == destination } -> "This worktree already exists."
            !"refs/heads/$branch".localRef() -> "Enter a valid local branch name."
            list.entries.any { it.branch == branch } -> "This branch is already checked out."
            existing == null && !gitObject.matches(list.active.head) -> "Commit first or reuse a branch."
            else -> null
        }
}

internal sealed interface WorktreeIntent : GitIntent {
    data object Open : WorktreeIntent

    data object Refresh : WorktreeIntent

    data class Watch(
        val enabled: Boolean,
    ) : WorktreeIntent

    data object Tick : WorktreeIntent

    data object New : WorktreeIntent

    data class Folder(
        val text: String,
    ) : WorktreeIntent

    data class Branch(
        val text: String,
    ) : WorktreeIntent

    data object Review : WorktreeIntent

    data class Remove(
        val path: String,
    ) : WorktreeIntent

    data class Switch(
        val path: String,
    ) : WorktreeIntent

    data object Confirm : WorktreeIntent
}

internal class RemoteWorktrees(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val remote: StateFlow<RemoteState>,
    private val inUse: (File) -> Boolean,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    private var polling: Job? = null

    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val resolved = before.resolved ?: return
        val git = before.git ?: return
        if (git.status?.diff != null || git.log != null || git.integration != null || git.branches != null ||
            git.commit != null || git.conflict != null || git.sync != null || git.stash != null || git.applying ||
            git.branchAction != null
        ) {
            return
        }
        val state = git.worktrees
        if (intent == WorktreeIntent.Tick) {
            if (state != null && state.watching && state.review == null && !state.creating) poll(before, target, state)
            return
        }
        polling?.cancel()
        val clean = before.copy(error = null, message = null)

        fun show(next: WorktreeState?) = publish(clean.copy(git = git.copy(worktrees = next)))
        if (state == null) {
            if (intent == WorktreeIntent.Open) refresh(clean, target, resolved, false)
            return
        }
        if (intent == ExplorerIntent.Back) {
            when {
                state.review != null && state.creating -> show(state.copy(review = null))
                state.creating || state.review != null -> show(WorktreeState(state.list, state.watching))
                else -> show(null)
            }
            return
        }
        if (state.review != null) {
            if (intent == WorktreeIntent.Confirm) apply(clean, target, state, state.review)
            return
        }
        if (state.creating) {
            when {
                intent is WorktreeIntent.Folder -> {
                    show(state.copy(folder = intent.text))
                }

                intent is WorktreeIntent.Branch -> {
                    show(state.copy(branch = intent.text))
                }

                intent == WorktreeIntent.Review && state.problem == null -> {
                    val change =
                        WorktreeChange(
                            state.destination,
                            state.branch,
                            state.existing ?: state.list.active.head,
                            state.list.token,
                        )
                    show(state.copy(review = change))
                }
            }
            return
        }
        when (intent) {
            WorktreeIntent.Refresh -> {
                refresh(clean, target, resolved, state.watching)
            }

            is WorktreeIntent.Watch -> {
                show(state.copy(watching = intent.enabled))
            }

            WorktreeIntent.New -> {
                if (state.canCreate) {
                    show(state.copy(creating = true))
                }
            }

            is WorktreeIntent.Remove -> {
                val row = state.list.entries.find { it.path == intent.path } ?: return
                if (row.removable(resolved)) {
                    show(
                        state.copy(review = WorktreeChange(row.path, row.branch, row.head, state.list.token)),
                    )
                }
            }

            is WorktreeIntent.Switch -> {
                val row = state.list.entries.find { it.path == intent.path } ?: return
                if (row.available && row.path != resolved) switch(clean, target, state, row)
            }

            else -> {
                return
            }
        }
    }

    private suspend fun read(
        target: SshEndpoint,
        root: String,
    ): WorktreeList = checkNotNull(copies.git(target, root, GitRequest(GitAction.WORKTREES)).worktrees)

    private fun refresh(
        before: ExplorerState,
        target: SshEndpoint,
        root: String,
        watching: Boolean,
    ) {
        request(before, "Reading Git worktrees…") {
            val list = read(target, root)
            before.copy(git = RemoteGitState(worktrees = WorktreeState(list, watching)))
        }
    }

    private fun poll(
        before: ExplorerState,
        target: SshEndpoint,
        state: WorktreeState,
    ) {
        if (polling?.isActive == true) return
        polling =
            scope.launch {
                val result =
                    try {
                        val updated = read(target, state.list.current)
                        before.copy(git = RemoteGitState(worktrees = state.copy(list = updated)))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        before.copy(
                            error = "Monitoring paused. Refresh Worktrees to check the host.",
                            git = RemoteGitState(worktrees = state.copy(watching = false)),
                        )
                    }
                ensureActive()
                if (remote.value.explorer === before && remote.value.target == target) publish(result)
            }
    }

    private fun switch(
        before: ExplorerState,
        target: SshEndpoint,
        state: WorktreeState,
        row: WorktreeEntry,
    ) {
        request(before, "Opening worktree…") {
            val fresh = read(target, state.list.current)
            // Other agents may change their own branches between list refreshes.
            val selected = fresh.entries.find { it.path == row.path }
            check(selected != null && selected.available && selected.ref == row.ref && selected.head == row.head) {
                "Worktree changed. Refresh and choose again."
            }
            val next = target.copy(folder = row.path)
            val snapshot = copies.browse(next, FolderQuery("", 0, FOLDER_PAGE_SIZE), row.path)
            ExplorerState(
                resolved = snapshot.resolved,
                page = snapshot.page,
                skipped = snapshot.skipped,
                monitor = MonitorState(enabled = before.monitor.enabled),
                switchTarget = next,
                message = "Browsing ${row.label}. Go back to the workspace to compare and open a separate local copy.",
            )
        }
    }

    private fun apply(
        before: ExplorerState,
        target: SshEndpoint,
        state: WorktreeState,
        change: WorktreeChange,
    ) {
        val action = if (state.creating) GitAction.ADD_WORKTREE else GitAction.REMOVE_WORKTREE
        val waiting = before.copy(git = RemoteGitState(branchAction = action))
        request(waiting, "Updating Git worktrees…") {
            if (!state.creating) {
                val localCopies = copies.worktreeCopies(target.copy(folder = change.path))
                check(localCopies.none(inUse)) { "Close the worktree’s local project before removing it." }
            }
            val query = GitRequest(action, worktree = change)
            val updated = checkNotNull(copies.git(target, state.list.current, query).worktrees)
            val message =
                if (state.creating) {
                    "Created ${change.path} on the host."
                } else {
                    "Removed worktree. Kept ${change.branch}."
                }
            before.copy(git = RemoteGitState(worktrees = WorktreeState(updated, state.watching)), message = message)
        }
    }
}
