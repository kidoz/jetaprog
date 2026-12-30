package su.kidoz.jetaprog.lint.engine

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.config.LintConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals

class LintContextTest {
    @Test
    fun positionsRoundTripAcrossMixedLineEndings() {
        val text = "a\r\n\r\nbc\nd\re\r\n"
        val context = DefaultLintContext("test.kt", "kotlin", text, LintConfiguration())
        val starts = listOf(0, 3, 5, 8, 10, 13)
        for ((line, start) in starts.withIndex()) {
            for (column in 0..context.lines[line].length) {
                val position = TextPosition(line, column)
                assertEquals(start + column, context.positionToOffset(position))
                assertEquals(position, context.offsetToPosition(start + column))
            }
        }
        assertEquals(TextPosition(0, 1), context.offsetToPosition(2))
        assertEquals(TextPosition(5, 0), context.offsetToPosition(text.length + 1))
        assertEquals("bc\nd\re", context.getText(TextRange(TextPosition(2, 0), TextPosition(4, 1))))
        assertEquals("\r\n\r\n", context.getText(context.rangeFromOffsets(1, 5)))
    }
}
