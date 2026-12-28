package su.kidoz.jetaprog.app.ui.panels

import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.highlighting.DarkSyntaxTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests for the word-level (intraline) diff used by the VCS diff view. */
class IntralineDiffTest {
    @Test
    fun perlDiffUsesTheInterpreterForSubsequentRows() {
        BuiltinLexers.registerAll()
        val rows = listOf(DiffLine(1, '+', "#!/usr/bin/perl", DiffKind.ADD), DiffLine(2, '+', "# note", DiffKind.ADD))
        val review = DiffReview(emptyList(), rows)
        assertEquals(LanguageId.PERL, review.plLanguage)
        val line = rows.last().text
        assertEquals(
            highlightDiffLine(line, "pm", DarkSyntaxTheme, review),
            highlightDiffLine(line, "PL", DarkSyntaxTheme, review),
        )
        assertEquals(LanguageId.PERL, DiffReview(rows, emptyList()).plLanguage)
    }

    @Test
    fun marksChangedWordOnBothSides() {
        val ranges = intralineChangeRanges(base = "fun foo() {}", changed = "fun bar() {}")
        val result = requireNotNull(ranges)
        assertEquals(listOf(IntRange(4, 6)), result.baseRanges)
        assertEquals(listOf(IntRange(4, 6)), result.changedRanges)
    }

    @Test
    fun identicalLinesProduceNoRanges() {
        assertNull(intralineChangeRanges(base = "val x = 1", changed = "val x = 1"))
    }

    @Test
    fun emptyLinesAreSkipped() {
        assertNull(intralineChangeRanges(base = "", changed = "something"))
    }

    @Test
    fun changedWordsAreMarkedPerSide() {
        val result = requireNotNull(intralineChangeRanges(base = "a + b", changed = "x + y"))
        // The shared "+" stays unmarked; "a"/"b" and "x"/"y" are each marked.
        assertEquals(listOf(IntRange(0, 0), IntRange(4, 4)), result.baseRanges)
        assertEquals(listOf(IntRange(0, 0), IntRange(4, 4)), result.changedRanges)
        assertTrue(result.baseRanges.size == 2)
    }
}
