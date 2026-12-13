package su.kidoz.jetaprog.editor.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextSearchMatcherTest {
    private val sample =
        """
        val name = "value"
        fun name() = Unit
        // another NAME here
        """.trimIndent()

    @Test
    fun cappedSearchIgnoresEmptyMatchesAndPreservesDocumentOrder() {
        val text = "\r\nhit\r\nhit hit\n"
        val query = TextSearchQuery("hit|$", regex = true)
        val all = TextSearchMatcher.matchesInText(text, query)
        assertEquals(listOf(1, 2, 2), all.map { it.line })
        val regex = requireNotNull(TextSearchMatcher.compile(query))
        for (limit in 0..all.size + 1) {
            assertEquals(all.take(limit), TextSearchMatcher.matchesInText(text, regex, limit))
        }
    }

    @Test
    fun literalMatchIsCaseInsensitiveByDefault() {
        val matches = TextSearchMatcher.matchesInText(sample, TextSearchQuery("name"))

        // "name" on lines 0 and 1, "NAME" on line 2
        assertEquals(listOf(0, 1, 2), matches.map { it.line })
        assertTrue(matches.all { it.endColumn > it.startColumn })
    }

    @Test
    fun caseSensitiveExcludesDifferentCase() {
        val matches =
            TextSearchMatcher.matchesInText(sample, TextSearchQuery("NAME", caseSensitive = true))

        assertEquals(listOf(2), matches.map { it.line })
    }

    @Test
    fun wholeWordDoesNotMatchSubstrings() {
        val text = "rename names name"
        val matches = TextSearchMatcher.matchesInText(text, TextSearchQuery("name", wholeWord = true))

        // only the standalone "name" (last token), not "rename" or "names"
        assertEquals(1, matches.size)
        assertEquals(text.lastIndexOf("name"), matches.single().startColumn)
    }

    @Test
    fun regexMatchesPattern() {
        val matches =
            TextSearchMatcher.matchesInText(sample, TextSearchQuery("fun\\s+\\w+", regex = true))

        assertEquals(listOf(1), matches.map { it.line })
    }

    @Test
    fun emptyOrInvalidQueryYieldsNoMatches() {
        assertEquals(emptyList(), TextSearchMatcher.matchesInText(sample, TextSearchQuery("")))
        assertEquals(emptyList(), TextSearchMatcher.matchesInText(sample, TextSearchQuery("(", regex = true)))
    }

    @Test
    fun reportsColumnOfMatch() {
        val matches = TextSearchMatcher.matchesInText("xx target yy", TextSearchQuery("target"))

        assertEquals(3, matches.single().startColumn)
        assertEquals(9, matches.single().endColumn)
    }

    @Test
    fun literalScanKeepsLineBasedCoordinatesAndCaps() {
        val text = "title\r\n\r\none hit HIT\n\uD83D\uDD0E Hit\nlast hit\r\n"
        val query = TextSearchQuery("hit")
        val regex = requireNotNull(TextSearchMatcher.compile(query))
        val expected = TextSearchMatcher.matchesInText(text, regex, Int.MAX_VALUE)
        for (limit in 0..expected.size + 1) {
            assertEquals(expected.take(limit), TextSearchMatcher.matchesInText(text, regex, limit, query))
        }
        val result = TextSearchMatcher.replaceInText(text, query, "ok")
        assertEquals("title\r\n\r\none ok ok\n\uD83D\uDD0E ok\nlast ok\r\n", result.text)
    }

    @Test
    fun anchoredRegexReplacesOnlyTheMatchesShownIncludingOnCrLfLines() {
        val text = "a1\r\nother a2\nb3\n"
        val query = TextSearchQuery("^([ab])(\\d)$", regex = true)
        val hits = TextSearchMatcher.matchesInText(text, query)
        assertEquals(listOf(0, 2), hits.map { it.line })
        val result = TextSearchMatcher.replaceInText(text, query, "$2$1")
        assertEquals(TextReplaceResult("1a\r\nother a2\n3b\n", hits.size), result)
    }
}
