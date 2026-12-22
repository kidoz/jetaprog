package su.kidoz.jetaprog.editor.syntax.visualbasic

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Case-insensitive lexer for Visual Basic `.vb` files. */
public class VisualBasicLexer : Lexer {
    override val languageId: String = LANGUAGE_ID

    override fun tokenize(text: String): TokenList {
        val tokens = mutableListOf<Token>()
        var i = 0
        var line = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\n' -> {
                    line++
                    i++
                }

                c.isWhitespace() -> {
                    i++
                }

                c == '\'' || text.startsWith("REM ", i, ignoreCase = true) -> {
                    val nl = text.indexOf('\n', i)
                    val end = if (nl < 0) text.length else nl
                    val type =
                        if (c == '\'' &&
                            text.getOrNull(i + 1) == '\''
                        ) {
                            TokenType.COMMENT_DOC
                        } else {
                            TokenType.COMMENT_LINE
                        }
                    tokens += Token(type, i, end - i, line)
                    i = end
                }

                c == '"' -> {
                    var end = i + 1
                    while (end < text.length && text[end] != '"') {
                        if (text[end] == '\n') break
                        end++
                    }
                    if (end < text.length && text[end] == '"') end++
                    tokens += Token(TokenType.STRING, i, end - i, line)
                    i = end
                }

                c == '#' -> {
                    val nl = text.indexOf('\n', i)
                    val end = if (nl < 0) text.length else nl
                    tokens += Token(TokenType.KEYWORD, i, end - i, line)
                    i = end
                }

                c.isLetter() || c == '_' -> {
                    var end = i
                    while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    val word = text.substring(i, end).lowercase()
                    val type =
                        when (word) {
                            in KEYWORDS -> TokenType.KEYWORD
                            in MODIFIERS -> TokenType.MODIFIER
                            in LITERALS -> TokenType.CONSTANT
                            else -> TokenType.IDENTIFIER
                        }
                    tokens += Token(type, i, end - i, line)
                    i = end
                }

                c.isDigit() -> {
                    var end = i
                    while (end < text.length &&
                        (text[end].isLetterOrDigit() || text[end] == '.' || text[end] == '_')
                    ) {
                        end++
                    }
                    tokens += Token(TokenType.NUMBER, i, end - i, line)
                    i = end
                }

                c in "(),;:.[]" -> {
                    tokens += Token(TokenType.PUNCTUATION, i, 1, line)
                    i++
                }

                else -> {
                    val pair = text.substring(i, minOf(i + 2, text.length))
                    val length = if (pair == "<=" || pair == ">=" || pair == "<>") 2 else 1
                    tokens += Token(TokenType.OPERATOR, i, length, line)
                    i += length
                }
            }
        }
        return TokenList(tokens)
    }

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> {
        val tokens = tokenize(text).map { it.copy(start = it.start + startOffset, line = lineNumber + it.line) }
        return tokens to state
    }

    public companion object {
        /** Language identifier registered for Visual Basic documents. */
        public const val LANGUAGE_ID: String = "vb"

        private val KEYWORDS =
            setOf(
                "as",
                "boolean",
                "byte",
                "byval",
                "byref",
                "char",
                "class",
                "date",
                "decimal",
                "dim",
                "double",
                "each",
                "else",
                "elseif",
                "end",
                "enum",
                "event",
                "exit",
                "for",
                "friend",
                "function",
                "get",
                "if",
                "imports",
                "in",
                "inherits",
                "integer",
                "interface",
                "is",
                "isnot",
                "let",
                "like",
                "loop",
                "me",
                "module",
                "mybase",
                "myclass",
                "namespace",
                "new",
                "next",
                "not",
                "nothing",
                "object",
                "of",
                "on",
                "operator",
                "option",
                "or",
                "orelse",
                "overrides",
                "paramarray",
                "partial",
                "property",
                "raiseevent",
                "redim",
                "return",
                "select",
                "set",
                "shadows",
                "shared",
                "short",
                "single",
                "step",
                "stop",
                "string",
                "structure",
                "sub",
                "then",
                "throw",
                "to",
                "try",
                "typeof",
                "until",
                "using",
                "when",
                "while",
                "with",
                "withevents",
                "xor",
                "async",
                "await",
                "iterator",
                "yield",
            )

        private val MODIFIERS =
            setOf(
                "public",
                "private",
                "protected",
                "overridable",
                "mustoverride",
                "notoverridable",
                "readonly",
                "default",
                "handles",
                "implements",
            )

        private val LITERALS = setOf("true", "false")
    }
}
