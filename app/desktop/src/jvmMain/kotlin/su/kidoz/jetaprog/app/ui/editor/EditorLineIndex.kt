package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import su.kidoz.jetaprog.common.text.TextPosition
import java.util.BitSet
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Share the latest index between input callbacks, editor layout and the status bar. */
internal class EditorLineIndexCache {
    private var latest: EditorLineIndex? = null

    fun index(
        text: String,
        caret: Int = 0,
    ): EditorLineIndex {
        val previous = latest
        if (previous != null && previous.text === text) return previous
        return EditorLineIndex(text, previous, caret).also { latest = it }
    }
}

/** Line starts shared by editor features for the lifetime of one immutable buffer. */
internal class EditorLineIndex(
    val text: String,
    previous: EditorLineIndex? = null,
    caret: Int = 0,
) {
    // A run of typing moves all later lines by the same amount. Keep one shift
    // alongside the immutable offsets, without retaining previous document text.
    private val starts: IntArray
    private val shiftedFrom: Int
    private val shift: Int
    val lineCount: Int get() = starts.size

    // The gutter follows String.lines(), while editor positions advance only on LF.
    val displayLineCount: Int

    /** Status bar label for the separators actually present, including mixed files. */
    val lineEnding: String?

    private val widths: Lazy<EditorWidthRows?>
    val viewportWidths: BitSet? get() = widths.value?.rows

    init {
        val row = previous?.editedRow(text, caret)
        if (previous != null && row != null) {
            val delta = text.length - previous.text.length
            if (delta == 0 || row == previous.starts.lastIndex) {
                starts = previous.starts
                shiftedFrom = previous.shiftedFrom
                shift = previous.shift
            } else {
                shiftedFrom = row + 1
                if (previous.shift == 0 || shiftedFrom == previous.shiftedFrom) {
                    starts = previous.starts
                    shift = previous.shift + delta
                } else {
                    // Materialize the old shift once when editing moves to a different line.
                    starts = IntArray(previous.lineCount) { previous.start(it) }
                    shift = delta
                }
            }
            displayLineCount = previous.displayLineCount
            lineEnding = previous.lineEnding
            val reused =
                if (previous.widths.isInitialized()) {
                    previous.widths.value?.updated(
                        previous,
                        this,
                        row,
                    )
                } else {
                    null
                }
            widths = reused?.let { lazyOf(it) } ?: lazy { editorWidthRows(this) }
        } else {
            var newlines = 0
            var paired = 0
            var bareReturns = 0
            for (i in text.indices) {
                when (text[i]) {
                    '\n' -> newlines++
                    '\r' -> if (i < text.lastIndex && text[i + 1] == '\n') paired++ else bareReturns++
                }
            }
            displayLineCount = newlines + bareReturns + 1
            lineEnding =
                when {
                    newlines == 0 -> "CR".takeIf { bareReturns > 0 }
                    bareReturns > 0 -> "Mixed"
                    paired == 0 -> "LF"
                    paired == newlines -> "CRLF"
                    else -> "Mixed"
                }
            shiftedFrom = newlines + 1
            shift = 0
            starts = IntArray(newlines + 1)
            for (line in 1 until starts.size) {
                starts[line] = text.indexOf('\n', starts[line - 1]) + 1
            }
            widths = lazy { editorWidthRows(this) }
        }
    }

    // The caret is only a hint. Verify both sides, including the original line ending,
    // before sharing layout information across paste, undo or an external update.
    fun editedRow(
        next: String,
        caret: Int,
    ): Int? {
        if (text.length < LARGE_DOCUMENT_CHARS || displayLineCount != lineCount) return null
        val delta = next.length - text.length
        val row = lineOfOffset(caret - delta)
        val from = start(row)
        val oldEnd = end(row)
        val newEnd = oldEnd + delta
        if (newEnd < from || !text.regionMatches(0, next, 0, from) ||
            !text.regionMatches(oldEnd, next, newEnd, text.length - oldEnd)
        ) {
            return null
        }
        for (i in from until newEnd) {
            if (next[i] == '\n' || next[i] == '\r') return null
        }
        return row
    }

    fun start(line: Int): Int {
        if (line !in starts.indices) return text.length
        return if (line >= shiftedFrom) starts[line] + shift else starts[line]
    }

    fun lineOfOffset(offset: Int): Int {
        val target = offset.coerceIn(0, text.length)
        val found =
            when {
                shift == 0 -> starts.binarySearch(target)
                target < start(shiftedFrom) -> starts.binarySearch(target, 0, shiftedFrom)
                else -> starts.binarySearch(target - shift, shiftedFrom)
            }
        return if (found >= 0) found else -found - 2
    }

    fun end(line: Int): Int {
        if (line == starts.lastIndex) return text.length
        val newline = start(line + 1) - 1
        return if (newline > start(line) && text[newline - 1] == '\r') newline - 1 else newline
    }

    fun offset(position: TextPosition): Int {
        if (displayLineCount != lineCount) return positionToOffset(text, position)
        val line = position.line.coerceAtLeast(0)
        if (line >= lineCount) return text.length
        val first = start(line)
        return first + position.column.coerceIn(0, end(line) - first)
    }

    fun position(offset: Int): TextPosition {
        if (displayLineCount != lineCount) return offsetToPosition(text, offset)
        val line = lineOfOffset(offset)
        val first = start(line)
        return TextPosition(line, offset.coerceIn(first, end(line)) - first)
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

/** Row starts measured by the field at one wrapping width. Offsets refer to the unmodified source. */
internal class WrappedRows private constructor(
    val lines: EditorLineIndex,
    private val width: Int,
    private val starts: IntArray,
    private val tops: IntArray,
    private val density: Density,
) {
    val size: Int get() = starts.size

    fun start(row: Int): Int = starts[row.coerceIn(0, starts.lastIndex)]

    fun end(row: Int): Int = starts.getOrNull(row + 1) ?: lines.text.length

    fun row(offset: Int): Int {
        val index = starts.binarySearch(offset)
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    fun top(row: Int): Int = tops[row.coerceIn(0, size)]

    fun rowAt(y: Int): Int {
        val index = tops.binarySearch(y)
        return (if (index >= 0) index else -index - 2).coerceIn(0, size - 1)
    }

    fun height(
        first: Int,
        after: Int,
    ): Int = top(row(lines.start(after))) - top(row(lines.start(first)))

    // The first blank before the spacer consumes one normal row.
    fun spacer(
        height: Int,
        blank: TextUnit,
    ): TextUnit = with(density) { (height - blank.roundToPx()).toSp() }

    fun sourceLines(rows: IntRange): IntRange =
        lines.lineOfOffset(start(rows.first))..lines.lineOfOffset(start(rows.last))

    // Only the edited source line can reflow. Keep all other row boundaries and shift their offsets.
    fun reflow(
        layout: TextLayoutResult,
        viewport: EditorViewport,
        next: EditorLineIndex,
        line: Int?,
    ): WrappedRows? {
        if (width != layout.layoutInput.constraints.maxWidth) return null
        if (line == null) return this
        val from = row(lines.start(line))
        val to = if (line == lines.lineCount - 1) size else row(lines.start(line + 1))
        val first = layout.getLineForOffset(viewport.originalToTransformed(next.start(line)))
        val last = layout.getLineForOffset(viewport.originalToTransformed(next.end(line)))
        val count = last - first + 1
        val shift = next.text.length - lines.text.length
        val updated = IntArray(size + count - (to - from))
        val positions = IntArray(updated.size + 1)
        starts.copyInto(updated, endIndex = from)
        tops.copyInto(positions, endIndex = from + 1)
        for (i in 0 until count) {
            positions[from + i + 1] = positions[from + i] + layout.multiParagraph.getLineHeight(first + i).roundToInt()
            updated[from + i] = viewport.transformedToOriginal(layout.getLineStart(first + i))
        }
        val dy = positions[from + count] - tops[to]
        for (i in to until size) {
            val dest = from + count + i - to
            updated[dest] = starts[i] + shift
            positions[dest + 1] = tops[i + 1] + dy
        }
        return WrappedRows(next, width, updated, positions, density)
    }

    companion object {
        fun measure(
            lines: EditorLineIndex,
            layout: TextLayoutResult,
        ): WrappedRows {
            // Fallback fonts can add a pixel to individual rows, including at fractional scales.
            val tops = IntArray(layout.lineCount + 1)
            for (i in 0 until layout.lineCount) {
                tops[i + 1] = tops[i] + layout.multiParagraph.getLineHeight(i).roundToInt()
            }
            return WrappedRows(
                lines,
                layout.layoutInput.constraints.maxWidth,
                IntArray(layout.lineCount, layout::getLineStart),
                tops,
                layout.layoutInput.density,
            )
        }
    }
}

internal interface WrappedGutter {
    val metrics: WrappedRows?
}

/** The gutter reads only visible rows. Continuations reserve a blank cell with no breakpoint target. */
@Composable
internal fun wrappedGutterLines(
    layout: TextLayoutResult,
    projection: FoldProjection,
    lines: EditorLineIndex,
    rows: WrappedRows?,
): List<Int> {
    val wraps by rememberUpdatedState(rows)
    val measured by rememberUpdatedState(layout)
    val mapping by rememberUpdatedState(projection)
    val source by rememberUpdatedState(lines)
    return remember {
        object : AbstractList<Int>(), WrappedGutter {
            override val metrics: WrappedRows? get() = wraps
            override val size: Int get() = wraps?.size ?: measured.lineCount

            override fun get(index: Int): Int {
                val offset = wraps?.start(index) ?: mapping.transformedToOriginal(measured.getLineStart(index))
                val line = source.lineOfOffset(offset)
                return if (source.start(line) == offset) line else -1
            }
        }
    }
}
