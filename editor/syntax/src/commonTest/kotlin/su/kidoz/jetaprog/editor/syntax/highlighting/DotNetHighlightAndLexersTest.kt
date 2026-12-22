package su.kidoz.jetaprog.editor.syntax.highlighting

import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.fsharp.FSharpLexer
import su.kidoz.jetaprog.editor.syntax.razor.RazorLexer
import su.kidoz.jetaprog.editor.syntax.visualbasic.VisualBasicLexer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DotNetHighlightAndLexersTest {
    @Test
    fun razorLexerHighlightsDirectivesMarkupCommentsAndCodeBlocks() {
        val code =
            """
            @page "/orders"
            @* a comment *@
            <h1 class="title">Orders</h1>
            @code {
                private int count = 42;
            }
            """.trimIndent()
        val tokens = RazorLexer().tokenize(code)
        val textOf = { t: Token -> code.substring(t.start, t.start + t.length) }
        val byText = tokens.associateBy { textOf(it) }
        assertEquals(TokenType.KEYWORD, byText["@page"]?.type)
        assertEquals(TokenType.COMMENT_BLOCK, byText["@* a comment *@"]?.type)
        assertEquals(TokenType.TAG, byText["h1"]?.type)
        assertEquals(TokenType.MODIFIER, byText["private"]?.type)
        assertEquals(TokenType.NUMBER, byText["42"]?.type)
        assertEquals(TokenType.BRACKET, byText["{"]?.type)
        assertEquals(TokenType.BRACKET, byText["}"]?.type)
        assertTrue(tokens.zipWithNext().all { (a, b) -> a.end <= b.start }, "tokens must be ordered without overlap")
        val privateToken = tokens.first { textOf(it) == "private" }
        assertTrue(code.substring(privateToken.start, privateToken.end) == "private")
    }

    @Test
    fun visualBasicAndFSharpLexersTokenizeKeywordsAndComments() {
        val vbSource =
            """
            Public Class Greeter
                Public Function Greet() As String
                    Return "hi"
                End Function
            End Class
            """.trimIndent()
        val vb = VisualBasicLexer().tokenize(vbSource)
        assertEquals(TokenType.MODIFIER, vb.first { vbSource.substring(it.start, it.end) == "Public" }.type)
        assertEquals(TokenType.KEYWORD, vb.first { vbSource.substring(it.start, it.end) == "Function" }.type)
        assertEquals(TokenType.STRING, vb.first { vbSource.substring(it.start, it.end) == "\"hi\"" }.type)

        val fsSource = "module M\n(* block comment *)\nlet value = 42 // line\nlet s = @\"raw\"\n"
        val fs = FSharpLexer().tokenize(fsSource)
        assertEquals(TokenType.KEYWORD, fs.first { fsSource.substring(it.start, it.end) == "module" }.type)
        val comment = fs.first { it.type == TokenType.COMMENT_BLOCK }
        assertEquals("(* block comment *)", fsSource.substring(comment.start, comment.end))
        assertEquals(TokenType.STRING, fs.first { fsSource.substring(it.start, it.end) == "@\"raw\"" }.type)
    }

    @Test
    fun tokenMergerSplitsBaseTokensByExactOffsetsAndFillsGaps() {
        val base =
            listOf(
                Token(TokenType.KEYWORD, 0, 5, 0),
                Token(TokenType.IDENTIFIER, 6, 4, 0),
            )
        val semantic =
            listOf(
                Token(TokenType.TYPE, 7, 3, 0),
                Token(TokenType.NUMBER, 14, 2, 0),
            )
        val merged = TokenMerger.mergeAbsolute(base, semantic)
        val expected =
            listOf(
                Token(TokenType.KEYWORD, 0, 5, 0),
                Token(TokenType.IDENTIFIER, 6, 1, 0),
                Token(TokenType.TYPE, 7, 3, 0),
                Token(TokenType.NUMBER, 14, 2, 0),
            )
        assertEquals(expected, merged.toList())
        assertTrue(merged.isOrdered)

        assertEquals(semantic, TokenMerger.mergeAbsolute(emptyList(), semantic).toList())
    }

    @Test
    fun semanticConverterMapsRoslynSpecificTypes() {
        assertEquals(TokenType.TYPE, SemanticTokenConverter.mapSemanticType("recordClass"))
        assertEquals(TokenType.KEYWORD, SemanticTokenConverter.mapSemanticType("controlKeyword"))
        assertEquals(TokenType.STRING, SemanticTokenConverter.mapSemanticType("stringVerbatim"))
        assertEquals(TokenType.PROPERTY, SemanticTokenConverter.mapSemanticType("field"))
        assertEquals(TokenType.FUNCTION, SemanticTokenConverter.mapSemanticType("extensionMethod"))

        val decoded =
            SemanticTokenConverter.decode(
                data = listOf(0, 0, 5, 0, 0, 0, 6, 3, 0, 0),
                tokenTypes = listOf("class"),
                lineOffsets = listOf(0, 20),
            )
        assertEquals(2, decoded.size)
        assertEquals(6, decoded[1].start)
    }
}
