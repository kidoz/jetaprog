package su.kidoz.jetaprog.editor.syntax.fsharp

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Lexer for F# `.fs`, `.fsx` and `.fsi` files. */
public class FSharpLexer : Lexer {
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

                text.startsWith("(*", i) -> {
                    val startLine = line
                    val start = i
                    var depth = 1
                    i += 2
                    while (i < text.length && depth > 0) {
                        when {
                            text.startsWith("(*", i) -> {
                                depth++
                                i += 2
                            }

                            text.startsWith("*)", i) -> {
                                depth--
                                i += 2
                            }

                            else -> {
                                if (text[i] == '\n') line++
                                i++
                            }
                        }
                    }
                    tokens += Token(TokenType.COMMENT_BLOCK, start, i - start, startLine)
                }

                text.startsWith("///", i) -> {
                    val nl = text.indexOf('\n', i)
                    val end = if (nl < 0) text.length else nl
                    tokens += Token(TokenType.COMMENT_DOC, i, end - i, line)
                    i = end
                }

                text.startsWith("//", i) -> {
                    val nl = text.indexOf('\n', i)
                    val end = if (nl < 0) text.length else nl
                    tokens += Token(TokenType.COMMENT_LINE, i, end - i, line)
                    i = end
                }

                text.startsWith("\"\"\"", i) -> {
                    val close = text.indexOf("\"\"\"", i + 3)
                    val end = if (close < 0) text.length else close + 3
                    tokens += Token(TokenType.STRING, i, end - i, line)
                    for (k in i until end) if (text[k] == '\n') line++
                    i = end
                }

                text.startsWith("@\"", i) || c == '"' -> {
                    val verbatim = c == '@'
                    val startLine = line
                    val start = i
                    var end = i + if (verbatim) 2 else 1
                    while (end < text.length) {
                        if (text[end] == '"') {
                            if (verbatim && text.getOrNull(end + 1) == '"') {
                                end += 2
                                continue
                            }
                            end++
                            break
                        }
                        if (text[end] == '\\' && !verbatim) end++
                        if (text[end] == '\n') line++
                        end++
                    }
                    tokens += Token(TokenType.STRING, start, end - start, startLine)
                    i = end
                }

                c.isLetter() || c == '_' ||
                    (c == '\'' && text.getOrNull(i + 1)?.isLetter() == true && text.getOrNull(i + 2) != '\'') -> {
                    val end =
                        (i until text.length).firstOrNull { k ->
                            !text[k].isLetterOrDigit() && text[k] != '_' &&
                                text[k] != '\''
                        }
                            ?: text.length
                    val word = text.substring(i, end)
                    val type =
                        when (word) {
                            in KEYWORDS -> {
                                TokenType.KEYWORD
                            }

                            in MODIFIERS -> {
                                TokenType.MODIFIER
                            }

                            in LITERALS -> {
                                TokenType.CONSTANT
                            }

                            else -> {
                                if (word.firstOrNull()?.isUpperCase() ==
                                    true
                                ) {
                                    TokenType.TYPE
                                } else {
                                    TokenType.IDENTIFIER
                                }
                            }
                        }
                    tokens += Token(type, i, end - i, line)
                    i = end
                }

                c.isDigit() -> {
                    val end =
                        (i until text.length).firstOrNull { k ->
                            !text[k].isLetterOrDigit() && text[k] != '.' &&
                                text[k] != '_'
                        }
                            ?: text.length
                    tokens += Token(TokenType.NUMBER, i, end - i, line)
                    i = end
                }

                c in "(),;[]." -> {
                    tokens += Token(TokenType.PUNCTUATION, i, 1, line)
                    i++
                }

                else -> {
                    val pair = if (i + 1 < text.length) text.substring(i, i + 2) else ""
                    val length = if (pair in OPERATORS2) 2 else 1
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
        /** Language identifier registered for F# documents. */
        public const val LANGUAGE_ID: String = "fsharp"

        private val KEYWORDS =
            setOf(
                "abstract",
                "and",
                "as",
                "assert",
                "base",
                "begin",
                "class",
                "default",
                "delegate",
                "do",
                "done",
                "downcast",
                "downto",
                "elif",
                "else",
                "end",
                "exception",
                "extern",
                "finally",
                "fixed",
                "for",
                "fun",
                "function",
                "global",
                "if",
                "in",
                "inherit",
                "inline",
                "interface",
                "lazy",
                "let",
                "match",
                "member",
                "module",
                "namespace",
                "new",
                "of",
                "open",
                "override",
                "rec",
                "return",
                "struct",
                "then",
                "to",
                "try",
                "type",
                "upcast",
                "use",
                "val",
                "void",
                "when",
                "while",
                "with",
                "yield",
            )

        private val MODIFIERS =
            setOf("public", "private", "internal", "static", "abstract", "override", "mutable", "inline", "rec")

        private val LITERALS = setOf("true", "false", "null")

        private val OPERATORS2 = setOf("->", "<-", "|>", "<|", ">>", "<<", "<=", ">=", "<>", "::", ":=")
    }
}
