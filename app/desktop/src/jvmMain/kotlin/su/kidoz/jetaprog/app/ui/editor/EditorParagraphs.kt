package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

internal const val LARGE_DOCUMENT_CHARS = 64 * 1024
internal const val PARAGRAPH_CACHE_FACTOR = 4
private const val PARAGRAPH_LINES = 2048
private const val CRLF_PAGING_CHARS = 32 * 1024
internal const val CRLF_PAGING_PAIRS = 1024
private const val FIRST_SECTION = 32
private const val OPENING_LINES = FIRST_SECTION * 2
private const val MAX_PARAGRAPH_CHARS = 128 * 1024
private const val MAX_PARAGRAPHS = 64

/** Display-only layout for large buffers. Skia can reuse unchanged paragraphs after an edit or scroll. */
internal class EditorParagraphs(
    private val text: String,
    private val ranges: List<AnnotatedString.Range<ParagraphStyle>>,
    private val separators: List<AnnotatedString.Range<SpanStyle>>,
    val viewport: EditorViewport?,
) {
    fun highlight(spans: List<AnnotatedString.Range<SpanStyle>>): AnnotatedString =
        AnnotatedString(text, spanStyles = (viewport?.mapSpans(spans) ?: spans) + separators, paragraphStyles = ranges)
}

// Round outwards so a short scroll or moving by a line reuses the same layout.
internal fun requiredEditorRows(
    syntaxRows: IntRange,
    caretRow: Int,
    anchorRow: Int = caretRow,
    pageLines: Int = syntaxRows.count(),
    wraps: WrappedRows? = null,
): List<IntRange> {
    fun pages(line: Int): IntRange {
        // Page Up and Page Down move by visual rows. Use the whole source line
        // as the anchor because its wrap points can change during an edit.
        val start = wraps?.row(wraps.lines.start(line)) ?: line
        val end = wraps?.row(wraps.lines.end(line)) ?: line
        val first = (start - pageLines).coerceAtLeast(0) / FIRST_SECTION
        val last = (end + pageLines) / FIRST_SECTION
        val rows = first * FIRST_SECTION until (last + 1) * FIRST_SECTION
        return wraps?.sourceLines(rows) ?: rows
    }

    // The syntax range already covers every scroll position in its page. Only the
    // endpoints need a screen of surrounding rows for Page Up and Page Down.
    return buildList {
        add(syntaxRows)
        add(pages(caretRow))
        if (anchorRow != caretRow) add(pages(anchorRow))
    }
}

// Shaping a single paragraph with many CRLF pairs can stall Skia even below the usual
// size threshold. Use the same small syntax pages and incremental edits for these buffers.
internal val EditorLineIndex.usesLargeFileLayout: Boolean
    get() = text.length >= LARGE_DOCUMENT_CHARS || supportsParagraphs()

internal fun EditorLineIndex.supportsParagraphs(): Boolean {
    if (lineCount > MAX_PARAGRAPHS * PARAGRAPH_LINES || displayLineCount != lineCount) return false
    return (text.length >= LARGE_DOCUMENT_CHARS && lineCount > PARAGRAPH_LINES) ||
        (text.length >= CRLF_PAGING_CHARS && crlfCount >= CRLF_PAGING_PAIRS)
}

/**
 * Compose starts a new row at each paragraph boundary. Keeping the LF there would add an
 * empty row. A space at zero font size occupies its UTF-16 slot so hit testing, selections
 * and syntax offsets still address the source. Never feed this copy back into the field.
 */
internal fun editorParagraphs(
    source: EditorLineIndex,
    requiredRows: List<IntRange>? = null,
    lineHeight: TextUnit? = null,
    showWhitespace: Boolean = false,
    wraps: WrappedRows? = null,
    measureWrap: Boolean = false,
    projection: FoldProjection? = null,
): EditorParagraphs? {
    if (!source.supportsParagraphs()) return null
    val lines = projection?.visualIndex ?: source
    if (projection != null && !lines.supportsParagraphs()) return null
    val text = lines.text
    // Only the opening sections and retained rows reach Skia. A full 2048-line block
    // can exceed the cache budget even when the displayed page fits comfortably.
    val viewport =
        when {
            requiredRows == null || measureWrap -> null
            wraps != null -> EditorViewport(lines, 0, requiredRows, lineHeight != null, wraps)
            requiredRows.any { it.first == 0 && it.last >= lines.lineCount - 1 } -> null
            lines.viewportWidths == null -> null
            else -> EditorViewport(lines, OPENING_LINES, requiredRows, lineHeight != null, projection = projection)
        }
    if (projection != null && viewport == null) return null
    val sections =
        when {
            wraps != null -> {
                emptyList()
            }

            // End each section on a nonempty row. Regularly spaced blank lines must not
            // turn the full measurement back into a single CRLF-heavy Skia paragraph.
            measureWrap -> {
                (OPENING_LINES until lines.lineCount - 1 step OPENING_LINES).mapNotNull { boundary ->
                    (boundary downTo boundary - OPENING_LINES + 1).firstOrNull { row ->
                        lines.end(row - 1) > lines.start(row - 1)
                    }
                }
            }

            else -> {
                paragraphBoundaries(lines, viewport) ?: return null
            }
        }
    // Only the viewport and sectioned measurements can replace CRLF while preserving source offsets.
    if (!measureWrap && viewport == null && '\r' in text) return null
    val display = viewport?.display() ?: text.toCharArray()
    // Mark only source characters. Paragraph separators and gap spacers below must stay invisible.
    if (showWhitespace) {
        if (viewport == null) {
            display.markWhitespace()
        } else {
            viewport.forEachVisibleRange(0, source.text.length, display::markWhitespace)
        }
    }
    val ranges = mutableListOf<AnnotatedString.Range<ParagraphStyle>>()
    val separators = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    var start = 0
    for (row in sections) {
        val sourceEnd = lines.start(row)
        val end = viewport?.projectedToTransformed(sourceEnd) ?: sourceEnd
        val separator = if (measureWrap) lines.end(row - 1) else end - 1
        display.fill(' ', separator, end)
        ranges.add(AnnotatedString.Range(ParagraphStyle(), start, end))
        separators.add(AnnotatedString.Range(SpanStyle(fontSize = 0.sp), separator, end))
        start = end
    }
    if (viewport != null && lineHeight != null) {
        for ((gap, count) in viewport.gaps) {
            display[gap - 1] = ' '
            display[gap] = ' '
            ranges.add(AnnotatedString.Range(ParagraphStyle(), start, gap))
            val height = wraps?.spacer(count, lineHeight) ?: (lineHeight * count)
            ranges.add(AnnotatedString.Range(ParagraphStyle(lineHeight = height), gap, gap + 1))
            start = gap + 1
        }
    }
    return EditorParagraphs(display.concatToString(), ranges, separators, viewport)
}

/** Full display for wrapped or folded text and on-demand accessibility measurements. */
internal fun AnnotatedString.withVisibleWhitespace(): AnnotatedString {
    val display = text.toCharArray()
    display.markWhitespace()
    return AnnotatedString(display.concatToString(), spanStyles = spanStyles)
}

private fun CharArray.markWhitespace(
    start: Int = 0,
    end: Int = size,
) {
    for (index in start until end) {
        when (this[index]) {
            ' ' -> this[index] = '·'
            '\t' -> this[index] = '→'
        }
    }
}

/** The smaller opening sections let us start editing before measuring the rest of the file. */
private fun paragraphBoundaries(
    lines: EditorLineIndex,
    viewport: EditorViewport?,
): List<Int>? {
    val text = lines.text
    val limit = minOf(MAX_PARAGRAPH_CHARS, text.length / PARAGRAPH_CACHE_FACTOR)
    val rows =
        if (viewport == null) {
            PARAGRAPH_LINES until lines.lineCount step PARAGRAPH_LINES
        } else {
            if (viewport.length > limit) return null
            FIRST_SECTION..OPENING_LINES step FIRST_SECTION
        }
    val sections = mutableListOf<Int>()
    var start = 0
    for (row in rows) {
        val end = lines.start(row)
        val contentEnd = lines.end(row - 1)
        if (end == text.length || contentEnd == lines.start(row - 1) || text[contentEnd - 1].isWhitespace()) continue
        if (end - start > limit) return null
        sections.add(row)
        start = end
    }
    if (viewport != null) return sections
    return sections.takeIf { it.isNotEmpty() && text.length - start <= limit }
}
