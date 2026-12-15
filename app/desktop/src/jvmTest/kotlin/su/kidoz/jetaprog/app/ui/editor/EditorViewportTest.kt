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
    fun farApartAnchorViewportAndCaretKeepIndependentSourceOffsets() {
        val text = (0 until 12_000).joinToString("\n") { "row number $it" }
        val lines = EditorLineIndex(text)
        val windows = requiredEditorRows(6_050..6_241, caretRow = 10_999, anchorRow = 2_500)
        val viewport = assertNotNull(editorParagraphs(lines, windows)?.viewport)
        val display = EditorLineIndex(viewport.display().concatToString())
        assertEquals(lines.lineCount, display.lineCount)
        assertTrue(display.text.length < text.length / 3)
        for (row in listOf(2_500, 6_050, 6_144, 6_241, 10_999, 11_999)) {
            val offset = lines.start(row) + 3
            val mapped = viewport.originalToTransformed(offset)
            assertEquals(display.start(row) + 3, mapped)
            assertEquals(offset, viewport.transformedToOriginal(mapped))
        }
        for (row in listOf(1_500, 4_000, 9_000)) {
            assertEquals(display.start(row), display.end(row))
        }
        for (offset in 0..display.text.length) {
            assertEquals(offset, viewport.originalToTransformed(viewport.transformedToOriginal(offset)))
        }
    }

    @Test
    fun wordMotionCanReachAcrossAnEntirePageOfBlankLines() {
        val lines = EditorLineIndex("opening\nprevious\n" + "\n".repeat(900) + "next\nend")
        val viewport = EditorViewport(lines, 1, listOf(400..600))
        val displayed = viewport.display().concatToString()
        assertTrue("previous" in displayed && "next" in displayed)
    }

    @Test
    fun mixedEndingsRetainWideRowsAndRoundTripVisibleCharacters() {
        val text =
            buildString {
                repeat(12_000) {
                    append(
                        when (it) {
                            4321 -> "東京🧭e\u0301"
                            7000 -> "a".repeat(60)
                            else -> "café\tλ тест"
                        },
                    )
                    append(if (it % 3 == 0) "\n" else "\r\n")
                }
            }
        val lines = EditorLineIndex(text)
        val view = assertNotNull(editorParagraphs(lines, requiredEditorRows(0..127, 10_999))?.viewport)
        val display = EditorLineIndex(view.display().concatToString())
        assertEquals(lines.lineCount, display.lineCount)
        assertTrue(display.text.length < text.length / 3)
        assertTrue('\r' !in display.text)
        for (row in listOf(0, 31, 63, 127, 4321, 7000, 10_999, 11_000)) {
            val end = lines.end(row)
            assertEquals(
                text.substring(lines.start(row), end),
                display.text.substring(display.start(row), display.end(row)),
            )
            for (offset in lines.start(row)..end) {
                assertEquals(offset, view.transformedToOriginal(view.originalToTransformed(offset)))
            }
            assertEquals(display.end(row), view.originalToTransformed(lines.start(row + 1) - 1))
        }
        val dense = EditorLineIndex("🧭東京\ttext\n".repeat(12_000))
        assertNull(editorParagraphs(dense, requiredEditorRows(0..127, 0))?.viewport)
    }

    @Test
    fun compactGapsKeepOffsetsOrderedAndDistinctShapedSuffixesAvailable() {
        val text =
            (0 until 12_000).joinToString("\r\n", postfix = "\r\n") {
                when (it) {
                    600 -> "a 東京"
                    1500 -> "longer 東京"
                    4300 -> "x 🧭"
                    else -> "name\t= $it"
                }
            }
        val lines = EditorLineIndex(text)
        val windows = requiredEditorRows(4000..4063, 10_999, 3000)
        val viewport = EditorViewport(lines, 64, windows, compact = true)
        val display = viewport.display().concatToString()
        assertTrue(viewport.displayLineCount < 1000)
        assertTrue("longer 東京" in display && "x 🧭" in display && "a 東京" !in display)
        assertEquals(lines.lineCount, viewport.displayLineCount + viewport.gaps.values.sumOf { it - 1 })
        assertEquals(text.length, viewport.transformedToOriginal(display.length))
        var previous = 0
        for (i in 0..text.length) {
            val mapped = viewport.originalToTransformed(i)
            assertTrue(mapped >= previous)
            previous = mapped
        }
        for (i in 0..display.length) {
            assertEquals(i, viewport.originalToTransformed(viewport.transformedToOriginal(i)))
        }
        for (row in listOf(0, 63, 1500, 3000, 4000, 4063, 4300, 10_999, 12_000)) {
            for (i in lines.start(row)..lines.end(row)) {
                assertEquals(i, viewport.transformedToOriginal(viewport.originalToTransformed(i)))
            }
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
        for (extra in listOf("\r", "\u2028", "\u2029", "שלום", "\u0000")) {
            assertNull(editorParagraphs(EditorLineIndex(text + extra), rows)?.viewport)
        }
        for (row in listOf(0, 512, 2048, 8200, 11999)) {
            val page = requiredEditorRows(0..127, row)
            val viewport = assertNotNull(editorParagraphs(lines, page)?.viewport)
            val display = viewport.display().concatToString()
            assertTrue(display.length < text.length / 2)
            for (visible in (row - 128).coerceAtLeast(0)..(row + 128).coerceAtMost(11_999)) {
                val start = lines.start(visible)
                val end = lines.end(visible)
                val from = viewport.originalToTransformed(start)
                val to = viewport.originalToTransformed(end)
                assertEquals(text.substring(start, end), display.substring(from, to))
                assertEquals(end, viewport.transformedToOriginal(to))
            }
        }
    }
}
