package su.kidoz.jetaprog.app.debug

import su.kidoz.jetaprog.app.SourceLineAlignment
import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import su.kidoz.jetaprog.editor.undo.EditMetadata
import kotlin.math.min

/** Only a deleted line needs its old marker back. Surviving markers keep subsequent user edits. */
internal class BreakpointHistory(
    val file: String,
    val markers: List<BreakpointView>,
) : EditMetadata

/** Return null when the editor change does not move, remove or restore any breakpoints. */
internal fun remapBreakpoints(
    file: String,
    before: String,
    after: String,
    current: List<BreakpointView>,
    history: BreakpointHistory?,
): List<BreakpointView>? {
    if (history == null && current.none { it.file == file }) return null
    val change = changedLines(before, after) ?: return null
    val updated =
        current.mapNotNullTo(mutableListOf()) { bp ->
            if (bp.file != file) return@mapNotNullTo bp
            val line = change.destination(bp.line) ?: return@mapNotNullTo null
            if (line == bp.line) bp else bp.copy(line = line, verified = false, message = null)
        }
    if (history?.file == file) {
        for (saved in history.markers) {
            if (change.inserted(saved.line) && updated.none { it.id == saved.id }) {
                updated += saved.copy(verified = false, message = null)
            }
        }
    }
    return updated.takeUnless { it == current }
}

/** Trim unchanged text first. Ordinary keystrokes need no line lists or diff table. */
private fun changedLines(
    before: String,
    after: String,
): BreakpointLines? {
    var start = 0
    val limit = min(before.length, after.length)
    while (start < limit && before[start] == after[start]) start++
    var end = before.length
    var nextEnd = after.length
    while (end > start && nextEnd > start && before[end - 1] == after[nextEnd - 1]) {
        end--
        nextEnd--
    }
    if (!before.hasBreak(start, end) && !after.hasBreak(start, nextEnd)) return null

    // Include the boundary rows, so splitting before an indented statement follows that statement.
    val from = before.lastIndexOf('\n', start - 1) + 1
    val until = before.indexOf('\n', end).let { if (it < 0) before.length else it }
    val first = 1 + before.countBreaks(from)
    val old = before.substring(from, until).split('\n').map(String::trim)
    val new = after.substring(from, nextEnd + (until - end)).split('\n').map(String::trim)
    return BreakpointLines(first, old, new).also { it.match() }
}

private fun String.hasBreak(
    start: Int,
    end: Int,
): Boolean {
    for (i in start until end) if (this[i] == '\n') return true
    return false
}

private fun String.countBreaks(end: Int): Int {
    var count = 0
    for (i in 0 until end) if (this[i] == '\n') count++
    return count
}

/** Unchanged rows and paired replacements map one-to-one. A gap represents deletion or insertion. */
private class BreakpointLines(
    private val first: Int,
    old: List<String>,
    new: List<String>,
) : SourceLineAlignment(old, new) {
    private val destinations = IntArray(old.size) { -1 }
    private val occupied = BooleanArray(new.size)

    override fun context(
        i: Int,
        j: Int,
    ) {
        destinations[i] = j
        occupied[j] = true
    }

    override fun changes(
        i: Int,
        a: Int,
        j: Int,
        b: Int,
    ) {
        repeat(min(a - i, b - j)) { offset -> context(i + offset, j + offset) }
    }

    fun match() {
        align()
        // Move Line appears as a delete and an insert. Match detached nonblank rows in source order.
        if (destinations.none { it < 0 } || occupied.all { it }) return
        val available = mutableMapOf<String, ArrayDeque<Int>>()
        right.forEachIndexed { index, text ->
            if (!occupied[index] && text.isNotEmpty()) available.getOrPut(text) { ArrayDeque() }.addLast(index)
        }
        left.forEachIndexed { index, text ->
            if (destinations[index] < 0) available[text]?.removeFirstOrNull()?.let { context(index, it) }
        }
    }

    fun destination(line: Int): Int? =
        when {
            line < first -> line
            line - first >= left.size -> line + (right.size - left.size)
            else -> destinations[line - first].takeIf { it >= 0 }?.plus(first)
        }

    fun inserted(line: Int): Boolean = occupied.getOrNull(line - first) == false
}
