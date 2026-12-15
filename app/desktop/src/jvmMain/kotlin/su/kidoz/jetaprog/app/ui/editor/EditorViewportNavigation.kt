package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.editor.editing.EditResult

/**
 * Compose's vertical motion can return a display offset when it clamps to a short line.
 * Retain the preferred visual x across short lines and Shift selections. The layout
 * measures fallback glyphs and clusters, which can span several UTF-16 offsets.
 */
internal class EditorViewportNavigation(
    private val lines: EditorLineIndex,
) {
    private var previous: TextRange? = null
    private var preferredX = 0f

    private fun offsetAt(
        row: Int,
        layout: TextLayoutResult,
        viewport: EditorViewport,
    ): Int {
        val wraps = viewport.wraps
        val start = wraps?.start(row) ?: lines.start(row)
        val visual = layout.getLineForOffset(viewport.originalToTransformed(start))
        val line = lines.lineOfOffset(start)
        val end =
            if (wraps != null && row + 1 < wraps.size && wraps.start(row + 1) <= lines.end(line)) {
                viewport.transformedToOriginal(layout.getLineEnd(visual, visibleEnd = true))
            } else {
                lines.end(line)
            }
        if (preferredX >= layout.getLineRight(visual)) return end
        val y = (layout.getLineTop(visual) + layout.getLineBottom(visual)) / 2
        val hit = layout.getOffsetForPosition(Offset(preferredX, y))
        return viewport.transformedToOriginal(hit).coerceIn(start, end.coerceAtLeast(start))
    }

    fun handle(
        event: KeyEvent,
        selection: TextRange,
        viewport: EditorViewport,
        layout: TextLayoutResult?,
        pageLines: Int,
        select: (TextRange) -> Unit,
        edit: (EditResult) -> Unit,
    ): Boolean {
        // The outer scroll container owns the visible height. The inner field
        // can be as tall as the whole file, so use the same page as the layout.
        val step = event.verticalStep(pageLines)
        val active = selection.end
        if (step != 0) {
            val row = viewport.wraps?.row(active) ?: lines.lineOfOffset(active)
            if (layout == null || layout.layoutInput.text.length != viewport.length) return false
            if (previous != selection) preferredX = layout.getCursorRect(viewport.originalToTransformed(active)).left
            val next = row + step
            val target =
                when {
                    next < 0 -> 0
                    next >= (viewport.wraps?.size ?: lines.lineCount) -> lines.text.length
                    else -> offsetAt(next, layout, viewport)
                }
            val moved = if (event.isShiftPressed) TextRange(selection.start, target) else TextRange(target)
            previous = moved
            select(moved)
            return true
        }
        previous = null

        // Compose tests the original length while looking up words in the shorter layout.
        // Stop at source EOF instead of asking the layout for a word beyond its last glyph.
        if (!event.isForwardWord() ||
            !(active until lines.text.length).all { lines.text[it].isWhitespace() }
        ) {
            return false
        }
        if (event.key == Key.Delete || event.key == Key.NumPadDelete) {
            if (!selection.collapsed) return false
            if (active < lines.text.length) edit(EditResult(lines.text.substring(0, active), active))
        } else {
            val end = lines.text.length
            select(if (event.isShiftPressed) TextRange(selection.start, end) else TextRange(end))
        }
        return true
    }
}

private fun KeyEvent.verticalStep(pageLines: Int): Int =
    when {
        isAltPressed || isMetaPressed -> {
            0
        }

        isCtrlPressed -> {
            when {
                !DefaultKeymap.isMac -> 0
                key == Key.P -> -1
                key == Key.N -> 1
                else -> 0
            }
        }

        key == Key.PageUp -> {
            -pageLines
        }

        key == Key.PageDown -> {
            pageLines
        }

        key == Key.DirectionUp || key == Key.NumPadDirectionUp -> {
            -1
        }

        key == Key.DirectionDown || key == Key.NumPadDirectionDown -> {
            1
        }

        else -> {
            0
        }
    }

private fun KeyEvent.isForwardWord(): Boolean {
    if (isMetaPressed) return false
    if (DefaultKeymap.isMac && isCtrlPressed && isAltPressed) return key == Key.F
    val modifier = if (DefaultKeymap.isMac) isAltPressed else isCtrlPressed
    return modifier && (
        key == Key.DirectionRight || key == Key.NumPadDirectionRight ||
            key == Key.Delete || key == Key.NumPadDelete
    )
}
