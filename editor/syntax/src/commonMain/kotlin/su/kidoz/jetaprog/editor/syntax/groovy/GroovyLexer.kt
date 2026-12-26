package su.kidoz.jetaprog.editor.syntax.groovy

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Incremental Groovy highlighting for source files and Gradle scripts. */
public class GroovyLexer : Lexer {
    override val languageId: String = "groovy"

    override fun tokenize(text: String): TokenList {
        val tokens = mutableListOf<Token>()
        var state = LexerState.Initial
        var offset = 0
        text.splitToSequence('\n').forEachIndexed { index, line ->
            val (items, next) = tokenizeLine(line, index, offset, state)
            tokens += items
            state = next
            offset += line.length + 1
        }
        return TokenList(tokens)
    }

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> = Line(text, lineNumber, startOffset, state).scan()
}

private val keywords =
    (
        "as assert break case catch class const continue def default do else enum extends finally for if implements " +
            "import in instanceof interface new package return super switch this throw throws trait try var while yield"
    ).split(' ').toSet()
private val modifiers =
    "abstract final native private protected public static synchronized transient volatile".split(' ').toSet()
private val types = "boolean byte char double float int long short void".split(' ').toSet()
private val template = Regex("""\$(?:\{[^}]*}|[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)""")

private class Line(
    private val text: String,
    private val line: Int,
    private val offset: Int,
    state: LexerState,
) {
    private val tokens = mutableListOf<Token>()
    private var i = 0
    private var start = 0
    private var comment = state.inBlockComment
    private var delimiter = state.stringDelimiter
    private var expressionStart = true

    fun scan(): Pair<List<Token>, LexerState> {
        while (i < text.length) {
            val c = text[i]
            when {
                comment -> {
                    blockComment()
                }

                delimiter.isNotEmpty() -> {
                    string()
                }

                c.isWhitespace() -> {
                    while (text.getOrNull(i)?.isWhitespace() == true) i++
                    emit(TokenType.WHITESPACE)
                }

                text.startsWith("//", i) || (line == 0 && i == 0 && text.startsWith("#!")) -> {
                    i = text.length
                    emit(TokenType.COMMENT_LINE)
                }

                text.startsWith("/*", i) -> {
                    i += 2
                    blockComment()
                }

                c == '"' || c == '\'' -> {
                    delimiter = if (text.startsWith(c.toString().repeat(3), i)) c.toString().repeat(3) else c.toString()
                    i += delimiter.length
                    string()
                }

                text.startsWith("$/", i) || (c == '/' && expressionStart) -> {
                    delimiter = if (c == '$') "/$" else "/"
                    i += delimiter.length
                    string()
                }

                c.isLetter() || c in "_$" -> {
                    word()
                }

                c.isDigit() -> {
                    i++
                    while (i < text.length && (
                            text[i].isLetterOrDigit() || text[i] == '_' ||
                                (text[i] == '.' && text.getOrNull(i + 1)?.isDigit() == true)
                        )
                    ) {
                        i++
                    }
                    emit(TokenType.NUMBER)
                    expressionStart = false
                }

                else -> {
                    i++
                    emit(
                        when (c) {
                            in "(){}[]" -> TokenType.BRACKET
                            in ",;:." -> TokenType.PUNCTUATION
                            else -> TokenType.OPERATOR
                        },
                    )
                    expressionStart = c !in ")]}."
                }
            }
        }
        return tokens to
            LexerState(
                inBlockComment = comment,
                stringDelimiter = delimiter,
                inMultilineString = delimiter.isNotEmpty(),
            )
    }

    private fun emit(type: TokenType) {
        if (i > start) tokens += Token(type, offset + start, i - start, line)
        start = i
    }

    private fun blockComment() {
        val close = text.indexOf("*/", i)
        comment = close == -1
        i = if (comment) text.length else close + 2
        emit(TokenType.COMMENT_BLOCK)
    }

    private fun word() {
        while (i < text.length && (text[i].isLetterOrDigit() || text[i] in "_$")) i++
        val name = text.substring(start, i)
        var next = i
        while (text.getOrNull(next)?.isWhitespace() == true) next++
        emit(
            when {
                name in keywords -> TokenType.KEYWORD
                name in modifiers -> TokenType.MODIFIER
                name in types || name.first().isUpperCase() -> TokenType.TYPE
                name == "true" || name == "false" || name == "null" -> TokenType.CONSTANT
                text.getOrNull(next) == '(' || text.getOrNull(next) == '{' -> TokenType.FUNCTION
                else -> TokenType.IDENTIFIER
            },
        )
        expressionStart = name == "return" || name == "case" || name == "assert"
    }

    private fun string() {
        expressionStart = false
        while (i < text.length) {
            if (text.startsWith(delimiter, i)) {
                i += delimiter.length
                delimiter = ""
                break
            }
            val c = text[i]
            if ((c == '\\' && delimiter != "/$") ||
                (delimiter == "/$" && c == '$' && text.getOrNull(i + 1) in listOf('$', '/'))
            ) {
                i = minOf(text.length, i + 2)
                continue
            }
            if (c == '$' && !delimiter.startsWith("'")) {
                val match = template.matchAt(text, i)
                if (match != null) {
                    emit(TokenType.STRING)
                    i = match.range.last + 1
                    emit(TokenType.STRING_TEMPLATE)
                    continue
                }
            }
            i++
        }
        if (delimiter == "'" || delimiter == "\"") delimiter = ""
        emit(TokenType.STRING)
    }
}
