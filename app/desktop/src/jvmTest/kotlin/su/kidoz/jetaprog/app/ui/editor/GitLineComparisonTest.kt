package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.editor.state.LineChangeMarker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitLineComparisonTest {
    private fun compare(
        base: String,
        current: String,
    ) = GitLineComparison(gitRows(base), gitRows(current))

    @Test
    fun keepsBothDeletionGapsAroundOneSurvivingLine() {
        val comparison = compare("a\nb\nc\n", "b\n")
        assertEquals(1, comparison.baseLine(0))
        assertEquals(listOf(0, 1), comparison.markerEdits(0).map { it.newStart })
        assertEquals(listOf("a\n", "c\n"), comparison.markerEdits(0).flatMap { it.before })
        assertEquals(listOf("a"), compare("a", "").markerEdits(0).single().before)
    }

    @Test
    fun comparesUnsavedRowsAndShiftsBlame() {
        val comparison = compare("first\nold\nstable\n", "added\nfirst\nnew\nmore\nstable\n")
        assertEquals(LineChangeMarker.ADDED, comparison.markers[0])
        assertEquals(0, comparison.baseLine(1))
        assertNull(comparison.baseLine(2))
        assertEquals(listOf("old\n"), comparison.markerEdits(3).single().before)
        assertEquals(2, comparison.baseLine(4))
        assertNull(comparison.baseLine(5))
    }

    @Test
    fun excludesSyntheticRowsAndPreservesFinalTerminator() {
        assertTrue(compare("a\r\nb\r\n", "a\nb\n").markers.isEmpty())
        assertEquals(1, compare("a\nb", "a\nb\n").markers.keys.single())
        assertEquals(listOf("\n"), gitRows("\n"))
        assertTrue(gitRows("").isEmpty())
    }

    @Test
    fun selectionIsDirectedAndEndsExclusively() {
        val index = EditorLineIndex("a\nb\nc")
        assertEquals(0..1, selectedGitLines(index, 4, 0))
        assertEquals(0..1, selectedGitLines(index, 0, 4))
        assertEquals(2..2, selectedGitLines(index, 4, 4))
        val selected = compare("a\nb\nc", "A\nB\nC").edit(1)!!.restrictTo(1..1)
        assertEquals(listOf("b\n"), selected.before)
        assertEquals(listOf("B\n"), selected.after)
    }
}
