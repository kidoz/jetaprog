package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.common.text.TextPosition
import java.util.BitSet
import kotlin.math.ceil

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

    // Width candidates are invariant across scrolls and selection changes.
    val viewportWidths: BitSet? by lazy { editorWidthRows(this) }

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
private const val LARGE_FILE_PAGE_LINES = 32
private const val LARGE_FILE_MARGIN = 4

/** Cover every viewport in the page so only crossing its top boundary changes the text layout. */
internal fun syntaxRowsForViewport(
    topPx: Int,
    heightPx: Int,
    lineHeightPx: Float,
    largeFile: Boolean = false,
): IntRange {
    val pageSize = if (largeFile) LARGE_FILE_PAGE_LINES else SYNTAX_PAGE_LINES
    val margin = if (largeFile) LARGE_FILE_MARGIN else SYNTAX_PAGE_LINES
    val pageStart = (topPx.coerceAtLeast(0) / lineHeightPx).toInt() / pageSize * pageSize
    val visible = ceil(heightPx.coerceAtLeast(0) / lineHeightPx).toInt()
    return (pageStart - margin).coerceAtLeast(0) until pageStart + pageSize + visible + margin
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
