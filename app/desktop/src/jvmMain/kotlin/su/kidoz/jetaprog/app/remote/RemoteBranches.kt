package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

private const val LOCAL = "refs/heads/"
private const val REMOTE = "refs/remotes/"

internal val GitAction.isBranchAction get() =
    this == GitAction.BRANCHES || this == GitAction.CREATE_BRANCH || this == GitAction.SWITCH_BRANCH

private fun String.validBranchName(): Boolean =
    isNotEmpty() && !startsWith('-') && !endsWith('.') && this != "HEAD" && this != "@" &&
        ".." !in this && "@{" !in this && none { it.isISOControl() || it in " ~^:?*[\\" } &&
        split('/').all { it.isNotEmpty() && !it.startsWith('.') && !it.endsWith(".lock") }

internal fun String.localRef(): Boolean = startsWith(LOCAL) && removePrefix(LOCAL).validBranchName()

internal fun String.remoteRef(): Boolean = startsWith(REMOTE) && removePrefix(REMOTE).validBranchName()

@Serializable
internal data class BranchChange(
    val current: String,
    val head: String,
    val name: String,
    val source: String,
    val oid: String,
) {
    fun valid(action: GitAction): Boolean {
        if (!gitObject.matches(head) || !gitObject.matches(oid) || oid.length != head.length) return false
        if (current.isNotEmpty() && !current.localRef()) return false
        if (!name.validBranchName()) return false
        return when (action) {
            GitAction.CREATE_BRANCH -> {
                (if (source.isEmpty()) oid == head else source.remoteRef()) &&
                    LOCAL + name != current
            }

            GitAction.SWITCH_BRANCH -> {
                source == LOCAL + name && source != current
            }

            else -> {
                false
            }
        }
    }
}

@Serializable
internal data class BranchRef(
    val ref: String,
    val oid: String,
    val upstream: String = "",
    val tracking: String = "",
    val busy: Boolean = false,
) {
    val remote get() = ref.startsWith(REMOTE)
    val name get() = ref.removePrefix(if (remote) REMOTE else LOCAL)
    val description get() =
        when {
            remote -> {
                "Remote-tracking"
            }

            upstream.isEmpty() -> {
                "No upstream"
            }

            else -> {
                val label = upstream.removePrefix(REMOTE).removePrefix(LOCAL)
                "Upstream · $label · " + tracking.ifEmpty { "up to date" }
            }
        }
}

@Serializable
internal data class BranchList(
    val current: String,
    val refs: List<BranchRef>,
    val completed: GitAction? = null,
) {
    fun validate(
        request: GitRequest,
        branch: String,
        head: String,
    ) {
        check(if (current.isEmpty()) branch == "(detached)" && gitObject.matches(head) else current == LOCAL + branch)
        val byRef = refs.associateBy { it.ref }
        check(byRef.size == refs.size)
        if (head == "(initial)") {
            check(current.isNotEmpty() && current !in byRef)
        } else if (current.isNotEmpty()) {
            check(byRef[current]?.oid == head)
        }
        refs.forEach {
            check(it.ref.localRef() || it.ref.remoteRef())
            check(gitObject.matches(it.oid))
            check(it.upstream.none(Char::isISOControl) && it.tracking.none(Char::isISOControl))
        }
        val change = request.branchChange
        if (change == null) {
            check(completed == null)
            return
        }
        check(completed == request.action)
        val target = checkNotNull(byRef[LOCAL + change.name])
        check(target.oid == change.oid)
        if (completed == GitAction.SWITCH_BRANCH) {
            check(current == target.ref && head == target.oid)
        } else {
            check(current == change.current && head == change.head && target.upstream == change.source)
        }
    }
}

@Immutable
internal data class BranchState(
    val status: GitStatus,
    val filter: String = "",
    val creating: Boolean = false,
    val selected: BranchRef? = null,
    val name: String = "",
) {
    val list get() = checkNotNull(status.branches)
    val title get() =
        when {
            creating -> "Create local branch"
            selected != null -> "Switch branch"
            else -> "Git branches"
        }
    val backLabel get() = if (creating || selected != null) "Back to branches" else "Back to Git"
    val problem get() =
        when {
            !name.validBranchName() -> "Enter a valid Git branch name."
            list.refs.any { it.ref == LOCAL + name } -> "This local branch already exists."
            else -> null
        }
}

internal sealed interface BranchIntent : GitIntent {
    data object Open : BranchIntent

    data object Refresh : BranchIntent

    data class Filter(
        val text: String,
    ) : BranchIntent

    data object New : BranchIntent

    data class Choose(
        val ref: String,
    ) : BranchIntent

    data class Name(
        val text: String,
    ) : BranchIntent

    data object Confirm : BranchIntent
}

internal class RemoteBranches(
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
        if (git.status?.diff != null || git.log != null || git.applying || git.branchAction != null) return
        val state = git.branches
        val clean = before.copy(error = null, message = null)

        fun show(next: BranchState?) = publish(clean.copy(git = git.copy(branches = next)))

        val load = if (state == null) BranchIntent.Open else BranchIntent.Refresh
        if (intent == load) {
            request(clean, "Reading Git branches…") {
                val status = copies.git(target, resolved, GitRequest(GitAction.BRANCHES))
                val next = BranchState(status, filter = state?.filter.orEmpty())
                val previous =
                    git.status?.takeIf {
                        state == null && it.head == status.head && it.branch == status.branch
                    }
                clean.copy(git = RemoteGitState(status = previous, branches = next))
            }
            return
        }
        if (state == null) return
        if (intent == ExplorerIntent.Back) {
            show(if (state.creating || state.selected != null) BranchState(state.status, state.filter) else null)
            return
        }
        if (state.creating || state.selected != null) {
            when {
                intent is BranchIntent.Name && state.creating -> show(state.copy(name = intent.text))
                intent == BranchIntent.Confirm -> applyChange(clean, target, resolved, state)
            }
            return
        }
        if (intent is BranchIntent.Filter) {
            show(state.copy(filter = intent.text))
            return
        }
        if (state.status.head == "(initial)") return
        when (intent) {
            BranchIntent.New -> {
                show(state.copy(creating = true))
            }

            is BranchIntent.Choose -> {
                val row = state.list.refs.find { it.ref == intent.ref } ?: return
                if (row.ref == state.list.current || row.busy) return
                val name = if (row.remote) row.name.substringAfter('/') else row.name
                show(state.copy(creating = row.remote, selected = row, name = name))
            }

            else -> {
                return
            }
        }
    }

    private fun applyChange(
        before: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        state: BranchState,
    ) {
        if (state.creating && state.problem != null) return
        val action = if (state.creating) GitAction.CREATE_BRANCH else GitAction.SWITCH_BRANCH
        val change =
            BranchChange(
                state.list.current,
                state.status.head,
                state.name,
                state.selected?.ref.orEmpty(),
                state.selected?.oid ?: state.status.head,
            )
        if (!change.valid(action)) return
        // Discard the review before sending a write. A dropped reply must never replay it.
        val base =
            if (state.creating) {
                before
            } else {
                ExplorerState(
                    resolved = resolved,
                    monitor = MonitorState(enabled = before.monitor.enabled),
                )
            }
        val waiting = base.copy(git = RemoteGitState(branchAction = action))
        val activity = if (state.creating) "Creating branch…" else "Switching branch…"
        request(waiting, activity) {
            val updated = copies.git(target, resolved, GitRequest(action, branchChange = change))
            val next = RemoteGitState(branches = BranchState(updated))
            if (state.creating) {
                base.copy(git = next, message = "Created " + state.name + " on the host.")
            } else {
                val root = copies.browse(target, FolderQuery("", 0, FOLDER_PAGE_SIZE), resolved)
                base
                    .copy(
                        page = root.page,
                        skipped = root.skipped,
                        git = next,
                        message = "Switched to " + state.name + " on the host.",
                    )
            }
        }
    }
}
