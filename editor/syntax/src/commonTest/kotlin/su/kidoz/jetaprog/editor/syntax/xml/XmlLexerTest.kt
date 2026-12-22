package su.kidoz.jetaprog.editor.syntax.xml

import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class XmlLexerTest {
    private val lexer = XmlLexer()
    private val cache = IncrementalTokenizer(lexer)

    @Test
    fun referencesFollowXmlNameAndNumberSyntaxInTextAndAttributes() {
        val references = listOf("&amp;", "&café;", "&名;", "&𐐀;", "&a.b-c_2;", "&#62;", "&#x3E;")
        val value = references.joinToString("") + "&#xZZ; &#X41; &#-1; &1name; &oops"
        val source = "<r a='$value'>$value</r>"
        val tokens = lexer.tokenize(source)
        assertTrue(tokens.isOrdered)
        assertEquals(
            references + references,
            tokens.filter { it.type == TokenType.CONSTANT }.map { source.substring(it.start, it.end) },
        )
    }

    @Test
    fun internalSubsetIgnoresDelimitersInsideQuotesCommentsAndInstructions() {
        val declaration =
            """
            <!DOCTYPE r [
              <!ENTITY café 'one > two
                ]> three'>
              <!-- ]>
              still a comment -->
              <?pi ]> ?>
              <!ELEMENT r (#PCDATA)>
            ]>
            """.trimIndent()
        val source = declaration + "<r>&café;</r>"
        val tokens = cache.tokenize(source)
        assertEquals(lexer.tokenize(source).toList(), tokens.toList())
        assertEquals(TokenType.KEYWORD, tokens.tokenAt(declaration.lastIndex)?.type)
        assertEquals(TokenType.TAG, tokens.tokenAt(declaration.length + 1)?.type)
        assertEquals(TokenType.CONSTANT, tokens.tokenAt(source.indexOf('&'))?.type)
        val external = "<!DOCTYPE r SYSTEM 'urn:a>b'><r/>"
        assertEquals(TokenType.KEYWORD, lexer.tokenize(external).tokenAt(external.indexOf("b'"))?.type)
    }

    @Test
    fun cachedLinesRecoverAfterEditingMultilineDelimitersAndPreserveCrlfOffsets() {
        val text = "<r\r\n id='a >\r\nb'>\r\n<!-- x\r\ny -->\r\n<![CDATA[\r\n<x/>\r\n]]></r>"
        val declaration = "<!DOCTYPE r [\r\n<!ELEMENT r ANY>\r\n]>\r\n"
        for (prefix in listOf("", declaration, declaration.replace("]>", ""), declaration, "")) {
            val source = prefix + text
            val tokens = cache.tokenize(source)
            assertTrue(tokens.isOrdered)
            assertEquals(lexer.tokenize(source).toList(), tokens.toList())
            if (prefix.isEmpty() || prefix == declaration) {
                assertEquals(TokenType.PARAMETER, tokens.tokenAt(source.indexOf("id="))?.type)
                assertEquals(TokenType.STRING, tokens.tokenAt(source.indexOf("a >") + 2)?.type)
                assertEquals(TokenType.STRING, tokens.tokenAt(source.indexOf("<x/>"))?.type)
                assertEquals(TokenType.TAG, tokens.tokenAt(source.lastIndexOf('r'))?.type)
            }
        }
    }
}
