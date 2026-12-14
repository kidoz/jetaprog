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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer

/**
 * Keep the opening rows, visible pages and both ends of a selection in source order.
 * Each intervening row still owns its newline, so scrolling never changes the line grid.
 * Preserve the widest row for horizontal scrolling and the last row for document end.
 * Only suitable for unwrapped, printable ASCII in the bundled monospaced font.
 */
internal class EditorViewport(
    private val lines: EditorLineIndex,
    private val first: Int,
    windows: List<IntRange> = emptyList(),
) : OffsetMapping {
    private val prefix = lines.start(first)
    private val last = lines.lineCount - 1
    private val starts = IntArray(lines.lineCount - first)
    private val length: Int

    init {
        val widest = (0..last).maxBy { lines.end(it) - lines.start(it) }
        // Preserve the words just beyond each page. Word navigation may cross a long
        // run of blank lines before the next layout can reveal the destination.
        val retained = BooleanArray(lines.lineCount)
        for (window in windows) {
            val from = window.first.coerceIn(0, last)
            val to = window.last.coerceIn(from, last)
            retained.fill(true, from, to + 1)
            (from - 1 downTo first).firstOrNull(::hasWord)?.let { retained[it] = true }
            (maxOf(first, to + 1)..last).firstOrNull(::hasWord)?.let { retained[it] = true }
        }
        var offset = prefix
        for (row in first..last) {
            starts[row - first] = offset
            if (row == widest || row == last || retained[row]) {
                offset += lines.end(row) - lines.start(row)
            }
            if (row < last) offset++
        }
        length = offset
    }

    private fun hasWord(row: Int): Boolean =
        (lines.start(row) until lines.end(row)).any { !lines.text[it].isWhitespace() }

    private fun end(index: Int): Int = if (index == starts.lastIndex) length else starts[index + 1] - 1

    fun display(): CharArray {
        val result = CharArray(length) { '\n' }
        lines.text.toCharArray(result, 0, 0, prefix)
        for (i in starts.indices) {
            val count = end(i) - starts[i]
            if (count == 0) continue
            val start = lines.start(first + i)
            lines.text.toCharArray(result, starts[i], start, start + count)
        }
        return result
    }

    override fun originalToTransformed(offset: Int): Int {
        if (offset < prefix) return offset
        val row = lines.lineOfOffset(offset)
        val index = row - first
        return minOf(starts[index] + (offset - lines.start(row)), end(index))
    }

    override fun transformedToOriginal(offset: Int): Int {
        if (offset < prefix) return offset
        val found = starts.binarySearch(offset)
        val index = if (found >= 0) found else -found - 2
        return lines.start(first + index) + (offset - starts[index])
    }

    fun mapSpans(spans: List<AnnotatedString.Range<SpanStyle>>): List<AnnotatedString.Range<SpanStyle>> =
        spans.mapNotNull { span ->
            if (span.end <= prefix) return@mapNotNull span
            val from = originalToTransformed(span.start)
            val to = originalToTransformed(span.end)
            if (from < to) AnnotatedString.Range(span.item, from, to) else null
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
    layout: State<TextLayoutResult?>,
    field: MutableState<TextFieldValue>,
    reportSelection: (String, TextRange, TextRange) -> Unit,
): Modifier {
    if (paragraphs == null) return Modifier
    if (paragraphs.viewport == null) return Modifier.semantics { editableText = field.value.annotatedString }
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val source =
        remember(lines, highlighted) {
            lazy {
                editorParagraphs(lines, listOf(0 until lines.lineCount))?.highlight(highlighted.spanStyles)
                    ?: highlighted
            }
        }
    return Modifier.semantics {
        editableText = field.value.annotatedString
        getTextLayoutResult { results ->
            val input = layout.value?.layoutInput ?: return@getTextLayoutResult false
            results.add(
                measurer.measure(
                    source.value,
                    style = input.style,
                    constraints = input.constraints,
                    softWrap = false,
                ),
            )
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
