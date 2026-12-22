package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.style.ResolvedTextDirection
import su.kidoz.jetaprog.app.keymap.DefaultKeymap

internal enum class EditorBoundary {
    WORD_LEFT,
    WORD_RIGHT,
    ROW_LEFT,
    ROW_RIGHT,
    ROW_START,
    ROW_END,
    DOCUMENT_START,
    DOCUMENT_END,
}

/** Preserve Compose's platform bindings, including macOS Shift+Home/End for document selection. */
internal fun KeyEvent.editorBoundary(): EditorBoundary? {
    val mac = DefaultKeymap.isMac
    val left = key == Key.DirectionLeft || key == Key.NumPadDirectionLeft
    val right = key == Key.DirectionRight || key == Key.NumPadDirectionRight
    if (left || right) {
        if (mac && isMetaPressed && !isAltPressed && !isCtrlPressed) {
            return if (left) EditorBoundary.ROW_LEFT else EditorBoundary.ROW_RIGHT
        }
        val word = if (mac) isAltPressed && !isCtrlPressed else isCtrlPressed && !isAltPressed
        if (!word || isMetaPressed) return null
        return if (left) EditorBoundary.WORD_LEFT else EditorBoundary.WORD_RIGHT
    }
    val home = key == Key.MoveHome || key == Key.NumPadMoveHome
    if (!home && key != Key.MoveEnd && key != Key.NumPadMoveEnd) return null
    if (isAltPressed || (mac && isCtrlPressed) || (!mac && isMetaPressed)) return null
    val document = if (mac) isMetaPressed || isShiftPressed else isCtrlPressed
    return when {
        document && home -> EditorBoundary.DOCUMENT_START
        document -> EditorBoundary.DOCUMENT_END
        home -> EditorBoundary.ROW_START
        else -> EditorBoundary.ROW_END
    }
}

/** Measure visual boundaries in the displayed text and map the result back to the full source. */
internal fun EditorBoundary.target(
    active: Int,
    projection: FoldProjection,
    @Suppress("DEPRECATION")
    mapping: OffsetMapping,
    layout: TextLayoutResult?,
): Int {
    if (this == EditorBoundary.DOCUMENT_START) return 0
    if (this == EditorBoundary.DOCUMENT_END) return projection.source.length
    if (layout == null) return active
    val offset = mapping.originalToTransformed(active)
    val rtl = layout.getParagraphDirection(offset) == ResolvedTextDirection.Rtl
    val row = layout.getLineForOffset(offset)
    val edge =
        when (this) {
            EditorBoundary.WORD_LEFT, EditorBoundary.WORD_RIGHT -> {
                val backward = (this == EditorBoundary.WORD_LEFT) != rtl
                // The fold label has several words but only its two ends are editable.
                for (fold in projection.folds) {
                    if (backward && active == fold.end) return fold.start
                    if (!backward && active == fold.start) return fold.end
                }
                layout.wordEdge(offset, backward)
            }

            EditorBoundary.ROW_LEFT, EditorBoundary.ROW_RIGHT -> {
                if ((this == EditorBoundary.ROW_LEFT) != rtl) layout.getLineStart(row) else layout.getLineEnd(row, true)
            }

            EditorBoundary.ROW_START -> {
                layout.getLineStart(row)
            }

            else -> {
                layout.getLineEnd(row, visibleEnd = true)
            }
        }
    return mapping.transformedToOriginal(edge)
}

private fun TextLayoutResult.wordEdge(
    from: Int,
    backward: Boolean,
): Int {
    val limit = layoutInput.text.length
    var offset = from
    while (if (backward) offset > 0 else offset < limit) {
        val word = getWordBoundary(offset.coerceAtMost(limit - 1))
        if (backward && word.start < offset) return word.start
        if (!backward && word.end > offset) return word.end
        offset += if (backward) -1 else 1
    }
    return offset
}
