package su.kidoz.jetaprog.app.mcp

import su.kidoz.jetaprog.app.agent.computeReviewHunks
import su.kidoz.jetaprog.app.refactoring.RenameOccurrence

/** Half-open offsets in the original snapshots. Adjacent deletions may share an afterStart. */
internal class McpEditRange(
    val beforeStart: Int,
    val beforeEnd: Int,
    val afterStart: Int,
    val afterEnd: Int,
    val label: String,
)

internal class McpEditPart(
    val file: Int,
    val range: McpEditRange,
)

internal fun renameRanges(
    before: String,
    edits: List<RenameOccurrence>,
    replacement: String,
): List<McpEditRange> {
    var offset = 0
    var line = 1
    var lineStart = 0
    var shift = 0
    return edits.sortedBy { it.startOffset }.map { edit ->
        val start = edit.startOffset
        while (offset < start) {
            val char = before[offset++]
            if (char == '\n' || (char == '\r' && before.getOrNull(offset) != '\n')) {
                line++
                lineStart = offset
            }
        }
        val afterStart = start + shift
        shift += replacement.length - (edit.endOffset - start)
        McpEditRange(
            start,
            edit.endOffset,
            afterStart,
            afterStart + replacement.length,
            "Line $line, column ${start - lineStart + 1}",
        )
    }
}

/** Full replacements have no operation boundaries. Bound the LCS table as for the original review. */
private fun ReviewedFileChange.replacementRanges(): List<McpEditRange> {
    val whole = listOf(McpEditRange(0, before.length, 0, after.length, "Entire file"))
    if (before.isEmpty() || after.isEmpty()) return whole
    val old = before.terminatedLines() ?: return whole
    val new = after.terminatedLines() ?: return whole
    if (old.size.toLong() * new.size > MAX_REVIEW_CELLS) return whole
    val hunks = computeReviewHunks(old, new)
    if (hunks.size <= 1) return whole
    val oldOffsets = old.runningFold(0) { start, text -> start + text.length }
    val newOffsets = new.runningFold(0) { start, text -> start + text.length }
    return hunks.map { hunk ->
        val i = hunk.oldStart - 1
        val j = hunk.newStart - 1
        McpEditRange(
            oldOffsets[i],
            oldOffsets[i + hunk.oldCount],
            newOffsets[j],
            newOffsets[j + hunk.newCount],
            hunk.header,
        )
    }
}

internal fun List<ReviewedFileChange>.editParts(): List<McpEditPart> =
    flatMapIndexed { file, change ->
        change.ranges.ifEmpty { change.replacementRanges() }.map { McpEditPart(file, it) }
    }

/** Rebuild from the original snapshots every time so earlier selections cannot shift later offsets. */
internal fun McpEdit.inverse(
    changes: List<ReviewedFileChange>,
    selected: Set<Int>,
): List<ReviewedFileChange> {
    val groups = parts.indices.groupBy { parts[it].file }
    val next = restored + selected
    return groups.mapNotNull { (file, indices) ->
        if (indices.none { it in selected }) return@mapNotNull null
        val change = changes[file]

        fun content(restored: Set<Int>): String {
            if (indices.none { it in restored }) return change.after
            if (indices.all { it in restored }) return change.before
            return buildString {
                var cursor = 0
                for (index in indices) {
                    if (index !in restored) continue
                    val range = parts[index].range
                    append(change.after, cursor, range.afterStart)
                    append(change.before, range.beforeStart, range.beforeEnd)
                    cursor = range.afterEnd
                }
                append(change.after, cursor, change.after.length)
            }
        }
        ReviewedFileChange(change.path, content(restored), content(next))
    }
}
