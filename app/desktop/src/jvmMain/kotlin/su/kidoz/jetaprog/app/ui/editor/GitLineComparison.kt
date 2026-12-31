package su.kidoz.jetaprog.app.ui.editor

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.app.SourceLineAlignment
import su.kidoz.jetaprog.editor.state.LineChangeMarker
import su.kidoz.jetaprog.vcs.GitAttribution
import su.kidoz.jetaprog.vcs.GitLineHistory

// Keep the terminator so an EOF-only edit is visible. CRLF and LF represent the same Git line.
internal fun gitRows(text: String): List<String> {
    check(text.length <= 2_000_000 && '\u0000' !in text) { "Line inspection requires a small text file." }
    val rows = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        check(rows.size < 100_000) { "Too many lines for inspection." }
        val end = text.indexOf('\n', start)
        if (end < 0) {
            rows += text.substring(start)
            break
        }
        rows +=
            if (end > start &&
                text[end - 1] == '\r'
            ) {
                text.substring(start, end - 1) + "\n"
            } else {
                text.substring(start, end + 1)
            }
        start = end + 1
    }
    return rows
}

/** Ranges in the two source texts. A deletion stays at its gap even when painted on an adjacent row. */
internal data class GitEdit(
    val oldStart: Int,
    val newStart: Int,
    val before: List<String>,
    val after: List<String>,
) {
    val oldLines = oldStart until oldStart + before.size
    val newLines = newStart until newStart + after.size
    val marker =
        when {
            after.isEmpty() -> LineChangeMarker.DELETED
            before.isEmpty() -> LineChangeMarker.ADDED
            else -> LineChangeMarker.MODIFIED
        }
    val anchor = if (after.isEmpty()) (newStart - 1).coerceAtLeast(0) else newStart

    fun restrictTo(range: IntRange): GitEdit {
        if (after.isEmpty() || (before.isNotEmpty() && before.size != after.size)) return this
        val from = maxOf(0, range.first - newStart)
        val until = minOf(after.size, range.last + 1 - newStart)
        return GitEdit(
            if (before.isEmpty()) oldStart else oldStart + from,
            newStart + from,
            if (before.isEmpty()) before else before.subList(from, until),
            after.subList(from, until),
        )
    }
}

internal class GitLineComparison(
    base: List<String>,
    current: List<String>,
    checkActive: () -> Unit = {},
) : SourceLineAlignment(base, current, checkActive) {
    private val source = IntArray(current.size) { -1 }
    private val changed = mutableMapOf<Int, GitEdit>()
    private val deleted = mutableMapOf<Int, GitEdit>()
    val markers: Map<Int, LineChangeMarker>

    init {
        align()
        markers =
            buildMap {
                changed.forEach { (line, edit) -> put(line, edit.marker) }
                deleted.values.forEach { put(it.anchor, it.marker) }
            }
    }

    override fun context(
        i: Int,
        j: Int,
    ) {
        if (j % 512 == 0) checkActive()
        source[j] = i
    }

    override fun changes(
        i: Int,
        a: Int,
        j: Int,
        b: Int,
    ) {
        if (i == a && j == b) return
        val edit = GitEdit(i, j, left.subList(i, a), right.subList(j, b))
        if (j == b) deleted[j] = edit
        for (line in j until b) changed[line] = edit
    }

    fun baseLine(line: Int): Int? = source.getOrNull(line)?.takeIf { it >= 0 }

    fun markerEdits(line: Int): List<GitEdit> =
        listOfNotNull(if (line == 0) deleted[0] else null, changed[line], deleted[line + 1])

    fun deletedBefore(line: Int): GitEdit? = deleted[line]

    fun edit(line: Int): GitEdit? = changed[line]
}

internal fun selectedGitLines(
    index: EditorLineIndex,
    start: Int,
    end: Int,
): IntRange {
    val first = minOf(start, end)
    val last = maxOf(start, end)
    return index.lineOfOffset(first)..index.lineOfOffset(maxOf(first, last - 1))
}

internal data class LineReview(
    val lines: IntRange,
    val local: GitEdit? = null,
    val attribution: GitAttribution? = null,
)

private const val PAGE_SIZE = 100

/** Cache lifetime is one file at one HEAD. A visible row and an open preview may request the same page. */
internal class GitLinePages(
    private val history: GitLineHistory,
) {
    val base = gitRows(history.text)
    private val pages = linkedMapOf<Int, List<GitAttribution>>()
    private val mutex = Mutex()

    suspend fun attribution(line: Int): GitAttribution =
        mutex.withLock {
            val first = line / PAGE_SIZE * PAGE_SIZE
            val page =
                pages[first] ?: run {
                    val result = history.blame(first until minOf(base.size, first + PAGE_SIZE))
                    check(result.indices.all { result[it].text == base[first + it].removeSuffix("\n") }) {
                        "Git returned different text. Reopen this file to refresh."
                    }
                    if (pages.size >= 12) pages.remove(pages.keys.first())
                    pages[first] = result
                    result
                }
            page[line - first]
        }

    suspend fun reviews(
        range: IntRange,
        comparison: GitLineComparison?,
    ): List<LineReview> {
        check(range.last - range.first < 2000) { "Select up to 2,000 lines at a time." }
        val items = mutableListOf<LineReview>()
        for (line in range) {
            currentCoroutineContext().ensureActive()
            if (line > range.first) {
                comparison?.deletedBefore(line)?.let { items += LineReview(line..line, local = it) }
            }
            val change = comparison?.edit(line)
            if (change != null) {
                if (line == range.first || line == change.newStart) {
                    items += LineReview(change.newLines, local = change.restrictTo(range))
                }
                continue
            }
            val source = if (comparison == null) line else comparison.baseLine(line) ?: continue
            val row = attribution(source)
            val last = items.lastOrNull()
            val prior = last?.attribution
            if (last != null && prior != null && prior.origin == row.origin && prior.previous == row.previous &&
                last.lines.last + 1 == line && prior.originalLine + line - last.lines.first == row.originalLine
            ) {
                items[items.lastIndex] = last.copy(lines = last.lines.first..line)
            } else {
                items += LineReview(line..line, attribution = row)
            }
        }
        return items
    }

    // Only the active card needs its parent. Keep the last comparison while stepping between related lines.
    private val historyMutex = Mutex()
    private var previous: Pair<GitAttribution, GitLineComparison>? = null

    suspend fun historical(review: LineReview): GitEdit =
        historyMutex.withLock {
            val row = checkNotNull(review.attribution)
            val start = row.originalLine
            val range = start..start + (review.lines.last - review.lines.first)
            val parent = row.previous
            val comparison =
                previous?.takeIf { it.first.origin == row.origin && it.first.previous == parent }?.second ?: run {
                    val after = gitRows(history.read(row.origin))
                    val before = if (parent == null) emptyList() else gitRows(history.read(parent))
                    val context = currentCoroutineContext()
                    GitLineComparison(before, after) { context.ensureActive() }.also { previous = row to it }
                }
            val edit = comparison.edit(start)
            check(
                edit != null && range.last in edit.newLines &&
                    edit.after[start - edit.newStart].removeSuffix("\n") == row.text,
            ) {
                "The original change could not be matched reliably."
            }
            edit.restrictTo(range)
        }
}
