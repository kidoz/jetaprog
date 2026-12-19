package su.kidoz.jetaprog.app.ui.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiskComparisonFoldsTest {
    private val source = List(44) { "line $it" }

    private fun changes(vararg indices: Int): DiskDiff {
        val edited = source.toMutableList()
        for (i in indices) edited[i] = "changed $i"
        return compareDiskText(source.joinToString("\n"), edited.joinToString("\n"))
    }

    @Test
    fun keepsThreeContextLinesAtBlockEdgesAndSkipsTinyGaps() {
        val diff = changes(10, 25, 26)
        assertEquals(listOf(0..6, 14..21, 30..43), diff.folds)
        val folds = diff.folds.map(::DiskFold)
        assertEquals(14..21, folds.sectionAt(21)?.section)
        assertNull(folds.sectionAt(22))
        assertTrue(changes(5, 14, 23, 32, 38).folds.isEmpty())
        assertTrue(changes().folds.isEmpty())
    }

    @Test
    fun sourceKeysAndOffsetsSurviveAllCombinationsOfOpenSections() {
        val ranges = changes(10, 25, 26).folds
        for (mask in 0..7) {
            val open = ranges.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
            val folds = ranges.map { if (it in open) DiskFold(it).toggle() else DiskFold(it) }
            val rows = DiskRows(source.size, folds)
            val keys = (0 until rows.size).map(rows::key)
            assertEquals(rows.size, keys.distinct().size)
            assertEquals(folds, (0 until rows.size).mapNotNull(rows::header))
            for (row in source.indices) {
                val section = ranges.firstOrNull { row in it }
                val item = rows.item(row)
                if (section == null || section in open) {
                    assertEquals(row, rows.row(item))
                    assertEquals(row, keys[item])
                } else {
                    assertEquals(section, rows.header(item)?.section)
                    assertEquals(section.first.inv(), keys[item])
                }
            }
        }
    }

    @Test
    fun anInsertionAndADeletionNeverFoldIntoAdjacentContext() {
        val local = source.joinToString("\n")
        val edited = source.toMutableList()
        edited.removeAt(32)
        edited.add(6, "inserted")
        val diff = compareDiskText(local, edited.joinToString("\n"))
        assertEquals(2, diff.blocks.size)
        val rows = DiskRows(diff.editor.size, diff.folds.map(::DiskFold))
        for (change in diff.blocks) {
            for (row in change - 3..change + 3) {
                assertEquals(row, rows.key(rows.item(row)))
            }
        }
    }

    @Test
    fun visibleLineEndingsSplitSectionsAtChangedRows() {
        val local = source.joinToString("\n")
        val diff = compareDiskText(local, local.replace("line 15\n", "line 15\r\n"))
        assertTrue(diff.folds.isEmpty())
        assertEquals(listOf(0..11, 19..43), diff.whitespaceFolds)
    }

    @Test
    fun mixedStepsKeepRowsUniqueAndTheControlKeyStable() {
        val section = 5..27
        val initial = DiskFold(section)
        val top = initial.showFirst()
        val both = top.showLast()
        val again = both.showFirst()
        val last = again.showLast()
        assertEquals(10..27, top.hidden)
        assertEquals(10..22, both.hidden)
        assertEquals(15..22, again.hidden)
        assertEquals(15..17, last.hidden)
        assertEquals(both, initial.showLast().showFirst())
        assertEquals(initial, last.toggle().toggle())
        val other = DiskFold(34..39).showLast()
        for (fold in listOf(initial, top, both, again, last, last.toggle())) {
            val folds = listOf(fold, other)
            val rows = DiskRows(source.size, folds)
            val expected = source.indices.filter { it !in fold.hidden && it !in other.hidden }
            val keys = (0 until rows.size).map(rows::key)
            assertEquals(expected, keys.filter { it >= 0 })
            assertEquals(listOf(5.inv(), 34.inv()), keys.filter { it < 0 })
            for (row in expected) {
                assertEquals(row, rows.row(rows.item(row)))
                assertNull(folds.sectionAt(row))
            }
            for (row in fold.hidden) {
                assertEquals(fold, rows.header(rows.item(row)))
                assertEquals(fold, folds.sectionAt(row))
            }
        }
    }

    @Test
    fun smallRemaindersOfferOnlyTheFullAction() {
        for (remaining in 1..5) {
            val fold = DiskFold(0 until 5 + remaining).showFirst()
            assertEquals(remaining, fold.count)
            assertTrue(!fold.canStep)
            assertEquals(fold.toggle(), fold.showFirst())
            assertEquals(fold.toggle(), fold.showLast())
            assertEquals(0, fold.toggle().count)
        }
    }

    @Test
    fun alternatingExpansionsKeepBothDifferenceOffsets() {
        val diff = changes(1, 41)
        val partial = DiskFold(diff.folds.single()).showLast().showFirst()
        val rows = DiskRows(source.size, listOf(partial))
        val indices = rows.blockItems(diff.blocks)
        assertEquals(listOf(1, 19), indices)
        assertEquals(diff.blocks, indices.map(rows::row))
    }

    @Test
    fun onlyPartiallyRevealedFoldsCanReset() {
        val fold = DiskFold(7..22)
        assertTrue(!fold.canReset)
        assertTrue(!fold.toggle().canReset)
        val both = fold.showFirst().showLast()
        for (partial in listOf(fold.showFirst(), fold.showLast(), both, both.showFirst())) {
            assertTrue(partial.canReset)
            assertEquals(fold, partial.reset())
            assertEquals(fold, partial.reset().reset())
        }
    }

    @Test
    fun resettingOneSectionRestoresItsRowsAndRetainsOtherExpansions() {
        val diff = changes(10, 25, 26)
        val first = DiskFold(diff.folds.first()).showFirst()
        val second = DiskFold(diff.folds[1]).showLast()
        val last = DiskFold(diff.folds.last()).toggle()
        val before = DiskRows(source.size, listOf(first, second, last))
        val after = DiskRows(source.size, listOf(first.reset(), second, last))
        assertEquals(before.size - 5, after.size)
        assertEquals(before.key(before.item(5)), after.key(after.item(5)))
        assertEquals(second, after.header(after.item(14)))
        assertEquals(19, after.key(after.item(19)))
        assertEquals(43, after.key(after.item(43)))
        assertEquals(diff.blocks, after.blockItems(diff.blocks).map(after::row))
    }
}
