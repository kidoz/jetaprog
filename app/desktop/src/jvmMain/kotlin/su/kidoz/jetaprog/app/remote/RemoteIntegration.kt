package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal val GitAction.isReplay get() = this == GitAction.CHERRY_PICK || this == GitAction.REVERT

internal val GitAction.isIntegrationWrite get() =
    isReplay ||
        this == GitAction.MERGE || this == GitAction.REBASE ||
        this == GitAction.CONTINUE_INTEGRATION || this == GitAction.ABORT_INTEGRATION

internal val GitAction.isIntegration get() = this == GitAction.INTEGRATION || isIntegrationWrite

@Serializable
internal data class IntegrationTarget(
    val current: String,
    val head: String,
    val ref: String,
    val oid: String,
) {
    val name get() = ref.removePrefix(if (ref.remoteRef()) "refs/remotes/" else "refs/heads/")
    val branch get() = current.removePrefix("refs/heads/")

    fun valid(): Boolean =
        current.localRef() && current != ref && (ref.localRef() || ref.remoteRef()) &&
            gitObject.matches(head) && gitObject.matches(oid) && head.length == oid.length
}

internal fun GitRequest.validOrder(): Boolean {
    val first = target ?: return false
    return order.size in 1..MAX_COMPARE_TASKS && order.first() == first &&
        order.distinctBy { it.ref }.size == order.size &&
        order.all { it.valid() && it.ref.localRef() && it.current == first.current && it.head == first.head }
}

@Serializable
internal enum class MergeKind {
    INCLUDED,
    FAST_FORWARD,
    MERGE,
    CONFLICT,
    UNAVAILABLE,
    WAITING,
}

@Serializable
internal data class MergeForecast(
    val kind: MergeKind,
    val conflicts: Int = 0,
    val paths: List<String> = emptyList(),
) {
    fun validate() {
        check(if (kind == MergeKind.CONFLICT) conflicts > 0 else conflicts == 0)
        check(paths.size <= minOf(HISTORY_PAGE_SIZE, conflicts))
        check(paths.all { path -> path.split('/').all(::allowedSegment) })
    }
}

internal fun GitRequest.validIntegration(): Boolean {
    if (action.isReplay) {
        return target == null && token.isEmpty() && replay != null && replay.valid() && replay.action == action
    }
    if (replay != null || target?.valid() == false) return false
    return when (action) {
        GitAction.INTEGRATION -> token.isEmpty()
        GitAction.MERGE, GitAction.REBASE -> target != null && gitToken.matches(token)
        GitAction.CONTINUE_INTEGRATION, GitAction.ABORT_INTEGRATION -> target == null && gitToken.matches(token)
        else -> false
    }
}

@Serializable
internal data class BranchComparison(
    val target: IntegrationTarget,
    val base: String,
    val ahead: Int,
    val behind: Int,
    val incoming: List<HistoryCommit>,
    val outgoing: List<HistoryCommit>,
    val merges: Boolean,
    val predictedConflicts: Int? = null,
) {
    fun validate(head: String) {
        check(gitObject.matches(base) && base.length == head.length)
        check(ahead >= 0 && behind >= 0 && (predictedConflicts == null || predictedConflicts >= 0))
        check(incoming.size == minOf(behind, HISTORY_PAGE_SIZE) && outgoing.size == minOf(ahead, HISTORY_PAGE_SIZE))
        val commits = incoming + outgoing
        check(commits.distinctBy { it.id }.size == commits.size)
        commits.forEach { it.validate(head) }
        check((ahead == 0) == (base == head) && (behind == 0) == (base == target.oid))
    }
}

@Serializable
internal data class PausedIntegration(
    val operation: GitAction,
    val current: String,
    val original: String,
    val onto: String,
    val conflicts: Int,
    val staged: Int,
    val blocked: Boolean,
) {
    val name get() =
        when (operation) {
            GitAction.CHERRY_PICK -> "cherry-pick"
            GitAction.REVERT -> "revert"
            GitAction.MERGE -> "merge"
            else -> "rebase"
        }
    val branch get() = current.removePrefix("refs/heads/")

    fun validate(
        branch: String,
        head: String,
    ) {
        check(current.localRef() && conflicts >= 0 && staged >= 0)
        check(listOf(original, onto).all { gitObject.matches(it) && it.length == head.length })
        if (operation == GitAction.MERGE || operation.isReplay) {
            check(branch == this.branch && original == head)
        } else {
            check(operation == GitAction.REBASE && branch == "(detached)")
        }
    }
}

@Serializable
internal data class IntegrationSnapshot(
    val action: GitAction,
    val token: String = "",
    val comparison: BranchComparison? = null,
    val paused: PausedIntegration? = null,
    val forecast: List<MergeForecast> = emptyList(),
) {
    fun validate(
        request: GitRequest,
        branch: String,
        head: String,
    ) {
        check(action == request.action && gitObject.matches(head))
        check(forecast.size == request.order.size)
        var waiting = false
        for (step in forecast) {
            step.validate()
            check(waiting == (step.kind == MergeKind.WAITING))
            waiting = waiting || step.kind == MergeKind.CONFLICT || step.kind == MergeKind.UNAVAILABLE
        }
        if (comparison != null) {
            check(action == GitAction.INTEGRATION && paused == null && comparison.target == request.target)
            check(comparison.target.head == head && comparison.target.branch == branch)
            comparison.validate(head)
            forecast.firstOrNull()?.let { step ->
                val expected =
                    when {
                        comparison.behind == 0 -> MergeKind.INCLUDED
                        comparison.ahead == 0 -> MergeKind.FAST_FORWARD
                        comparison.predictedConflicts == null -> MergeKind.UNAVAILABLE
                        comparison.predictedConflicts > 0 -> MergeKind.CONFLICT
                        else -> MergeKind.MERGE
                    }
                check(step.kind == expected && step.conflicts == (comparison.predictedConflicts ?: 0))
            }
        } else if (action == GitAction.INTEGRATION) {
            check(request.target == null)
        }
        if (paused != null) {
            check(action != GitAction.ABORT_INTEGRATION)
            paused.validate(branch, head)
            request.replay?.let {
                check(paused.operation == action && paused.current == it.current)
                check(paused.original == it.head && paused.onto == it.revision)
            }
            request.target?.let {
                check(paused.operation == action && paused.current == it.current)
                check(paused.original == it.head && paused.onto == it.oid)
            }
        } else if (action.isIntegrationWrite) {
            request.replay?.let { check(branch == it.branch && head != it.head) }
            check(branch != "(detached)" && (request.target == null || branch == request.target.branch))
        }
        check(if (paused == null && comparison == null) token.isEmpty() else gitToken.matches(token))
    }
}

@Immutable
internal data class IntegrationState(
    val snapshot: IntegrationSnapshot,
    val review: GitAction? = null,
) {
    val title get() =
        when (review) {
            GitAction.MERGE -> "Review merge"
            GitAction.REBASE -> "Review rebase"
            GitAction.CONTINUE_INTEGRATION -> "Continue ${snapshot.paused?.name}"
            GitAction.ABORT_INTEGRATION -> "Abort ${snapshot.paused?.name}"
            else -> if (snapshot.paused == null) "Compare branches" else "Paused ${snapshot.paused.name}"
        }

    val backLabel get() =
        when {
            review != null -> "Back to preview"
            snapshot.comparison != null -> "Back to branches"
            else -> "Back to Git"
        }

    fun permits(action: GitAction): Boolean {
        val comparison = snapshot.comparison
        val paused = snapshot.paused
        return when (action) {
            GitAction.MERGE -> {
                comparison != null && comparison.behind > 0
            }

            GitAction.REBASE -> {
                comparison != null && comparison.behind > 0 && comparison.ahead > 0 &&
                    !comparison.merges
            }

            GitAction.CONTINUE_INTEGRATION -> {
                paused != null && paused.conflicts == 0 && !paused.blocked &&
                    (!paused.operation.isReplay || paused.staged > 0)
            }

            GitAction.ABORT_INTEGRATION -> {
                paused != null && !paused.blocked
            }

            else -> {
                false
            }
        }
    }
}

internal sealed interface IntegrationIntent : GitIntent {
    data object Open : IntegrationIntent

    data class Compare(
        val ref: String,
    ) : IntegrationIntent

    data class Review(
        val action: GitAction,
    ) : IntegrationIntent

    data object Confirm : IntegrationIntent

    data object Incoming : IntegrationIntent

    data object Changes : IntegrationIntent
}

internal class RemoteIntegration(
    private val copies: RemoteCopies,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val resolved = before.resolved ?: return
        val git = before.git ?: return
        if (git.status?.diff != null || git.stash != null || git.sync != null ||
            git.conflict != null || git.commit != null || git.applying || git.branchAction != null
        ) {
            return
        }
        val state = git.integration
        val clean = before.copy(error = null, message = null)

        val log = git.log
        if (log != null) {
            val plan = log.replay ?: return
            if (intent == IntegrationIntent.Confirm && log.reviewing && log.diff == null && state == null) {
                apply(clean, target, resolved, GitRequest(plan.action, replay = plan))
            }
            return
        }

        fun show(next: IntegrationState?) = publish(clean.copy(git = git.copy(integration = next)))
        if (state == null) {
            val branches = git.branches
            if (intent == IntegrationIntent.Open && branches == null) {
                preview(clean, target, resolved, null)
            } else if (intent is IntegrationIntent.Compare && branches != null && !branches.creating &&
                branches.selected == null
            ) {
                val row = branches.list.refs.find { it.ref == intent.ref } ?: return
                val point = IntegrationTarget(branches.list.current, branches.status.head, row.ref, row.oid)
                if (point.valid()) preview(clean, target, resolved, point)
            }
            return
        }
        when {
            intent == ExplorerIntent.Back -> {
                show(if (state.review == null) null else state.copy(review = null))
            }

            state.review != null -> {
                if (intent == IntegrationIntent.Confirm && state.permits(state.review)) {
                    val query =
                        GitRequest(
                            state.review,
                            token = state.snapshot.token,
                            target = state.snapshot.comparison?.target,
                        )
                    apply(clean, target, resolved, query)
                }
            }

            intent == IntegrationIntent.Incoming -> {
                val comparison = state.snapshot.comparison ?: return
                val branches = git.branches ?: return
                if (comparison.behind == 0) return
                val point = comparison.target
                val history =
                    HistoryState(
                        HistoryQuery(anchor = point.head, source = point),
                        "${point.name} → ${point.branch}",
                        comparison.incoming,
                        comparison.behind > comparison.incoming.size,
                        incoming = IncomingHistory(branches, state),
                    )
                publish(clean.copy(git = git.copy(integration = null, branches = null, log = history)))
            }

            intent is IntegrationIntent.Review && state.permits(intent.action) -> {
                show(state.copy(review = intent.action))
            }

            intent == IntegrationIntent.Changes && state.snapshot.paused != null -> {
                request(clean, "Reading Git status…") {
                    val status = copies.git(target, resolved, GitRequest(GitAction.STATUS))
                    val label = if (state.snapshot.paused.operation.isReplay) "Resume" else "Merge / rebase"
                    clean.copy(git = RemoteGitState(status), message = "After staging, open $label to continue.")
                }
            }
        }
    }

    private fun preview(
        before: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        point: IntegrationTarget?,
    ) {
        request(before, "Checking merge and rebase…") {
            val query = GitRequest(GitAction.INTEGRATION, target = point)
            val snapshot = checkNotNull(copies.git(target, resolved, query).integration)
            if (snapshot.paused == null && snapshot.comparison == null) {
                val branches = copies.git(target, resolved, GitRequest(GitAction.BRANCHES))
                before.copy(
                    git = RemoteGitState(branches = BranchState(branches)),
                    message = "No operation in progress. Compare a branch to start.",
                )
            } else {
                val git = if (point == null) RemoteGitState() else checkNotNull(before.git)
                before.copy(git = git.copy(integration = IntegrationState(snapshot)))
            }
        }
    }

    private fun apply(
        before: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        query: GitRequest,
    ) {
        val action = query.action
        val base = ExplorerState(resolved = resolved, monitor = MonitorState(enabled = before.monitor.enabled))
        val waiting = base.copy(git = RemoteGitState(branchAction = action))
        request(waiting, "Updating Git on the host…") {
            val snapshot = checkNotNull(copies.git(target, resolved, query).integration)
            val root = copies.browse(target, FolderQuery("", 0, FOLDER_PAGE_SIZE), resolved)
            val refreshed = base.copy(page = root.page, skipped = root.skipped)
            if (snapshot.paused != null) {
                refreshed.copy(git = RemoteGitState(integration = IntegrationState(snapshot)))
            } else {
                val status = copies.git(target, resolved, GitRequest(GitAction.STATUS))
                val message =
                    when (action) {
                        GitAction.ABORT_INTEGRATION -> "Operation aborted on the host."
                        GitAction.MERGE -> "Merged on the host."
                        GitAction.REBASE -> "Rebased on the host."
                        GitAction.CHERRY_PICK -> "Cherry-picked on the host."
                        GitAction.REVERT -> "Reverted on the host."
                        else -> "Operation completed on the host."
                    }
                refreshed.copy(git = RemoteGitState(status), message = message)
            }
        }
    }
}
