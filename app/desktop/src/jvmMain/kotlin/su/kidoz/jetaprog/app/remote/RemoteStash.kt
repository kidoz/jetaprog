package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal val GitAction.isStash get() =
    this == GitAction.STASH_LIST || this == GitAction.STASH_REVIEW ||
        this == GitAction.STASH_DIFF || isStashWrite

internal val GitAction.isStashWrite get() =
    this == GitAction.STASH_CREATE || this == GitAction.STASH_APPLY ||
        this == GitAction.STASH_POP || this == GitAction.STASH_DROP

@Serializable
internal enum class StashPart(
    val label: String,
) {
    STAGED("Staged"),
    WORKING("Unstaged"),
    UNTRACKED("Untracked"),
}

@Serializable
internal data class StashQuery(
    val token: String = "",
    val position: Int? = null,
    val id: String = "",
    val part: StashPart? = null,
    val path: String = "",
    val message: String = "",
) {
    fun valid(action: GitAction): Boolean {
        if (action == GitAction.STASH_LIST) return this == StashQuery()
        if (!gitToken.matches(token)) return false
        if (position == null && id.isNotEmpty()) return false
        if (position != null && (position !in 0 until 2000 || !gitObject.matches(id))) return false
        if (action != GitAction.STASH_CREATE && message.isNotEmpty()) return false
        if (action == GitAction.STASH_DIFF) return part != null && path.split('/').all(::allowedSegment)
        if (part != null || path.isNotEmpty()) return false
        return when (action) {
            GitAction.STASH_REVIEW -> true
            GitAction.STASH_CREATE -> position == null && message.validHistoryFilter()
            GitAction.STASH_APPLY, GitAction.STASH_POP, GitAction.STASH_DROP -> position != null
            else -> false
        }
    }
}

@Serializable
internal data class StashEntry(
    val id: String,
    val date: String,
    val subject: String,
)

@Serializable
internal data class StashFile(
    val path: String,
    val code: String,
    val part: StashPart,
)

@Serializable
internal data class StashReview(
    val position: Int? = null,
    val files: List<StashFile>,
    val comparison: HistoryDiff? = null,
) {
    fun validate(query: StashQuery) {
        check(position == query.position && files.size in 1..200)
        check(files.distinctBy { it.part to it.path }.size == files.size)
        files.forEach {
            check(it.path.split('/').all(::allowedSegment) && it.code in setOf("A", "D", "M"))
            check(position != null || it.part != StashPart.UNTRACKED)
        }
        check((comparison != null) == query.path.isNotEmpty())
        if (comparison != null) {
            check(files.any { it.path == query.path && it.part == query.part })
            comparison.validate(query.path)
        }
    }
}

@Serializable
internal data class StashSnapshot(
    val entries: List<StashEntry>,
    val token: String,
    val completed: GitAction,
    val review: StashReview? = null,
) {
    fun validate(request: GitRequest) {
        val query = checkNotNull(request.stash)
        check(completed == request.action && gitToken.matches(token) && entries.size <= 2000)
        entries.forEach {
            check(gitObject.matches(it.id) && it.date.length <= 64 && it.subject.length <= 1024)
            check(it.subject.none { char -> char.isISOControl() } && it.date.none { char -> char.isISOControl() })
        }
        check((review != null) == (completed == GitAction.STASH_REVIEW || completed == GitAction.STASH_DIFF))
        if (review != null) {
            if (query.position != null) check(entries.getOrNull(query.position)?.id == query.id)
            if (completed == GitAction.STASH_DIFF) check(token == query.token)
            review.validate(query)
        }
    }
}

@Immutable
internal data class StashState(
    val status: GitStatus,
    val detail: StashSnapshot? = null,
    val part: StashPart? = null,
    val message: String = "",
    val confirming: GitAction? = null,
) {
    val list get() = checkNotNull(status.stash)
    val review get() = detail?.review
    val selected get() = review?.position?.let { list.entries[it] }
    val title get() =
        when {
            part != null -> "Stash diff"
            confirming == GitAction.STASH_DROP -> "Drop stash?"
            confirming == GitAction.STASH_POP -> "Pop stash?"
            confirming == GitAction.STASH_APPLY -> "Apply stash?"
            review == null -> "Git stashes"
            selected == null -> "Stash tracked changes"
            else -> "Stash details"
        }
    val backLabel get() =
        when {
            part != null || confirming != null -> "Back to review"
            review != null -> "Back to stashes"
            else -> "Back to Git"
        }
}

internal sealed interface StashIntent : GitIntent {
    data object Open : StashIntent

    data object Refresh : StashIntent

    data class Inspect(
        val position: Int? = null,
    ) : StashIntent

    data class Diff(
        val file: StashFile,
    ) : StashIntent

    data class Edit(
        val message: String,
    ) : StashIntent

    data class Review(
        val action: GitAction,
    ) : StashIntent

    data object Confirm : StashIntent
}

/** Read-only navigation retains the list token. Every write consumes the reviewed snapshot. */
internal class RemoteStash(
    private val copies: RemoteCopies,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val git = before.git ?: return
        val resolved = before.resolved ?: return
        if (git.status?.diff != null || git.log != null || git.branches != null || git.sync != null ||
            git.commit != null || git.applying || git.branchAction != null
        ) {
            return
        }
        val state = git.stash
        val clean = before.copy(error = null, message = null)

        fun show(next: StashState?) = publish(clean.copy(git = git.copy(stash = next)))

        val opening = state == null && intent == StashIntent.Open
        val refreshing = state != null && state.detail == null && intent == StashIntent.Refresh
        if (opening || refreshing) {
            request(clean, "Reading stashes…") {
                val query = GitRequest(GitAction.STASH_LIST, stash = StashQuery())
                val status = copies.git(target, resolved, query)
                clean.copy(git = RemoteGitState(stash = StashState(status)))
            }
            return
        }
        if (state == null) return
        if (intent == ExplorerIntent.Back) {
            show(state.back())
            return
        }
        if (state.part != null) return
        val review = state.review
        if (review == null) {
            if (intent !is StashIntent.Inspect) return
            val pos = intent.position
            val id =
                if (pos == null) {
                    ""
                } else {
                    state.list.entries
                        .getOrNull(pos)
                        ?.id ?: return
                }
            val input = StashQuery(state.list.token, pos, id)
            read(clean, target, resolved, state, input)
            return
        }
        val selection = StashQuery(checkNotNull(state.detail).token, review.position, state.selected?.id.orEmpty())
        val creating = review.position == null
        if (state.confirming != null || intent == StashIntent.Confirm) {
            val action = state.confirming ?: if (creating) GitAction.STASH_CREATE else return
            val input = selection.copy(message = state.message)
            if (intent == StashIntent.Confirm && input.valid(action)) {
                write(clean, target, resolved, state, GitRequest(action, stash = input))
            }
            return
        }
        when (intent) {
            is StashIntent.Diff -> {
                if (intent.file !in review.files) return
                read(clean, target, resolved, state, selection.copy(part = intent.file.part, path = intent.file.path))
            }

            is StashIntent.Edit -> {
                if (creating) show(state.copy(message = intent.message))
            }

            is StashIntent.Review -> {
                if (!creating && intent.action.isStashWrite && selection.valid(intent.action)) {
                    show(state.copy(confirming = intent.action))
                }
            }

            else -> {
                return
            }
        }
    }

    private fun StashState.back(): StashState? =
        when {
            part != null -> copy(part = null, detail = detail?.copy(review = review?.copy(comparison = null)))
            confirming != null -> copy(confirming = null)
            review != null -> StashState(status)
            else -> null
        }

    private fun read(
        clean: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        state: StashState,
        input: StashQuery,
    ) {
        val action = if (input.part == null) GitAction.STASH_REVIEW else GitAction.STASH_DIFF
        request(clean, "Reading stash changes…") {
            val status = copies.git(target, resolved, GitRequest(action, stash = input))
            val snapshot = checkNotNull(status.stash)
            check(
                status.branch == state.status.branch && status.head == state.status.head &&
                    snapshot.entries == state.list.entries,
            )
            if (input.part != null) check(state.review?.files == snapshot.review?.files)
            clean.copy(git = RemoteGitState(stash = state.copy(detail = snapshot, part = input.part)))
        }
    }

    private fun write(
        clean: ExplorerState,
        target: SshEndpoint,
        resolved: String,
        state: StashState,
        input: GitRequest,
    ) {
        val action = input.action
        val base =
            if (action.changesFiles) {
                ExplorerState(resolved = resolved, monitor = MonitorState(enabled = clean.monitor.enabled))
            } else {
                clean
            }
        request(base.copy(git = RemoteGitState(branchAction = action)), "Updating stashes on the host…") {
            val status = copies.git(target, resolved, input)
            val entries = checkNotNull(status.stash).entries
            val expected = state.list.entries.toMutableList()
            val message =
                when (action) {
                    GitAction.STASH_CREATE -> {
                        expected.add(0, entries.first())
                        "Stashed tracked changes on the host."
                    }

                    GitAction.STASH_APPLY -> {
                        "Applied changes and kept the stash."
                    }

                    else -> {
                        expected.removeAt(checkNotNull(state.review?.position))
                        if (action == GitAction.STASH_POP) {
                            "Applied changes and dropped the stash."
                        } else {
                            "Dropped the selected stash."
                        }
                    }
                }
            check(status.head == state.status.head && status.branch == state.status.branch && entries == expected) {
                "Stash result unconfirmed."
            }
            val updated = base.copy(git = RemoteGitState(stash = StashState(status)), message = message)
            if (action.changesFiles) {
                val root = copies.browse(target, FolderQuery("", 0, FOLDER_PAGE_SIZE), resolved)
                updated.copy(page = root.page, skipped = root.skipped)
            } else {
                updated
            }
        }
    }
}
