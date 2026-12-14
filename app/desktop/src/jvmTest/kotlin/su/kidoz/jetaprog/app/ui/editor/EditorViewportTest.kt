package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorViewportTest {
    @Test
    fun eachDeferredRowHasItsOwnOffsetAndWidestAndFinalRowsKeepTheirColumns() {
        for (wide in listOf(0, 3, 5, 7)) {
            val rows =
                List(8) {
                    if (it == wide) {
                        "longest row"
                    } else if (it % 2 == 0) {
                        ""
                    } else {
                        "abc"
                    }
                }
            val source = EditorLineIndex(rows.joinToString("\n"))
            val viewport = EditorViewport(source, 3)
            val display = EditorLineIndex(viewport.display().concatToString())
            assertEquals(source.lineCount, display.lineCount)
            for (row in rows.indices) {
                val visible = row < 3 || row == wide || row == rows.lastIndex
                val rendered = display.text.substring(display.start(row), display.end(row))
                assertEquals(if (visible) rows[row] else "", rendered)
                assertEquals(source.start(row), viewport.transformedToOriginal(display.start(row)))
            }
            for (i in 0..display.text.length) {
                assertEquals(i, viewport.originalToTransformed(viewport.transformedToOriginal(i)))
            }
            val mapped = (0..source.text.length).map(viewport::originalToTransformed)
            assertEquals(mapped.sorted(), mapped)
            assertEquals(display.text.length, mapped.last())
        }
    }

    @Test
    fun spansAcrossDeferredRowsStayWithinTheLayout() {
        val lines = EditorLineIndex("a\nb\nlongest line\nxyz\n")
        val viewport = EditorViewport(lines, 1)
        val style = SpanStyle()
        val spans =
            listOf(
                AnnotatedString.Range(style, 0, lines.text.length),
                AnnotatedString.Range(style, lines.start(1), lines.end(1)),
                AnnotatedString.Range(style, lines.start(2), lines.end(2)),
            )
        val display = viewport.display().concatToString()
        val mapped = viewport.mapSpans(spans)
        assertEquals(2, mapped.size)
        assertEquals(display.length, mapped.first().end)
        assertEquals("longest line", display.substring(mapped.last().start, mapped.last().end))
    }

    @Test
    fun deferredLayoutRequiresKnownGlyphWidthsAndSpaceBeyondTheSelection() {
        val text = "val target = 42\n".repeat(12_000)
        val lines = EditorLineIndex(text)
        val rows = requiredEditorRows(0..127, 0)
        val first = assertNotNull(editorParagraphs(lines, rows)?.viewport)
        assertTrue(first.display().size < text.length / 2)
        assertNull(editorParagraphs(lines)?.viewport)
        for (extra in listOf("\t", "λ", "🧭", "\r")) {
            assertNull(editorParagraphs(EditorLineIndex(text + extra), rows)?.viewport)
        }
        for (row in listOf(0, 512, 2048, 8200, 11999)) {
            val page = requiredEditorRows(0..127, row)
            val layout = assertNotNull(editorParagraphs(lines, page))
            val through = lines.start((row + 128).coerceAtMost(12_000))
            assertEquals(through, layout.viewport?.originalToTransformed(through) ?: through)
        }
    }
}
