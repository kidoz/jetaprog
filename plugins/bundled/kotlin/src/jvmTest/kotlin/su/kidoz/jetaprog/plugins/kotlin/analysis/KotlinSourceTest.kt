package su.kidoz.jetaprog.plugins.kotlin.analysis

import kotlin.test.Test
import kotlin.test.assertEquals

class KotlinSourceTest {
    @Test
    fun offsetsRoundTripPastBomSurrogatePairsAndMixedNewlines() {
        val source = KotlinSource("\uFEFFa\r\n\r\n\uD83D\uDE00\rb\n")
        assertEquals("a\n\n\uD83D\uDE00\nb\n", source.text)
        val original = listOf(1, 2, 4, 6, 7, 8, 9, 10, 11)
        for ((normalized, offset) in original.withIndex()) {
            assertEquals(offset, source.originalOffset(normalized))
            assertEquals(normalized, source.normalizedOffset(offset))
        }
        assertEquals(0, source.normalizedOffset(0))
        assertEquals(1, source.normalizedOffset(3))
        assertEquals(2, source.normalizedOffset(5))
    }
}
