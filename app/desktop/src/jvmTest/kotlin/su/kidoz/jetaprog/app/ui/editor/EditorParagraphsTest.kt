package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.folding.DependencyFolding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorParagraphsTest {
    private val line = "val target = 42\n"

    @Test
    fun mediumWindowsDocumentsPageTheDisplayAndKeepSourceOffsets() {
        val text = "    \"setting\": \"example value\",\r\n".repeat(1_220)
        val lines = EditorLineIndex(text)
        val rows = requiredEditorRows(900..960, 930, pageLines = 32)
        val pages = assertNotNull(editorParagraphs(lines, rows, 21.sp))
        val viewport = assertNotNull(pages.viewport)
        val display = pages.highlight(emptyList()).text
        assertTrue(display.length < text.length / 4)
        assertTrue('\r' !in display)
        for (row in listOf(0, 930, 960)) {
            val end = lines.end(row)
            val mapped = viewport.originalToTransformed(end)
            assertEquals(mapped, viewport.originalToTransformed(end + 1))
            assertEquals(end, viewport.transformedToOriginal(mapped))
            assertEquals(end + 2, viewport.transformedToOriginal(mapped + 1))
        }
        assertEquals(text.length, viewport.transformedToOriginal(display.length))
    }

    @Test
    fun pagingTracksWindowsLineEndingsAcrossEditsAndRespectsFallbacks() {
        val cache = EditorLineIndexCache()
        val windows = "x".repeat(30) + "\r\n"
        val text = windows.repeat(1_024)
        val rows = requiredEditorRows(0..64, 0)
        val mixed = text + "extra\n"
        for (source in listOf(text, mixed, "a$mixed")) {
            val lines = cache.index(source, 1)
            assertTrue(lines.usesLargeFileLayout)
            assertNotNull(editorParagraphs(lines, rows, 21.sp)?.viewport)
        }
        for (source in listOf(mixed.replaceFirst("\r\n", "\n"), text.drop(1), mixed + "\r", mixed.replace("\r", ""))) {
            assertNull(editorParagraphs(cache.index(source, 1), rows, 21.sp))
        }
    }

    @Test
    fun onlyRetainedRowsCountTowardsTheLayoutLimitWithOrWithoutCollapsedIncludes() {
        val header = "#include <array>\n#include <vector>\n"
        val body = "    const auto value = items.at(index);\n"
        val text = header + body.repeat(6_500)
        val lines = EditorLineIndex(text)
        val fold = DependencyFolding.detect(text, LanguageId.CPP).single()
        val target = lines.start(6_100)
        val style = SpanStyle(fontWeight = FontWeight.Bold)
        val spans =
            listOf(
                AnnotatedString.Range(style, fold.start, fold.end),
                AnnotatedString.Range(style, target, target + 9),
            )
        for (projection in listOf(null, FoldProjection(lines, listOf(fold)))) {
            val row = projection?.visualLine(6_100) ?: 6_100
            val rows = requiredEditorRows(row..row + 64, 0)
            val pages = assertNotNull(editorParagraphs(lines, rows, 21.sp, projection = projection))
            val view = assertNotNull(pages.viewport)
            val display = pages.highlight(spans)
            assertTrue(display.length < text.length / 10)
            assertTrue(view.displayLineCount < 300)
            assertEquals(row, view.row(target))
            assertEquals(target, view.rowStart(row))
            val from = view.originalToTransformed(target)
            assertEquals(target + 9, view.transformedToOriginal(from + 9))
            assertEquals(body.take(9), display.text.substring(from, from + 9))
            assertTrue(AnnotatedString.Range(style, from, from + 9) in display.spanStyles)
            if (projection != null) {
                assertTrue(display.text.startsWith("includes … (2)"))
                assertEquals(fold.end, view.rowEnd(0))
                assertTrue(display.spanStyles.none { it.start == 0 })
                val marked =
                    assertNotNull(editorParagraphs(lines, rows, 21.sp, showWhitespace = true, projection = projection))
                assertTrue(marked.highlight(emptyList()).text.startsWith("includes … (2)\n····const"))
            }
        }
    }

    @Test
    fun deepEditsKeepOneScreenAroundEachEndpointWithoutDuplicatingSyntaxOverscan() {
        val syntax = syntaxRowsForViewport(8992 * 42, 1166, 42f, largeFile = true)
        val rows = requiredEditorRows(syntax, 8999, 3000, pageLines = 29)
        assertEquals(syntax, rows.first())
        for (center in listOf(8999, 3000)) {
            for (row in center - 29..center + 29) assertTrue(rows.any { row in it })
        }
        val retained = rows.flatMap { it.toList() }.toSet()
        assertEquals(192, retained.size)
        val lines = EditorLineIndex(line.repeat(12_000))
        val viewport = assertNotNull(editorParagraphs(lines, rows)?.viewport)
        for (row in retained) {
            val offset = lines.start(row) + 8
            assertEquals(offset, viewport.transformedToOriginal(viewport.originalToTransformed(offset)))
        }
    }

    @Test
    fun visibleWhitespaceMarksRetainedTextWithoutPaintingGapSpacers() {
        val content = "val x = 1\r\n".repeat(8999) + " \tcafé 東京 🧭  \r\n" + "val x = 2\r\n".repeat(3000)
        val lines = EditorLineIndex(content)
        val rows = requiredEditorRows(8950..9060, 8999)
        val pages = assertNotNull(editorParagraphs(lines, rows, 21.sp, showWhitespace = true))
        val view = assertNotNull(pages.viewport)
        val start = lines.start(8999)
        val style = SpanStyle(fontWeight = FontWeight.Bold)
        val text = pages.highlight(listOf(AnnotatedString.Range(style, start + 2, start + 6)))
        val from = view.originalToTransformed(start)
        val to = view.originalToTransformed(lines.end(8999))
        assertTrue(text.length < content.length / 10)
        assertEquals("·→café·東京·🧭··", text.text.substring(from, to))
        assertEquals(AnnotatedString.Range(style, from + 2, from + 6), text.spanStyles.first())
        for (i in from..to) assertEquals(start + i - from, view.transformedToOriginal(i))
        assertTrue(view.gaps.isNotEmpty())
        for (gap in view.gaps.keys) assertEquals("  ", text.text.substring(gap - 1, gap + 1))
        for (span in text.spanStyles.drop(1)) assertEquals(' ', text.text[span.start])
    }

    @Test
    fun shortMixedOrUnevenBuffersKeepTheOriginalLayout() {
        val content = line.repeat(12_000)
        for (text in listOf(line, content + "\r", content.replace("\n", "\r\n"), content + "x".repeat(150_000))) {
            assertNull(editorParagraphs(EditorLineIndex(text)))
        }
    }

    @Test
    fun noSeparatorReplacesBlankRowsTrailingWhitespaceOrTheFinalNewline() {
        for (end in listOf("\n", "\t\n", "val target = 42  \n")) {
            val text = (line.repeat(2_047) + end).repeat(6)
            assertNull(editorParagraphs(EditorLineIndex(text)))
        }
        val text = line.repeat(12_288)
        val style = AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Bold), 0, text.length)
        val display = assertNotNull(editorParagraphs(EditorLineIndex(text))).highlight(listOf(style))
        assertEquals(style, display.spanStyles.first())
        assertEquals(text.length, display.length)
        assertEquals('\n', display.text.last())
        val restored = display.text.toCharArray()
        for (separator in display.spanStyles.drop(1)) {
            assertEquals(' ', restored[separator.start])
            restored[separator.start] = '\n'
        }
        assertEquals(text, restored.concatToString())
    }
}
