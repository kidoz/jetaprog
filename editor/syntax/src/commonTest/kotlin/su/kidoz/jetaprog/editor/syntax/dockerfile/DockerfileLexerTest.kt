package su.kidoz.jetaprog.editor.syntax.dockerfile

import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.LexerRegistry
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DockerfileLexerTest {
    @Test
    fun highlightsDirectivesStagesVariablesFlagsAndExecArguments() {
        BuiltinLexers.registerAll()
        val lexer = assertIs<DockerfileLexer>(LexerRegistry.get("dockerfile"))
        val source =
            "# syntax=docker/dockerfile:1\r\n# check=skip=all\r\nARG TAG=3\r\n" +
                "frOm --platform=\$BUILDPLATFORM alpine:\${TAG} aS base\r\n" +
                "ONBUILD COPY --from=base /etc /etc\r\n" +
                "RUN echo \"Hi \$USER\" --quiet # literal\r\n" +
                "# escape=`\r\nCMD [\"echo\", \"ok\"]"
        val tokens = lexer.tokenize(source)
        assertTrue(tokens.isOrdered)

        fun type(fragment: String) = tokens.tokenAt(source.indexOf(fragment))?.type
        assertEquals(TokenType.ANNOTATION, type("# syntax"))
        assertEquals(TokenType.ANNOTATION, type("# check"))
        assertEquals(TokenType.KEYWORD, type("frOm"))
        assertEquals(TokenType.PARAMETER, type("--platform"))
        assertEquals(TokenType.STRING_TEMPLATE, type("\$BUILDPLATFORM"))
        assertEquals(TokenType.STRING_TEMPLATE, type("\${TAG}"))
        assertEquals(TokenType.KEYWORD, type("aS"))
        assertEquals(TokenType.IDENTIFIER, type("base"))
        assertEquals(TokenType.KEYWORD, type("COPY"))
        assertEquals(TokenType.PARAMETER, type("--from"))
        assertEquals(TokenType.STRING, type("Hi "))
        assertEquals(TokenType.STRING_TEMPLATE, type("\$USER"))
        assertEquals(TokenType.IDENTIFIER, type("--quiet"))
        assertEquals(TokenType.IDENTIFIER, type("# literal"))
        assertEquals(TokenType.COMMENT_LINE, type("# escape"))
        assertEquals(TokenType.BRACKET, type("["))
        assertEquals(TokenType.STRING, type("\"echo\""))
        assertEquals(TokenType.PUNCTUATION, type(","))
    }

    @Test
    fun distinguishesExecLiteralsFromShellExpansion() {
        val source = "FROM scratch\nRUN echo \"\$HOME\"\nCMD [\"echo\", \\\n \"\$HOME\"]"
        val tokens = DockerfileLexer().tokenize(source)
        assertEquals(TokenType.STRING_TEMPLATE, tokens.tokenAt(source.indexOf('$'))?.type)
        assertEquals(TokenType.STRING, tokens.tokenAt(source.lastIndexOf('$'))?.type)
    }

    @Test
    fun editsRecomputeContinuationsAndQueuedBodiesUntilStateConverges() {
        val lexer = DockerfileLexer()
        val incremental = IncrementalTokenizer(lexer)
        val source =
            "# escape=`\nFROM scratch\nRUN echo `\n# skip\nCOPY here\n" +
                "RUN <<A <<-B\nFROM x\nA\n# body\n\tB\nCMD ok"
        for (text in listOf(
            source,
            source.replace("=`", "=\\"),
            source.replace("echo `", "echo"),
            source.replace("<<A", "<<C"),
            source.replace("\tB", " B"),
            source.replace("FROM x", "FROM x\nA"),
            source.replace("\n", "\r\n"),
            source,
        )) {
            val tokens = incremental.tokenize(text)
            assertEquals(lexer.tokenize(text).toList(), tokens.toList(), text)
            assertTrue(tokens.isOrdered)
            if (text == source) {
                fun type(fragment: String) = tokens.tokenAt(text.indexOf(fragment))?.type
                assertEquals(TokenType.IDENTIFIER, type("COPY"))
                assertEquals(TokenType.STRING, type("FROM x"))
                assertEquals(TokenType.STRING, type("# body"))
                assertEquals(TokenType.KEYWORD, type("CMD"))
            }
        }
    }

    @Test
    fun quotedContinuationAndHeredocTextCannotStartInstructions() {
        val source = "FROM scratch\nRUN echo \"abc \\\nCOPY <<E\"\nRUN <<'END'\n" + "COPI file\n".repeat(5000)
        val tokens = DockerfileLexer().tokenize(source)
        assertEquals(TokenType.STRING, tokens.tokenAt(source.indexOf("COPY"))?.type)
        assertEquals(TokenType.STRING, tokens.tokenAt(source.lastIndexOf("COPI"))?.type)
        val issue = DockerfileSyntax.validate(source.lines()).single()
        assertEquals(3, issue.range.start.line)
        assertEquals(4, issue.range.start.column)
    }
}
