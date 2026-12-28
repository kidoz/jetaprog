package su.kidoz.jetaprog.editor.syntax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class PerlLexerTest {
    @Test
    fun highlightsSigilsAndMultilineStringsWithOriginalOffsets() {
        BuiltinLexers.registerAll()
        val lexer = assertNotNull(LexerRegistry.get("perl"))
        val source = "my \$name = \"foo\\\"#\r\n bar\"; # end\nour @items = (42);"
        val tokens = lexer.tokenize(source).associate { source.substring(it.start, it.end) to it.type }
        assertEquals(TokenType.KEYWORD, tokens["my"])
        assertEquals(TokenType.PROPERTY, tokens["\$name"])
        assertEquals(TokenType.STRING, tokens["\"foo\\\"#"])
        assertEquals(TokenType.STRING, tokens[" bar\""])
        assertEquals(TokenType.COMMENT_LINE, tokens["# end"])
        assertEquals(TokenType.PROPERTY, tokens["@items"])
        assertEquals(TokenType.NUMBER, tokens["42"])
    }
}
