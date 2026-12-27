package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal val GitAction.isCommit get() =
    this == GitAction.PREPARE_COMMIT || this == GitAction.COMMIT_DIFF ||
        this == GitAction.COMMIT

private val identity = Regex("""[^\s<>][^<>]* <[^\s<>@]+@[^\s<>@]+>""")

internal fun String.commitProblem(): String? =
    when {
        substringBefore('\n').isBlank() -> "Enter a subject on the first line."
        length > 8192 || encodeToByteArray().size > 8192 -> "Keep the commit message within 8 KiB."
        any { it.isISOControl() && it != '\n' && it != '\t' } -> "Remove control characters from the message."
        else -> null
    }

@Serializable
internal data class CommitQuery(
    val token: String = "",
    val path: String = "",
    val message: String = "",
) {
    fun valid(action: GitAction): Boolean =
        when (action) {
            GitAction.PREPARE_COMMIT -> {
                token.isEmpty() && path.isEmpty() && message.isEmpty()
            }

            GitAction.COMMIT_DIFF -> {
                gitToken.matches(token) && path.split('/').all(::allowedSegment) &&
                    message.isEmpty()
            }

            GitAction.COMMIT -> {
                gitToken.matches(token) && path.isEmpty() && message.commitProblem() == null
            }

            else -> {
                false
            }
        }
}

@Serializable
internal data class CommitReview(
    val token: String,
    val author: String,
    val committer: String,
    val files: List<HistoryFile>,
    val comparison: HistoryDiff? = null,
) {
    fun validate(query: CommitQuery) {
        check(gitToken.matches(token) && (query.token.isEmpty() || query.token == token))
        for (person in listOf(author, committer)) {
            check(person.length <= 512 && person.none { it.isISOControl() } && identity.matches(person))
        }
        check(files.size in 1..200 && files.distinctBy { it.path }.size == files.size)
        check(files.all { it.path.split('/').all(::allowedSegment) && it.code in setOf("A", "D", "M") })
        check((comparison != null) == query.path.isNotEmpty())
        if (comparison != null) {
            check(files.any { it.path == query.path })
            comparison.validate(query.path)
        }
    }
}

@Immutable
internal data class GitCommitState(
    val status: GitStatus,
) {
    val review get() = checkNotNull(status.commit)
    val title get() = if (review.comparison == null) "Commit staged changes" else "Staged diff"
    val backLabel get() = if (review.comparison == null) "Back to Git" else "Back to commit"
}

internal sealed interface GitCommitIntent : GitIntent {
    data object Open : GitCommitIntent

    data class Edit(
        val message: String,
    ) : GitCommitIntent

    data class Diff(
        val path: String,
    ) : GitCommitIntent

    data object Submit : GitCommitIntent
}

/** A draft can survive a failed write, but its reviewed snapshot is always consumed. */
internal class RemoteGitCommit(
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
        if (git.status?.diff != null || git.log != null || git.branches != null || git.sync != null ||
            git.applying || git.branchAction != null
        ) {
            return
        }
        val clean = before.copy(error = null, message = null)
        val state = git.commit
        if (state == null) {
            if (intent != GitCommitIntent.Open) return
            request(clean, "Reading staged changes…") {
                val query = GitRequest(GitAction.PREPARE_COMMIT, commit = CommitQuery())
                val status = copies.git(target, resolved, query)
                clean.copy(git = RemoteGitState(commit = GitCommitState(status), commitDraft = git.commitDraft))
            }
            return
        }
        val review = state.review
        if (intent == ExplorerIntent.Back) {
            val next =
                review.comparison?.let {
                    GitCommitState(state.status.copy(commit = review.copy(comparison = null)))
                }
            publish(clean.copy(git = git.copy(commit = next)))
            return
        }
        if (review.comparison != null) return
        when (intent) {
            is GitCommitIntent.Edit -> {
                publish(clean.copy(git = git.copy(commitDraft = intent.message)))
            }

            is GitCommitIntent.Diff -> {
                if (review.files.none { it.path == intent.path }) return
                request(clean, "Reading staged diff…") {
                    val query =
                        GitRequest(GitAction.COMMIT_DIFF, commit = CommitQuery(review.token, path = intent.path))
                    val result = copies.git(target, resolved, query)
                    check(result.copy(commit = result.commit?.copy(comparison = null)) == state.status) {
                        "Staged review changed. Reopen Commit."
                    }
                    clean.copy(git = git.copy(commit = GitCommitState(result)))
                }
            }

            GitCommitIntent.Submit -> {
                if (git.commitDraft.commitProblem() != null) return
                val waiting = RemoteGitState(commitDraft = git.commitDraft, branchAction = GitAction.COMMIT)
                request(clean.copy(git = waiting), "Creating commit on the host…") {
                    val query =
                        GitRequest(GitAction.COMMIT, commit = CommitQuery(review.token, message = git.commitDraft))
                    val result = copies.git(target, resolved, query)
                    check(result.branch == state.status.branch && result.head != state.status.head) {
                        "Commit unconfirmed."
                    }
                    val message = "Committed ${result.head.take(8)} on ${result.branch}."
                    clean.copy(git = RemoteGitState(created = checkNotNull(result.created)), message = message)
                }
            }

            else -> {
                return
            }
        }
    }
}
