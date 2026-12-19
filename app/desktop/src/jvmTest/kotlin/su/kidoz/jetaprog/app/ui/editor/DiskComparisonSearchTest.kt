package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import su.kidoz.jetaprog.editor.search.FindMatcher
import su.kidoz.jetaprog.editor.search.FindOptions
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

    @Test
    fun foldCountsIncludeEveryOccurrenceOnBothSidesAndBothBoundaryRows() {
        val text = "cache\ncache cache\nskip\ncache\ncache"
        val results = DiskMatches(findDiskMatches(compareDiskText(text, text), TextSearchQuery("cache")))
        assertEquals(6, results.countIn(1..3))
        assertEquals(4, results.countIn(1..1))
        assertEquals(0, results.countIn(2..2))
        assertEquals(0, results.countIn(IntRange.EMPTY))
        assertEquals(2, results.countIn(4..Int.MAX_VALUE))
        assertEquals(0, results.countIn(5..9))
        assertEquals(0, DiskMatches(emptyList()).countIn(1..3))
    }

    @Test
    fun foldCountsFollowTheHiddenRangeAndSearchScope() {
        val local = List(25) { "cache $it" }.joinToString("\n")
        val diff = compareDiskText(local, local.replace("cache 11", "updated"))
        val query = TextSearchQuery("cache")
        val all = DiskMatches(findDiskMatches(diff, query))
        val changes = DiskMatches(findDiskMatches(diff, query, DiskSearchScope.CHANGES))
        val fold = DiskFold(diff.folds.first())
        assertEquals(16, all.countIn(fold.hidden))
        assertEquals(6, all.countIn(fold.showFirst().hidden))
        assertEquals(6, all.countIn(fold.showLast().hidden))
        assertEquals(0, all.countIn(fold.toggle().hidden))
        assertEquals(0, changes.countIn(fold.hidden))
        assertEquals(1, changes.countIn(11..11))
    }

    @Test
    fun foldNavigationSkipsEmptyGroupsAndFindsNeighborsOfAVisibleHit() {
        val text = "cache cache\nskip\ncache\ncache\nskip\ncache"
        val matches = DiskMatches(findDiskMatches(compareDiskText(text, text), TextSearchQuery("cache")))
        val folds = listOf(0..0, 1..1, 3..4, 5..5).map(::DiskFold)
        val navigation = DiskFoldNavigation(matches, folds)
        matches.move(4)
        assertEquals(3, navigation.total)
        assertNull(navigation.position)
        assertEquals(3, navigation.move(FoldDirection.NEXT))
        assertEquals(2, navigation.position)
        assertEquals(6, matches.index)
        assertEquals(5, navigation.move(FoldDirection.NEXT))
        assertEquals(3, navigation.position)
        assertEquals(0, navigation.move(FoldDirection.NEXT))
        assertEquals(1, navigation.position)
        assertEquals(0, matches.index)
        matches.move(5)
        assertEquals(0, navigation.move(FoldDirection.PREVIOUS))
        assertEquals(3, matches.index)
        assertEquals(5, navigation.move(FoldDirection.PREVIOUS))
        assertEquals(3, navigation.position)
        assertEquals(9, matches.index)
    }

    @Test
    fun singleMatchingFoldIsReachableOnlyFromOutside() {
        val text = "cache\ncache"
        val matches = DiskMatches(findDiskMatches(compareDiskText(text, text), TextSearchQuery("cache")))
        val fold = DiskFold(1..1)
        val navigation = DiskFoldNavigation(matches, listOf(fold))
        assertTrue(navigation.available)
        assertNull(navigation.position)
        assertEquals(1, navigation.total)
        assertEquals(1, navigation.move(FoldDirection.PREVIOUS))
        assertEquals(3, matches.index)
        assertTrue(matches.target!!.keepFolded)
        assertFalse(navigation.available)
        matches.move(1)
        assertFalse(matches.target!!.keepFolded)
        assertFalse(DiskFoldNavigation(matches, listOf(fold.toggle())).available)
        assertFalse(DiskFoldNavigation(DiskMatches(emptyList()), listOf(fold)).available)
    }

    @Test
    fun pickerUsesPaneLineNumbersAfterAnInsertionAndKeepsTheSelectedPane() {
        val lines = List(25) { if (it in listOf(2, 20, 21)) "cache $it" else "other $it" }
        val disk = lines.toMutableList().apply { add(11, "inserted") }
        val diff = compareDiskText(lines.joinToString("\n"), disk.joinToString("\n"))
        val matches = DiskMatches(findDiskMatches(diff, TextSearchQuery("cache")))
        val navigation = DiskFoldNavigation(matches, diff.folds.map(::DiskFold))
        assertEquals(2, navigation.total)
        assertEquals("Lines 1–8", navigation[0].location(diff))
        assertEquals("Editor 15–25\nDisk 16–26", navigation[1].location(diff))
        assertEquals(4, navigation[1].count)
        assertEquals(21, navigation.choose(1))
        assertEquals(2, matches.index)
        matches.move(3)
        assertEquals(22, navigation.choose(1))
        assertEquals(5, matches.index)
        assertTrue(matches.target!!.keepFolded)
        assertEquals(2, navigation.choose(0))
        assertEquals(0, matches.index)
    }

    @Test
    fun pickerOmitsOpenedAndEmptySectionsAndFormatsSingleLines() {
        val text = "cache\nother\ncache\ncache"
        val diff = compareDiskText(text, text)
        val results = DiskMatches(findDiskMatches(diff, TextSearchQuery("cache")))
        val folds = listOf(DiskFold(0..0).toggle(), DiskFold(1..1), DiskFold(2..3, 3..3))
        val navigation = DiskFoldNavigation(results, folds)
        assertEquals(1, navigation.total)
        assertEquals("Line 4", navigation[0].location(diff))
        assertEquals(2, navigation[0].count)
        assertEquals(3, navigation.choose(0))
        assertEquals(4, results.index)
    }

    @Test
    fun foldPreviewPreservesTheMatchedSpellingAndOnlyHighlightsTheFirstHit() {
        val text = "prefix\n\t  val CacheKey = cache.id  \ncache.next"
        val diff = compareDiskText(text, text)
        val results = DiskMatches(findDiskMatches(diff, TextSearchQuery("cache")))
        val groups = DiskFoldNavigation(results, listOf(DiskFold(0..2)))
        results.move(-1)
        val preview = groups.firstHit(0).foldPreview(diff, SpanStyle())
        val span = preview.spanStyles.single()
        assertEquals("val CacheKey = cache.id", preview.text)
        assertEquals("Cache", preview.text.substring(span.start, span.end))
        assertEquals(5, results.index)
    }

    @Test
    fun foldPreviewShowsWhitespaceOnlyHitsWithoutTrimmingTheMatch() {
        val text = "\t  value"
        val diff = compareDiskText(text, text)
        val first = findDiskMatches(diff, TextSearchQuery("\t  ")).first()
        val preview = first.foldPreview(diff, SpanStyle())
        assertEquals("→··value", preview.text)
        assertEquals(0, preview.spanStyles.single().start)
        assertEquals(3, preview.spanStyles.single().end)
    }

    @Test
    fun foldPreviewBoundsLongMatchesAndAvoidsSplittingSurrogatePairsAtEitherEdge() {
        val text = "x".repeat(200) + "😀".repeat(30) + " Cache!" + "😀".repeat(120)
        val diff = compareDiskText(text, text)
        val hit = findDiskMatches(diff, TextSearchQuery("Cache")).first()
        val preview = hit.foldPreview(diff, SpanStyle())
        assertTrue(preview.text.length < 110)
        assertTrue(preview.text.startsWith("…"))
        assertTrue(preview.text.endsWith("…"))
        assertEquals(preview.text, preview.text.encodeToByteArray().decodeToString())
        val span = preview.spanStyles.single()
        assertEquals("Cache", preview.text.substring(span.start, span.end))
        val longHit = findDiskMatches(diff, TextSearchQuery("x".repeat(200))).first()
        val clipped = longHit.foldPreview(diff, SpanStyle())
        assertTrue(clipped.text.endsWith("…"))
        assertEquals(clipped.text.lastIndex, clipped.spanStyles.single().end)
    }

    @Test
    fun highlightsRepeatedLiteralFilterHitsWithoutChangingTheSourceOrFindSpan() {
        val text = "Cache.key = cache.Key + cacheXkey"
        val diff = compareDiskText(text, text)
        val hit = findDiskMatches(diff, TextSearchQuery("cache")).first()
        val preview = hit.foldPreview(diff, SpanStyle())
        val filtered = preview.highlightFoldFilter("HE.K") { true }
        assertEquals(text, filtered.text)
        assertEquals(preview.spanStyles.single(), filtered.spanStyles.first())
        val marks = filtered.spanStyles.filter { it.item.textDecoration == TextDecoration.Underline }
        assertEquals(listOf("he.k", "he.K"), marks.map { text.substring(it.start, it.end) })
        assertEquals(preview, preview.highlightFoldFilter("") { error("Unexpected measurement") })
        assertEquals(preview, preview.highlightFoldFilter("missing") { error("Unexpected measurement") })
    }

    @Test
    fun narrowPreviewKeepsBothMatchesWhenPossibleAndPrioritizesFilterWhenNecessary() {
        val text = "cache." + "😀".repeat(25) + " RefreshPolicy = 60"
        val diff = compareDiskText(text, text)
        val hit = findDiskMatches(diff, TextSearchQuery("cache")).first()
        val preview = hit.foldPreview(diff, SpanStyle())
        val wide = preview.highlightFoldFilter("refresh") { it.length <= 35 }
        assertTrue(wide.text.startsWith("cache…"))
        assertEquals(wide.text, wide.text.encodeToByteArray().decodeToString())
        val compact = preview.highlightFoldFilter("refresh") { it.length <= 14 }
        assertEquals("cache…RefreshPolicy = 60", compact.text)
        val narrow = preview.highlightFoldFilter("refresh") { it.length <= 9 }
        assertEquals("…RefreshPolicy = 60", narrow.text)
        val mark = narrow.spanStyles.single()
        assertEquals("Refresh", narrow.text.substring(mark.start, mark.end))
        assertEquals(TextDecoration.Underline, mark.item.textDecoration)
    }

    @Test
    fun fullLineChunksKeepEveryCharacterAndDoNotSplitSurrogatePairs() {
        val text = "😀".repeat(421) + " CacheKey = " + "😀".repeat(573)
        val diff = compareDiskText(text, text)
        val hit = findDiskMatches(diff, TextSearchQuery("cache")).first()
        val line = FoldLine(text, hit)
        val chunks = List(line.count) { line.chunk(it, SpanStyle(), "key") }
        assertEquals(text, chunks.joinToString("") { it.text })
        for (chunk in chunks) {
            assertEquals(chunk.text, chunk.text.encodeToByteArray().decodeToString())
        }
        val focused = chunks[line.initial]
        val marks = focused.spanStyles.map { focused.text.substring(it.start, it.end) }
        assertEquals(listOf("Cache", "Key"), marks)
        assertTrue(line.initial in 1 until line.count - 1)
    }

    @Test
    fun fullLineKeepsIndentationTrailingSpaceAndFindAcrossChunkBoundaries() {
        val text = "\t  " + "x".repeat(1100) + "  "
        val diff = compareDiskText(text, text)
        val hit = findDiskMatches(diff, TextSearchQuery("x".repeat(1100))).first()
        val line = FoldLine(text, hit)
        val pieces = List(line.count) { line.chunk(it, SpanStyle(), "") }
        assertEquals(text, pieces.joinToString("") { it.text })
        val marked =
            pieces.joinToString("") {
                val span = it.spanStyles.single()
                it.text.substring(span.start, span.end)
            }
        assertEquals("x".repeat(1100), marked)
    }
}
