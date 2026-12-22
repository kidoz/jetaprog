package su.kidoz.jetaprog.editor.syntax.makefile

import su.kidoz.jetaprog.editor.syntax.BuiltinLexers
import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.LexerRegistry
import su.kidoz.jetaprog.editor.syntax.TokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MakefileLexerTest {
    @Test
    fun highlightsTargetsAssignmentsDirectivesAndRecipes() {
        BuiltinLexers.registerAll()
        val lexer = assertIs<MakefileLexer>(LexerRegistry.get("makefile"))
        val source =
            "export SRC := $(wildcard $(DIR)/*.c) # files\r\n" +
                "-include deps.mk\r\n.PHONY: clean\r\n" +
                "%.o: %.c | out\r\n\t@$(CC) -c $< -o $@ # shell\r\n" +
                "clean:: ; -echo \$\$HOME \${SRC}\r\n"
        val tokens = lexer.tokenize(source)
        assertTrue(tokens.isOrdered)

        fun type(fragment: String) = tokens.tokenAt(source.indexOf(fragment))?.type
        assertEquals(TokenType.KEYWORD, type("export"))
        assertEquals(TokenType.PROPERTY, type("SRC"))
        assertEquals(TokenType.OPERATOR, type(":="))
        assertEquals(TokenType.PARAMETER, type("$(wildcard"))
        assertEquals(TokenType.COMMENT_LINE, type("# files"))
        assertEquals(TokenType.KEYWORD, type("-include"))
        assertEquals(TokenType.FUNCTION, type(".PHONY"))
        assertEquals(TokenType.FUNCTION, type("%.o"))
        assertEquals(TokenType.IDENTIFIER, type("%.c"))
        assertEquals(TokenType.OPERATOR, type("|"))
        assertEquals(TokenType.MODIFIER, type("@$("))
        assertEquals(TokenType.PARAMETER, type("$<"))
        assertEquals(TokenType.PARAMETER, type("$@"))
        assertEquals(TokenType.STRING, type("# shell"))
        assertEquals(TokenType.OPERATOR, type("::"))
        assertEquals(TokenType.MODIFIER, type("-echo"))
        assertEquals(TokenType.STRING_ESCAPE, type("\$\$HOME"))
        assertEquals(TokenType.PARAMETER, type("\${SRC}"))
    }

    @Test
    fun incrementalEditsInvalidateRecipeAndContinuationContext() {
        val lexer = MakefileLexer()
        val incremental = IncrementalTokenizer(lexer)
        val source = ".RECIPEPREFIX := >\nall: \\\n  a.o\n>echo # shell\n# note \\\ncontinued\n"
        for (text in listOf(source, source.replaceFirst(">", "!"), source)) {
            val tokens = incremental.tokenize(text)
            assertEquals(lexer.tokenize(text).toList(), tokens.toList())
            assertEquals(TokenType.IDENTIFIER, tokens.tokenAt(text.indexOf("a.o"))?.type)
            val expected = if (text == source) TokenType.STRING else TokenType.COMMENT_LINE
            assertEquals(expected, tokens.tokenAt(text.indexOf("# shell"))?.type)
            assertEquals(TokenType.COMMENT_LINE, tokens.tokenAt(text.indexOf("continued"))?.type)
        }
    }

    @Test
    fun ignoresEscapedAndNestedSeparators() {
        val source = "A += \\# $(subst #,:,\${N}) # real\nfile\\:one &: $(OBJ:.o=.c)"
        val tokens = MakefileLexer().tokenize(source)
        val comment = tokens.single { it.type == TokenType.COMMENT_LINE }
        assertEquals("# real", source.substring(comment.start, comment.end))
        val operators = tokens.filter { it.type == TokenType.OPERATOR }
        assertEquals(listOf("+=", "&:"), operators.map { source.substring(it.start, it.end) })
    }
}
