package su.kidoz.jetaprog.editor.syntax

/** Use the incremental scanner for full documents too, preserving CRLF offsets. */
internal fun Lexer.scanLines(text: String): TokenList {
    var state = LexerState.Initial
    var offset = 0
    val tokens = mutableListOf<Token>()
    text.splitToSequence('\n').forEachIndexed { index, line ->
        val (part, next) = tokenizeLine(line.removeSuffix("\r"), index, offset, state)
        tokens.addAll(part)
        state = next
        offset += line.length + 1
    }
    return TokenList(tokens)
}

internal class SlnLexer : Lexer {
    override val languageId = "sln"

    override fun tokenize(text: String): TokenList = scanLines(text)

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> {
        val tokens =
            pattern.findAll(text).map { match ->
                val value = match.value
                val type =
                    when {
                        value.startsWith('#') -> TokenType.COMMENT_LINE
                        value.startsWith('{') || value.startsWith("\"{") -> TokenType.CONSTANT
                        value.startsWith('"') -> TokenType.STRING
                        value.first().isDigit() -> TokenType.NUMBER
                        value == "=" -> TokenType.OPERATOR
                        value in keywords || value.startsWith("Microsoft Visual") -> TokenType.KEYWORD
                        value.first().isLetter() -> TokenType.PROPERTY
                        else -> TokenType.PUNCTUATION
                    }
                Token(type, startOffset + match.range.first, value.length, lineNumber)
            }
        return tokens.toList() to LexerState.Initial
    }

    private val pattern =
        Regex("""Microsoft Visual Studio Solution File, Format Version|#.*|"[^"]*"?|\{[^}]*}?|[\w.]+|\S""")
    private val keywords =
        setOf(
            "Project",
            "EndProject",
            "ProjectSection",
            "EndProjectSection",
            "Global",
            "EndGlobal",
            "GlobalSection",
            "EndGlobalSection",
            "preSolution",
            "postSolution",
            "preProject",
            "postProject",
        )
}

internal class JsonLexer(
    override val languageId: String = "json",
) : Lexer {
    override fun tokenize(text: String): TokenList = scanLines(text)

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> {
        val tokens = mutableListOf<Token>()
        var block = state.inBlockComment
        var i = 0
        while (i < text.length) {
            val start = i
            val c = text[i]
            val type =
                when {
                    block || (languageId == "slnf" && text.startsWith("/*", i)) -> {
                        val end = text.indexOf("*/", if (block) i else i + 2)
                        block = end < 0
                        i = if (block) text.length else end + 2
                        TokenType.COMMENT_BLOCK
                    }

                    languageId == "slnf" && text.startsWith("//", i) -> {
                        i = text.length
                        TokenType.COMMENT_LINE
                    }

                    c == '"' -> {
                        i++
                        while (i < text.length) {
                            val ch = text[i++]
                            if (ch == '"') break
                            if (ch == '\\' && i < text.length) i++
                        }
                        var after = i
                        while (after < text.length && text[after].isWhitespace()) after++
                        if (text.getOrNull(after) == ':') TokenType.PROPERTY else TokenType.STRING
                    }

                    c.isDigit() || c == '-' -> {
                        i++
                        while (i < text.length && text[i] in "0123456789+-.eE") i++
                        TokenType.NUMBER
                    }

                    c.isLetter() -> {
                        while (i < text.length && text[i].isLetter()) i++
                        TokenType.CONSTANT
                    }

                    else -> {
                        i++
                        if (c in "[]{}") TokenType.BRACKET else TokenType.PUNCTUATION
                    }
                }
            if (!c.isWhitespace() || type == TokenType.COMMENT_BLOCK) {
                tokens.add(Token(type, startOffset + start, i - start, lineNumber))
            }
        }
        return tokens to LexerState(inBlockComment = block)
    }
}
