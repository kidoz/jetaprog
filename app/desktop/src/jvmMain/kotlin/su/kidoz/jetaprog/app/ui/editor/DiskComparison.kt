package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.app.SourceLineAlignment
import su.kidoz.jetaprog.app.agent.computeReviewHunks
import su.kidoz.jetaprog.app.ui.panels.DiffKind
import su.kidoz.jetaprog.app.ui.panels.DiffLine
import su.kidoz.jetaprog.app.ui.panels.IntralineRanges
import su.kidoz.jetaprog.app.ui.panels.changeBlockIndices
import su.kidoz.jetaprog.app.ui.panels.intralineChangeRanges
import su.kidoz.jetaprog.editor.document.LineEnding

/** Editor is the left side. Signs describe the change from the editor text to the disk revision. */
internal class DiskDiff(
    val editor: List<DiffLine>,
    val disk: List<DiffLine>,
    val editorEndings: List<String?>,
    val diskEndings: List<String?>,
    checkActive: () -> Unit,
) {
    val blocks = changeBlockIndices(editor, disk)
    val hasEndingChanges = editor.indices.any(::endingChanged)
    val whitespaceBlocks =
        if (!hasEndingChanges) {
            blocks
        } else {
            buildList<Int> {
                var inChange = false
                for (index in editor.indices) {
                    val changed = isChanged(index, showWhitespace = true)
                    if (changed && !inChange) add(index)
                    inChange = changed
                }
            }
        }
    val lineEndingsOnly = blocks.isEmpty() && hasEndingChanges
    val folds = foldRanges(blocks, showWhitespace = false, checkActive)
    val whitespaceFolds =
        if (hasEndingChanges) foldRanges(whitespaceBlocks, showWhitespace = true, checkActive) else folds

    /** Search and difference navigation include ending-only changes when their markers are visible. */
    fun isChanged(
        index: Int,
        showWhitespace: Boolean,
    ): Boolean = editor[index].sign != ' ' || disk[index].sign != ' ' || (showWhitespace && endingChanged(index))

    fun endingChanged(index: Int): Boolean =
        editorEndings[index] != null && diskEndings[index] != null && editorEndings[index] != diskEndings[index]
}

// Walk the original text in source order. Alignment gaps consume no characters, even beside blank lines.
private fun alignedEndings(
    text: String,
    rows: List<DiffLine>,
    checkActive: () -> Unit,
): List<String?> {
    var offset = 0
    return List(rows.size) { index ->
        if (index % CHECK_INTERVAL == 0) checkActive()
        val row = rows[index]
        if (row.number == null) return@List null
        offset += row.text.length
        if (offset == text.length) return@List "EOF"
        val ending =
            when {
                text[offset] == '\n' -> LineEnding.LF
                text.getOrNull(offset + 1) == '\n' -> LineEnding.CRLF
                else -> LineEnding.CR
            }
        offset += ending.value.length
        ending.name
    }
}

internal fun compareDiskText(
    local: String,
    disk: String,
    checkActive: () -> Unit = {},
): DiskDiff {
    val left = local.lines()
    checkActive()
    val right = disk.lines()
    val builder = ComparisonBuilder(left, right, checkActive)
    builder.align()
    return DiskDiff(
        builder.editor,
        builder.disk,
        alignedEndings(local, builder.editor, checkActive),
        alignedEndings(disk, builder.disk, checkActive),
        checkActive,
    )
}

private const val CHECK_INTERVAL = 512
private val gap = DiffLine(null, ' ', "", DiffKind.CONTEXT)

private class ComparisonBuilder(
    left: List<String>,
    right: List<String>,
    checkActive: () -> Unit,
) : SourceLineAlignment(left, right, checkActive) {
    val editor = ArrayList<DiffLine>(left.size)
    val disk = ArrayList<DiffLine>(right.size)

    override fun context(
        i: Int,
        j: Int,
    ) {
        if (editor.size % CHECK_INTERVAL == 0) checkActive()
        val line = DiffLine(i + 1, ' ', left[i], DiffKind.CONTEXT)
        editor += line
        disk += if (i == j) line else line.copy(number = j + 1)
    }

    override fun changes(
        i: Int,
        a: Int,
        j: Int,
        b: Int,
    ) {
        repeat(maxOf(a - i, b - j)) { offset ->
            if (offset % CHECK_INTERVAL == 0) checkActive()
            val x = i + offset
            val y = j + offset
            val pair = x < a && y < b
            if (pair && left[x] == right[y]) {
                context(x, y)
            } else {
                val match = if (pair) editor.size else null
                editor += if (x < a) DiffLine(x + 1, '-', left[x], DiffKind.DELETE, match) else gap
                disk += if (y < b) DiffLine(y + 1, '+', right[y], DiffKind.ADD, match) else gap
            }
        }
    }
}

private const val MAX_GRAPHEME_LINE = 192
private const val MAX_WORD_LINE = 4096
private val grapheme = Regex("\\X")

/** Only visible replacement pairs need spans. Never split emoji or combining marks in a short line. */
internal fun diskChangeRanges(
    left: String,
    right: String,
): IntralineRanges? {
    if (left == right || left.isEmpty() || right.isEmpty()) return null
    val length = maxOf(left.length, right.length)
    if (length > MAX_WORD_LINE) return null
    if (length > MAX_GRAPHEME_LINE) return intralineChangeRanges(left, right)
    val a = grapheme.findAll(left).map { it.value }.toList()
    val b = grapheme.findAll(right).map { it.value }.toList()
    val old = a.runningFold(0) { offset, text -> offset + text.length }
    val new = b.runningFold(0) { offset, text -> offset + text.length }
    val removed = mutableListOf<IntRange>()
    val added = mutableListOf<IntRange>()
    for (hunk in computeReviewHunks(a, b)) {
        val x = hunk.oldStart - 1
        val y = hunk.newStart - 1
        if (hunk.oldCount > 0) removed += old[x] until old[x + hunk.oldCount]
        if (hunk.newCount > 0) added += new[y] until new[y + hunk.newCount]
    }
    return IntralineRanges(removed, added)
}
