package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Row starts measured by the field at one wrapping width. Offsets refer to the unmodified source. */
internal class WrappedRows private constructor(
    val lines: EditorLineIndex,
    val width: Int,
    private val starts: IntArray,
    private val tops: IntArray,
    private val density: Density,
    val provisional: Boolean = false,
    previousGrid: WrapGrid? = null,
) {
    val size: Int get() = starts.size

    // A one-line edit usually shifts offsets without moving a single line number.
    // Share only the immutable geometry, never an old document or its layout.
    val grid = previousGrid ?: WrapGrid(tops, IntArray(lines.lineCount) { row(lines.start(it)) })

    fun start(row: Int): Int = starts[row.coerceIn(0, starts.lastIndex)]

    fun end(row: Int): Int = starts.getOrNull(row + 1) ?: lines.text.length

    fun row(offset: Int): Int {
        val index = starts.binarySearch(offset)
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    fun top(row: Int): Int = grid.top(row)

    fun rowAt(y: Int): Int = grid.rowAt(y)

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
    ): WrappedRows {
        if (width != layout.layoutInput.constraints.maxWidth || (provisional && line == null)) {
            return resize(layout, viewport, next)
        }
        if (line == null) return this
        val from = row(lines.start(line))
        val to = if (line == lines.lineCount - 1) size else row(lines.start(line + 1))
        val first = layout.getLineForOffset(viewport.originalToTransformed(next.start(line)))
        val last = layout.getLineForOffset(viewport.originalToTransformed(next.end(line)))
        val count = last - first + 1
        val shift = next.text.length - lines.text.length
        val updated = IntArray(size + count - (to - from))
        val sameGrid =
            count == to - from &&
                (0 until count).all {
                    val height = tops[from + it + 1] - tops[from + it]
                    layout.multiParagraph.getLineHeight(first + it).roundToInt() == height
                }
        val positions = if (sameGrid) tops else IntArray(updated.size + 1)
        starts.copyInto(updated, endIndex = from)
        if (!sameGrid) tops.copyInto(positions, endIndex = from + 1)
        for (i in 0 until count) {
            if (!sameGrid) {
                val height = layout.multiParagraph.getLineHeight(first + i).roundToInt()
                positions[from + i + 1] = positions[from + i] + height
            }
            updated[from + i] = viewport.transformedToOriginal(layout.getLineStart(first + i))
        }
        val dy = positions[from + count] - tops[to]
        for (i in to until size) {
            val dest = from + count + i - to
            updated[dest] = starts[i] + shift
            if (!sameGrid) positions[dest + 1] = tops[i + 1] + dy
        }
        return WrappedRows(next, width, updated, positions, density, provisional, grid.takeIf { sameGrid })
    }

    // A gap occupies two blank layout rows. Copy its old breaks until the width
    // settles, and replace every retained row with its new, measured break.
    private fun resize(
        layout: TextLayoutResult,
        viewport: EditorViewport,
        next: EditorLineIndex,
    ): WrappedRows {
        fun oldRow(display: Int): Int {
            val line = next.lineOfOffset(viewport.transformedToOriginal(display))
            return row(lines.start(line))
        }
        val gaps =
            viewport.gaps.keys.associate { offset ->
                layout.getLineForOffset(offset - 1) to (oldRow(offset - 1) until oldRow(offset + 1))
            }
        val updated = IntArray(layout.lineCount + gaps.values.sumOf { it.count() - 2 })
        val positions = IntArray(updated.size + 1)
        var dest = 0
        var visual = 0
        while (visual < layout.lineCount) {
            val gap = gaps[visual]
            if (gap == null) {
                updated[dest] = viewport.transformedToOriginal(layout.getLineStart(visual))
                positions[dest + 1] = positions[dest] + layout.multiParagraph.getLineHeight(visual).roundToInt()
                dest++
                visual++
            } else {
                val shift = viewport.transformedToOriginal(layout.getLineStart(visual)) - starts[gap.first]
                for (i in gap) {
                    updated[dest] = starts[i] + shift
                    positions[dest + 1] = positions[dest] + tops[i + 1] - tops[i]
                    dest++
                }
                visual += 2
            }
        }
        val newWidth = layout.layoutInput.constraints.maxWidth
        if (newWidth == width && next === lines && starts.contentEquals(updated) && tops.contentEquals(positions)) {
            return this
        }
        return WrappedRows(next, newWidth, updated, positions, density, provisional = true)
    }

    // Use a private resolver and measurer on the worker. Only the immutable input
    // properties are read. A new resize or edit cancels publication of stale results.
    suspend fun settled(
        input: TextLayoutInput,
        highlighted: AnnotatedString,
        showWhitespace: Boolean,
    ): WrappedRows =
        withContext(resizeDispatcher) {
            val text =
                checkNotNull(editorParagraphs(lines, showWhitespace = showWhitespace, measureWrap = true))
                    .highlight(highlighted.spanStyles)
            val measurer = TextMeasurer(createFontFamilyResolver(), input.density, input.layoutDirection, cacheSize = 0)
            measure(lines, measurer.measure(text, input.style, constraints = input.constraints))
        }

    companion object {
        private val resizeDispatcher = Dispatchers.Default.limitedParallelism(1)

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
    val grid: WrapGrid
}

internal class WrapGrid(
    private val tops: IntArray,
    private val firstRows: IntArray,
) {
    private val size: Int get() = tops.size - 1
    val numbers: List<Int> =
        object : AbstractList<Int>(), WrappedGutter {
            override val grid: WrapGrid get() = this@WrapGrid
            override val size: Int get() = grid.size

            override fun get(index: Int): Int = firstRows.binarySearch(index).coerceAtLeast(-1)
        }

    fun top(row: Int): Int = tops[row.coerceIn(0, size)]

    fun rowAt(y: Int): Int {
        val index = tops.binarySearch(y)
        return (if (index >= 0) index else -index - 2).coerceIn(0, size - 1)
    }
}

/** The gutter reads only visible rows. Continuations reserve a blank cell with no breakpoint target. */
@Composable
internal fun wrappedGutterLines(
    layout: TextLayoutResult,
    projection: FoldProjection,
    lines: EditorLineIndex,
    rows: WrappedRows?,
): List<Int> {
    if (rows != null) return rows.grid.numbers
    val measured by rememberUpdatedState(layout)
    val mapping by rememberUpdatedState(projection)
    val source by rememberUpdatedState(lines)
    return remember {
        object : AbstractList<Int>() {
            override val size: Int get() = measured.lineCount

            override fun get(index: Int): Int {
                val offset = mapping.transformedToOriginal(measured.getLineStart(index))
                val line = source.lineOfOffset(offset)
                return if (source.start(line) == offset) line else -1
            }
        }
    }
}

/**
 * Follow the active end of a visible selection across reflow. When the user has scrolled
 * away, keep the first visible text in place instead of pulling them back to the caret.
 */
internal class WrapAnchor {
    private var previous: WrappedRows? = null
    private var pending: Int? = null

    fun measured(
        next: WrappedRows,
        caret: Int,
        scroll: ScrollState,
        padding: Int,
    ) {
        val old = previous
        previous = next
        if (old == null || old === next) return
        // New viewport pages can replace estimates while a resize is still in flight.
        if (old.width == next.width && (!old.provisional || old.lines !== next.lines)) return
        if (old.lines.lineCount != next.lines.lineCount) return
        val top = scroll.value - padding
        val row = old.row(caret)
        val visible = old.top(row) >= top && old.top(row + 1) <= top + scroll.viewportSize
        val anchor = if (visible) caret else old.start(old.rowAt(top))
        val delta = next.top(next.row(anchor)) - old.top(old.row(anchor))
        pending = scroll.value + delta
    }

    // The scroll range is updated after onTextLayout, before placement. Apply the
    // correction at that point so it can reach rows past the previous maximum.
    fun modifier(scroll: ScrollState): Modifier =
        Modifier.layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            pending?.let {
                pending = null
                scroll.dispatchRawDelta((it - scroll.value).toFloat())
            }
            layout(child.width, child.height) { child.place(0, 0) }
        }
}
