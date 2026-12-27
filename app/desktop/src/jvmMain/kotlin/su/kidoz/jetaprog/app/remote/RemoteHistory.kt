package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

internal const val HISTORY_PAGE_SIZE = 20
internal const val BLAME_PAGE_SIZE = 100

private fun String.historyPath(): Boolean = split('/').all(::allowedSegment)

internal fun String.validHistoryFilter(): Boolean = length <= 128 && none { it.isISOControl() }

@Serializable
internal data class HistoryQuery(
    val path: String = "",
    val author: String = "",
    val message: String = "",
    val offset: Int = 0,
    val anchor: String = "",
    val revision: String = "",
    val base: String = "",
    val file: String = "",
    val blame: Boolean = false,
    val line: Int = 0,
    val source: IntegrationTarget? = null,
) {
    fun valid(): Boolean {
        if (source != null &&
            (!source.valid() || source.head != anchor || path.isNotEmpty() || base.isNotEmpty() || blame)
        ) {
            return false
        }
        if (path.isNotEmpty() && !path.historyPath()) return false
        if (blame) {
            return path.isNotEmpty() && offset in 0 until MAX_FILE_BYTES && offset % BLAME_PAGE_SIZE == 0 &&
                (gitObject.matches(anchor) || (anchor.isEmpty() && offset == 0)) &&
                author.isEmpty() && message.isEmpty() && revision.isEmpty() && base.isEmpty() && file.isEmpty() &&
                line == 0
        }
        if (line != 0 && (line !in 1..MAX_FILE_BYTES || path.isEmpty() || anchor.isEmpty() || revision.isNotEmpty())) {
            return false
        }
        if (!author.validHistoryFilter() || !message.validHistoryFilter()) return false
        if (offset !in 0..Int.MAX_VALUE - HISTORY_PAGE_SIZE || offset % HISTORY_PAGE_SIZE != 0) return false
        if (anchor.isEmpty()) return offset == 0 && revision.isEmpty() && base.isEmpty() && file.isEmpty()
        if (!gitObject.matches(anchor)) return false
        if (revision.isEmpty()) return base.isEmpty() && file.isEmpty()
        if (base.isNotEmpty() && (!gitObject.matches(base) || base == revision)) return false
        if (file.isNotEmpty() && path.isNotEmpty() && file != path) return false
        return gitObject.matches(revision) && (file.isEmpty() || file.historyPath())
    }
}

@Serializable
internal data class HistoryCommit(
    val id: String,
    val author: String,
    val date: String,
    val subject: String,
) {
    fun validate(head: String) {
        check(gitObject.matches(id) && id.length == head.length)
        check(author.length <= 512 && date.length <= 64 && subject.length <= 1024)
    }
}

@Serializable
internal data class HistoryFile(
    val path: String,
    val code: String,
)

@Serializable
internal data class ReplayPlan(
    val current: String,
    val head: String,
    val revision: String,
    val token: String,
    val source: IntegrationTarget? = null,
) {
    val action get() = if (source == null) GitAction.REVERT else GitAction.CHERRY_PICK
    val branch get() = current.removePrefix("refs/heads/")

    fun valid(): Boolean =
        current.localRef() && gitToken.matches(token) && gitObject.matches(head) && gitObject.matches(revision) &&
            head.length == revision.length &&
            (source == null || (source.valid() && source.current == current && source.head == head && revision != head))
}

@Serializable
internal data class HistoryDetail(
    val revision: String,
    val parent: String,
    val message: String,
    val files: List<HistoryFile>,
    val limited: Boolean,
    val skipped: Int,
    val merge: Boolean = false,
    val replay: ReplayPlan? = null,
)

@Serializable
internal data class HistoryDiff(
    val path: String,
    val oldMode: String,
    val newMode: String,
    val left: String,
    val right: String,
) {
    fun reversed(): HistoryDiff = HistoryDiff(path, newMode, oldMode, right, left)

    fun validate(expected: String) {
        check(path == expected && oldMode in gitModes && newMode in gitModes)
        check(left.remoteTextProblem() == null && right.remoteTextProblem() == null)
    }
}

@Serializable
internal data class BlameRow(
    val commit: HistoryCommit,
    val text: String,
)

@Serializable
internal data class BlamePage(
    val total: Int,
    val offset: Int,
    val rows: List<BlameRow>,
    val digest: String,
) {
    fun validate(
        query: HistoryQuery,
        head: String,
    ) {
        check(gitObject.matches(head) && digest.matches(Regex("[a-f0-9]{64}")))
        check(offset == query.offset && total in 0..MAX_FILE_BYTES && (offset == 0 || offset < total))
        check(rows.size == minOf(BLAME_PAGE_SIZE, total - offset))
        check(rows.sumOf { it.text.encodeToByteArray().size } <= MAX_FILE_BYTES)
        rows.forEach {
            it.commit.validate(head)
            check('\n' !in it.text && '\u0000' !in it.text)
        }
    }
}

@Serializable
internal data class HistoryResult(
    val commits: List<HistoryCommit>? = null,
    val more: Boolean = false,
    val detail: HistoryDetail? = null,
    val comparison: HistoryDiff? = null,
    val blame: BlamePage? = null,
) {
    fun validate(
        query: HistoryQuery,
        head: String,
    ) {
        check(query.anchor.isEmpty() || query.anchor == head) { "HEAD changed. Refresh history." }
        check((blame != null) == query.blame)
        if (blame != null) {
            check(commits == null && !more && detail == null && comparison == null)
            blame.validate(query, head)
            return
        }
        check((commits != null) == query.revision.isEmpty())
        check((detail != null) == (query.revision.isNotEmpty() && query.file.isEmpty()))
        check((comparison != null) == query.file.isNotEmpty())
        check(!more || commits?.size == HISTORY_PAGE_SIZE)
        if (commits != null) {
            check(commits.size <= HISTORY_PAGE_SIZE && commits.distinctBy { it.id }.size == commits.size)
            check(head != "(initial)" || commits.isEmpty())
            commits.forEach { it.validate(head) }
        }
        if (detail != null) {
            detail.replay?.let { plan ->
                check(query.path.isEmpty() && query.base.isEmpty() && !detail.merge)
                check(!detail.limited && detail.skipped == 0 && detail.files.isNotEmpty())
                check(plan.valid() && plan.revision == detail.revision)
                check(plan.head == head && plan.source == query.source)
            }
            check(detail.revision == query.revision && (detail.parent.isEmpty() || gitObject.matches(detail.parent)))
            check(query.base.isEmpty() || detail.parent == query.base)
            check(detail.message.length <= 16384 && detail.skipped >= 0 && detail.files.size <= 200)
            check(query.path.isEmpty() || detail.files.all { it.path == query.path })
            check(detail.files.distinctBy { it.path }.size == detail.files.size)
            check(detail.files.all { it.path.historyPath() && it.code in setOf("A", "D", "M") })
        }
        comparison?.validate(query.file)
    }
}

@Immutable
internal data class IncomingHistory(
    val branches: BranchState,
    val integration: IntegrationState,
)

@Immutable
internal data class HistoryState(
    val query: HistoryQuery,
    val label: String,
    val commits: List<HistoryCommit>,
    val more: Boolean,
    val author: String = query.author,
    val message: String = query.message,
    val base: String = "",
    val detail: HistoryDetail? = null,
    val diff: HistoryDiff? = null,
    val previous: HistoryState? = null,
    val blame: BlamePage? = null,
    val selected: Int = 0,
    val jump: String = "",
    val direct: Boolean = false,
    val incoming: IncomingHistory? = null,
    val reviewing: Boolean = false,
) {
    val replay get() = detail?.replay?.takeIf { query.path.isEmpty() && base.isEmpty() && !direct }
    val reverting get() = reviewing && replay?.action == GitAction.REVERT
    val selectedIndex get() = if (blame == null || selected == 0) 0 else selected - blame.offset - 1
    val destination get() = jump.toIntOrNull()?.takeIf { blame != null && it in 1..blame.total }
    val pending get() = query.author != author || query.message != message
    val title get() =
        when {
            blame != null -> "Git blame"
            diff != null -> "Revision diff"
            reviewing -> if (reverting) "Review revert" else "Review cherry-pick"
            detail != null && base.isNotEmpty() -> "Compare revisions"
            detail != null -> "Commit details"
            incoming != null -> "Incoming commits"
            query.line > 0 -> "Line history"
            query.path.isNotEmpty() -> "File history"
            else -> "Git history"
        }
    val backLabel get() =
        when {
            diff != null -> "Back to files"
            reviewing -> "Back to commit"
            direct -> if (previous == null) "Back to Git" else "Back to blame"
            detail != null -> "Back to history"
            incoming != null -> "Back to comparison"
            previous?.blame != null -> "Back to blame"
            previous != null -> "Back to commit"
            query.path.isNotEmpty() -> "Back to preview"
            else -> "Back to Git"
        }
}

internal sealed interface HistoryIntent : GitIntent {
    data object Open : HistoryIntent

    data object Created : HistoryIntent

    data object Blame : HistoryIntent

    data class SelectLine(
        val number: Int,
    ) : HistoryIntent

    data class JumpInput(
        val text: String,
    ) : HistoryIntent

    data object Jump : HistoryIntent

    data object InspectLine : HistoryIntent

    data object LineHistory : HistoryIntent

    data class Filter(
        val author: String,
        val message: String,
    ) : HistoryIntent

    data object Search : HistoryIntent

    data object Reset : HistoryIntent

    data class Page(
        val next: Boolean,
    ) : HistoryIntent

    data class Inspect(
        val id: String,
    ) : HistoryIntent

    data object ReviewReplay : HistoryIntent

    data object SetBase : HistoryIntent

    data object ClearBase : HistoryIntent

    data class ShowFile(
        val path: String,
    ) : HistoryIntent

    data class Diff(
        val path: String,
    ) : HistoryIntent
}

/** Browse immutable revisions. Returning from a comparison reuses the loaded page and its filters. */
internal class RemoteHistory(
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
        val clean = before.copy(error = null, message = null)
        val git = clean.git ?: RemoteGitState()
        val state = git.log

        fun withHistory(next: HistoryState?) =
            clean.copy(git = if (next == null && clean.preview != null) null else git.copy(log = next))

        suspend fun fetch(query: HistoryQuery): GitStatus =
            copies.git(target, resolved, GitRequest(GitAction.HISTORY, history = query))

        fun page(
            query: HistoryQuery,
            previous: HistoryState? = null,
            base: String = "",
            select: Int? = null,
        ) {
            if (!query.valid()) return
            request(clean, "Reading Git history…") {
                val status = fetch(query)
                val result = checkNotNull(status.history)
                val pinned = query.copy(anchor = status.head.takeUnless { it == "(initial)" }.orEmpty())
                val blame = result.blame
                if (select != null) {
                    check(blame != null && select - blame.offset in 1..blame.rows.size) { "Invalid blame range." }
                }
                withHistory(
                    HistoryState(
                        pinned,
                        query.source?.let { "${it.name} → ${it.branch}" } ?: status.label,
                        result.commits.orEmpty(),
                        result.more,
                        base = if (state?.query?.anchor == status.head) base else "",
                        previous = previous,
                        incoming = state?.incoming,
                        blame = blame,
                        selected = if (blame == null || blame.rows.isEmpty()) 0 else select ?: (blame.offset + 1),
                    ),
                )
            }
        }

        if (state == null) {
            if (intent == HistoryIntent.Created && git.created != null) {
                val created = git.created
                request(clean, "Reading new commit…") {
                    val query = HistoryQuery(anchor = created.id)
                    val result = fetch(query.copy(revision = created.id))
                    val detail = checkNotNull(result.history?.detail)
                    withHistory(
                        HistoryState(query, result.label, listOf(created), false, detail = detail, direct = true),
                    )
                }
            }
            if (intent == HistoryIntent.Blame && before.preview != null && before.git == null) {
                page(HistoryQuery(path = before.preview.path, blame = true))
            }
            if (intent == HistoryIntent.Open && (before.git != null || before.preview != null) &&
                git.status?.diff == null
            ) {
                page(HistoryQuery(path = before.preview?.path.orEmpty()))
            }
            return
        }
        val detail = state.detail
        if (intent == ExplorerIntent.Back) {
            val origin = state.incoming
            if (origin != null && detail == null) {
                publish(
                    clean
                        .copy(git = git.copy(log = null, branches = origin.branches, integration = origin.integration)),
                )
                return
            }
            val next =
                when {
                    state.diff != null -> state.copy(diff = null)
                    state.reviewing -> state.copy(reviewing = false)
                    state.direct -> state.previous
                    detail != null -> state.copy(detail = null)
                    else -> state.previous
                }
            publish(withHistory(next))
            return
        }
        if (state.diff != null) return
        val query = state.query
        val blame = state.blame
        if (blame != null) {
            val row = blame.rows.getOrNull(state.selectedIndex)
            when (intent) {
                is HistoryIntent.JumpInput -> {
                    if (intent.text.length <= 7 && intent.text.all { it in '0'..'9' }) {
                        publish(withHistory(state.copy(jump = intent.text)))
                    }
                }

                HistoryIntent.Jump -> {
                    val number = state.destination ?: return
                    val offset = (number - 1) / BLAME_PAGE_SIZE * BLAME_PAGE_SIZE
                    if (offset == blame.offset) {
                        publish(withHistory(state.copy(selected = number, jump = "")))
                    } else {
                        page(query.copy(offset = offset), select = number)
                    }
                }

                is HistoryIntent.SelectLine -> {
                    if (intent.number - blame.offset in 1..blame.rows.size) {
                        publish(withHistory(state.copy(selected = intent.number, jump = "")))
                    }
                }

                is HistoryIntent.Page -> {
                    val offset = blame.offset + if (intent.next) BLAME_PAGE_SIZE else -BLAME_PAGE_SIZE
                    if (offset in 0 until blame.total) page(query.copy(offset = offset))
                }

                HistoryIntent.Search -> {
                    page(HistoryQuery(path = query.path, blame = true))
                }

                HistoryIntent.LineHistory -> {
                    if (row != null) page(query.copy(blame = false, offset = 0, line = state.selected), state)
                }

                HistoryIntent.InspectLine -> {
                    if (row == null) return
                    val input = HistoryQuery(anchor = query.anchor)
                    request(clean, "Reading changed files…") {
                        val result = fetch(input.copy(revision = row.commit.id))
                        withHistory(
                            HistoryState(
                                input,
                                state.label,
                                listOf(row.commit),
                                false,
                                detail = checkNotNull(result.history?.detail),
                                previous = state,
                                direct = true,
                            ),
                        )
                    }
                }

                else -> {
                    return
                }
            }
            return
        }
        // A traced line may have a different path in an earlier revision.
        val inspection = if (query.line == 0) query else HistoryQuery(anchor = query.anchor)
        if (detail != null) {
            if (state.reviewing && intent !is HistoryIntent.Diff) return
            when (intent) {
                HistoryIntent.ReviewReplay -> {
                    if (state.replay != null) publish(withHistory(state.copy(reviewing = true)))
                }

                HistoryIntent.SetBase -> {
                    if (!state.direct &&
                        state.incoming == null
                    ) {
                        publish(withHistory(state.copy(base = detail.revision, detail = null)))
                    }
                }

                is HistoryIntent.ShowFile -> {
                    if (state.incoming == null && inspection.path.isEmpty() &&
                        detail.files.any { it.path == intent.path }
                    ) {
                        page(HistoryQuery(path = intent.path, anchor = query.anchor), state)
                    }
                }

                is HistoryIntent.Diff -> {
                    if (detail.files.none { it.path == intent.path }) return
                    request(clean, "Comparing remote revisions…") {
                        val input = inspection.copy(revision = detail.revision, base = state.base, file = intent.path)
                        val comparison = checkNotNull(fetch(input).history?.comparison)
                        withHistory(state.copy(diff = if (state.reverting) comparison.reversed() else comparison))
                    }
                }

                else -> {
                    return
                }
            }
            return
        }
        val first =
            if (query.source != null) {
                HistoryQuery(anchor = query.anchor, source = query.source)
            } else if (query.line == 0) {
                HistoryQuery(path = query.path)
            } else {
                query.copy(offset = 0, author = "", message = "")
            }
        when (intent) {
            is HistoryIntent.Filter -> {
                publish(withHistory(state.copy(author = intent.author, message = intent.message)))
            }

            HistoryIntent.Reset -> {
                page(first, state.previous, state.base)
            }

            HistoryIntent.Search -> {
                val input = first.copy(author = state.author, message = state.message)
                page(input, state.previous, state.base)
            }

            is HistoryIntent.Page -> {
                if (state.pending || (intent.next && !state.more)) return
                val delta = if (intent.next) HISTORY_PAGE_SIZE else -HISTORY_PAGE_SIZE
                page(query.copy(offset = query.offset + delta), state.previous, state.base)
            }

            HistoryIntent.ClearBase -> {
                publish(withHistory(state.copy(base = "")))
            }

            is HistoryIntent.Inspect -> {
                if (state.base == intent.id || state.commits.none { it.id == intent.id }) return
                request(clean, "Reading changed files…") {
                    val input = inspection.copy(revision = intent.id, base = state.base)
                    withHistory(state.copy(detail = checkNotNull(fetch(input).history?.detail)))
                }
            }

            else -> {
                return
            }
        }
    }
}
