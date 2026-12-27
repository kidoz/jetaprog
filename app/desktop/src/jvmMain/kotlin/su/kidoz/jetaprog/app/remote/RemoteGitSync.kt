package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal val GitAction.isSync get() =
    this == GitAction.SYNC || this == GitAction.FETCH || this == GitAction.PULL || this == GitAction.PUSH

private val syncToken = Regex("[0-9a-f]{64}")

@Serializable
internal data class SyncQuery(
    val token: String = "",
    val offset: Int = 0,
    val outgoing: Boolean? = null,
) {
    fun valid(action: GitAction): Boolean {
        if (token.isEmpty()) return action == GitAction.SYNC && offset == 0 && outgoing == null
        if (!syncToken.matches(token)) return false
        if (action != GitAction.SYNC) return action.isSync && offset == 0 && outgoing == null
        return outgoing != null && offset in 0..Int.MAX_VALUE - HISTORY_PAGE_SIZE && offset % HISTORY_PAGE_SIZE == 0
    }
}

@Serializable
internal data class SyncPreview(
    val upstream: String,
    val tip: String,
    val token: String,
    val incoming: Int,
    val outgoing: Int,
    val showingOutgoing: Boolean,
    val offset: Int,
    val commits: List<HistoryCommit>,
    val completed: GitAction,
) {
    val total get() = if (showingOutgoing) outgoing else incoming
    val diverged get() = incoming > 0 && outgoing > 0
    val operation get() =
        when {
            diverged || tip.isEmpty() -> null
            incoming > 0 -> GitAction.PULL
            outgoing > 0 -> GitAction.PUSH
            else -> null
        }

    fun validate(
        request: GitRequest,
        head: String,
    ) {
        val query = checkNotNull(request.sync)
        check(completed == request.action && syncToken.matches(token))
        check(gitObject.matches(head) && incoming >= 0 && outgoing >= 0)
        check(upstream.substringBefore('/').isNotBlank() && upstream.substringAfter('/', "").isNotBlank())
        check(upstream.none { it.isISOControl() })
        if (tip.isEmpty()) {
            check(incoming == 0 && outgoing == 0 && completed == GitAction.SYNC)
        } else {
            check(gitObject.matches(tip) && head.length == tip.length)
            check((tip == head) == (incoming == 0 && outgoing == 0))
        }
        if (completed == GitAction.PUSH || completed == GitAction.PULL) check(tip == head)
        if (completed == GitAction.SYNC && query.token.isNotEmpty()) check(token == query.token)
        check(offset == query.offset && (offset == 0 || offset < total))
        check(showingOutgoing == (query.outgoing ?: (incoming == 0 && outgoing > 0)))
        check(commits.size == minOf(HISTORY_PAGE_SIZE, total - offset))
        check(commits.distinctBy { it.id }.size == commits.size)
        commits.forEach { it.validate(head) }
    }
}

@Immutable
internal data class GitSyncState(
    val status: GitStatus,
    val reviewing: Boolean = false,
) {
    val preview get() = checkNotNull(status.sync)
    val title get() =
        when {
            !reviewing -> "Git sync"
            preview.operation == GitAction.PUSH -> "Review push"
            else -> "Review fast-forward pull"
        }
    val backLabel get() = if (reviewing) "Back to sync" else "Back to Git"
}

internal sealed interface GitSyncIntent : GitIntent {
    data object Open : GitSyncIntent

    data object Fetch : GitSyncIntent

    data class Direction(
        val outgoing: Boolean,
    ) : GitSyncIntent

    data class Page(
        val next: Boolean,
    ) : GitSyncIntent

    data object Review : GitSyncIntent

    data object Confirm : GitSyncIntent
}

/** Cached previews never contact the upstream. Each write consumes one reviewed snapshot. */
internal class RemoteGitSync(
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
        if (git.status?.diff != null || git.log != null || git.branches != null || git.applying ||
            git.branchAction != null
        ) {
            return
        }
        val state = git.sync
        val clean = before.copy(error = null, message = null)

        fun show(next: GitSyncState?) = publish(clean.copy(git = git.copy(sync = next)))

        fun read(page: SyncQuery) {
            if (!page.valid(GitAction.SYNC)) return
            request(clean, "Reading cached upstream…") {
                val status = copies.git(target, resolved, GitRequest(GitAction.SYNC, sync = page))
                val previous = git.status?.takeIf { it.head == status.head && it.branch == status.branch }
                val next = GitSyncState(status, reviewing = state?.reviewing == true)
                clean.copy(git = RemoteGitState(status = previous, sync = next))
            }
        }

        if (state == null) {
            if (intent == GitSyncIntent.Open) read(SyncQuery())
            return
        }
        val preview = state.preview
        when (intent) {
            ExplorerIntent.Back -> {
                show(if (state.reviewing) state.copy(reviewing = false) else null)
            }

            GitSyncIntent.Fetch -> {
                if (!state.reviewing) apply(clean, target, resolved, state, GitAction.FETCH)
            }

            is GitSyncIntent.Direction -> {
                if (!state.reviewing && preview.diverged && preview.showingOutgoing != intent.outgoing) {
                    read(SyncQuery(preview.token, outgoing = intent.outgoing))
                }
            }

            is GitSyncIntent.Page -> {
                val offset = preview.offset + if (intent.next) HISTORY_PAGE_SIZE else -HISTORY_PAGE_SIZE
                if (offset in 0 until preview.total) read(SyncQuery(preview.token, offset, preview.showingOutgoing))
            }

            GitSyncIntent.Review -> {
                if (preview.operation != null) show(state.copy(reviewing = true))
            }

            GitSyncIntent.Confirm -> {
                if (state.reviewing) apply(clean, target, resolved, state, preview.operation ?: return)
            }

            else -> {
                return
            }
        }
    }

    private fun apply(
        before: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        state: GitSyncState,
        action: GitAction,
    ) {
        val pulling = action == GitAction.PULL
        val base =
            if (pulling) {
                ExplorerState(resolved = resolved, monitor = MonitorState(enabled = before.monitor.enabled))
            } else {
                before
            }
        val activity =
            when (action) {
                GitAction.FETCH -> "Fetching upstream…"
                GitAction.PULL -> "Fast-forwarding on the host…"
                else -> "Pushing reviewed commits…"
            }
        val waiting = base.copy(git = RemoteGitState(branchAction = action))
        request(waiting, activity) {
            val query = GitRequest(action, sync = SyncQuery(state.preview.token))
            val status = copies.git(target, resolved, query)
            val expected = if (pulling) state.preview.tip else state.status.head
            check(
                status.branch == state.status.branch && status.head == expected &&
                    status.sync?.upstream == state.preview.upstream,
            ) { "Sync result unconfirmed." }
            val next = RemoteGitState(sync = GitSyncState(status))
            val message =
                when (action) {
                    GitAction.FETCH -> "Fetched ${state.preview.upstream}."
                    GitAction.PULL -> "Fast-forwarded ${status.branch} on the host."
                    else -> "Pushed to ${state.preview.upstream}."
                }
            if (pulling) {
                val root = copies.browse(target, FolderQuery("", 0, FOLDER_PAGE_SIZE), resolved)
                base.copy(page = root.page, skipped = root.skipped, git = next, message = message)
            } else {
                base.copy(git = next, message = message)
            }
        }
    }
}
