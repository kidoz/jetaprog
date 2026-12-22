package su.kidoz.jetaprog.editor.syntax.pkgbuild

import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.LexerRegistry
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PkgbuildLexerTest {
    @Test
    fun highlightsDirectivesFunctionsAndShellExpansions() {
        BuiltinLexers.registerAll()
        val lexer = assertIs<PkgbuildLexer>(LexerRegistry.get("pkgbuild"))
        val source =
            """
            pkgname=demo
            pkgrel=2
            source_x86_64+=("${'$'}{pkgname}::git+https://example.org/repo#tag=v${'$'}pkgver" '${'$'}literal') # note
            sha256sums_x86_64=(SKIP)
            package_demo-git() {
              if true; then cd "${'$'}srcdir"; fi
            }
            """.trimIndent()
        val tokens = lexer.tokenize(source)
        assertTrue(tokens.isOrdered)

        fun type(fragment: String) = tokens.tokenAt(source.indexOf(fragment))?.type
        assertEquals(TokenType.PROPERTY, type("pkgname"))
        assertEquals(TokenType.NUMBER, type("2"))
        assertEquals(TokenType.PROPERTY, type("source_x86_64"))
        assertEquals(TokenType.OPERATOR, type("+="))
        assertEquals(TokenType.PARAMETER, type("\${pkgname}"))
        assertEquals(TokenType.PARAMETER, type("\$pkgver"))
        assertEquals(TokenType.STRING, type("#tag"))
        assertEquals(TokenType.STRING, type("\$literal"))
        assertEquals(TokenType.COMMENT_LINE, type("# note"))
        assertEquals(TokenType.PROPERTY, type("sha256sums_x86_64"))
        assertEquals(TokenType.CONSTANT, type("SKIP"))
        assertEquals(TokenType.FUNCTION, type("package_demo-git"))
        assertEquals(TokenType.KEYWORD, type("then"))
        assertEquals(TokenType.PARAMETER, type("\$srcdir"))
    }

    @Test
    fun relexesMultilineStringsAndHereDocumentsAfterEdits() {
        val lexer = PkgbuildLexer()
        val incremental = IncrementalTokenizer(lexer)
        val text = "pkgdesc='first\n# second'\npackage() {\ncat <<'EOF'\n# data\nEOF\n}"
        val tokens = incremental.tokenize(text)
        assertEquals(TokenType.STRING, tokens.tokenAt(text.indexOf("# second"))?.type)
        assertEquals(TokenType.STRING, tokens.tokenAt(text.indexOf("# data"))?.type)
        assertEquals(TokenType.BRACKET, tokens.last().type)
        val edited = text.replace("'first", "'first'")
        val updated = incremental.tokenize(edited)
        assertEquals(TokenType.COMMENT_LINE, updated.tokenAt(edited.indexOf("# second"))?.type)
        assertEquals(lexer.tokenize(edited).toList(), updated.toList())
    }

    @Test
    fun distinguishesCommentsFromUnquotedFragmentsAndEscapes() {
        val source = "source=(git+https://example.org/repo#branch=main file\\#name) # trailing"
        val tokens = PkgbuildLexer().tokenize(source)
        val comment = tokens.single { it.type == TokenType.COMMENT_LINE }
        assertEquals("# trailing", source.substring(comment.start, comment.end))
    }
}
