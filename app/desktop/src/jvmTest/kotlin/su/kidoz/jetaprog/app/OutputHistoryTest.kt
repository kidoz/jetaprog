package su.kidoz.jetaprog.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OutputHistoryTest {
    @Test
    fun pagesRollOverWithoutMutatingPriorSnapshots() {
        for (limit in listOf(0, 1, 63, 64, 65, 127, 128, 180)) {
            var history = OutputHistory<Int>(limit)
            val saved = mutableListOf<OutputHistory<Int>>()
            for (line in 0 until 512) {
                history = history.append(line)
                saved.add(history)
            }
            saved.forEachIndexed { index, snapshot ->
                val first = (index + 1 - limit).coerceAtLeast(0)
                assertEquals((first..index).toList(), snapshot)
                if (limit > 0) assertEquals(first.toLong(), snapshot.firstLine)
            }
            assertFailsWith<IndexOutOfBoundsException> { history[-1] }
            assertFailsWith<IndexOutOfBoundsException> { history[history.size] }
        }
    }

    @Test
    fun executionOutputRetainsTheLastFiveThousandLines() {
        var lines: List<Int> = listOf(0, 1, 2)
        for (i in 3..10123) lines = lines.appendOutputLine(i)
        assertEquals((5124..10123).toList(), lines)
        assertEquals(5124L, (lines as OutputHistory).firstLine)
    }
}
