package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.sp

internal const val LARGE_DOCUMENT_CHARS = 64 * 1024
internal const val PARAGRAPH_CACHE_FACTOR = 4
private const val PARAGRAPH_LINES = 2048
private const val FIRST_SECTION = 256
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
): List<IntRange> {
    fun pages(
        start: Int,
        end: Int,
    ): IntRange {
        val first = start.coerceAtLeast(0) / FIRST_SECTION
        val last = end / FIRST_SECTION
        return first * FIRST_SECTION until (last + 1) * FIRST_SECTION
    }

    val margin = syntaxRows.count()
    return buildList {
        add(pages(syntaxRows.first, syntaxRows.last))
        add(pages(caretRow - margin, caretRow + margin))
        if (anchorRow != caretRow) add(pages(anchorRow - margin, anchorRow + margin))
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
): EditorParagraphs? {
    val text = lines.text
    if (text.length < LARGE_DOCUMENT_CHARS || lines.lineCount <= PARAGRAPH_LINES ||
        lines.lineCount > MAX_PARAGRAPHS * PARAGRAPH_LINES || '\r' in text
    ) {
        return null
    }

    val defer = requiredRows != null && text.all { it == '\n' || it in ' '..'~' }
    val sections = paragraphBoundaries(lines, defer) ?: return null
    val firstDeferred =
        if (defer && requiredRows.none { it.first == 0 && it.last >= lines.lineCount - 1 }) {
            sections.firstOrNull {
                it >= OPENING_LINES && it + PARAGRAPH_LINES < lines.lineCount
            }
        } else {
            null
        }
    val viewport = firstDeferred?.let { EditorViewport(lines, it, requiredRows.orEmpty()) }
    val display = viewport?.display() ?: text.toCharArray()
    val ranges = mutableListOf<AnnotatedString.Range<ParagraphStyle>>()
    val separators = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    var start = 0
    for (row in sections) {
        val end = lines.start(row)
        display[end - 1] = ' '
        ranges.add(AnnotatedString.Range(ParagraphStyle(), start, end))
        separators.add(AnnotatedString.Range(SpanStyle(fontSize = 0.sp), end - 1, end))
        if (row == firstDeferred) break
        start = end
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
        if (end == text.length || text[end - 2].isWhitespace()) continue
        if (end - start > limit) return null
        sections.add(row)
        start = end
    }
    return sections.takeIf { it.isNotEmpty() && text.length - start <= limit }
}
