package su.kidoz.jetaprog.app.ui.editor

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DiskComparisonSearchTest {
    @Test
    fun visitsRowsLeftToRightSkippingGaps() {
        val diff = compareDiskText("first\nx X\nend", "x\nfirst\nx X\nend\nx")
        val results = DiskMatches(findDiskMatches(diff, "x"))
        assertEquals(listOf(0, 2, 2, 2, 2, 4), results.hits.map { it.row })
        assertEquals(listOf(true, false, false, true, true, true), results.hits.map { it.disk })
        assertEquals(listOf(0, 2), results.cell(2, false).map { it.match.start })
        assertEquals(listOf(0, 2), results.cell(2, true).map { it.match.start })
        assertTrue(results.cell(0, false).isEmpty())
        assertTrue(results.cell(3, true).isEmpty())
        assertTrue(results.cell(4, false).isEmpty())
    }

    @Test
    fun findsLiteralCharactersAndWhitespaceInOriginalText() {
        val diff = compareDiskText("😀\t[A.]  \r\nold", "[ab] \nnew")
        val literal = findDiskMatches(diff, "[a.]").single()
        assertEquals(3, literal.match.start)
        assertEquals(7, literal.match.end)
        assertEquals(1, findDiskMatches(diff, "  ").size)
        assertTrue(findDiskMatches(diff, "·").isEmpty())
        assertTrue(findDiskMatches(diff, "CRLF").isEmpty())
        assertTrue(findDiskMatches(diff, "").isEmpty())
    }

    @Test
    fun nonOverlappingMatchesWrapInEitherDirection() {
        val results = DiskMatches(findDiskMatches(compareDiskText("aaaaa", "bbb"), "aa"))
        assertEquals(listOf(0, 2), results.hits.map { it.match.start })
        results.move(-1)
        assertEquals(1, results.index)
        results.move(1)
        assertEquals(0, results.index)
        val empty = DiskMatches(emptyList())
        empty.move(-1)
        assertEquals(null, empty.target)
    }

    @Test
    fun cancellationInterruptsDenseAndSparseSearch() {
        for (text in listOf("x".repeat(9000), "abc\n".repeat(1000))) {
            val diff = compareDiskText(text, "")
            var checks = 0
            assertFailsWith<CancellationException> {
                findDiskMatches(diff, "x") { if (++checks == 2) throw CancellationException() }
            }
        }
    }
}
