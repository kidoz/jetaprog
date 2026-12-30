package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setSelection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import java.util.BitSet

private const val MIN_GAP_ROWS = 64

// Each gap costs two paragraphs. Bound their overhead even in scattered selections.
private const val MAX_GAPS = 24

// Keep spacer heights within the precision of the paragraph engine on very tall documents.
private const val MAX_GAP_ROWS = 8192

/**
 * Keep the opening rows, visible pages and both ends of a selection in source order.
 * Offscreen runs may share one tall blank paragraph. Its height preserves the source
 * grid while the field keeps the original text. The widest row and document end stay
 * addressable. Visible CRLF pairs map to one LF, with clicks landing before CR.
 */
@Suppress("DEPRECATION")
internal class EditorViewport(
    val lines: EditorLineIndex,
    first: Int,
    windows: List<IntRange> = emptyList(),
    compact: Boolean = false,
    val wraps: WrappedRows? = null,
    private val projection: FoldProjection? = null,
) : OffsetMapping {
    private val last = lines.lineCount - 1
    private val starts: IntArray
    private val sourceRows: IntArray
    private val retained: BitSet
    val length: Int
    private val gapHeights = mutableMapOf<Int, Int>()
    val gaps: Map<Int, Int> get() = gapHeights
    val displayLineCount: Int

    init {
        // Preserve the words just beyond each page. Word navigation may cross a long
        // run of blank lines before the next layout can reveal the destination.
        retained = if (wraps == null) requireNotNull(lines.viewportWidths).clone() as BitSet else BitSet()
        retained[0] = true
        for (window in windows) {
            val from = window.first.coerceIn(0, last)
            val to = window.last.coerceIn(from, last)
            retained.set(from, to + 1)
            (from - 1 downTo first).firstOrNull(::hasWord)?.let { retained[it] = true }
            (maxOf(first, to + 1)..last).firstOrNull(::hasWord)?.let { retained[it] = true }
        }
        retained.set(0, first)
        retained[last] = true
        // Build both directions of the mapping only for the rows that reach Compose.
        // BitSet skips whole words of hidden rows without visiting every line on scroll.
        val runs = if (compact) hiddenRuns(retained) else emptyList()
        // Short gaps still need their text because each source line can occupy several rows.
        if (wraps != null) {
            retained.set(0, lines.lineCount)
            for (gap in runs) retained.clear(gap.first, gap.last + 1)
        }
        displayLineCount = lines.lineCount - runs.sumOf { it.last - it.first - 1 }
        starts = IntArray(displayLineCount)
        sourceRows = IntArray(displayLineCount)
        var row = 0
        var offset = 0
        var run = 0
        for (index in starts.indices) {
            sourceRows[index] = row
            starts[index] = offset
            if (retained[row]) offset += lines.end(row) - lines.start(row)
            val gap = runs.getOrNull(run)
            if (gap != null && row == gap.first + 1) {
                // One blank ends the previous paragraph. The rest share this slot.
                gapHeights[offset] =
                    if (wraps == null) {
                        gap.last - gap.first
                    } else {
                        wraps.height(gap.first, gap.last + 1)
                    }
                row = gap.last
                run++
            }
            if (row < last) offset++
            row++
        }
        length = offset
    }

    private fun hiddenRuns(retained: BitSet): List<IntRange> =
        buildList {
            var row = retained.nextClearBit(0)
            while (row < last && size < MAX_GAPS) {
                val next = retained.nextSetBit(row)
                // Preserve a real LF before the final row, which can be empty.
                val end = minOf(next, last - 1)
                while (end - row >= MIN_GAP_ROWS && size < MAX_GAPS) {
                    val limit = minOf(end, row + MAX_GAP_ROWS)
                    add(row until limit)
                    row = limit
                }
                row = retained.nextClearBit(next)
            }
        }

    private fun hasWord(row: Int): Boolean =
        (lines.start(row) until lines.end(row)).any { !lines.text[it].isWhitespace() }

    private fun end(index: Int): Int {
        if (index == starts.lastIndex) return length
        return starts[index + 1] - 1
    }

    fun display(): CharArray {
        val result = CharArray(length) { '\n' }
        for (i in starts.indices) {
            val count = end(i) - starts[i]
            if (count == 0) continue
            val start = lines.start(sourceRows[i])
            lines.text.toCharArray(result, starts[i], start, start + count)
        }
        return result
    }

    private fun projected(offset: Int): Int = projection?.originalToTransformed(offset) ?: offset

    private fun source(offset: Int): Int = projection?.transformedToOriginal(offset) ?: offset

    val rowCount: Int get() = wraps?.size ?: lines.lineCount

    fun row(offset: Int): Int = wraps?.row(offset) ?: lines.lineOfOffset(projected(offset))

    // A spacer has an offset for navigation, but no source text to decorate.
    fun retainsSourceLine(offset: Int): Boolean = retained[lines.lineOfOffset(projected(offset))]

    fun rowStart(row: Int): Int = wraps?.start(row) ?: source(lines.start(row))

    fun rowEnd(row: Int): Int {
        val line = wraps?.let { lines.lineOfOffset(it.start(row)) } ?: row
        return source(lines.end(line))
    }

    override fun originalToTransformed(offset: Int): Int = projectedToTransformed(projected(offset))

    fun projectedToTransformed(offset: Int): Int {
        val row = lines.lineOfOffset(offset)
        val index = sourceRows.binarySearch(row)
        if (index < 0) return starts[-index - 2]
        return minOf(starts[index] + (offset - lines.start(row)), end(index))
    }

    override fun transformedToOriginal(offset: Int): Int {
        val found = starts.binarySearch(offset)
        val index = if (found >= 0) found else -found - 2
        return source(lines.start(sourceRows[index]) + (offset - starts[index]))
    }

    // Split source decorations at folded ranges so generated labels stay unstyled.
    inline fun forEachVisibleRange(
        start: Int,
        end: Int,
        visit: (Int, Int) -> Unit,
    ) {
        var from = originalToTransformed(start)
        for (fold in projection?.folds.orEmpty()) {
            if (fold.start >= end) break
            if (fold.end <= start) continue
            val to = originalToTransformed(fold.start)
            if (from < to) visit(from, to)
            from = originalToTransformed(fold.end)
        }
        val to = originalToTransformed(end)
        if (from < to) visit(from, to)
    }

    fun mapSpans(spans: List<AnnotatedString.Range<SpanStyle>>): List<AnnotatedString.Range<SpanStyle>> =
        buildList {
            for (span in spans) {
                forEachVisibleRange(span.start, span.end) { from, to ->
                    add(AnnotatedString.Range(span.item, from, to))
                }
            }
        }
}

/**
 * Desktop accessibility indexes the original text, including deferred rows. Serve geometry
 * lazily with the field's own constraints and scoped resolver. Both selection modes use
 * source offsets since those are the offsets exposed by editableText.
 */
@Composable
internal fun editorSourceSemantics(
    paragraphs: EditorParagraphs?,
    lines: EditorLineIndex,
    highlighted: AnnotatedString,
    showWhitespace: Boolean,
    layout: State<TextLayoutResult?>,
    field: MutableState<TextFieldValue>,
    reportSelection: (String, TextRange, TextRange) -> Unit,
): Modifier {
    if (paragraphs == null && !showWhitespace) return Modifier
    if (paragraphs?.viewport == null) return Modifier.semantics { editableText = field.value.annotatedString }
    val wrapped = paragraphs.viewport.wraps != null
    // Accessibility needs every row. Measure CRLF-heavy text in the same bounded sections
    // as wrapping, then expose the original characters at the section boundaries.
    val measureSections = wrapped || lines.crlfCount >= CRLF_PAGING_PAIRS
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val source =
        remember(lines, highlighted, showWhitespace, measureSections) {
            lazy {
                if (showWhitespace) return@lazy highlighted.withVisibleWhitespace()
                if (measureSections) return@lazy highlighted
                editorParagraphs(lines, listOf(0 until lines.lineCount))?.highlight(highlighted.spanStyles)
                    ?: highlighted
            }
        }
    val geometry =
        remember(lines, highlighted, showWhitespace, measureSections) {
            lazy {
                if (!measureSections) return@lazy source.value
                editorParagraphs(lines, showWhitespace = showWhitespace, measureWrap = true)
                    ?.highlight(highlighted.spanStyles) ?: source.value
            }
        }
    return Modifier.semantics {
        editableText = field.value.annotatedString
        getTextLayoutResult { results ->
            val input = layout.value?.layoutInput ?: return@getTextLayoutResult false
            val measured =
                measurer.measure(
                    geometry.value,
                    style = input.style,
                    constraints = input.constraints,
                    softWrap = wrapped,
                )
            results.add(if (measureSections) measured.withSource(source.value) else measured)
        }
        setSelection { start, end, _ ->
            val value = field.value
            if (start !in 0..value.text.length || end !in 0..value.text.length) return@setSelection false
            val selection = TextRange(start, end)
            if (value.selection == selection) return@setSelection false
            field.value = value.copy(selection = selection, composition = null)
            reportSelection(value.text, value.selection, selection)
            true
        }
    }
}

/** Immutable width candidates for one document revision. */
internal class EditorWidthRows(
    val rows: BitSet,
    private val widest: Int,
    private val shaped: Int,
) {
    fun updated(
        before: EditorLineIndex,
        after: EditorLineIndex,
        row: Int,
    ): EditorWidthRows? {
        val suffix = before.shapedLength(row)
        if (suffix != after.shapedLength(row)) return null
        if (suffix > 0 &&
            !before.text.regionMatches(before.end(row) - suffix, after.text, after.end(row) - suffix, suffix)
        ) {
            return null
        }
        val delta = after.text.length - before.text.length
        val nextShaped = if (suffix == 0) shaped else shaped + delta
        if (nextShaped > after.text.length / PARAGRAPH_CACHE_FACTOR) return null

        // Shrinking a winner may uncover an omitted row. Growing a winner or
        // shortening a non-winner cannot change which row represents the group.
        if (rows[row] && delta < 0) return null
        if (rows[row] || delta <= 0) return withShapedLength(nextShaped)

        val winner = if (suffix == 0) widest else representative(before, row, suffix) ?: return null
        val cells = after.end(row) - after.start(row)
        val maximum = before.end(winner) - before.start(winner)
        if (cells < maximum || (cells == maximum && row > winner)) return withShapedLength(nextShaped)
        val next = rows.clone() as BitSet
        next.clear(winner)
        next.set(row)
        return EditorWidthRows(next, if (suffix == 0) row else widest, nextShaped)
    }

    private fun withShapedLength(length: Int): EditorWidthRows =
        if (length == shaped) this else EditorWidthRows(rows, widest, length)

    // Scan only retained representatives, without keeping a second copy of their text.
    private fun representative(
        lines: EditorLineIndex,
        edited: Int,
        length: Int,
    ): Int? {
        val start = lines.end(edited) - length
        var row = rows.nextSetBit(0)
        while (row >= 0) {
            if (row != widest && lines.shapedLength(row) == length &&
                lines.text.regionMatches(start, lines.text, lines.end(row) - length, length)
            ) {
                return row
            }
            row = rows.nextSetBit(row + 1)
        }
        return null
    }

    // Include the last space before the first fallback character, just as editorWidthRows does.
    private fun EditorLineIndex.shapedLength(row: Int): Int {
        val end = end(row)
        var suffix = start(row)
        for (i in suffix until end) {
            val ch = text[i]
            if (!ch.singleCell()) return end - suffix
            if (ch == ' ') suffix = i
        }
        return 0
    }
}

/**
 * Compose replaces tabs with spaces. Latin, Greek and Cyrillic letters in these ranges
 * have the same advance as a space in each bundled editor face. For rows with
 * identical shaped text after a space, only the longest fixed-width prefix can win.
 * Keep distinct suffixes intact so fallback fonts and combining marks retain their width.
 */
internal fun editorWidthRows(lines: EditorLineIndex): EditorWidthRows? {
    val keep = BitSet(lines.lineCount)
    var widest = 0
    var cells = -1
    var shaped = 0
    val suffixes = mutableMapOf<String, Int>()
    for (row in 0 until lines.lineCount) {
        val start = lines.start(row)
        val end = lines.end(row)
        var suffix = start
        var needsShaping = false
        for (i in start until end) {
            val ch = lines.text[i]
            if (ch == ' ' && !needsShaping) suffix = i
            if (ch.singleCell()) continue
            if (ch.isISOControl() || ch == '\u2028' || ch == '\u2029' ||
                Character.getDirectionality(lines.text.codePointAt(i)) in bidiDirections
            ) {
                return null
            }
            needsShaping = true
        }
        if (needsShaping) {
            shaped += end - start
            if (shaped > lines.text.length / PARAGRAPH_CACHE_FACTOR) return null
            val key = lines.text.substring(suffix, end)
            val previous = suffixes[key]
            if (previous == null || end - start > lines.end(previous) - lines.start(previous)) {
                if (previous != null) keep[previous] = false
                suffixes[key] = row
                keep[row] = true
            }
        } else if (end - start > cells) {
            cells = end - start
            widest = row
        }
    }
    if (cells < 0) return null
    keep[widest] = true
    return EditorWidthRows(keep, widest, shaped)
}

private fun Char.singleCell(): Boolean =
    this in ' '..'~' || this == '\t' || this in 'À'..'ı' || this in 'Α'..'Ρ' ||
        this in 'Σ'..'ώ' || this in 'А'..'я' || this == 'Ё' || this == 'ё'

private val bidiDirections =
    setOf(
        Character.DIRECTIONALITY_RIGHT_TO_LEFT,
        Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
        Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING,
        Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE,
        Character.DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE,
    )

// The section boundaries replace line separators in-place. Expose the original characters
// at those offsets to accessibility while keeping the same paragraph geometry as the field.
private fun TextLayoutResult.withSource(source: AnnotatedString): TextLayoutResult =
    with(layoutInput) {
        this@withSource.copy(
            layoutInput =
                TextLayoutInput(
                    source,
                    style,
                    placeholders,
                    maxLines,
                    softWrap,
                    overflow,
                    density,
                    layoutDirection,
                    fontFamilyResolver,
                    defaultLocaleList,
                    constraints,
                ),
        )
    }
