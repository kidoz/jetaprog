package su.kidoz.jetaprog.app.debug

import su.kidoz.jetaprog.app.ui.debug.BreakpointView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BreakpointEditsTest {
    private val file = "/src/Main.kt"
    private val marker = BreakpointView(file, 2, enabled = false, verified = true, condition = "x > 0", message = "old")
    private val moved = marker.copy(line = 3, verified = false, message = null)

    @Test
    fun splittingBeforeIndentedCodeMovesOnlyThatFilesMarkerAndClearsAdapterState() {
        val other = marker.copy(file = "/src/Other.kt")
        val current = listOf(marker, other)
        val before = "start\r\n    work()\r\nend"
        val after = "start\r\n    \r\n    work()\r\nend"
        assertEquals(listOf(moved, other), remapBreakpoints(file, before, after, current, null))
    }

    @Test
    fun editingTheStatementOrAppendingBelowDoesNotTouchItsVerification() {
        val current = listOf(marker)
        val before = "start\nwork()"
        assertNull(remapBreakpoints(file, before, "start\nother()", current, null))
        assertNull(remapBreakpoints(file, before, "$before\nend", current, null))
    }

    @Test
    fun movingAdjacentLinesSwapsTheirMarkersWithoutCollisions() {
        val second = marker.copy(line = 3, condition = "y")
        val actual = remapBreakpoints(file, "a\nb\nc\nd", "a\nc\nb\nd", listOf(marker, second), null)
        assertEquals(listOf(moved, moved.copy(line = 2, condition = "y")), actual)
    }

    @Test
    fun multipleChangesMapSurvivorsAndRestoreOnlyDeletedLines() {
        val before = "start\nwork()\nremove\nkeep\nfinish"
        val after = "header\nstart\nwork()\nkeep\nfinish\nfooter"
        val removed = marker.copy(line = 3, condition = "removed")
        val last = marker.copy(line = 4)
        val original = listOf(marker, removed, last)
        assertEquals(listOf(moved, last), remapBreakpoints(file, before, after, original, null))
        val history = BreakpointHistory(file, original)
        val undone = remapBreakpoints(file, after, before, listOf(last), history)
        assertEquals(listOf(last, removed.copy(verified = false, message = null)), undone)
    }

    @Test
    fun largeRewriteUsesSurvivingStatementsAsAnchors() {
        val body = (1..5000).joinToString("\n") { "call($it)" }
        val before = "start\n$body\nend"
        val after = "other\nnew\n$body\nfooter"
        assertEquals(listOf(moved), remapBreakpoints(file, before, after, listOf(marker), null))
    }
}
