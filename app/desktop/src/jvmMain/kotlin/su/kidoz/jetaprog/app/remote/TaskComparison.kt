package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText

internal const val MAX_COMPARE_TASKS = 3

internal data class TaskResult(
    val record: TaskRecord,
    val status: GitStatus,
    val commits: HistoryDetail?,
) {
    val task get() = record.task
    val entries = status.entries.associateBy { it.path }
    val committed = commits?.files.orEmpty().associateBy { it.path }
    val paths = entries.keys + committed.keys
    val partial = status.limited || status.skipped > 0 || commits?.limited == true || (commits?.skipped ?: 0) > 0

    fun layers(path: String): String {
        val entry = entries[path]
        if (entry?.codes == "UU") return "Conflict"
        return buildList {
            if (path in committed) add("Commit")
            if (entry?.reviewable(true) == true) add("Index")
            if (entry?.reviewable(false) == true) add("Worktree")
        }.joinToString(" + ").ifEmpty { "—" }
    }
}

internal data class ResultPath(
    val path: String,
    val owners: List<TaskResult>,
    val collision: Boolean,
) {
    val conflict = owners.any { it.entries[path]?.codes == "UU" }
    val overlap = owners.size > 1 || collision
    val warning =
        when {
            conflict -> "Unresolved Git conflict"
            collision -> "File and directory overlap"
            overlap -> "Possible conflict"
            else -> null
        }
}

internal fun resultPaths(results: List<TaskResult>): List<ResultPath> {
    val owners = results.flatMap { result -> result.paths.map { it to result } }.groupBy({ it.first }, { it.second })
    val collisions = mutableSetOf<String>()
    for ((path, tasks) in owners) {
        var slash = path.indexOf('/')
        while (slash >= 0) {
            val parent = path.take(slash)
            if (owners[parent]?.any { other -> tasks.any { it !== other } } == true) {
                collisions += parent
                collisions += path
            }
            slash = path.indexOf('/', slash + 1)
        }
    }
    return owners
        .map { (path, tasks) -> ResultPath(path, tasks, path in collisions) }
        .sortedWith(compareByDescending<ResultPath> { it.conflict }.thenByDescending { it.overlap }.thenBy { it.path })
}

internal data class TaskDiff(
    val path: String,
    val left: String,
    val right: String,
    val finding: String?,
    val needsReview: Boolean,
    val diff: DiskDiff,
)

@Immutable
internal data class TaskComparison(
    val ids: List<String> = emptyList(),
    val results: List<TaskResult> = emptyList(),
    val overlapsOnly: Boolean = false,
    val detail: TaskDiff? = null,
    val busy: Boolean = false,
    val error: String? = null,
) {
    val paths = resultPaths(results)
    val overlaps = paths.count { it.overlap }

    fun earlier(id: String): TaskComparison {
        val index = results.indexOfFirst { it.task.id == id }
        if (index <= 0) return this
        val next = results.toMutableList()
        next.add(index - 1, next.removeAt(index))
        return copy(ids = next.map { it.task.id }, results = next, error = null)
    }

    fun order(): String =
        buildString {
            appendLine("Integration order · read-only snapshot")
            results.forEachIndexed { index, result ->
                appendLine(
                    "${index + 1}. ${result.task.branch} · ${result.status.head} · ${result.record.target.label}",
                )
                if (result.entries.isNotEmpty()) appendLine("   Review uncommitted changes before integration.")
                if (result.partial) appendLine("   Partial list · paths omitted")
                if (result.status.pendingReplay != null) appendLine("   Git operation in progress")
            }
            paths.filter { it.warning != null }.forEach { appendLine("${it.warning} · ${it.path}") }
        }
}

internal sealed interface ComparisonIntent : DashboardIntent {
    data object Open : ComparisonIntent

    data object Back : ComparisonIntent

    data object Read : ComparisonIntent

    data object Filter : ComparisonIntent

    data class Pick(
        val id: String,
    ) : ComparisonIntent

    data class Earlier(
        val id: String,
    ) : ComparisonIntent

    data class Inspect(
        val path: String,
        val ids: List<String>,
    ) : ComparisonIntent
}

internal fun TaskRecord.eligibleForComparison(workspaces: List<SavedWorkspace>): Boolean =
    !task.active && workspaces.count { it.target == target && it.resolved == resolved } == 1

internal fun TaskRecord.compatibleWith(selected: List<TaskRecord>): Boolean =
    selected.size < MAX_COMPARE_TASKS &&
        selected.all {
            it.target.host == target.host && it.target.port == target.port && it.resolved != resolved
        }

internal class TaskComparisonModel(
    private val copies: RemoteCopies,
    private val scope: CoroutineScope,
    private val dashboard: MutableStateFlow<DashboardState>,
) {
    private var reading: Job? = null

    fun dispatch(
        intent: ComparisonIntent,
        archive: TaskArchive,
    ) {
        val state = dashboard.value
        if (state.history == null || state.coordination != null) return
        val current = state.comparison

        fun publish(next: TaskComparison?) = dashboard.update { it.copy(comparison = next) }
        if (current == null) {
            if (intent == ComparisonIntent.Open) publish(TaskComparison())
            return
        }
        if (intent == ComparisonIntent.Back) {
            reading?.cancel()
            publish(
                when {
                    current.busy -> current.copy(busy = false)
                    current.detail != null -> current.copy(detail = null)
                    current.results.isNotEmpty() -> TaskComparison(current.ids)
                    else -> null
                },
            )
            return
        }
        if (current.busy || current.detail != null) return
        val records = archive.records.filter { it.eligibleForComparison(state.workspaces) }.associateBy { it.task.id }
        val selected = current.ids.mapNotNull(records::get)
        when (intent) {
            ComparisonIntent.Open, ComparisonIntent.Back -> {
                return
            }

            is ComparisonIntent.Pick -> {
                if (current.results.isNotEmpty()) return
                val ids =
                    when {
                        intent.id in current.ids -> current.ids - intent.id
                        records[intent.id]?.compatibleWith(selected) == true -> current.ids + intent.id
                        else -> return
                    }
                publish(TaskComparison(ids))
            }

            ComparisonIntent.Read -> {
                if (selected.size !in 2..MAX_COMPARE_TASKS || selected.size != current.ids.size) {
                    publish(TaskComparison(selected.map { it.task.id }, error = "Choose two or three available tasks."))
                    return
                }
                read(TaskComparison(current.ids)) {
                    TaskComparison(current.ids, copies.compareTasks(selected))
                }
            }

            ComparisonIntent.Filter -> {
                publish(current.copy(overlapsOnly = !current.overlapsOnly))
            }

            is ComparisonIntent.Earlier -> {
                publish(current.earlier(intent.id))
            }

            is ComparisonIntent.Inspect -> {
                val path = current.paths.singleOrNull { it.path == intent.path } ?: return
                val owners = path.owners.filter { it.task.id in intent.ids }
                if (owners.size !in 1..2 || owners.size != intent.ids.size || path.conflict) return
                read(current) {
                    current.copy(detail = copies.compareFile(owners, path.path), error = null)
                }
            }
        }
    }

    private fun read(
        before: TaskComparison,
        block: suspend () -> TaskComparison,
    ) {
        val waiting = before.copy(busy = true, error = null)
        dashboard.update { it.copy(comparison = waiting) }
        reading =
            scope.launch {
                val next =
                    try {
                        block()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        val message =
                            (failure as? IllegalStateException)?.message ?: "Unable to compare. Check Git and SSH."
                        before.copy(error = message)
                    }
                dashboard.update { if (it.comparison === waiting) it.copy(comparison = next) else it }
            }
    }
}

private const val STALE_RESULTS = "Checkout changed. Refresh results and check the original branches."

private suspend fun RemoteCopies.worktreeRows(record: TaskRecord): WorktreeList =
    checkNotNull(git(record.target, record.resolved, GitRequest(GitAction.WORKTREES)).worktrees)

private fun WorktreeList.match(record: TaskRecord): WorktreeEntry {
    val row = entries.singleOrNull { it.path == record.resolved }
    check(row != null) { "Select linked worktrees from the same Git repository." }
    check(row.available && row.branch == record.task.branch && gitObject.matches(row.head)) { STALE_RESULTS }
    return row
}

private suspend fun RemoteCopies.checkedGit(
    record: TaskRecord,
    head: String,
    request: GitRequest,
): GitStatus {
    val result = git(record.target, record.resolved, request)
    check(result.branch == record.task.branch && result.head == head) { STALE_RESULTS }
    return result
}

/** Read saved checkouts only. Git validates the starting commit against each current branch tip. */
internal suspend fun RemoteCopies.compareTasks(records: List<TaskRecord>): List<TaskResult> {
    require(records.size in 2..MAX_COMPARE_TASKS)
    records.forEachIndexed { index, record ->
        require(!record.task.active && record.compatibleWith(records.take(index)))
    }
    val list = worktreeRows(records.first())
    val rows = records.map { list.match(it) }
    return records.zip(rows) { record, row ->
        val status = checkedGit(record, row.head, GitRequest(GitAction.STATUS))
        val detail =
            if (row.head == record.task.base) {
                null
            } else {
                checkNotNull(checkedGit(record, row.head, TaskReview(record.task).query(row)).history?.detail)
            }
        TaskResult(record, status, detail)
    }
}

private data class FileVersion(
    val text: String,
    val mode: String,
) {
    fun label(name: String) = if (mode == "000000") "$name · absent" else "$name · $mode"
}

private data class ResultText(
    val start: FileVersion,
    val end: FileVersion,
)

private suspend fun RemoteCopies.resultText(
    result: TaskResult,
    row: WorktreeEntry,
    path: String,
): ResultText {
    val record = result.record
    val head = result.status.head
    check(row.head == head) { STALE_RESULTS }
    val status = checkedGit(record, head, GitRequest(GitAction.STATUS))
    check(status == result.status) { STALE_RESULTS }
    val layers = mutableListOf<ResultText>()
    if (path in result.committed) {
        val request = TaskReview(record.task).query(row, path)
        val diff = checkNotNull(checkedGit(record, head, request).history?.comparison)
        layers += ResultText(FileVersion(diff.left, diff.oldMode), FileVersion(diff.right, diff.newMode))
    }
    val entry = result.entries[path]
    for (staged in listOf(true, false)) {
        if (entry?.reviewable(staged) != true) continue
        val review = checkedGit(record, head, GitRequest(GitAction.REVIEW, path, staged))
        check(review.copy(diff = null) == status) { STALE_RESULTS }
        val diff = checkNotNull(review.diff)
        layers += ResultText(FileVersion(diff.left, diff.oldMode), FileVersion(diff.right, diff.newMode))
    }
    check(
        layers.isNotEmpty() &&
            layers.zipWithNext().all { (left, right) ->
                left.end == right.start
            },
    ) { STALE_RESULTS }
    return ResultText(layers.first().start, layers.last().end)
}

private data class Finding(
    val message: String,
    val warning: Boolean = true,
)

private fun ResultText.finding(
    other: ResultText,
    checkActive: () -> Unit,
): Finding {
    if (end == other.end) return Finding("Identical results", warning = false)
    if (start != other.start) return Finding("Different starting versions. Check the merge base manually.")
    if (end.mode == "000000" || other.end.mode == "000000") return Finding("Possible conflict · deletion and edit")
    if (start.mode == "000000") return Finding("Possible conflict · both tasks added this path")
    val plan = mergePlan(end.text, other.end.text, start.text, checkActive)
    val overlap = plan.blocks.firstOrNull { it.automatic == null }
    return when {
        overlap != null -> Finding("Possible conflict near starting line ${overlap.line}")
        end.mode != other.end.mode -> Finding("File modes differ")
        else -> Finding("No competing text edits detected", warning = false)
    }
}

private suspend fun RemoteCopies.compareFile(
    results: List<TaskResult>,
    path: String,
): TaskDiff {
    val list = worktreeRows(results.first().record)
    val versions = results.map { resultText(it, list.match(it.record), path) }
    return withContext(Dispatchers.Default) {
        val first = versions.first()
        val second = versions.getOrNull(1)
        val left = if (second == null) first.start else first.end
        val right = second?.end ?: first.end
        val name = if (second == null) "Start · ${results.first().task.base.take(8)}" else results.first().task.branch
        val finding = second?.let { first.finding(it) { ensureActive() } }
        TaskDiff(
            path,
            left.label(name),
            right.label(results.last().task.branch),
            finding?.message,
            finding?.warning == true,
            compareDiskText(left.text, right.text) { ensureActive() },
        )
    }
}
