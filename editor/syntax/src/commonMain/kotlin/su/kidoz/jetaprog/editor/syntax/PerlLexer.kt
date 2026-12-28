package su.kidoz.jetaprog.editor.syntax

/** Basic Perl highlighting for scripts and modules, including sigils and quoted strings. */
internal class PerlLexer : Lexer {
    override val languageId = "perl"

    override fun tokenize(text: String): TokenList = scanLines(text)

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> {
        val tokens = mutableListOf<Token>()
        var quote = state.stringDelimiter.firstOrNull()
        var i = 0
        while (i < text.length) {
            val start = i
            val c = text[i]
            val type =
                when {
                    quote != null || c in "'\"`" -> {
                        if (quote == null) quote = text[i++]
                        while (i < text.length) {
                            val ch = text[i++]
                            if (ch == quote) {
                                quote = null
                                break
                            }
                            if (ch == '\\' && i < text.length) i++
                        }
                        TokenType.STRING
                    }

                    c == '#' -> {
                        i = text.length
                        TokenType.COMMENT_LINE
                    }

                    c.isLetterOrDigit() || c in "_$@%" -> {
                        i++
                        while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_')) i++
                        when {
                            c in "$@%" && i > start + 1 -> TokenType.PROPERTY
                            c.isDigit() -> TokenType.NUMBER
                            text.substring(start, i) in keywords -> TokenType.KEYWORD
                            text.getOrNull(i) == '(' -> TokenType.FUNCTION
                            else -> TokenType.IDENTIFIER
                        }
                    }

                    else -> {
                        i++
                        when (c) {
                            in "()[]{}" -> TokenType.BRACKET
                            in ";,:" -> TokenType.PUNCTUATION
                            else -> TokenType.OPERATOR
                        }
                    }
                }
            if (type == TokenType.STRING || !c.isWhitespace()) {
                tokens.add(Token(type, startOffset + start, i - start, lineNumber))
            }
        }
        return tokens to LexerState(stringDelimiter = quote?.toString().orEmpty())
    }

    private val keywords =
        setOf(
            "use",
            "no",
            "require",
            "package",
            "sub",
            "my",
            "our",
            "local",
            "state",
            "return",
            "if",
            "elsif",
            "else",
            "unless",
            "while",
            "until",
            "for",
            "foreach",
            "last",
            "next",
            "redo",
            "do",
            "eval",
            "print",
            "say",
            "die",
            "warn",
            "open",
            "close",
            "undef",
        )
}
