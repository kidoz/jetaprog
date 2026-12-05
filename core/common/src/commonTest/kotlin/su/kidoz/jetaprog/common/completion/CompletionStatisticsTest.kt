package su.kidoz.jetaprog.common.completion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompletionStatisticsTest {
    private var clock = 1_000_000L
    private val statistics = CompletionStatistics(now = { clock })

    @Test
    fun anAcceptedItemOutscoresOneNeverAccepted() {
        statistics.recordSelection("count:Variable")

        assertTrue(statistics.computeScore("count:Variable") > 0)
        assertEquals(0, statistics.computeScore("title:Variable"))
    }

    @Test
    fun aSelectionCountsMoreTheOftenerItWasMade() {
        val once = CompletionStatistics(now = { clock })
        val thrice = CompletionStatistics(now = { clock })

        once.recordSelection("count:Variable")
        repeat(3) { thrice.recordSelection("count:Variable") }

        assertTrue(thrice.computeScore("count:Variable") > once.computeScore("count:Variable"))
    }

    @Test
    fun recencyFadesButHavingAcceptedAnItemAlwaysCounts() {
        repeat(3) { statistics.recordSelection("count:Variable") }
        val fresh = statistics.computeScore("count:Variable")

        clock += 30 * 60 * 1000L
        val withinTheHour = statistics.computeScore("count:Variable")
        clock += 23 * 60 * 60 * 1000L
        val withinTheDay = statistics.computeScore("count:Variable")
        clock += 2 * 24 * 60 * 60 * 1000L
        val daysLater = statistics.computeScore("count:Variable")

        assertTrue(fresh > withinTheHour)
        assertTrue(withinTheHour > withinTheDay)
        assertTrue(withinTheDay > daysLater)
        // The count itself still lifts the item above everything never accepted.
        assertTrue(daysLater > 0)
    }

    @Test
    fun keepsOnlyTheMostRecentlyUsedEntries() {
        repeat(CompletionStatistics.MAX_ENTRIES + 1) { index ->
            statistics.recordSelection("item$index:Variable")
            clock += 1
        }

        assertEquals(CompletionStatistics.MAX_ENTRIES, statistics.size)
        assertNull(statistics.getStats("item0:Variable"))
        assertEquals(
            1,
            statistics.getStats("item${CompletionStatistics.MAX_ENTRIES}:Variable")?.count,
        )
    }

    @Test
    fun snapshotAndRestoreCarryTheHistoryIntoTheNextSession() {
        statistics.recordSelection("count:Variable")
        clock += 1
        statistics.recordSelection("title:Variable")
        val saved = statistics.snapshot()

        val nextSession = CompletionStatistics(now = { clock })
        nextSession.restore(saved)

        assertEquals(saved, nextSession.snapshot())
        assertTrue(nextSession.computeScore("count:Variable") > 0)
        assertTrue(nextSession.computeScore("title:Variable") > 0)
    }

    @Test
    fun restoreDropsTheOldestOfAnOversizedHistory() {
        val saved =
            (0 until CompletionStatistics.MAX_ENTRIES + 5).associate { index ->
                "item$index:Variable" to CompletionStatistics.StatEntry(count = 1, lastUsed = index.toLong())
            }

        statistics.restore(saved)

        assertEquals(CompletionStatistics.MAX_ENTRIES, statistics.size)
        assertNull(statistics.getStats("item0:Variable"))
        assertEquals(1, statistics.getStats("item${CompletionStatistics.MAX_ENTRIES + 4}:Variable")?.count)
    }

    @Test
    fun usageKeyIncludesTheKindSoSameNamedItemsStayApart() {
        val property = CompletionItem(label = "size", kind = CompletionItemKind.Property)
        val function = CompletionItem(label = "size", kind = CompletionItemKind.Function)

        assertEquals("size:Property", property.usageKey())
        assertEquals("size:Function", function.usageKey())

        statistics.recordSelection(function.usageKey())

        assertNull(statistics.getStats(property.usageKey()))
        assertEquals(1, statistics.getStats(function.usageKey())?.count)
    }
}
