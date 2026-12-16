package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

internal const val LARGE_DOCUMENT_CHARS = 64 * 1024
internal const val PARAGRAPH_CACHE_FACTOR = 4
private const val PARAGRAPH_LINES = 2048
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

internal fun EditorLineIndex.supportsParagraphs(): Boolean =
    text.length >= LARGE_DOCUMENT_CHARS && lineCount > PARAGRAPH_LINES &&
        lineCount <= MAX_PARAGRAPHS * PARAGRAPH_LINES && displayLineCount == lineCount

/**
 * Compose starts a new row at each paragraph boundary. Keeping the LF there would add an
 * empty row. A space at zero font size occupies its UTF-16 slot so hit testing, selections
 * and syntax offsets still address the source. Never feed this copy back into the field.
 */
internal fun editorParagraphs(
    lines: EditorLineIndex,
    requiredRows: List<IntRange>? = null,
    lineHeight: TextUnit? = null,
    showWhitespace: Boolean = false,
    wraps: WrappedRows? = null,
    measureWrap: Boolean = false,
): EditorParagraphs? {
    val text = lines.text
    if (!lines.supportsParagraphs()) return null

    val defer = requiredRows != null && (wraps != null || lines.viewportWidths != null)
    val sections =
        when {
            wraps != null -> {
                emptyList()
            }

            // Bound accumulated glyph-position rounding in a very long Skia paragraph.
            measureWrap -> {
                (OPENING_LINES until lines.lineCount - 1 step OPENING_LINES).filter {
                    lines.end(it - 1) > lines.start(it - 1)
                }
            }

            else -> {
                paragraphBoundaries(lines, defer) ?: return null
            }
        }
    val firstDeferred =
        if (wraps != null) {
            0
        } else if (defer && requiredRows.none { it.first == 0 && it.last >= lines.lineCount - 1 }) {
            sections.firstOrNull {
                it >= OPENING_LINES && it + PARAGRAPH_LINES < lines.lineCount
            }
        } else {
            null
        }
    val viewport =
        firstDeferred?.let {
            EditorViewport(lines, it, requiredRows.orEmpty(), lineHeight != null, wraps)
        }
    // Without an offset mapping (including full accessibility measurement), preserve CRLF verbatim.
    if (!measureWrap && viewport == null && '\r' in text) return null
    val display = viewport?.display() ?: text.toCharArray()
    // Mark only source characters. Paragraph separators and gap spacers below must stay invisible.
    if (showWhitespace) display.markWhitespace()
    val ranges = mutableListOf<AnnotatedString.Range<ParagraphStyle>>()
    val separators = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    var start = 0
    for (row in sections) {
        val sourceEnd = lines.start(row)
        val end = viewport?.originalToTransformed(sourceEnd) ?: sourceEnd
        val separator = if (measureWrap) lines.end(row - 1) else end - 1
        display.fill(' ', separator, end)
        ranges.add(AnnotatedString.Range(ParagraphStyle(), start, end))
        separators.add(AnnotatedString.Range(SpanStyle(fontSize = 0.sp), separator, end))
        start = end
        if (row == firstDeferred) break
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

private fun CharArray.markWhitespace() {
    for (index in indices) {
        when (this[index]) {
            ' ' -> this[index] = '·'
            '\t' -> this[index] = '→'
        }
    }
}

/** The smaller opening sections let us start editing before measuring the rest of the file. */
private fun paragraphBoundaries(
    lines: EditorLineIndex,
    splitOpening: Boolean,
): List<Int>? {
    val text = lines.text
    // Keep the original cap on the size of each section, including ones we may need later.
    val limit = minOf(MAX_PARAGRAPH_CHARS, text.length / PARAGRAPH_CACHE_FACTOR)
    val blocks = PARAGRAPH_LINES until lines.lineCount step PARAGRAPH_LINES
    val rows = if (splitOpening) listOf(FIRST_SECTION, OPENING_LINES) + blocks else blocks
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
    return sections.takeIf { it.isNotEmpty() && text.length - start <= limit }
}
