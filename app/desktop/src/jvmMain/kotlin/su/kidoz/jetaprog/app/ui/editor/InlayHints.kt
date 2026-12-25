@file:Suppress("DEPRECATION")

package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lsp.protocol.LspInlayHint
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.support.LanguageRegistry

private const val INLAY_DEBOUNCE_MS = 250L

/**
 * A single inline hint anchored at a UTF-16 offset in the source document.
 *
 * @property sourceOffset UTF-16 offset in the unmodified source text.
 * @property label Display text inserted virtually at [sourceOffset].
 */
public data class EditorInlayHint(
    val sourceOffset: Int,
    val label: String,
)

/** Convert LSP inlay hints (UTF-16 line/character positions) to anchored source offsets. */
internal fun resolveInlayHints(
    raw: List<LspInlayHint>,
    text: String,
): List<EditorInlayHint> {
    if (raw.isEmpty()) return emptyList()
    val lineStarts = ArrayList<Int>(128)
    lineStarts.add(0)
    for (i in text.indices) {
        if (text[i] == '\n') lineStarts.add(i + 1)
    }
    val lastLineIndex = lineStarts.lastIndex
    return raw
        .mapNotNull { hint ->
            val line = hint.position.line
            if (line !in 0..lastLineIndex || hint.label.isBlank()) return@mapNotNull null
            val lineStart = lineStarts[line]
            val lineEnd = if (line < lastLineIndex) lineStarts[line + 1] - 1 else text.length
            val offset = (lineStart + hint.position.character).coerceIn(lineStart, lineEnd.coerceAtLeast(lineStart))
            val padded =
                buildString {
                    if (hint.paddingLeft == true) append(' ')
                    append(hint.label)
                    if (hint.paddingRight == true) append(' ')
                }
            EditorInlayHint(offset, padded)
        }.sortedBy { it.sourceOffset }
}

/**
 * Composes LSP inlay insertions with an existing fold or viewport offset mapping.
 *
 * Source text and edit coordinates remain untouched: the hint labels are virtual text
 * inserted only into the rendered [TransformedText] layout.
 */
internal fun buildInlayTransformedText(
    baseText: AnnotatedString,
    baseMapping: OffsetMapping,
    hints: List<EditorInlayHint>,
    lineOffsets: IntArray,
    visibleSourceLines: Set<Int>,
    style: SpanStyle,
    hiddenRanges: List<IntRange> = emptyList(),
): TransformedText {
    if (hints.isEmpty()) return TransformedText(baseText, baseMapping)
    val insertions = sortedInsertions(baseText, baseMapping, hints, lineOffsets, visibleSourceLines, hiddenRanges)
    if (insertions.isEmpty()) return TransformedText(baseText, baseMapping)

    val inline =
        buildAnnotatedString {
            var cursor = 0
            for (insertion in insertions) {
                append(baseText.subSequence(cursor, insertion.baseOffset))
                pushStyle(style)
                append(insertion.text)
                pop()
                cursor = insertion.baseOffset
            }
            append(baseText.subSequence(cursor, baseText.length))
        }
    val mapping = InlayOffsetMapping(baseMapping, insertions, baseText.length, inline.length)
    if (baseText.paragraphStyles.isEmpty()) return TransformedText(inline, mapping)

    // Slicing an annotated paragraph at a hint would introduce new paragraph breaks.
    // Move the original boundaries intact, including the tall spacers between pages.
    val paragraphs =
        baseText.paragraphStyles.map { range ->
            range.copy(start = mapping.baseToTransformed(range.start), end = mapping.baseToTransformed(range.end))
        }
    return TransformedText(AnnotatedString(inline.text, inline.spanStyles, paragraphs), mapping)
}

internal class HintInsertion(
    val baseOffset: Int,
    val text: String,
)

private fun sortedInsertions(
    baseText: AnnotatedString,
    baseMapping: OffsetMapping,
    hints: List<EditorInlayHint>,
    lineOffsets: IntArray,
    visibleSourceLines: Set<Int>,
    hiddenRanges: List<IntRange>,
): List<HintInsertion> {
    val lastLine = (lineOffsets.size - 1).coerceAtLeast(0)
    return hints
        .mapNotNull { hint ->
            if (hint.sourceOffset < 0 || hint.label.isEmpty() || hiddenRanges.any { hint.sourceOffset in it }) {
                return@mapNotNull null
            }
            if (baseMapping is EditorViewport && !baseMapping.retainsSourceLine(hint.sourceOffset)) {
                return@mapNotNull null
            }
            val binary = lineOffsets.binarySearch(hint.sourceOffset)
            val line = (if (binary >= 0) binary else -binary - 2).coerceIn(0, lastLine)
            if (line !in visibleSourceLines) return@mapNotNull null
            val baseOffset = baseMapping.originalToTransformed(hint.sourceOffset).coerceIn(0, baseText.length)
            HintInsertion(baseOffset, hint.label)
        }.sortedBy { it.baseOffset }
}

internal class InlayOffsetMapping(
    private val base: OffsetMapping,
    private val insertions: List<HintInsertion>,
    private val baseLength: Int,
    private val finalLength: Int,
) : OffsetMapping {
    override fun originalToTransformed(offset: Int): Int = baseToTransformed(base.originalToTransformed(offset))

    fun baseToTransformed(mapped: Int): Int {
        var shift = 0
        for (insertion in insertions) {
            if (insertion.baseOffset < mapped) shift += insertion.text.length else break
        }
        return (mapped + shift).coerceIn(0, finalLength)
    }

    override fun transformedToOriginal(offset: Int): Int {
        var shift = 0
        for (insertion in insertions) {
            val finalStart = insertion.baseOffset + shift
            if (offset < finalStart) break
            if (offset < finalStart + insertion.text.length) return base.transformedToOriginal(insertion.baseOffset)
            shift += insertion.text.length
        }
        return base.transformedToOriginal((offset - shift).coerceIn(0, baseLength))
    }
}

/** Fetch in-process and LSP inlay hints for [document] with debounce while [text] is edited. */
@Composable
internal fun rememberLspInlayHints(
    languageRegistry: LanguageRegistry,
    document: TextDocument,
    text: String,
    enabled: Boolean,
): List<EditorInlayHint> {
    val hints by produceState(
        initialValue = emptyList<EditorInlayHint>(),
        document.uri,
        text,
        enabled,
        languageRegistry,
    ) {
        value = emptyList()
        if (!enabled || text.isEmpty()) return@produceState
        delay(INLAY_DEBOUNCE_MS)
        val range = TextRange(document.positionAt(0), document.positionAt(text.length))
        try {
            val raw = languageRegistry.provideInlayHints(document, range)
            value = resolveInlayHints(raw, text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = emptyList()
        }
    }
    return hints
}

/** Compute line start offsets once for inlay mapping. */
internal fun lineStartOffsets(text: String): IntArray {
    val starts = ArrayList<Int>()
    starts.add(0)
    for (i in text.indices) {
        if (text[i] == '\n') starts.add(i + 1)
    }
    return starts.toIntArray()
}
