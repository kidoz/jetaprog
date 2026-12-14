package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.common.text.TextPosition

/** Line starts shared by editor features for the lifetime of one immutable buffer. */
internal class EditorLineIndex(
    val text: String,
) {
    private val starts: IntArray
    val lineCount: Int get() = starts.size

    // The gutter follows String.lines(), while editor positions advance only on LF.
    val displayLineCount: Int

    init {
        var count = 1
        var bareReturns = 0
        for (i in text.indices) {
            when (text[i]) {
                '\n' -> count++
                '\r' -> if (text.getOrNull(i + 1) != '\n') bareReturns++
            }
        }
        displayLineCount = count + bareReturns
        starts = IntArray(count)
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') starts[line++] = i + 1
        }
    }

    fun start(line: Int): Int = starts.getOrElse(line) { text.length }

    fun lineOfOffset(offset: Int): Int {
        val found = starts.binarySearch(offset.coerceIn(0, text.length))
        return if (found >= 0) found else -found - 2
    }

    fun end(line: Int): Int {
        if (line == starts.lastIndex) return text.length
        val newline = starts[line + 1] - 1
        return if (newline > starts[line] && text[newline - 1] == '\r') newline - 1 else newline
    }

    fun offset(position: TextPosition): Int {
        if (displayLineCount != lineCount) return positionToOffset(text, position)
        val line = position.line.coerceAtLeast(0)
        if (line >= lineCount) return text.length
        val first = starts[line]
        return first + position.column.coerceIn(0, end(line) - first)
    }

    fun position(offset: Int): TextPosition {
        if (displayLineCount != lineCount) return offsetToPosition(text, offset)
        val line = lineOfOffset(offset)
        return TextPosition(line, offset.coerceIn(starts[line], end(line)) - starts[line])
    }
}

private const val SYNTAX_PAGE_LINES = 64

/** Include a page above and below the visible pages for smooth incremental scrolling. */
internal fun syntaxRowsForViewport(
    topPx: Int,
    heightPx: Int,
    lineHeightPx: Float,
): IntRange {
    val first = (topPx.coerceAtLeast(0) / lineHeightPx).toInt() / SYNTAX_PAGE_LINES
    val last = ((topPx + heightPx).coerceAtLeast(0) / lineHeightPx).toInt() / SYNTAX_PAGE_LINES
    return (first - 1).coerceAtLeast(0) * SYNTAX_PAGE_LINES until (last + 2) * SYNTAX_PAGE_LINES
}

/** Translate unfolded display rows back to source offsets, including folds that cross a page boundary. */
internal fun syntaxOffsets(
    lines: EditorLineIndex,
    visibleSourceLines: List<Int>,
    rows: IntRange,
): IntRange {
    val start = visibleSourceLines.getOrNull(rows.first) ?: return lines.text.indices
    val end = visibleSourceLines.getOrNull(rows.last + 1) ?: lines.lineCount
    return lines.start(start) until lines.start(end)
}
