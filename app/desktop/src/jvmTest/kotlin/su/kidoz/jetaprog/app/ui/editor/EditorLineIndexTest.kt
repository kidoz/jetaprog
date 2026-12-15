package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EditorLineIndexTest {
    @Test
    fun editedIndexesMatchRebuildingAcrossWidthAndLineEndingChanges() {
        val cache = EditorLineIndexCache()
        val prefix = "key = test\r\n".repeat(6000)
        val suffix = "\r\nend = 123456789\r\nfallback 東京\r\n"
        val initial = cache.index(prefix + "a" + suffix, 0)
        val before = initial.viewportWidths?.clone()
        val changes = listOf("abcdefghijklmno", "abcdefghijklmnop", "x", "end = 123456789", "字", "\t", "\r", "\na", "")
        for (middle in changes) {
            val text = prefix + middle + suffix
            val edited = cache.index(text, prefix.length + middle.length)
            assertTrue(cache.index(text, 0) === edited)
            assertSameIndex(EditorLineIndex(text), edited)
        }
        // An external revision can move the text far from the reported caret.
        val external = "longest row in document\n" + prefix + suffix
        assertSameIndex(EditorLineIndex(external), cache.index(external, external.length))
        assertEquals(before, initial.viewportWidths)
        assertEquals(prefix.length + 3, initial.start(6001))
    }

    @Test
    fun repeatedEditsRebaseOffsetsAcrossRowsWithoutChangingPriorSnapshots() {
        val cache = EditorLineIndexCache()
        val rows = MutableList(7001) { "entry $it =" }
        rows[2] = ""
        rows[7000] = ""
        val snapshots = mutableListOf<EditorLineIndex>()
        val original = cache.index(rows.joinToString("\r\n"))
        snapshots.add(original)
        for ((line, replacement) in listOf(
            0 to "a",
            0 to "aλ東京",
            0 to "aλ東京🧭",
            1 to "v",
            2 to "new",
            2 to "old",
            7000 to "last",
            6999 to "",
            6999 to "reset",
            6999 to "entry 6999 =",
            7000 to "",
            0 to "",
        )) {
            val at = snapshots.last().start(line)
            rows[line] = replacement
            val index = cache.index(rows.joinToString("\r\n"), at + replacement.length)
            snapshots.add(index)
        }
        for (index in snapshots) {
            val rebuilt = EditorLineIndex(index.text)
            assertSameIndex(rebuilt, index)
            for (line in rows.indices) {
                val start = rebuilt.start(line)
                val end = rebuilt.end(line)
                assertEquals(line, index.lineOfOffset(start))
                assertEquals(line, index.lineOfOffset(end))
                assertEquals(maxOf(0, line - 1), index.lineOfOffset(start - 1))
                assertEquals(TextPosition(line, end - start), index.position(end))
                assertEquals(end, index.offset(TextPosition(line, Int.MAX_VALUE)))
            }
        }
    }

    @Test
    fun statusTracksDelimiterChangesAndUndoEvenWithAnUnrelatedCaret() {
        val prefix = "λ東京🧭".repeat(15_000)
        val cache = EditorLineIndexCache()
        val cases =
            listOf(
                "" to null,
                "\n" to "LF",
                "\r\n" to "CRLF",
                "\r\r\n" to "Mixed",
                "\r" to "CR",
                "\r\n\r\n" to "CRLF",
                "\nλ\r\n" to "Mixed",
                "\r\nλ\n" to "Mixed",
                "\rλ\r" to "CR",
            )
        for ((suffix, expected) in cases + cases.asReversed()) {
            val text = prefix + suffix
            val index = cache.index(text, 0)
            assertEquals(expected, index.lineEnding)
            assertEquals(text.lines().size, index.displayLineCount)
            assertSame(index, cache.index(text, text.length))
        }
    }

    @Test
    fun shapingGroupsSurviveChangingPrefixesWinnersAndSuffixes() {
        val prefix = "val x = 1\r\n".repeat(7000)
        val suffix = " 東京 🧭 e\u0301"
        val tail = "\r\nlonger$suffix\r\nmore Москва\r\nother 北京\r\n"
        val cache = EditorLineIndexCache()
        val original = cache.index(prefix + "a" + suffix + tail, prefix.length)
        val snapshot = original.viewportWidths?.clone()
        val changes = listOf("λ", "longer", "longest", "longestλ", "x", "δ", "\t", "abc")
        for (value in changes) {
            val text = prefix + value + suffix + tail
            val index = cache.index(text, prefix.length + value.length)
            assertSameIndex(EditorLineIndex(text), index)
        }
        for (ending in listOf(" 東京", " 北京", " e\u0301", " اختبار", " 🚀", "")) {
            val text = prefix + "abc" + ending + tail
            assertSameIndex(EditorLineIndex(text), cache.index(text, prefix.length + 3 + ending.length))
        }
        assertEquals(snapshot, original.viewportWidths)
    }

    private fun assertSameIndex(
        expected: EditorLineIndex,
        actual: EditorLineIndex,
    ) {
        assertEquals(expected.lineEnding, actual.lineEnding)
        assertEquals(expected.lineCount, actual.lineCount)
        assertEquals(expected.displayLineCount, actual.displayLineCount)
        assertEquals(expected.viewportWidths, actual.viewportWidths)
        for (line in 0 until expected.lineCount) {
            assertEquals(expected.start(line), actual.start(line))
            assertEquals(expected.end(line), actual.end(line))
        }
    }

    @Test
    fun indexedPositionsAgreeWithCursorConversionsAtLineBoundaries() {
        for (text in listOf("", "a", "\n\n", "a\r\nb\t🚀\n", "a\rb\r\nc\n\r", "abc\n\t\nxyz")) {
            val index = EditorLineIndex(text)
            assertEquals(text.lines().size, index.displayLineCount)
            assertEquals(text.count { it == '\n' } + 1, index.lineCount)
            for (offset in -1..text.length + 1) {
                val expected = offsetToPosition(text, offset)
                assertEquals(expected, index.position(offset))
                assertEquals(expected.line, index.lineOfOffset(offset))
            }
            for (line in 0..index.lineCount + 1) {
                for (column in 0..text.length + 1) {
                    val position = TextPosition(line, column)
                    assertEquals(positionToOffset(text, position), index.offset(position))
                }
            }
        }
    }

    @Test
    fun projectedPagesCoverFractionalRowsAcrossCollapsedSourceLines() {
        val lines = EditorLineIndex("a\r\n".repeat(2000))
        val visible = (0 until lines.lineCount).filterNot { it in 4..800 }
        val rows = syntaxRowsForViewport(4_000, 630, 26.25f)
        val offsets = syntaxOffsets(lines, visible, rows)
        for (row in 152..176) assertTrue(lines.start(visible[row]) in offsets)
        assertTrue(lines.start(100) !in offsets)
        assertEquals(lines.start(visible[rows.first]), offsets.first)
        assertEquals(lines.start(visible[rows.last + 1]), offsets.last + 1)
    }

    @Test
    fun pageCoverageIsStableAsTheLowerEdgeCrossesRows() {
        val top = 90_016 * 42
        val first = syntaxRowsForViewport(top, 1166, 42f, largeFile = true)
        for (dy in 0 until 32 * 42) {
            val rows = syntaxRowsForViewport(top + dy, 1166, 42f, largeFile = true)
            assertEquals(first, rows)
            assertTrue((top + dy) / 42 in rows)
            assertTrue((top + dy + 1165) / 42 in rows)
        }
    }

    @Test
    fun tokenWindowsMatchFullScanIncludingCrossingOverlappingAndReversedSpans() {
        val tokens = List(100_000) { Token(TokenType.STRING, it * 8, 6, it) }
        val nested = listOf(tokens.first(), Token(TokenType.NUMBER, 2, 1), tokens[1])
        for (source in listOf(tokens, nested, nested.reversed(), emptyList())) {
            val window = EditorSyntaxTokens(TokenList(source))
            for (range in listOf(0..0, 2..3, 6..7, 5..10, 720_003..720_499, 799_999..800_999)) {
                val expected = source.filter { it.end > range.first && it.start <= range.last }
                assertEquals(expected, window.intersecting(range))
            }
            assertTrue(window.intersecting(IntRange.EMPTY).isEmpty())
        }
    }

    @Test
    fun oversizedColumnsStopBeforeTheLineBreakWithoutOverflow() {
        val text = "start\n" + "x".repeat(10000) + "\r\nend"
        val index = EditorLineIndex(text)
        assertEquals(text.indexOf('\r'), index.offset(TextPosition(1, Int.MAX_VALUE)))
        assertEquals(TextPosition(1, 10000), index.position(text.lastIndexOf('\n')))
        assertEquals(text.length, index.offset(TextPosition(3, 0)))
    }
}
