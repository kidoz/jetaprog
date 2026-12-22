package su.kidoz.jetaprog.editor.syntax.json

import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.LexerRegistry
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JsonLexerTest {
    private val lexer =
        run {
            BuiltinLexers.registerAll()
            assertNotNull(LexerRegistry.get("json"))
        }

    @Test
    fun distinguishesEscapedKeysValuesAndLiterals() {
        val source = """{"a\"b" : ["x:y", -0.75E+2, true, false, null]}"""
        val tokens = lexer.tokenize(source)
        assertTrue(tokens.isOrdered)
        assertEquals(
            listOf(
                TokenType.BRACKET to "{",
                TokenType.PROPERTY to """"a\"b"""",
                TokenType.PUNCTUATION to ":",
                TokenType.BRACKET to "[",
                TokenType.STRING to "\"x:y\"",
                TokenType.PUNCTUATION to ",",
                TokenType.NUMBER to "-0.75E+2",
                TokenType.PUNCTUATION to ",",
                TokenType.CONSTANT to "true",
                TokenType.PUNCTUATION to ",",
                TokenType.CONSTANT to "false",
                TokenType.PUNCTUATION to ",",
                TokenType.CONSTANT to "null",
                TokenType.BRACKET to "]",
                TokenType.BRACKET to "}",
            ),
            tokens.map { it.type to source.substring(it.start, it.end) },
        )
    }

    @Test
    fun unfinishedStringDoesNotConsumeTheNextLineAndEditsShiftOffsets() {
        val tokenizer = IncrementalTokenizer(lexer)
        for (value in listOf("\"unfinished", "1", "null")) {
            val source = "{\r\n  \"a\": $value,\r\n  \"b\": true\r\n}"
            val tokens = tokenizer.tokenize(source)
            assertEquals(lexer.tokenize(source).toList(), tokens.toList())
            val key = assertNotNull(tokens.tokenAt(source.indexOf("\"b\"")))
            assertEquals(2, key.line)
            assertEquals(TokenType.PROPERTY, key.type)
        }
    }
}
