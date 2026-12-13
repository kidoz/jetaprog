package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.graphics.Color
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.LightSyntaxTheme
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The minimap paints each line as runs of its non-whitespace characters, coloured by token and
 * cut at the minimap's width, with diagnostics painted over them in their own colors.
 */
class MinimapLinesTest {
    private val source = "fun main() {\n    val x = 1 // note\n}\n"
    private val tokens =
        TokenList(
            listOf(
                Token(TokenType.KEYWORD, 0, 3),
                Token(TokenType.FUNCTION, 4, 4),
                Token(TokenType.PUNCTUATION, 8, 2),
                Token(TokenType.BRACKET, 11, 1),
                Token(TokenType.KEYWORD, 17, 3),
                Token(TokenType.PROPERTY, 21, 1),
                Token(TokenType.NUMBER, 25, 1),
                Token(TokenType.COMMENT_LINE, 27, 7),
            ),
        )

    private val red = Color(0xFFF85149)
    private val amber = Color(0xFFDBA800)

    private fun lines(
        text: String = source,
        theme: SyntaxTheme = DarkSyntaxTheme,
        marks: List<MinimapMark> = emptyList(),
        maxColumn: Int = 120,
    ): MinimapLines =
        MinimapLines(
            EditorLineIndex(text),
            tokens.takeIf { text == source } ?: TokenList(emptyList()),
            theme,
            marks,
            maxColumn,
        )

    /** Where each run of [line] lies, independent of color. */
    private fun spans(
        lines: MinimapLines,
        line: Int,
    ): List<Pair<Int, Int>> = lines.runs(line).map { it.column to it.length }

    /** The runs of [line] with their colors, at full opacity. */
    private fun opaqueRuns(
        lines: MinimapLines,
        line: Int,
    ): List<MinimapRun> = lines.runs(line).map { it.copy(color = it.color.copy(alpha = 1f)) }

    private fun assertSameInk(
        actual: Color,
        expected: Color,
    ) {
        assertEquals(expected.red, actual.red, absoluteTolerance = 0.01f, message = "red channel of $actual")
        assertEquals(expected.green, actual.green, absoluteTolerance = 0.01f, message = "green channel of $actual")
        assertEquals(expected.blue, actual.blue, absoluteTolerance = 0.01f, message = "blue channel of $actual")
        assertTrue(actual.alpha < 1f, "minimap ink is dimmed, was $actual")
    }

    @Test
    fun `each line is runs of its characters in token colors`() {
        val lines = lines()

        assertEquals(
            listOf(
                MinimapRun(0, 3, Color(0xFF569CD6)),
                MinimapRun(4, 4, Color(0xFFDCDCAA)),
                MinimapRun(8, 2, Color(0xFFD7DBE0)),
                MinimapRun(11, 1, Color(0xFFD7DBE0)),
            ),
            opaqueRuns(lines, 0),
        )
        assertEquals(
            listOf(
                MinimapRun(4, 3, Color(0xFF569CD6)),
                MinimapRun(8, 1, Color(0xFF9CDCFE)),
                // '=' has no token: the default color.
                MinimapRun(10, 1, Color(0xFFD7DBE0)),
                MinimapRun(12, 1, Color(0xFFB5CEA8)),
                // A space splits a comment's words as it does any other run.
                MinimapRun(14, 2, Color(0xFF6A9955)),
                MinimapRun(17, 4, Color(0xFF6A9955)),
            ),
            opaqueRuns(lines, 1),
        )
        assertEquals(listOf(MinimapRun(0, 1, Color(0xFFD7DBE0))), opaqueRuns(lines, 2))
        assertSameInk(lines.runs(0).first().color, Color(0xFF569CD6))
    }

    @Test
    fun `tokens of another theme recolor the same lines`() {
        val dark = lines().runs(0).first().color
        val light = lines(theme = LightSyntaxTheme).runs(0).first().color

        assertSameInk(dark, Color(0xFF569CD6))
        assertSameInk(light, Color(0xFF0000FF))
    }

    @Test
    fun `lines are cut at the minimap width`() {
        val lines = lines(maxColumn = 6)

        assertEquals(
            listOf(MinimapRun(0, 3, Color(0xFF569CD6)), MinimapRun(4, 2, Color(0xFFDCDCAA))),
            opaqueRuns(lines, 0),
        )
        assertEquals(listOf(0 to 10), spans(lines(text = "x".repeat(1_000) + "\n", maxColumn = 10), 0))
    }

    @Test
    fun `diagnostics paint their characters and stripe their lines`() {
        val lines = lines(marks = listOf(MinimapMark(21, 22, red)))

        assertEquals(
            listOf(
                MinimapRun(4, 3, Color(0xFF569CD6)),
                MinimapRun(8, 1, red),
                MinimapRun(10, 1, Color(0xFFD7DBE0)),
                MinimapRun(12, 1, Color(0xFFB5CEA8)),
                // A space splits a comment's words as it does any other run.
                MinimapRun(14, 2, Color(0xFF6A9955)),
                MinimapRun(17, 4, Color(0xFF6A9955)),
            ),
            opaqueRuns(lines, 1),
        )
        assertNull(lines.stripe(0, 1))
        assertEquals(red, lines.stripe(1, 2))
        // A range of lines reports any diagnostic in it, as a squeezed row does.
        assertEquals(red, lines.stripe(0, 3))
    }

    @Test
    fun `the worst diagnostic wins where they overlap`() {
        val lines = lines(marks = listOf(MinimapMark(21, 22, amber, rank = 1), MinimapMark(20, 23, red, rank = 0)))

        assertEquals(red, lines.runs(1)[1].color)
        assertEquals(red, lines.stripe(1, 2))
    }

    @Test
    fun `a diagnostic across lines stripes each of them`() {
        val lines = lines(marks = listOf(MinimapMark(13, 36, amber)))

        assertNull(lines.stripe(0, 1))
        assertEquals(amber, lines.stripe(1, 2))
        assertEquals(amber, lines.stripe(2, 3))
    }

    @Test
    fun `blank and empty lines paint nothing`() {
        val lines = lines(text = "a\n   \n\t\nb", maxColumn = 10)

        assertEquals(4, lines.lineCount)
        assertEquals(listOf(0 to 1), spans(lines, 0))
        assertEquals(emptyList(), spans(lines, 1))
        assertEquals(emptyList(), spans(lines, 2))
        assertEquals(listOf(0 to 1), spans(lines, 3))

        val empty = lines(text = "")
        assertEquals(1, empty.lineCount)
        assertEquals(emptyList(), spans(empty, 0))

        // A final newline leaves an empty last line behind.
        assertEquals(2, lines(text = "a\n").lineCount)
    }

    @Test
    fun `full-width characters take two columns`() {
        val lines = lines(text = "日本 x", maxColumn = 10)

        assertEquals(listOf(0 to 4, 5 to 1), spans(lines, 0))
    }
}
