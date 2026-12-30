package su.kidoz.jetaprog.common.text

import kotlin.test.Test
import kotlin.test.assertEquals

class TextLineIndexTest {
    @Test
    fun supportsMixedSeparatorsUtf16AndClampedPositions() {
        val text = "\uFEFFa\r\n\r\uD83D\uDE00\nb\r\n"
        val index = TextLineIndex(text)
        val starts = listOf(0, 4, 5, 8, 11)
        for ((line, value) in text.lines().withIndex()) {
            assertEquals(starts[line], index.lineStart(line))
            for (column in 0..value.length) {
                val position = TextPosition(line, column)
                assertEquals(starts[line] + column, index.offsetAt(position))
                assertEquals(position, index.positionAt(starts[line] + column))
            }
        }
        assertEquals(TextPosition(0, 2), index.positionAt(3))
        assertEquals(7, index.offsetAt(TextPosition(2, Int.MAX_VALUE)))
        assertEquals(text.length, index.offsetAt(TextPosition(5, 1)))
        assertEquals(TextPosition(4, 0), index.positionAt(Int.MAX_VALUE))
        assertEquals(TextPosition.Zero, TextLineIndex("").positionAt(1))
    }
}
