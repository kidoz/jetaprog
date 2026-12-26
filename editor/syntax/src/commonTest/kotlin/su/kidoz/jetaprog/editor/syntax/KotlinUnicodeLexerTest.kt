package su.kidoz.jetaprog.editor.syntax

import su.kidoz.jetaprog.editor.syntax.kotlin.KotlinLexer
import kotlin.test.Test
import kotlin.test.assertEquals

class KotlinUnicodeLexerTest {
    private val lexer = KotlinLexer()

    @Test
    fun supplementaryLettersStayInOneTokenWithUtf16Offsets() {
        val examples =
            listOf("𐐀value" to TokenType.TYPE, "a𐐀b" to TokenType.IDENTIFIER, "𐐨name" to TokenType.IDENTIFIER)
        for ((word, kind) in examples) {
            val text = "val $word = 1"
            val tokens = lexer.tokenize(text)
            assertEquals(Token(kind, 4, word.length), tokens[1])
            assertEquals(5 + word.length, tokens[2].start)
            val (line, _) = lexer.tokenizeLine(text, 2, 20, LexerState.Initial)
            assertEquals(Token(kind, 24, word.length, 2), line[1])
        }
    }

    @Test
    fun supplementaryAnnotationNamesIncludeUseSiteTargets() {
        val text = "@get:𐐀name"
        assertEquals(Token(TokenType.ANNOTATION, 0, text.length), lexer.tokenize(text).single())
    }

    @Test
    fun incrementalEditsCanSplitAndRejoinSurrogatePairs() {
        val tokenizer = IncrementalTokenizer(lexer)
        for (word in listOf("ab", "a\uD801b", "a𐐀b", "a\uDC00b", "ab")) {
            val text = "val $word = 1\nval tail = 2"
            val actual = tokenizer.tokenize(text)
            assertEquals(lexer.tokenize(text).toList(), actual.toList())
            assertEquals(text.indexOf("tail"), actual.tokenAt(text.indexOf("tail"))?.start)
        }
    }
}
