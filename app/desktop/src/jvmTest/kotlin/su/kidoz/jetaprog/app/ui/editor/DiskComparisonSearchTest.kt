package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.editor.search.FindMatcher
import su.kidoz.jetaprog.editor.search.FindOptions
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DiskComparisonSearchTest {
    @Test
    fun visitsRowsLeftToRightSkippingGaps() {
        val diff = compareDiskText("first\nx X\nend", "x\nfirst\nx X\nend\nx")
        val results = DiskMatches(findDiskMatches(diff, TextSearchQuery("x")))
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
        val literal = findDiskMatches(diff, TextSearchQuery("[a.]")).single()
        assertEquals(3, literal.match.start)
        assertEquals(7, literal.match.end)
        assertEquals(1, findDiskMatches(diff, TextSearchQuery("  ")).size)
        assertTrue(findDiskMatches(diff, TextSearchQuery("·")).isEmpty())
        assertTrue(findDiskMatches(diff, TextSearchQuery("CRLF")).isEmpty())
        assertTrue(findDiskMatches(diff, TextSearchQuery("")).isEmpty())
    }

    @Test
    fun nonOverlappingMatchesWrapInEitherDirection() {
        val results = DiskMatches(findDiskMatches(compareDiskText("aaaaa", "bbb"), TextSearchQuery("aa")))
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
                findDiskMatches(diff, TextSearchQuery("x")) { if (++checks == 2) throw CancellationException() }
            }
        }
    }

    @Test
    fun wholeWordsRespectIdentifiersAndPunctuation() {
        val text = "cache cacheKey cached_cache cache2 _cache cache.get (Cache) my-cache"
        val diff = compareDiskText(text, "")
        val query = TextSearchQuery("cache", wholeWord = true)
        val hits = findDiskMatches(diff, query)
        assertEquals(
            listOf("cache", "cache", "Cache", "cache"),
            hits.map { text.substring(it.match.start, it.match.end) },
        )
        assertEquals(3, findDiskMatches(diff, query.copy(caseSensitive = true)).size)
    }

    @Test
    fun optionsUseEditorBoundariesAndPreserveLiteralOffsets() {
        val line = "😀 item.id Item.Id itemXid myitem.id item.id2"
        val diff = compareDiskText("", line)
        for (case in listOf(false, true)) {
            for (whole in listOf(false, true)) {
                val query = TextSearchQuery("item.id", caseSensitive = case, wholeWord = whole)
                val options = FindOptions(caseSensitive = case, wholeWord = whole)
                val actual = findDiskMatches(diff, query)
                assertTrue(actual.all { it.disk })
                assertEquals(FindMatcher.findMatches(line, query.query, options), actual.map { it.match })
            }
        }
        val only = findDiskMatches(diff, TextSearchQuery("item.id", caseSensitive = true, wholeWord = true)).single()
        assertEquals(3, only.match.start)
        assertEquals(10, only.match.end)
    }

    @Test
    fun wholeWordMatchingSkipsGapsAndRetainsAlignedRowOrder() {
        val diff = compareDiskText("cacheKey\nheader\ncache", "header\ncache\nCACHE")
        val results = DiskMatches(findDiskMatches(diff, TextSearchQuery("cache", wholeWord = true)))
        assertEquals(listOf(false, true, true), results.hits.map { it.disk })
        assertEquals(listOf(2, 2, 3), results.hits.map { it.row })
        results.move(-1)
        assertEquals(3, results.target?.hit?.row)
    }

    @Test
    fun changesOnlySearchesEveryRowOfEachBlockOnBothSides() {
        val diff =
            compareDiskText(
                "cache\nfirst\nold cache\nold cache2\nmiddle\nremoved cache\nend",
                "cache\nadded cache\nfirst\nnew cache\nnew cache2\nmiddle\nend",
            )
        val hits = findDiskMatches(diff, TextSearchQuery("cache"), DiskSearchScope.CHANGES)
        assertEquals(listOf(1, 3, 3, 4, 4, 6), hits.map { it.row })
        assertEquals(listOf(true, false, true, false, true, false), hits.map { it.disk })
        assertEquals(listOf(6, 4, 4, 4, 4, 8), hits.map { it.match.start })
    }

    @Test
    fun endingVisibilityOnlyAffectsLinesWithDifferentTerminators() {
        val diff = compareDiskText("cache\r\ncache\ncache ", "cache\ncache\ncache")
        val query = TextSearchQuery("cache")
        assertEquals(listOf(2, 2), findDiskMatches(diff, query, DiskSearchScope.CHANGES).map { it.row })
        val visible = DiskSearchScope.CHANGES_WITH_ENDINGS
        assertEquals(listOf(0, 0, 2, 2), findDiskMatches(diff, query, visible).map { it.row })
        assertTrue(findDiskMatches(diff, TextSearchQuery("CRLF"), visible).isEmpty())
    }

    @Test
    fun skippingIdenticalRowsStillChecksForCancellation() {
        val text = "cache\n".repeat(1000)
        val diff = compareDiskText(text, text)
        val query = TextSearchQuery("cache")
        assertTrue(findDiskMatches(diff, query, DiskSearchScope.CHANGES).isEmpty())
        var checks = 0
        assertFailsWith<CancellationException> {
            findDiskMatches(diff, query, DiskSearchScope.CHANGES) { if (++checks == 2) throw CancellationException() }
        }
    }
}
