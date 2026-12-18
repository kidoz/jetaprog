package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.app.ui.panels.DiffKind
import su.kidoz.jetaprog.app.ui.panels.DiffLine
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiskComparisonTest {
    private fun assertSource(
        source: String,
        rows: List<DiffLine>,
    ) {
        val lines = source.lines()
        assertEquals(lines, rows.filter { it.number != null }.map { it.text })
        assertEquals((1..lines.size).toList(), rows.mapNotNull { it.number })
    }

    @Test
    fun alignsInsertionsReplacementsAndDeletionsWithIndependentLineNumbers() {
        val left = "head\none\nold\nold2\ntwo\nremove\nend"
        val right = "head\nadd\none\nnew\nnew2\ntwo\nend"
        val diff = compareDiskText(left, right)
        assertEquals(listOf(1, 3, 6), diff.blocks)
        assertSource(left, diff.editor)
        assertSource(right, diff.disk)
        assertEquals(diff.editor.size, diff.disk.size)
        assertNull(diff.editor[1].number)
        assertNull(diff.disk[6].number)
        assertEquals(2, diff.editor[2].number)
        assertEquals(3, diff.disk[2].number)
        assertEquals(DiffKind.CONTEXT, diff.disk[2].kind)
        assertEquals(3, diff.editor[3].counterpart)
        assertEquals(4, diff.disk[4].counterpart)
        assertNull(diff.disk[1].counterpart)
        assertNull(diff.editor[6].counterpart)
    }

    @Test
    fun distinguishesEmptyLinesFromMissingLinesAndLineEndings() {
        assertFalse(compareDiskText("", "").lineEndingsOnly)
        val endings = compareDiskText("a\r\nb\r\n", "a\nb\n")
        assertTrue(endings.lineEndingsOnly)
        assertTrue(endings.blocks.isEmpty())
        val removed = compareDiskText("a\n", "a")
        assertEquals(listOf(1), removed.blocks)
        assertEquals(2, removed.editor.last().number)
        assertNull(removed.disk.last().number)
        assertEquals(listOf(0), compareDiskText("", "a").blocks)
    }

    @Test
    fun repeatedLinesAndUnevenChangesPreserveBothVersions() {
        val left = "x\nx\na\nb\nx\nc\nx\nx\n"
        val right = "x\nd\nx\na\nx\nf\ng\nx\n"
        val diff = compareDiskText(left, right)
        assertSource(left, diff.editor)
        assertSource(right, diff.disk)
        assertEquals(diff.editor.size, diff.disk.size)
        diff.editor.zip(diff.disk).forEach { (old, new) ->
            if (old.sign == ' ' && new.sign == ' ') assertEquals(old.text, new.text)
        }
    }

    @Test
    fun alignsDistantChangesUsingOrderedAnchors() {
        val lines = List(12000) { "line $it" }
        val changed = lines.toMutableList()
        changed.removeAt(11995)
        changed.add(2, "intro")
        changed[8100] = "edited"
        val left = lines.joinToString("\n")
        val right = changed.joinToString("\n")
        val diff = compareDiskText(left, right)
        assertSource(left, diff.editor)
        assertSource(right, diff.disk)
        assertEquals(listOf(2, 8100, 11996), diff.blocks)
        assertEquals(diff.editor[9000].text, diff.disk[9000].text)
    }

    @Test
    fun largeUnanchoredRewritePreservesRowsAndCanBeCancelled() {
        val left = "old\n".repeat(9000)
        val right = "new\n".repeat(12000)
        val diff = compareDiskText(left, right)
        assertSource(left, diff.editor)
        assertSource(right, diff.disk)
        assertEquals(listOf(0), diff.blocks)
        var calls = 0
        assertFailsWith<CancellationException> {
            compareDiskText(left, right) { if (++calls == 5) throw CancellationException() }
        }
    }

    @Test
    fun marksOnlyEditedCharactersIncludingWhitespace() {
        val edits = assertNotNull(diskChangeRanges("x3 + y1", "x5 + y2"))
        assertEquals(listOf(1..1, 6..6), edits.baseRanges)
        assertEquals(edits.baseRanges, edits.changedRanges)
        val extra = assertNotNull(diskChangeRanges("ab", "a b"))
        assertTrue(extra.baseRanges.isEmpty())
        assertEquals(listOf(1..1), extra.changedRanges)
    }

    @Test
    fun highlightsWholeGraphemesWithUtf16Offsets() {
        val old = "a👩‍💻 e\u0301"
        val new = "a👨‍💻 e\u0300"
        val edits = assertNotNull(diskChangeRanges(old, new))
        assertEquals(listOf("👩‍💻", "e\u0301"), edits.baseRanges.map { old.substring(it) })
        assertEquals(listOf("👨‍💻", "e\u0300"), edits.changedRanges.map { new.substring(it) })
    }

    @Test
    fun usesBoundedHighlightingForLongReplacements() {
        val prefix = "x".repeat(200) + " "
        val edit = assertNotNull(diskChangeRanges(prefix + "old", prefix + "new"))
        assertEquals(listOf(201..203), edit.baseRanges)
        assertNull(diskChangeRanges("x".repeat(5000), "y"))
        assertNull(diskChangeRanges("same", "same"))
        assertNull(diskChangeRanges("", "new"))
    }

    @Test
    fun keepsMixedLineEndingsAlignedAcrossGapsAndEmptyLines() {
        val diff = compareDiskText("a\r\n\rb\nc", "a\r\n\radded\nb\r\nc")
        assertEquals(listOf("CRLF", "CR", null, "LF", "EOF"), diff.editorEndings)
        assertEquals(listOf("CRLF", "CR", "LF", "CRLF", "EOF"), diff.diskEndings)
        assertFalse(diff.endingChanged(2))
        assertTrue(diff.endingChanged(3))
        assertFalse(diff.lineEndingsOnly)
        assertEquals(listOf(2), diff.whitespaceBlocks)
    }

    @Test
    fun separatesTextAndLineEndingNavigation() {
        val diff = compareDiskText("a\nb\nc\nd\ne", "a\r\nb\nnew\nd\re")
        assertEquals(listOf(2), diff.blocks)
        assertEquals(listOf(0, 2), diff.whitespaceBlocks)
        assertTrue(diff.hasEndingChanges)
        assertFalse(diff.lineEndingsOnly)
        val identical = compareDiskText("a\r\nb\rc", "a\r\nb\rc")
        assertFalse(identical.hasEndingChanges)
        assertTrue(identical.whitespaceBlocks.isEmpty())
    }

    @Test
    fun distinguishesAnEmptyFileFromAFileWithATerminatingBreak() {
        val diff = compareDiskText("", "\n")
        assertEquals(listOf("EOF", null), diff.editorEndings)
        assertEquals(listOf("LF", "EOF"), diff.diskEndings)
        assertEquals(listOf(1), diff.blocks)
        assertEquals(listOf(0), diff.whitespaceBlocks)
        assertFalse(diff.lineEndingsOnly)
    }
}
