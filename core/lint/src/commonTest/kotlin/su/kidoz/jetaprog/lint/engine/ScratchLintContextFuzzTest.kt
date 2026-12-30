package su.kidoz.jetaprog.lint.engine

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lint.config.LintConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals

class ScratchLintContextFuzzTest {
    private val delimiter = Regex("\\r\\n|\\r|\\n")

    @Test
    fun exhaustivePositions() {
        val alphabet = charArrayOf('a', '\r', '\n')
        for (length in 0..5) {
            val total = Math.pow(alphabet.size.toDouble(), length.toDouble()).toInt()
            for (code in 0 until total) {
                var n = code
                val text = buildString {
                    repeat(length) {
                        append(alphabet[n % alphabet.size])
                        n /= alphabet.size
                    }
                }
                val context = DefaultLintContext("t.kt", "kotlin", text, LintConfiguration())
                val escaped = text.replace("\r", "\\r").replace("\n", "\\n")
                val expectedLines = text.split(delimiter)
                val starts = buildList {
                    add(0)
                    delimiter.findAll(text).forEach { add(it.range.last + 1) }
                }
                assertEquals(expectedLines, context.lines, "text=[$escaped]")
                assertEquals(expectedLines.size, starts.size, "text=[$escaped]")
                for (line in expectedLines.indices) {
                    for (column in 0..expectedLines[line].length) {
                        val pos = TextPosition(line, column)
                        val offset = context.positionToOffset(pos)
                        assertEquals(starts[line] + column, offset, "text=[$escaped] pos=$pos")
                        assertEquals(pos, context.offsetToPosition(offset), "text=[$escaped] pos=$pos offset=$offset")
                    }
                }
                assertEquals(
                    TextPosition(expectedLines.size - 1, expectedLines.last().length),
                    context.offsetToPosition(text.length),
                    "text=[$escaped]",
                )
            }
        }
    }
}
