package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.common.text.TextPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EditorLineIndexTest {
    @Test
    fun indexedPositionsAgreeWithCursorConversionsAtLineBoundaries() {
        for (text in listOf("", "a", "\n\n", "a\r\nb\t🚀\n", "a\rb\r\nc\n\r", "abc\n\t\nxyz")) {
            val index = EditorLineIndex(text)
            assertEquals(text.lines().size, index.displayLineCount)
            assertEquals(text.count { it == '\n' } + 1, index.lineCount)
            for (offset in -1..text.length + 1) {
                val expected = offsetToPosition(text, offset)
                assertEquals(expected, index.position(offset))
                assertEquals(expected.line, index.lineOfOffset(offset))
            }
            for (line in 0..index.lineCount + 1) {
                for (column in 0..text.length + 1) {
                    val position = TextPosition(line, column)
                    assertEquals(positionToOffset(text, position), index.offset(position))
                }
            }
        }
    }

    @Test
    fun projectedPagesCoverFractionalRowsAcrossCollapsedSourceLines() {
        val lines = EditorLineIndex("a\r\n".repeat(2000))
        val visible = (0 until lines.lineCount).filterNot { it in 4..800 }
        val rows = syntaxRowsForViewport(4_000, 630, 26.25f)
        val offsets = syntaxOffsets(lines, visible, rows)
        for (row in 152..176) assertTrue(lines.start(visible[row]) in offsets)
        assertTrue(lines.start(100) !in offsets)
        assertEquals(lines.start(visible[rows.first]), offsets.first)
        assertEquals(lines.start(visible[rows.last + 1]), offsets.last + 1)
    }

    @Test
    fun oversizedColumnsStopBeforeTheLineBreakWithoutOverflow() {
        val text = "start\n" + "x".repeat(10000) + "\r\nend"
        val index = EditorLineIndex(text)
        assertEquals(text.indexOf('\r'), index.offset(TextPosition(1, Int.MAX_VALUE)))
        assertEquals(TextPosition(1, 10000), index.position(text.lastIndexOf('\n')))
        assertEquals(text.length, index.offset(TextPosition(3, 0)))
    }
}
