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
import androidx.compose.ui.text.style.ResolvedTextDirection
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.editor.editing.EditResult
import java.text.BreakIterator
import java.util.Locale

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

    /** Use the current visual layout even when the key was received during a pending edit. */
    fun move(
        event: KeyEvent,
        pageLines: Int,
        selection: TextRange,
        viewport: EditorViewport?,
        projection: FoldProjection,
        layout: TextLayoutResult?,
        select: (TextRange) -> Unit,
    ) {
        val step = event.verticalStep(pageLines)
        if (step != 0 && viewport != null &&
            handle(event, selection, viewport, layout, pageLines, select, {})
        ) {
            return
        }
        val mapping = viewport ?: projection
        val active = selection.end
        val offset = mapping.originalToTransformed(active)
        val current = layout?.takeIf { it.layoutInput.text.length == (viewport?.length ?: projection.text.length) }
        val boundary = event.editorBoundary()
        val target =
            if (boundary != null) {
                boundary.target(active, projection, mapping, current)
            } else if (step != 0) {
                val row = current?.getLineForOffset(offset)?.plus(step)
                if (previous != selection && current != null) preferredX = current.getCursorRect(offset).left
                when {
                    row == null -> {
                        val position = lines.position(active)
                        val line = (position.line + step).coerceIn(0, lines.lineCount - 1)
                        lines.offset(position.withLine(line))
                    }

                    row < 0 -> {
                        0
                    }

                    row >= current.lineCount -> {
                        lines.text.length
                    }

                    else -> {
                        val y = (current.getLineTop(row) + current.getLineBottom(row)) / 2
                        mapping.transformedToOriginal(current.getOffsetForPosition(Offset(preferredX, y)))
                    }
                }
            } else {
                val rtl = current?.getParagraphDirection(offset) == ResolvedTextDirection.Rtl
                val left = event.key == Key.DirectionLeft || event.key == Key.NumPadDirectionLeft
                horizontalTarget(selection, left != rtl, event.isShiftPressed)
            }
        val moved = if (event.isShiftPressed) TextRange(selection.start, target) else TextRange(target)
        previous = moved.takeIf { step != 0 }
        select(moved)
    }

    // One stop per grapheme, including CRLF, combining marks and supplementary characters.
    private fun horizontalTarget(
        selection: TextRange,
        backward: Boolean,
        extend: Boolean,
    ): Int {
        if (!extend && !selection.collapsed) return if (backward) selection.min else selection.max
        val line = lines.lineOfOffset(selection.end)
        val start = lines.start(line)
        val end = lines.end(line)
        if (backward && selection.end == start) return if (line == 0) 0 else lines.end(line - 1)
        if (!backward && selection.end >= end) return lines.start(line + 1)
        // Keep the boundary scan local even in a very large document.
        val breaks = BreakIterator.getCharacterInstance(Locale.ROOT)
        breaks.setText(lines.text.substring(start, end))
        val offset = selection.end.coerceAtMost(end) - start
        val next = if (backward) breaks.preceding(offset) else breaks.following(offset)
        return if (next == BreakIterator.DONE) selection.end else start + next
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

        key == Key.PageUp || key == Key.NumPadPageUp -> {
            -pageLines
        }

        key == Key.PageDown || key == Key.NumPadPageDown -> {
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

internal fun KeyEvent.isSelectionArrow(): Boolean =
    !isMetaPressed && !isAltPressed && !isCtrlPressed &&
        when (key) {
            Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown,
            Key.NumPadDirectionLeft, Key.NumPadDirectionRight, Key.NumPadDirectionUp, Key.NumPadDirectionDown,
            -> true

            else -> false
        }

internal fun KeyEvent.isPageMovement(): Boolean =
    !isMetaPressed && !isAltPressed && !isCtrlPressed &&
        (key == Key.PageUp || key == Key.PageDown || key == Key.NumPadPageUp || key == Key.NumPadPageDown)
