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
    private val pending: IntRange? = null,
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

    // Enter splits a line, sometimes twice between paired braces. Backspace joins
    // adjacent lines. The caret is a hint only, so verify all unaffected text.
    fun withLineBreakEdit(
        next: EditorLineIndex,
        caret: Int,
    ): WrappedRows? {
        val delta = next.lineCount - lines.lineCount
        if (delta !in -2..2 || delta == 0) return null
        val active = next.lineOfOffset(caret)
        // Smart Enter leaves the caret on the middle line of a brace pair.
        val first = if (delta > 0) (active - 1).coerceAtLeast(0) else active
        val last = first + delta.coerceAtLeast(0)
        val oldLast = last - delta
        if (last >= next.lineCount || oldLast >= lines.lineCount) return null
        val prefix = lines.start(first)
        val suffix = lines.start(oldLast + 1)
        val after = next.start(last + 1)
        if (prefix != next.start(first) || lines.text.length - suffix != next.text.length - after ||
            !lines.text.regionMatches(0, next.text, 0, prefix) ||
            !lines.text.regionMatches(suffix, next.text, after, lines.text.length - suffix)
        ) {
            return null
        }

        // Give each changed line one temporary row. The caret page retains these
        // lines, so the very next field layout supplies their real wrap points.
        val from = row(prefix)
        val to = if (oldLast == lines.lineCount - 1) size else row(suffix)
        return replaceRows(
            next,
            from,
            to,
            last - first + 1,
            pendingLines = first..last,
            startAt = { next.start(first + it) },
            heightAt = { tops[from + 1] - tops[from] },
        )
    }

    fun reflow(
        layout: TextLayoutResult,
        viewport: EditorViewport,
        next: EditorLineIndex,
        line: Int?,
    ): WrappedRows {
        if (width != layout.layoutInput.constraints.maxWidth || (provisional && line == null && pending == null)) {
            return resize(layout, viewport, next)
        }
        val start = pending?.first ?: line ?: return this
        val end = pending?.last ?: start
        val from = row(lines.start(start))
        val to = if (end == lines.lineCount - 1) size else row(lines.start(end + 1))
        val first = layout.getLineForOffset(viewport.originalToTransformed(next.start(start)))
        val last = layout.getLineForOffset(viewport.originalToTransformed(next.end(end)))
        return replaceRows(
            next,
            from,
            to,
            last - first + 1,
            startAt = { viewport.transformedToOriginal(layout.wrapStart(first + it)) },
            heightAt = { layout.multiParagraph.getLineHeight(first + it).roundToInt() },
        )
    }

    private inline fun replaceRows(
        next: EditorLineIndex,
        from: Int,
        to: Int,
        count: Int,
        pendingLines: IntRange? = null,
        startAt: (Int) -> Int,
        heightAt: (Int) -> Int,
    ): WrappedRows {
        val shift = next.text.length - lines.text.length
        val updated = IntArray(size + count - (to - from))
        val sameGrid =
            pendingLines == null && count == to - from &&
                (0 until count).all {
                    val height = tops[from + it + 1] - tops[from + it]
                    heightAt(it) == height
                }
        val positions = if (sameGrid) tops else IntArray(updated.size + 1)
        starts.copyInto(updated, endIndex = from)
        if (!sameGrid) tops.copyInto(positions, endIndex = from + 1)
        for (i in 0 until count) {
            if (!sameGrid) {
                val height = heightAt(i)
                positions[from + i + 1] = positions[from + i] + height
            }
            updated[from + i] = startAt(i)
        }
        val dy = positions[from + count] - tops[to]
        for (i in to until size) {
            val dest = from + count + i - to
            updated[dest] = starts[i] + shift
            if (!sameGrid) positions[dest + 1] = tops[i + 1] + dy
        }
        val retained = grid.takeIf { sameGrid }
        return WrappedRows(next, width, updated, positions, density, provisional, retained, pendingLines)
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
                updated[dest] = viewport.transformedToOriginal(layout.wrapStart(visual))
                positions[dest + 1] = positions[dest] + layout.multiParagraph.getLineHeight(visual).roundToInt()
                dest++
                visual++
            } else {
                val shift = viewport.transformedToOriginal(layout.wrapStart(visual)) - starts[gap.first]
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
            val measurer =
                TextMeasurer(
                    createFontFamilyResolver(),
                    input.defaultLocaleList,
                    input.density,
                    input.layoutDirection,
                    cacheSize = 0,
                )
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
                IntArray(layout.lineCount, layout::wrapStart),
                tops,
                layout.layoutInput.density,
            )
        }
    }
}

// Skia can report the final LF as the start of the trailing empty row.
// The compact viewport maps that offset to the CR in CRLF files. Both
// layouts must start the empty row after the complete separator.
private fun TextLayoutResult.wrapStart(index: Int): Int {
    val text = layoutInput.text.text
    return if (index == lineCount - 1 && text.endsWith('\n')) text.length else getLineStart(index)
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
