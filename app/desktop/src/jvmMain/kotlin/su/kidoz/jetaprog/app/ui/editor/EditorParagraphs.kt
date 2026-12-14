package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.sp

internal const val LARGE_DOCUMENT_CHARS = 64 * 1024
internal const val PARAGRAPH_CACHE_FACTOR = 4
private const val PARAGRAPH_LINES = 2048
private const val MAX_PARAGRAPH_CHARS = 128 * 1024
private const val MAX_PARAGRAPHS = 64

/** Display-only layout for unwrapped buffers. Skia can reuse unchanged paragraphs after an edit or scroll. */
internal class EditorParagraphs(
    private val text: String,
    private val ranges: List<AnnotatedString.Range<ParagraphStyle>>,
    private val separators: List<AnnotatedString.Range<SpanStyle>>,
) {
    fun highlight(spans: List<AnnotatedString.Range<SpanStyle>>): AnnotatedString =
        AnnotatedString(text, spanStyles = spans + separators, paragraphStyles = ranges)
}

/**
 * Compose starts a new row at each paragraph boundary. Keeping the LF there would add an
 * empty row. A space at zero font size occupies its UTF-16 slot so hit testing, selections
 * and syntax offsets still address the source. Never feed this copy back into the field.
 */
internal fun editorParagraphs(lines: EditorLineIndex): EditorParagraphs? {
    val text = lines.text
    if (text.length < LARGE_DOCUMENT_CHARS || lines.lineCount <= PARAGRAPH_LINES ||
        lines.lineCount > MAX_PARAGRAPHS * PARAGRAPH_LINES || '\r' in text
    ) {
        return null
    }

    // The resolver lives for more versions only when an ordinary edit reshapes at most
    // a quarter of the buffer. Also cap the absolute size for unusually long lines.
    val limit = minOf(MAX_PARAGRAPH_CHARS, text.length / PARAGRAPH_CACHE_FACTOR)
    val ranges = mutableListOf<AnnotatedString.Range<ParagraphStyle>>()
    val separators = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    var start = 0
    for (row in PARAGRAPH_LINES until lines.lineCount step PARAGRAPH_LINES) {
        val end = lines.start(row)
        // Leave blank rows, trailing whitespace and a final newline to the normal layout.
        if (end == text.length || text[end - 2].isWhitespace()) continue
        if (end - start > limit) return null
        ranges.add(AnnotatedString.Range(ParagraphStyle(), start, end))
        separators.add(AnnotatedString.Range(SpanStyle(fontSize = 0.sp), end - 1, end))
        start = end
    }
    if (ranges.isEmpty() || text.length - start > limit) return null
    val display = text.toCharArray()
    for (separator in separators) display[separator.start] = ' '
    return EditorParagraphs(display.concatToString(), ranges, separators)
}
