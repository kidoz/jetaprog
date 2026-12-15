package su.kidoz.jetaprog.editor.syntax

import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IncrementalTokenizerTest {
    private val lexer = KotlinLexer()

    private val sample =
        """
        package demo

        import kotlin.math.abs

        /**
         * A sample class.
         */
        class Sample(private val value: Int) {
            fun compute(): Int {
                val doubled = value * 2
                // a line comment
                val text = "result: ${'$'}doubled"
                return abs(doubled)
            }
        }
        """.trimIndent()

    @Test
    fun indexedTokensKeepOldOffsetsAcrossBlankLinesAndReset() {
        val tokenizer = IncrementalTokenizer(lexer)
        val suffix = "\n\nval b = 2\n\n\nval c = 3\n\n"
        val original = tokenizer.tokenize(suffix)
        val saved = original.toList()
        for (prefix in listOf("val a = 1", "\nval longer = 123", "\n\n", "")) {
            val text = prefix + suffix
            val actual = tokenizer.tokenize(text)
            val expected = IncrementalTokenizer(lexer).tokenize(text).toList()
            assertTrue(actual.isOrdered)
            assertEquals(expected, actual.toList())
            assertEquals(expected, actual.indices.map { actual[it] })
            assertEquals(expected.takeLast(2), actual.subList(actual.size - 2, actual.size))
            assertEquals(expected.reversed(), actual.asReversed().toList())
            assertFailsWith<IndexOutOfBoundsException> { actual[-1] }
            assertFailsWith<IndexOutOfBoundsException> { actual[actual.size] }
        }
        val empty = tokenizer.tokenize("\n\n")
        assertTrue(empty.isEmpty())
        assertFailsWith<NoSuchElementException> { empty.iterator().next() }
        tokenizer.reset()
        assertEquals(saved, original.toList())
    }

    @Test
    fun blockBoundariesSurviveEmptyBlocksAndPropagatedLexerState() {
        val tokenizer = IncrementalTokenizer(lexer)
        val rows = MutableList(1025) { "" }
        for (row in listOf(0, 254, 255, 512, 767, 768, 1024)) rows[row] = "val x = $row"
        val first = tokenizer.tokenize(rows.joinToString("\n"))
        val snapshot = first.toList()
        for ((row, replacement) in listOf(
            0 to "val longer = 123 + 4",
            255 to "/*",
            768 to "*/ val b = 2",
            255 to "",
            768 to "",
            256 to "val text = \"東京\"",
            512 to "",
            1024 to "// last",
        )) {
            rows[row] = replacement
            val text = rows.joinToString("\n")
            val fresh = IncrementalTokenizer(lexer).tokenize(text)
            val actual = tokenizer.tokenize(text)
            assertEquals(fresh.toList(), actual.toList())
            assertEquals(fresh.toList(), actual.indices.map { actual[it] })
            assertEquals(fresh.isOrdered, actual.isOrdered)
        }
        tokenizer.reset()
        assertEquals(snapshot, first.toList())
        assertEquals(snapshot, first.indices.map { first[it] })
    }

    @Test
    fun mixedEditsAgreeWithFreshLineTokenization() {
        val tokenizer = IncrementalTokenizer(lexer)
        val random = Random(42)
        val fragments = listOf("", "/*", "*/", "a", " + 1", "\n", "\r\n", "λ", "\nval b = 3\n")
        var text = sample
        repeat(200) { edit ->
            val start = random.nextInt(text.length + 1)
            val end = minOf(text.length, start + random.nextInt(5))
            text = text.replaceRange(start, end, fragments.random(random))
            val fresh = IncrementalTokenizer(lexer).tokenize(text)
            val actual = tokenizer.tokenize(text)
            assertEquals(fresh.toList(), actual.indices.map { actual[it] }, "Edit $edit")
            assertEquals(fresh.isOrdered, actual.isOrdered)
        }
    }

    @Test
    fun overlappingLexerOutputPreservesPaintOrderAfterRebasing() {
        val layered =
            object : Lexer by lexer {
                override fun tokenizeLine(
                    text: String,
                    lineNumber: Int,
                    startOffset: Int,
                    state: LexerState,
                ): Pair<List<Token>, LexerState> {
                    val (tokens, next) = lexer.tokenizeLine(text, lineNumber, startOffset, state)
                    return tokens + tokens to next
                }
            }
        val tokenizer = IncrementalTokenizer(layered)
        tokenizer.tokenize("x\ny")
        val edited = tokenizer.tokenize("\n\nlonger\ny")
        assertTrue(!edited.isOrdered)
        assertEquals(listOf(2, 2, 9, 9), edited.map { it.start })
        assertEquals(listOf(2, 2, 3, 3), edited.map { it.line })
    }

    @Test
    fun initialTokenizationMatchesFullLexing() {
        val tokenizer = IncrementalTokenizer(lexer)
        assertSameHighlighting(sample, tokenizer.tokenize(sample))
    }

    @Test
    fun editingASingleLineMatchesFullLexing() {
        val tokenizer = IncrementalTokenizer(lexer)
        tokenizer.tokenize(sample)

        val edited = sample.replace("value * 2", "value * 21 + abs(3)")
        assertSameHighlighting(edited, tokenizer.tokenize(edited))
    }

    @Test
    fun insertingAndDeletingLinesMatchesFullLexing() {
        val tokenizer = IncrementalTokenizer(lexer)
        tokenizer.tokenize(sample)

        val withInsertedLine = sample.replace("fun compute(): Int {", "fun compute(): Int {\n        val extra = 1")
        assertSameHighlighting(withInsertedLine, tokenizer.tokenize(withInsertedLine))

        val withDeletedLine = sample.lines().filterNot { it.contains("line comment") }.joinToString("\n")
        assertSameHighlighting(withDeletedLine, tokenizer.tokenize(withDeletedLine))
    }

    @Test
    fun reusedSuffixTracksBothCharacterAndLineChangesWithoutMutatingEarlierResults() {
        val tokenizer = IncrementalTokenizer(lexer)
        val tail = "val end = 7"
        val first = tokenizer.tokenize("val x = 1\n$tail")
        val initial = first.tokensOnLine(1)
        for (prefix in listOf("val longer = 0\n", "\n\n", "a\nb\nc\n", "")) {
            val actual = tokenizer.tokenize(prefix + tail)
            val line = prefix.count { it == '\n' }
            assertEquals(prefix.length, actual.tokensOnLine(line).first().start)
            assertSameHighlighting(prefix + tail, actual)
            assertEquals(initial, first.tokensOnLine(1))
        }
    }

    @Test
    fun openingABlockCommentRelexesFollowingLines() {
        val tokenizer = IncrementalTokenizer(lexer)
        tokenizer.tokenize(sample)

        // Opening an unterminated block comment must flip every following
        // line to comment tokens even though their text did not change.
        val commented = sample.replace("fun compute(): Int {", "/* fun compute(): Int {")
        assertSameHighlighting(commented, tokenizer.tokenize(commented))

        // Closing it again must restore normal highlighting.
        assertSameHighlighting(sample, tokenizer.tokenize(sample))
    }

    @Test
    fun editsInsideMultilineStringsMatchFullLexing() {
        val tokenizer = IncrementalTokenizer(lexer)
        val withRawString =
            """
            val query = ${"\"\"\""}
                SELECT *
                FROM table
            ${"\"\"\""}
            val after = 1
            """.trimIndent()
        assertSameHighlighting(withRawString, tokenizer.tokenize(withRawString))

        val edited = withRawString.replace("FROM table", "FROM other")
        assertSameHighlighting(edited, tokenizer.tokenize(edited))
    }

    @Test
    fun repeatedEditsStayConsistent() {
        val tokenizer = IncrementalTokenizer(lexer)
        var content = sample
        tokenizer.tokenize(content)

        val edits =
            listOf<(String) -> String>(
                { it.replace("private val value", "private var value") },
                { it.replace("// a line comment", "/* now a block") },
                { it + "\n// trailing" },
                { it.replace("/* now a block", "// a line comment") },
                { it.replace("class Sample", "internal class Sample") },
            )
        edits.forEach { edit ->
            content = edit(content)
            assertSameHighlighting(content, tokenizer.tokenize(content))
        }
    }

    /**
     * Asserts that [actual] assigns the same token type to every
     * non-whitespace character as a full lex of [content] does.
     *
     * Token boundaries may legitimately differ (the incremental path splits
     * multi-line tokens per line), so equivalence is checked per character.
     */
    private fun assertSameHighlighting(
        content: String,
        actual: TokenList,
    ) {
        val expected = lexer.tokenize(content)
        val expectedTypes = typeByOffset(content, expected)
        val actualTypes = typeByOffset(content, actual)
        content.indices.forEach { offset ->
            if (!content[offset].isWhitespace()) {
                assertEquals(
                    expectedTypes[offset],
                    actualTypes[offset],
                    "Token type mismatch at offset $offset ('${content[offset]}')",
                )
            }
        }
    }

    private fun typeByOffset(
        content: String,
        tokens: TokenList,
    ): Array<TokenType?> {
        val types = arrayOfNulls<TokenType>(content.length)
        tokens.forEach { token ->
            (token.start until minOf(token.end, content.length)).forEach { offset ->
                types[offset] = token.type
            }
        }
        return types
    }
}
