package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EditorParagraphsTest {
    private val line = "val target = 42\n"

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
