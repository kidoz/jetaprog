package su.kidoz.jetaprog.editor.buffer

import su.kidoz.jetaprog.common.text.TextPosition
import kotlin.test.Test
import kotlin.test.assertEquals

class PieceTableBufferTest {
    @Test
    fun offsetClampsTheLineBeforeClampingItsColumn() {
        val buffer = PieceTableBuffer.fromString("a\nbcde\nf")
        assertEquals(5, buffer.positionToOffset(TextPosition(1, 3)))
        assertEquals(6, buffer.positionToOffset(TextPosition(1, 20)))
        assertEquals(8, buffer.positionToOffset(TextPosition(20, 3)))
        assertEquals(0, PieceTableBuffer.empty().positionToOffset(TextPosition(1, 1)))
    }
}
