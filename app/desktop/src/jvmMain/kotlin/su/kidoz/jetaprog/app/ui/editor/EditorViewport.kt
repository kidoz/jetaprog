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
 * Keep complete rows through the viewport and caret. A newline reserves each deferred row.
 * Retain the widest row to keep horizontal scrolling stable and the final row for document end.
 * Only suitable for unwrapped, printable ASCII in the bundled monospaced font.
 */
internal class EditorViewport(
    private val lines: EditorLineIndex,
    private val first: Int,
) : OffsetMapping {
    private val start = lines.start(first)
    private val last = lines.lineCount - 1
    private val widest = (0..last).maxBy { lines.end(it) - lines.start(it) }
    private val width = if (widest in first until last) lines.end(widest) - lines.start(widest) else 0
    private val wideStart = start + widest - first
    private val lastStart = start + last - first + width

    fun display(): CharArray {
        val text = lines.text
        val result = CharArray(lastStart + text.length - lines.start(last)) { '\n' }
        text.toCharArray(result, 0, 0, start)
        if (width > 0) text.toCharArray(result, wideStart, lines.start(widest), lines.end(widest))
        text.toCharArray(result, lastStart, lines.start(last))
        return result
    }

    override fun originalToTransformed(offset: Int): Int {
        if (offset < start) return offset
        val row = lines.lineOfOffset(offset)
        val column = if (row == widest || row == last) offset - lines.start(row) else 0
        return start + row - first + column + if (row > widest) width else 0
    }

    override fun transformedToOriginal(offset: Int): Int =
        when {
            offset < start -> offset
            offset >= lastStart -> lines.start(last) + offset - lastStart
            width > 0 && offset in wideStart..wideStart + width -> lines.start(widest) + offset - wideStart
            else -> lines.start(first + offset - start - if (offset > wideStart) width else 0)
        }

    fun mapSpans(spans: List<AnnotatedString.Range<SpanStyle>>): List<AnnotatedString.Range<SpanStyle>> =
        spans.mapNotNull { span ->
            if (span.end <= start) return@mapNotNull span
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
            lazy { editorParagraphs(lines, lines.lineCount)?.highlight(highlighted.spanStyles) ?: highlighted }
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
