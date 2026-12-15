package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorParagraphsTest {
    private val line = "val target = 42\n"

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
