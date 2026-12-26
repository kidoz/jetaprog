package su.kidoz.jetaprog.editor.syntax.groovy

import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GroovyLexerTest {
    private val lexer = GroovyLexer()

    @Test
    fun closuresAndStrings() {
        val source = "plugins { id 'java' }\ndef s = \"\$group:\${version}\"\ndef r = /ab\\/c/\ndef x = 6 / 3 // done"
        val tokens = lexer.tokenize(source)
        assertTrue(tokens.isOrdered)
        assertEquals(TokenType.FUNCTION, tokens.first().type)
        assertEquals(2, tokens.count { it.type == TokenType.STRING_TEMPLATE })
        assertEquals(TokenType.STRING, tokens.tokenAt(source.indexOf("ab"))?.type)
        assertEquals(TokenType.OPERATOR, tokens.tokenAt(source.indexOf("/ 3"))?.type)
        assertEquals(TokenType.COMMENT_LINE, tokens.last().type)
    }

    @Test
    fun multilineDelimitersAndComments() {
        for ((open, close) in listOf("'''" to "'''", "\"\"\"" to "\"\"\"", "$/" to "/$", "/*" to "*/")) {
            val (_, state) = lexer.tokenizeLine("def t = $open", 0, 0, LexerState.Initial)
            val (tokens, end) = lexer.tokenizeLine("end$close; def", 1, 25, state)
            assertEquals(25, tokens.first().start)
            assertEquals(TokenType.KEYWORD, tokens.last().type)
            assertEquals(LexerState.Initial, end)
        }
    }
}
