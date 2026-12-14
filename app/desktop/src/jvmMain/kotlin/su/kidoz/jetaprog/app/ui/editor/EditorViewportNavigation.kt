package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.TextRange
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.editor.editing.EditResult

/**
 * Compose's vertical motion can return a display offset when it clamps to a short line.
 * Move by source columns on the unwrapped, fixed-width grid and retain the preferred
 * column across consecutive arrows, including Shift selections.
 */
internal class EditorViewportNavigation(
    private val lines: EditorLineIndex,
) {
    private var previous: TextRange? = null
    private var column = 0

    fun handle(
        event: KeyEvent,
        selection: TextRange,
        select: (TextRange) -> Unit,
        edit: (EditResult) -> Unit,
    ): Boolean {
        val step = event.verticalStep()
        val active = selection.end
        if (step != 0) {
            val row = lines.lineOfOffset(active)
            if (previous != selection) column = active - lines.start(row)
            val target =
                when (val next = row + step) {
                    -1 -> 0
                    lines.lineCount -> lines.text.length
                    else -> minOf(lines.start(next) + column, lines.end(next))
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

private fun KeyEvent.verticalStep(): Int =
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
