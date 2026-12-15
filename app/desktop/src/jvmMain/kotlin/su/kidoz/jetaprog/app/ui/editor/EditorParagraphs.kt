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

/** Display-only layout for unwrapped buffers. Skia can reuse unchanged paragraphs after an edit or scroll. */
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
): List<IntRange> {
    fun pages(
        start: Int,
        end: Int,
    ): IntRange {
        val first = start.coerceAtLeast(0) / FIRST_SECTION
        val last = end / FIRST_SECTION
        return first * FIRST_SECTION until (last + 1) * FIRST_SECTION
    }

    // The syntax range already covers every scroll position in its page. Only the
    // endpoints need a screen of surrounding rows for Page Up and Page Down.
    return buildList {
        add(syntaxRows)
        add(pages(caretRow - pageLines, caretRow + pageLines))
        if (anchorRow != caretRow) add(pages(anchorRow - pageLines, anchorRow + pageLines))
    }
}

/**
 * Compose starts a new row at each paragraph boundary. Keeping the LF there would add an
 * empty row. A space at zero font size occupies its UTF-16 slot so hit testing, selections
 * and syntax offsets still address the source. Never feed this copy back into the field.
 */
internal fun editorParagraphs(
    lines: EditorLineIndex,
    requiredRows: List<IntRange>? = null,
    lineHeight: TextUnit? = null,
): EditorParagraphs? {
    val text = lines.text
    if (text.length < LARGE_DOCUMENT_CHARS || lines.lineCount <= PARAGRAPH_LINES ||
        lines.lineCount > MAX_PARAGRAPHS * PARAGRAPH_LINES || lines.displayLineCount != lines.lineCount
    ) {
        return null
    }

    val defer = requiredRows != null && lines.viewportWidths != null
    val sections = paragraphBoundaries(lines, defer) ?: return null
    val firstDeferred =
        if (defer && requiredRows.none { it.first == 0 && it.last >= lines.lineCount - 1 }) {
            sections.firstOrNull {
                it >= OPENING_LINES && it + PARAGRAPH_LINES < lines.lineCount
            }
        } else {
            null
        }
    val viewport = firstDeferred?.let { EditorViewport(lines, it, requiredRows.orEmpty(), lineHeight != null) }
    // Without an offset mapping (including full accessibility measurement), preserve CRLF verbatim.
    if (viewport == null && '\r' in text) return null
    val display = viewport?.display() ?: text.toCharArray()
    val ranges = mutableListOf<AnnotatedString.Range<ParagraphStyle>>()
    val separators = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    var start = 0
    for (row in sections) {
        val sourceEnd = lines.start(row)
        val end = viewport?.originalToTransformed(sourceEnd) ?: sourceEnd
        display[end - 1] = ' '
        ranges.add(AnnotatedString.Range(ParagraphStyle(), start, end))
        separators.add(AnnotatedString.Range(SpanStyle(fontSize = 0.sp), end - 1, end))
        start = end
        if (row == firstDeferred) break
    }
    if (viewport != null && lineHeight != null) {
        for ((gap, count) in viewport.gaps) {
            display[gap - 1] = ' '
            display[gap] = ' '
            ranges.add(AnnotatedString.Range(ParagraphStyle(), start, gap))
            ranges.add(AnnotatedString.Range(ParagraphStyle(lineHeight = lineHeight * count), gap, gap + 1))
            start = gap + 1
        }
    }
    return EditorParagraphs(display.concatToString(), ranges, separators, viewport)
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
