package su.kidoz.jetaprog.editor.syntax.just

import su.kidoz.jetaprog.editor.syntax.IncrementalTokenizer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.TokenType.ANNOTATION
import su.kidoz.jetaprog.editor.syntax.TokenType.BRACKET
import su.kidoz.jetaprog.editor.syntax.TokenType.COMMENT_DOC
import su.kidoz.jetaprog.editor.syntax.TokenType.COMMENT_LINE
import su.kidoz.jetaprog.editor.syntax.TokenType.CONSTANT
import su.kidoz.jetaprog.editor.syntax.TokenType.FUNCTION
import su.kidoz.jetaprog.editor.syntax.TokenType.IDENTIFIER
import su.kidoz.jetaprog.editor.syntax.TokenType.KEYWORD
import su.kidoz.jetaprog.editor.syntax.TokenType.MODIFIER
import su.kidoz.jetaprog.editor.syntax.TokenType.OPERATOR
import su.kidoz.jetaprog.editor.syntax.TokenType.PARAMETER
import su.kidoz.jetaprog.editor.syntax.TokenType.PROPERTY
import su.kidoz.jetaprog.editor.syntax.TokenType.PUNCTUATION
import su.kidoz.jetaprog.editor.syntax.TokenType.STRING
import su.kidoz.jetaprog.editor.syntax.TokenType.STRING_ESCAPE
import su.kidoz.jetaprog.editor.syntax.TokenType.STRING_TEMPLATE
import su.kidoz.jetaprog.editor.syntax.TokenType.TEXT
import su.kidoz.jetaprog.editor.syntax.TokenType.TYPE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JustLexerTest {
    private val lexer = JustLexer()

    private fun tokensOf(source: String): List<Pair<TokenType, String>> =
        lexer.tokenize(source).map { token -> token.type to source.substring(token.start, token.end) }

    private fun typeOf(
        source: String,
        text: String,
    ): TokenType {
        val match = tokensOf(source).firstOrNull { it.second == text }
        assertNotNull(match, "expected a token with text '$text' in: $source")
        return match.first
    }

    private fun typesOf(
        source: String,
        text: String,
    ): List<TokenType> = tokensOf(source).filter { it.second == text }.map { it.first }

    @Test
    fun highlightsRecipeNamesParametersAndDependencies() {
        assertEquals(
            listOf(FUNCTION to "build", PARAMETER to "target", PUNCTUATION to ":"),
            tokensOf("build target:"),
        )
        // A bare default is a word value, not another parameter.
        assertEquals(
            listOf(
                FUNCTION to "test",
                PARAMETER to "tests",
                OPERATOR to "=",
                IDENTIFIER to "default",
                PUNCTUATION to ":",
            ),
            tokensOf("test tests=default:"),
        )
    }

    @Test
    fun dependenciesAreFunctionsWhetherNamedOrPassedArguments() {
        assertEquals(
            listOf(
                FUNCTION to "deploy",
                PUNCTUATION to ":",
                BRACKET to "(",
                FUNCTION to "build",
                STRING to "\"main\"",
                BRACKET to ")",
                OPERATOR to "&&",
                FUNCTION to "publish",
            ),
            tokensOf("deploy: (build \"main\") && publish"),
        )
        // `mod::recipe` reaches into a submodule.
        assertEquals(
            listOf(FUNCTION to "baz", PUNCTUATION to ":", FUNCTION to "foo", OPERATOR to "::", FUNCTION to "bar"),
            tokensOf("baz: foo::bar"),
        )
    }

    @Test
    fun parameterPrefixesAreOperatorsAndModifiers() {
        assertEquals(
            listOf(FUNCTION to "backup", OPERATOR to "+", PARAMETER to "FILES", PUNCTUATION to ":"),
            tokensOf("backup +FILES:"),
        )
        // `$bar` exports the parameter to the shell.
        assertEquals(
            listOf(FUNCTION to "foo", MODIFIER to "$", PARAMETER to "bar", PUNCTUATION to ":"),
            tokensOf("foo \$bar:"),
        )
        // A default in brackets is an expression: calls are functions, and the word after the
        // brackets is a parameter again.
        assertEquals(
            listOf(
                FUNCTION to "test",
                PARAMETER to "triple",
                OPERATOR to "=",
                BRACKET to "(",
                FUNCTION to "arch",
                BRACKET to "(",
                BRACKET to ")",
                OPERATOR to "+",
                STRING to "\"-unknown\"",
                BRACKET to ")",
                PARAMETER to "input",
                PUNCTUATION to ":",
            ),
            tokensOf("test triple=(arch() + \"-unknown\") input:"),
        )
    }

    @Test
    fun keywordsIntroduceSettingsImportsModulesAndAliases() {
        val source =
            """
            set shell := ["zsh", "-cu"]
            import? 'optional.just'
            mod deploy 'deploy.just'
            alias d := deploy
            export HOME_DIR := "/"
            unexport FOO
            """.trimIndent()
        assertEquals(KEYWORD, typeOf(source, "set"))
        assertEquals(PROPERTY, typeOf(source, "shell"))
        assertEquals(KEYWORD, typeOf(source, "import"))
        assertEquals(MODIFIER, typeOf(source, "?"))
        assertEquals(KEYWORD, typeOf(source, "mod"))
        // The module named by `mod` is a type; the target of `alias` is a recipe.
        assertEquals(listOf(TYPE, FUNCTION), typesOf(source, "deploy"))
        assertEquals(KEYWORD, typeOf(source, "alias"))
        assertEquals(FUNCTION, typeOf(source, "d"))
        assertEquals(KEYWORD, typeOf(source, "export"))
        assertEquals(PROPERTY, typeOf(source, "HOME_DIR"))
        assertEquals(KEYWORD, typeOf(source, "unexport"))
        assertEquals(PROPERTY, typeOf(source, "FOO"))
    }

    @Test
    fun aWordIsOnlyAKeywordWhenItsStatementFollows() {
        // A recipe may be named after a keyword when nothing of the statement follows.
        assertEquals(listOf(FUNCTION to "set", PUNCTUATION to ":"), tokensOf("set:"))
        assertEquals(listOf(FUNCTION to "mod", PUNCTUATION to ":"), tokensOf("mod:"))
        assertEquals(listOf(FUNCTION to "import", PUNCTUATION to ":"), tokensOf("import:"))
    }

    @Test
    fun attributesAreAnnotationsAndTheirKeysAreProperties() {
        val source =
            """
            [no-cd, private]
            [group: 'lint']
            [arg("bar", long="bar", help="hello")]
            build bar:
            """.trimIndent()
        assertEquals(listOf(ANNOTATION, ANNOTATION), typesOf(source, "no-cd") + typesOf(source, "private"))
        assertEquals(ANNOTATION, typeOf(source, "group"))
        assertEquals(ANNOTATION, typeOf(source, "arg"))
        assertEquals(PROPERTY, typeOf(source, "long"))
        assertEquals(PROPERTY, typeOf(source, "help"))
        // The attribute's argument is a string; the recipe's is a parameter.
        assertEquals(listOf(PARAMETER), typesOf(source, "bar"))
        assertEquals(listOf(STRING, STRING), typesOf(source, "\"bar\""))
    }

    @Test
    fun assignmentsNamePropertiesAndFunctions() {
        assertEquals(
            listOf(PROPERTY to "version", OPERATOR to ":=", STRING to "\"1.0\""),
            tokensOf("version := \"1.0\""),
        )
        // `name(params) := expr` defines a function.
        assertEquals(
            listOf(
                FUNCTION to "double",
                BRACKET to "(",
                PARAMETER to "n",
                BRACKET to ")",
                OPERATOR to ":=",
                IDENTIFIER to "n",
                OPERATOR to "+",
                IDENTIFIER to "n",
            ),
            tokensOf("double(n) := n + n"),
        )
    }

    @Test
    fun recipeBodiesStayTextApartFromInterpolations() {
        val source =
            """
            build:
              @echo 'Building {{version}}…'
              -rmdir old
              # tests passed, time to publish!
              echo "quoted {{ '{{' }} text"
            """.trimIndent()
        val tokens = tokensOf(source)
        assertEquals(listOf(MODIFIER to "@", MODIFIER to "-"), tokens.filter { it.first == MODIFIER })
        val interpolation = tokens.indexOfFirst { it.second == "{{" }
        assertEquals(
            listOf(STRING_TEMPLATE, IDENTIFIER, STRING_TEMPLATE),
            tokens.subList(interpolation, interpolation + INTERPOLATION_TOKENS).map { it.first },
        )
        assertEquals(listOf(COMMENT_LINE), tokens.filter { it.second.startsWith("#") }.map { it.first })
        // A string inside an interpolation is still a string.
        assertEquals(listOf(STRING), typesOf(source, "'{{'"))
        // Nothing in a body is a call, and the sigils are not part of its text.
        val body = tokens.dropWhile { it.second != ":" }.drop(1)
        assertTrue(body.none { it.first == FUNCTION })
        assertTrue(body.any { it.first == TEXT && it.second == "rmdir old" })
    }

    @Test
    fun shebangLinesAreDocumentationComments() {
        val source = "script:\n  #!/usr/bin/env bash\n  echo hi"
        assertEquals(COMMENT_DOC, tokensOf(source).single { it.second.startsWith("#!") }.first)
    }

    @Test
    fun bodyEndsAtTheNextUnindentedLineButNotAtABlankOne() {
        val source = "build:\n  echo one\n\n  echo two\n\ntest: build\n  echo three"
        assertEquals(FUNCTION, typeOf(source, "test"))
        // The recipe and its namesake dependency are both recipes.
        assertEquals(listOf(FUNCTION, FUNCTION), typesOf(source, "build"))
        assertEquals(3, tokensOf(source).count { it.first == TEXT && it.second.startsWith("echo") })
    }

    @Test
    fun wrappedExpressionsAreNotRecipeBodies() {
        val source =
            """
            set shell := [
              "zsh",
              "-cu",
            ]
            foo := if "a" == "b" {
              "x"
            } else {
              "y"
            }
            build:
              echo done
            """.trimIndent()
        assertEquals(listOf(STRING, STRING), typesOf(source, "\"zsh\"") + typesOf(source, "\"x\""))
        assertEquals(KEYWORD, typeOf(source, "else"))
        // Once the brackets close, the next header opens a body again.
        assertTrue(tokensOf(source).any { it.first == TEXT && it.second == "echo done" })
    }

    @Test
    fun indentedStringsContinueAcrossLines() {
        val source = "poem := '''\n  roses are \"red\"\n'''\nbuild:\n  echo done"
        assertEquals(listOf(STRING, STRING), typesOf(source, "'''"))
        assertEquals(listOf(STRING), typesOf(source, "  roses are \"red\""))
        assertTrue(tokensOf(source).any { it.first == TEXT && it.second == "echo done" })

        val firstLine = lexer.tokenizeLine("poem := '''", 0, 0, LexerState.Initial).second
        assertTrue(firstLine.inMultilineString)
        assertEquals("'''", firstLine.stringDelimiter)
    }

    @Test
    fun plainStringsContinueAcrossLines() {
        val source = "usage := '\nline two\n'\nbuild:\n  echo done"
        assertEquals(listOf(STRING, STRING), typesOf(source, "'"))
        assertEquals(listOf(STRING), typesOf(source, "line two"))
        // The statement ends with the string, so the next header opens a body again.
        assertTrue(tokensOf(source).any { it.first == TEXT && it.second == "echo done" })

        val firstLine = lexer.tokenizeLine("usage := '", 0, 0, LexerState.Initial).second
        assertTrue(firstLine.inMultilineString)
        assertEquals("'", firstLine.stringDelimiter)
    }

    @Test
    fun anEscapedQuoteDoesNotCloseAStringContinuedOnTheNextLine() {
        val source = "text := \"first\n  second\\\" part\"\nbuild:\n  echo done"
        assertEquals(STRING, typeOf(source, "  second"))
        assertEquals(STRING_ESCAPE, typeOf(source, "\\\""))
        assertTrue(tokensOf(source).any { it.first == TEXT && it.second == "echo done" })
    }

    @Test
    fun stringsHighlightEscapesAndFormatInterpolations() {
        assertEquals(
            listOf(STRING to "\"a", STRING_ESCAPE to "\\\"", STRING to "b", STRING_ESCAPE to "\\n", STRING to "\""),
            tokensOf("\"a\\\"b\\n\""),
        )
        // Single-quoted strings are raw, so a backslash is an ordinary character.
        assertEquals(listOf(STRING to "'\\d+'"), tokensOf("'\\d+'"))
        assertEquals(listOf(STRING to "`git describe`"), tokensOf("`git describe`"))
        // An `f"…"` format string interpolates `{{ … }}` the way a recipe body does.
        assertEquals(
            listOf(
                PROPERTY to "greeting",
                OPERATOR to ":=",
                IDENTIFIER to "f",
                STRING to "\"Hello ",
                STRING_TEMPLATE to "{{",
                IDENTIFIER to "name",
                STRING_TEMPLATE to "}}",
                STRING to "!\"",
            ),
            tokensOf("greeting := f\"Hello {{name}}!\""),
        )
    }

    @Test
    fun expressionWordsAreKeywordsConstantsOrCalls() {
        val source = "foo := if os() == \"linux\" { HEX } else { PATH_SEP }"
        assertEquals(KEYWORD, typeOf(source, "if"))
        assertEquals(KEYWORD, typeOf(source, "else"))
        assertEquals(FUNCTION, typeOf(source, "os"))
        assertEquals(CONSTANT, typeOf(source, "HEX"))
        assertEquals(CONSTANT, typeOf(source, "PATH_SEP"))
        assertEquals(CONSTANT, typeOf("set export := true", "true"))
    }

    @Test
    fun reportsLineNumbersAndOffsetsAcrossLines() {
        val source = "build:\n  echo {{target}}"
        val interpolation = lexer.tokenize(source).first { it.type == STRING_TEMPLATE }
        assertEquals(1, interpolation.line)
        assertEquals(source.indexOf("{{"), interpolation.start)
    }

    @Test
    fun incrementalLexingMatchesWholeTextLexing() {
        val source =
            """
            set shell := [
              "zsh",
            ]

            build target="1.0": (test target)
              @echo {{target}}

            poem := '''
              text
            '''
            # comment
            [private]
            alias b := build
            """.trimIndent()
        val incremental =
            IncrementalTokenizer(lexer).tokenize(source).map { it.type to source.substring(it.start, it.end) }
        assertEquals(tokensOf(source), incremental)
    }

    private companion object {
        /** `{{`, the expression, and `}}`. */
        const val INTERPOLATION_TOKENS = 3
    }
}
