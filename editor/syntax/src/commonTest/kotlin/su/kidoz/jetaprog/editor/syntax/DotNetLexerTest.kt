package su.kidoz.jetaprog.editor.syntax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DotNetLexerTest {
    @Test
    fun fullAndIncrementalScansAgree() {
        BuiltinLexers.registerAll()

        fun checkTokens(
            id: String,
            text: String,
            vararg expected: Pair<String, TokenType>,
        ) {
            val lexer = requireNotNull(LexerRegistry.get(id))
            val tokens = lexer.tokenize(text)
            assertTrue(tokens.isOrdered)
            val pairs = tokens.map { text.substring(it.start, it.end) to it.type }
            expected.forEach { assertTrue(it in pairs, "$it absent from $pairs") }
            var state = LexerState.Initial
            var start = 0
            text.split("\r\n").forEachIndexed { index, line ->
                val (part, next) = lexer.tokenizeLine(line, index, start, state)
                assertEquals(tokens.tokensOnLine(index), part)
                state = next
                start += line.length + 2
            }
            assertEquals(LexerState.Initial, state)
        }
        checkTokens(
            "msbuild",
            "<Project\r\n Condition=\"Exists('$(File)') And 3 > 2\">@(Files) %(Name)</Project>",
            "Project" to TokenType.KEYWORD,
            "Condition" to TokenType.PARAMETER,
            "Exists" to TokenType.FUNCTION,
            "$(File)" to TokenType.PROPERTY,
            "And" to TokenType.OPERATOR,
            "@(Files)" to TokenType.TYPE,
            "%(Name)" to TokenType.ANNOTATION,
        )
        checkTokens(
            "xml",
            "<!-- x\r\ny --><Project Path='a'/>",
            "Path" to TokenType.PARAMETER,
            "Project" to TokenType.TAG,
        )
        checkTokens(
            "sln",
            "# header\r\nProject(\"{abc}\")",
            "Project" to TokenType.KEYWORD,
            "\"{abc}\"" to TokenType.CONSTANT,
        )
        checkTokens(
            "slnf",
            "/* a\r\nb */{\"path\":\"a\\\\b\"}",
            "\"path\"" to TokenType.PROPERTY,
            "\"a\\\\b\"" to TokenType.STRING,
        )
        checkTokens("json", "[true,1]", "true" to TokenType.CONSTANT, "1" to TokenType.NUMBER)
    }
}
