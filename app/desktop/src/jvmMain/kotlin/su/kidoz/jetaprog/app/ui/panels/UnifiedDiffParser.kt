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
internal fun parseUnifiedDiff(diff: String): Pair<List<DiffLine>, List<DiffLine>> {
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
    val header = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@(.*)$""")
    for (line in diff.lineSequence()) {
        val match = header.find(line)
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
        } else if (inHunk && line.isNotEmpty()) {
            when (line[0]) {
                '-' -> {
                    deleted += DiffLine(oldNumber++, '-', line.drop(1), DiffKind.DELETE)
                }

                '+' -> {
                    added += DiffLine(newNumber++, '+', line.drop(1), DiffKind.ADD)
                }

                ' ' -> {
                    flushChanges()
                    old += DiffLine(oldNumber++, ' ', line.drop(1), DiffKind.CONTEXT)
                    new += DiffLine(newNumber++, ' ', line.drop(1), DiffKind.CONTEXT)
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
): List<UnifiedDiffRow> {
    val rows = mutableListOf<UnifiedDiffRow>()
    val deletedBuffer = mutableListOf<DiffLine>()
    val addedBuffer = mutableListOf<DiffLine>()

    fun flush() {
        for (line in deletedBuffer) {
            rows += UnifiedDiffRow(oldNumber = line.number, newNumber = null, line = line)
        }
        for (line in addedBuffer) {
            rows += UnifiedDiffRow(oldNumber = null, newNumber = line.number, line = line)
        }
        deletedBuffer.clear()
        addedBuffer.clear()
    }

    val count = minOf(oldLines.size, newLines.size)
    for (index in 0 until count) {
        val old = oldLines[index]
        val new = newLines[index]
        when {
            old.kind == DiffKind.HUNK -> {
                flush()
                rows += UnifiedDiffRow(oldNumber = null, newNumber = null, line = old)
            }

            old.kind == DiffKind.CONTEXT && new.kind == DiffKind.CONTEXT &&
                old.number != null && new.number != null -> {
                flush()
                rows += UnifiedDiffRow(oldNumber = old.number, newNumber = new.number, line = new)
            }

            else -> {
                if (old.kind == DiffKind.DELETE) deletedBuffer += old
                if (new.kind == DiffKind.ADD) addedBuffer += new
            }
        }
    }
    flush()
    return rows
}
