package su.kidoz.jetaprog.editor.editing

import kotlin.test.Test
import kotlin.test.assertEquals

class SelectedLinesTest {
    @Test
    fun selectionEndingAtColumnZeroExcludesTheNextLineInBothDirections() {
        val text = "a\r\nb\nc"
        val reversed = SelectedLines(text, 5, 1)
        assertEquals(EditResult("c", 0), reversed.delete())
        assertEquals(EditResult("a\r\nb\na\r\nb\nc", 10, 6), reversed.duplicate())
        assertEquals(EditResult("a\r\nb\na\r\nb\nc", 6, 10), SelectedLines(text, 1, 5).duplicate())
    }

    @Test
    fun lastLineUsesTheNearestSeparatorWithoutAddingATrailingNewline() {
        val lines = SelectedLines("a\nbb\r\ncc", 7, 7)
        assertEquals(EditResult("a\nbb", 2), lines.delete())
        assertEquals(EditResult("a\nbb\r\ncc\r\ncc", 11), lines.duplicate())
    }

    @Test
    fun finalEmptyLineAndEmptyFileHaveDistinctDeleteTargets() {
        assertEquals(EditResult("a", 0), SelectedLines("a\r\n", 3, 3).delete())
        assertEquals(EditResult("", 0), SelectedLines("", 0, 0).delete())
        assertEquals(EditResult("\n", 1), SelectedLines("", 0, 0).duplicate())
    }

    @Test
    fun caretInTheMiddleOfACrlfNeverSplitsThePair() {
        val lines = SelectedLines("a\r\nb", 2, 2)
        assertEquals(EditResult("b", 0), lines.delete())
        assertEquals(EditResult("a\r\na\r\nb", 5), lines.duplicate())
    }

    @Test
    fun commentRoundTripPreservesBackwardsSelectionAndIndentation() {
        val original = "head\n  one\r\n  two\nthree"
        val start = original.indexOf("three")
        val end = original.indexOf("one")
        val result = TextEditingOps.toggleLineComment(original, start, end, "//")
        assertEquals(EditResult("head\n  // one\r\n  // two\nthree", start + 6, end + 3), result)
        assertEquals(
            EditResult(original, start, end),
            TextEditingOps.toggleLineComment(result.text, result.selectionStart, result.selectionEnd, "//"),
        )
    }

    @Test
    fun commentingDoesNotMoveACaretInsideIndentation() {
        assertEquals(EditResult("  // one", 1), TextEditingOps.toggleLineComment("  one", 1, 1, "//"))
        assertEquals(EditResult("a\nb", 2), TextEditingOps.toggleLineComment("a\n// b", 2, 2, "//"))
    }
}
