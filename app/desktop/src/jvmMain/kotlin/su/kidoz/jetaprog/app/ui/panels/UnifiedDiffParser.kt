package su.kidoz.jetaprog.app.ui.panels

/** A single side of a parsed unified diff. */
internal enum class DiffKind { CONTEXT, ADD, DELETE, HUNK }

internal data class DiffLine(
    val number: Int?,
    val sign: Char,
    val text: String,
    val kind: DiffKind,
    /** Index of the paired line on the opposite side for intraline diffing. */
    val counterpart: Int? = null,
)

/** Parses aligned rows, retaining independent line numbers, hunk separators, and gaps on the shorter side. */
internal fun parseUnifiedDiff(
    diff: String,
    checkActive: () -> Unit = {},
): Pair<List<DiffLine>, List<DiffLine>> {
    val old = mutableListOf<DiffLine>()
    val new = mutableListOf<DiffLine>()
    val deleted = mutableListOf<DiffLine>()
    val added = mutableListOf<DiffLine>()
    val gap = DiffLine(null, ' ', "", DiffKind.CONTEXT)

    fun flushChanges() {
        repeat(maxOf(deleted.size, added.size)) { index ->
            val paired = index < deleted.size && index < added.size
            val row = old.size
            old += deleted.getOrNull(index)?.copy(counterpart = if (paired) row else null) ?: gap
            new += added.getOrNull(index)?.copy(counterpart = if (paired) row else null) ?: gap
        }
        deleted.clear()
        added.clear()
    }
    var oldNumber = 0
    var newNumber = 0
    var inHunk = false
    var remaining = 0
    val header = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@(.*)$""")
    var cursor = 0
    while (cursor < diff.length) {
        val start = cursor
        while (cursor < diff.length && diff[cursor] != '\n' && diff[cursor] != '\r') cursor++
        val end = cursor
        if (cursor < diff.length && diff[cursor++] == '\r' && diff.getOrNull(cursor) == '\n') cursor++
        if (remaining-- == 0) {
            checkActive()
            remaining = CANCELLATION_INTERVAL
        }
        if (start == end) continue
        val line = if (diff[start] == '@' && diff.startsWith("@@ ", start)) diff.substring(start, end) else null
        val match = line?.let(header::find)
        if (match != null) {
            flushChanges()
            val nextOld = match.groupValues[1].toInt()
            val nextNew = match.groupValues[2].toInt()
            if (old.isNotEmpty()) {
                val skipped = (nextOld - oldNumber).coerceAtLeast(0)
                val contextHint = match.groupValues[3].trim()
                val label =
                    buildString {
                        if (skipped > 0) {
                            append("⋯ $skipped unchanged ${if (skipped == 1) "line" else "lines"}")
                        } else {
                            append(line.trim())
                        }
                        if (contextHint.isNotEmpty()) {
                            append("  ·  ")
                            append(contextHint)
                        }
                    }
                val separator = DiffLine(number = null, sign = ' ', text = label, kind = DiffKind.HUNK)
                old += separator
                new += separator
            }
            oldNumber = nextOld
            newNumber = nextNew
            inHunk = true
        } else if (inHunk) {
            when (diff[start]) {
                '-' -> {
                    deleted += DiffLine(oldNumber++, '-', diff.substring(start + 1, end), DiffKind.DELETE)
                }

                '+' -> {
                    added += DiffLine(newNumber++, '+', diff.substring(start + 1, end), DiffKind.ADD)
                }

                ' ' -> {
                    flushChanges()
                    val context = DiffLine(oldNumber++, ' ', diff.substring(start + 1, end), DiffKind.CONTEXT)
                    old += context
                    new += if (context.number == newNumber) context else context.copy(number = newNumber)
                    newNumber++
                }

                '\\' -> {
                    // Git's no-final-newline marker is metadata, not a source line.
                    continue
                }

                else -> {
                    flushChanges()
                    inHunk = false
                }
            }
        }
    }
    flushChanges()
    return old to new
}

/**
 * Returns the starting row index of each contiguous changed block (ADD/DELETE) in aligned diff lines.
 */
internal fun changeBlockIndices(
    oldLines: List<DiffLine>,
    newLines: List<DiffLine>,
): List<Int> {
    val indices = mutableListOf<Int>()
    var inChange = false
    val count = minOf(oldLines.size, newLines.size)
    for (index in 0 until count) {
        val changed = oldLines[index].kind == DiffKind.DELETE || newLines[index].kind == DiffKind.ADD
        if (changed && !inChange) {
            indices += index
            inChange = true
        } else if (!changed) {
            inChange = false
        }
    }
    return indices
}

/**
 * Flattens aligned diff lines into unified (single-column) rows while preserving both old and new line numbers.
 */
internal data class UnifiedDiffRow(
    val oldNumber: Int?,
    val newNumber: Int?,
    val line: DiffLine,
)

internal fun buildUnifiedDiffRows(
    oldLines: List<DiffLine>,
    newLines: List<DiffLine>,
): UnifiedRows = UnifiedRows(oldLines, newLines)

/** Map both layouts without allocating a second copy of every row. */
internal class UnifiedRows(
    private val old: List<DiffLine>,
    private val new: List<DiffLine>,
) : AbstractList<UnifiedDiffRow>(),
    RandomAccess {
    private val count = minOf(old.size, new.size)
    private val aligned =
        IntArray(count + (0 until count).count { old[it].kind == DiffKind.DELETE && new[it].kind == DiffKind.ADD })
    private val unified = IntArray(count)

    init {
        var index = 0
        var output = 0
        while (index < count) {
            val start = index
            while (index < count && (old[index].kind == DiffKind.DELETE || new[index].kind == DiffKind.ADD)) {
                if (old[index].kind == DiffKind.DELETE) {
                    unified[index] = output
                    aligned[output++] = index
                }
                index++
            }
            if (index == start) {
                unified[index] = output
                aligned[output++] = index++
            } else {
                for (i in start until index) {
                    if (new[i].kind == DiffKind.ADD) {
                        if (old[i].kind != DiffKind.DELETE) unified[i] = output
                        aligned[output++] = i
                    }
                }
            }
        }
    }

    override val size: Int get() = aligned.size

    fun alignedIndex(index: Int): Int = aligned[index]

    fun unifiedIndex(index: Int): Int = unified[index]

    override fun get(index: Int): UnifiedDiffRow {
        val row = aligned[index]
        val before = old[row]
        val after = new[row]
        return when {
            before.kind == DiffKind.DELETE && unified[row] == index -> UnifiedDiffRow(before.number, null, before)
            after.kind == DiffKind.ADD -> UnifiedDiffRow(null, after.number, after)
            else -> UnifiedDiffRow(before.number, after.number, after)
        }
    }
}

private const val CANCELLATION_INTERVAL = 1024
