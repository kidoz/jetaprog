package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal val gitToken = Regex("[0-9a-f]{64}")
internal val gitObject = Regex("[0-9a-f]{40}|[0-9a-f]{64}")
internal val gitModes = setOf("000000", "100644", "100755")

internal enum class GitAction {
    STATUS,
    REVIEW,
    APPLY,
    HISTORY,
    BRANCHES,
    CREATE_BRANCH,
    SWITCH_BRANCH,
    SYNC,
    FETCH,
    PULL,
    PUSH,
    PREPARE_COMMIT,
    COMMIT_DIFF,
    COMMIT,
    STASH_LIST,
    STASH_REVIEW,
    STASH_DIFF,
    STASH_CREATE,
    STASH_APPLY,
    STASH_POP,
    STASH_DROP,
    CONFLICT,
    RESOLVE,
    INTEGRATION,
    MERGE,
    REBASE,
    CONTINUE_INTEGRATION,
    ABORT_INTEGRATION,
    CHERRY_PICK,
    REVERT,
    WORKTREES,
    ADD_WORKTREE,
    REMOVE_WORKTREE,
}

internal val GitAction.changesFiles get() =
    this == GitAction.SWITCH_BRANCH || this == GitAction.PULL || this == GitAction.RESOLVE || isIntegrationWrite ||
        (isStashWrite && this != GitAction.STASH_DROP)

@Serializable
internal data class GitRequest(
    val action: GitAction,
    val path: String = "",
    val staged: Boolean = false,
    val token: String = "",
    val history: HistoryQuery? = null,
    val branchChange: BranchChange? = null,
    val sync: SyncQuery? = null,
    val commit: CommitQuery? = null,
    val stash: StashQuery? = null,
    val resolution: String? = null,
    val target: IntegrationTarget? = null,
    val replay: ReplayPlan? = null,
    val worktree: WorktreeChange? = null,
    val order: List<IntegrationTarget> = emptyList(),
) {
    fun valid(): Boolean {
        if (order.isNotEmpty() && (action != GitAction.INTEGRATION || !validOrder())) return false
        if (action.isWorktree) {
            if (path.isNotEmpty() || staged || token.isNotEmpty() || history != null || branchChange != null ||
                sync != null || commit != null || stash != null || resolution != null || target != null ||
                replay != null
            ) {
                return false
            }
            return if (action == GitAction.WORKTREES) worktree == null else worktree?.valid() == true
        }
        if (worktree != null) return false
        if (action.isIntegration) {
            return path.isEmpty() && !staged && history == null && branchChange == null && sync == null &&
                commit == null && stash == null && resolution == null && validIntegration()
        }
        if (target != null || replay != null) return false
        if (action.isConflict) {
            if (staged || history != null || branchChange != null || sync != null || commit != null || stash != null ||
                !path.split('/').all(::allowedSegment)
            ) {
                return false
            }
            if (action == GitAction.CONFLICT) return token.isEmpty() && resolution == null
            return gitToken.matches(token) && resolution != null && resolution.resolutionProblem() == null
        }
        if (resolution != null) return false
        if (action.isStash) {
            return path.isEmpty() && !staged && token.isEmpty() && history == null && branchChange == null &&
                sync == null && commit == null && stash?.valid(action) == true
        }
        if (stash != null) return false
        if (action.isCommit) {
            return path.isEmpty() && !staged && token.isEmpty() && history == null && branchChange == null &&
                sync == null && commit?.valid(action) == true
        }
        if (commit != null) return false
        if (action.isSync) {
            return path.isEmpty() && !staged && token.isEmpty() && history == null && branchChange == null &&
                sync?.valid(action) == true
        }
        if (sync != null) return false
        if (action.isBranchAction) {
            if (history != null || path.isNotEmpty() || staged || token.isNotEmpty()) return false
            return if (action == GitAction.BRANCHES) branchChange == null else branchChange?.valid(action) == true
        }
        if (branchChange != null) return false
        if (action == GitAction.HISTORY) return history?.valid() == true && path.isEmpty() && !staged && token.isEmpty()
        if (history != null) return false
        if (action == GitAction.STATUS) return path.isEmpty() && !staged && token.isEmpty()
        if (!path.split('/').all(::allowedSegment)) return false
        return if (action == GitAction.REVIEW) token.isEmpty() else gitToken.matches(token)
    }
}

@Serializable
internal data class GitEntry(
    val path: String,
    val codes: String,
) {
    fun code(staged: Boolean): Char = codes[if (staged) 0 else 1]

    fun reviewable(staged: Boolean): Boolean = code(staged) in "AMD?"
}

@Serializable
internal data class GitDiff(
    val path: String,
    val staged: Boolean,
    val left: String,
    val right: String,
    val oldMode: String,
    val newMode: String,
    val token: String,
)

@Serializable
internal data class GitStatus(
    val branch: String,
    val head: String,
    val entries: List<GitEntry>,
    val skipped: Int = 0,
    val limited: Boolean = false,
    val diff: GitDiff? = null,
    val applied: Boolean = false,
    val history: HistoryResult? = null,
    val branches: BranchList? = null,
    val sync: SyncPreview? = null,
    val stash: StashSnapshot? = null,
    val commit: CommitReview? = null,
    val created: HistoryCommit? = null,
    val conflict: ConflictSnapshot? = null,
    val resolvedPath: String? = null,
    val integration: IntegrationSnapshot? = null,
    val pendingReplay: GitAction? = null,
    val worktrees: WorktreeList? = null,
) {
    val label get() =
        when {
            head == "(initial)" -> "$branch · No commits yet"
            branch == "(detached)" -> "Detached HEAD · ${head.take(8)}"
            else -> "$branch · ${head.take(8)}"
        }

    fun validate(request: GitRequest) {
        check(branch.isNotBlank() && branch.none { it.isISOControl() })
        check(head == "(initial)" || gitObject.matches(head))
        check((worktrees != null) == request.action.isWorktree)
        if (worktrees != null) {
            check(entries.isEmpty() && skipped == 0 && !limited)
            worktrees.validate(request, branch, head)
        }
        if (pendingReplay != null) {
            check(
                pendingReplay.isReplay && request.action in setOf(GitAction.STATUS, GitAction.REVIEW, GitAction.APPLY),
            )
        }
        check((integration != null) == request.action.isIntegration)
        if (integration != null) {
            check(entries.isEmpty() && skipped == 0 && !limited)
            integration.validate(request, branch, head)
        }
        check((conflict != null) == (request.action == GitAction.CONFLICT))
        check((resolvedPath != null) == (request.action == GitAction.RESOLVE))
        if (request.action.isConflict) {
            check(entries.isEmpty() && !limited && skipped == 0 && gitObject.matches(head))
            conflict?.validate(request.path)
            check(resolvedPath == null || resolvedPath == request.path)
        }
        check((stash != null) == request.action.isStash)
        if (stash != null) {
            check(entries.isEmpty() && skipped == 0 && !limited)
            stash.validate(request)
        }
        check(
            (commit != null) == (request.action == GitAction.PREPARE_COMMIT || request.action == GitAction.COMMIT_DIFF),
        )
        check((created != null) == (request.action == GitAction.COMMIT))
        if (request.action.isCommit) {
            check(entries.isEmpty() && skipped == 0 && !limited && branch != "(detached)")
            commit?.validate(checkNotNull(request.commit))
            created?.validate(head)
            check(created == null || created.id == head)
        }
        check((sync != null) == request.action.isSync) { "Unexpected Git sync response." }
        if (sync != null) {
            check(entries.isEmpty())
            sync.validate(request, head)
        }
        check((branches != null) == request.action.isBranchAction) { "Unexpected branch response." }
        if (branches != null) {
            check(entries.isEmpty())
            branches.validate(request, branch, head)
        }
        check((history != null) == (request.action == GitAction.HISTORY)) { "Unexpected Git history response." }
        if (history != null) {
            check(entries.isEmpty())
            history.validate(checkNotNull(request.history), head)
            history.detail?.replay?.let { check(it.current == "refs/heads/$branch") }
            request.history.source?.let { check(it.branch == branch) }
        }
        check(entries.size <= 200 && entries.distinctBy { it.path }.size == entries.size && skipped >= 0)
        entries.forEach {
            check(it.path.split('/').all(::allowedSegment) && it.codes.length == 2 && it.codes != "..")
            check(it.codes == "UU" || (it.codes[0] in ".AMD" && it.codes[1] in ".AMD?"))
        }
        check(applied == (request.action == GitAction.APPLY)) { "Unconfirmed Git operation. Refresh Git status." }
        check((diff != null) == (request.action == GitAction.REVIEW)) { "Unexpected Git comparison." }
        if (diff != null) {
            check(diff.path == request.path && diff.staged == request.staged && gitToken.matches(diff.token))
            check(entries.any { it.path == diff.path && it.reviewable(diff.staged) }) { "Refresh Git status." }
            check(diff.oldMode in gitModes && diff.newMode in gitModes)
            check(diff.left.remoteTextProblem() == null && diff.right.remoteTextProblem() == null)
        }
    }
}

@Immutable
internal data class RemoteGitState(
    val status: GitStatus? = null,
    val applying: Boolean = false,
    val log: HistoryState? = null,
    val branches: BranchState? = null,
    val worktrees: WorktreeState? = null,
    val sync: GitSyncState? = null,
    val branchAction: GitAction? = null,
    val conflict: ConflictState? = null,
    val integration: IntegrationState? = null,
    val stash: StashState? = null,
    val commit: GitCommitState? = null,
    val commitDraft: String = "",
    val created: HistoryCommit? = null,
)

internal sealed interface GitIntent : ExplorerIntent {
    data object Open : GitIntent

    data object Refresh : GitIntent

    data class Review(
        val path: String,
        val staged: Boolean,
    ) : GitIntent

    data object Apply : GitIntent
}

/** Git runs only on explicit requests. A write consumes the reviewed snapshot, even on cancellation. */
internal class RemoteGit(
    private val copies: RemoteCopies,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    private val history = RemoteHistory(copies, publish, request)
    private val branches = RemoteBranches(copies, publish, request)
    private val integration = RemoteIntegration(copies, publish, request)
    private val conflict = RemoteConflict(copies, publish, request)
    private val stash = RemoteStash(copies, publish, request)
    private val commit = RemoteGitCommit(copies, publish, request)
    private val sync = RemoteGitSync(copies, publish, request)

    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        if (before.git?.integration != null || intent is IntegrationIntent) {
            integration.dispatch(before, target, intent)
            return
        }
        if (before.git?.conflict != null || intent is ConflictIntent) {
            conflict.dispatch(before, target, intent)
            return
        }
        if (before.git?.stash != null || intent is StashIntent) {
            stash.dispatch(before, target, intent)
            return
        }
        if (before.git?.commit != null || intent is GitCommitIntent) {
            commit.dispatch(before, target, intent)
            return
        }
        if (before.git?.sync != null || intent is GitSyncIntent) {
            sync.dispatch(before, target, intent)
            return
        }
        if (before.git?.branches != null || intent is BranchIntent) {
            branches.dispatch(before, target, intent)
            return
        }
        if (before.git?.log != null || intent is HistoryIntent) {
            history.dispatch(before, target, intent)
            return
        }
        val resolved = before.resolved ?: return
        val clean = before.copy(error = null, message = null)
        val git = before.git
        if (git == null) {
            if (intent == GitIntent.Open && before.preview == null && !before.reviewing && before.search == null) {
                publish(clean.copy(git = RemoteGitState(before.gitSnapshot), gitSnapshot = null))
            }
            return
        }
        val status = git.status
        val diff = status?.diff
        when (intent) {
            ExplorerIntent.Back -> {
                val list = if (diff == null) null else git.copy(status = status.copy(diff = null))
                publish(clean.copy(git = list, gitSnapshot = status?.takeIf { diff == null }))
            }

            GitIntent.Refresh -> {
                request(clean.copy(git = RemoteGitState(commitDraft = git.commitDraft)), "Reading Git status…") {
                    val updated = copies.git(target, resolved, GitRequest(GitAction.STATUS))
                    clean.copy(git = RemoteGitState(updated, commitDraft = git.commitDraft))
                }
            }

            is GitIntent.Review -> {
                if (diff != null ||
                    status?.entries?.any { it.path == intent.path && it.reviewable(intent.staged) } != true
                ) {
                    return
                }
                request(clean, "Reading remote Git diff…") {
                    val query = GitRequest(GitAction.REVIEW, intent.path, intent.staged)
                    val updated = copies.git(target, resolved, query)
                    clean.copy(git = RemoteGitState(updated, commitDraft = git.commitDraft))
                }
            }

            GitIntent.Apply -> {
                if (diff == null) return
                val applying = clean.copy(git = RemoteGitState(applying = true, commitDraft = git.commitDraft))
                request(applying, "Updating remote Git index…") {
                    val query = GitRequest(GitAction.APPLY, diff.path, diff.staged, diff.token)
                    val updated = copies.git(target, resolved, query)
                    val verb = if (diff.staged) "Unstaged" else "Staged"
                    clean
                        .copy(
                            git = RemoteGitState(updated, commitDraft = git.commitDraft),
                            message = "$verb ${diff.path} on the host.",
                        )
                }
            }

            else -> {
                return
            }
        }
    }
}
