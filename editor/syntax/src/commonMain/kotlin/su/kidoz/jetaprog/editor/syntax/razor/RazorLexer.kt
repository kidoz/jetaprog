package su.kidoz.jetaprog.editor.syntax.razor

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.csharp.CSharpLexer

/** Lexer for Razor `.razor` and `.cshtml` files mixing HTML markup, directives and C# code blocks. */
public class RazorLexer : Lexer {
    override val languageId: String = LANGUAGE_ID

    private val csharp = CSharpLexer()

    override fun tokenize(text: String): TokenList = TokenList(scan(text, 0))

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> {
        val shifted = tokenize(text).map { it.copy(start = it.start + startOffset, line = lineNumber + it.line) }
        return shifted to state
    }

    private fun scan(
        text: String,
        baseOffset: Int,
    ): List<Token> {
        val lineStarts = lineStarts(text)

        fun lineOf(offset: Int): Int {
            val found = lineStarts.binarySearch(offset)
            return if (found >= 0) found else (-found - 2).coerceAtLeast(0)
        }

        val tokens = mutableListOf<Token>()
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("@*", i) -> {
                    val close = text.indexOf("*@", i + 2)
                    val end = if (close < 0) text.length else close + 2
                    tokens += Token(TokenType.COMMENT_BLOCK, baseOffset + i, end - i, lineOf(i))
                    i = end
                }

                text.startsWith("@code", i) && isBoundary(text.getOrNull(i + 5)) -> {
                    tokens += Token(TokenType.KEYWORD, baseOffset + i, 5, lineOf(i))
                    val openBrace = nextNonWhitespace(text, i + 5)
                    if (openBrace >= 0 && text[openBrace] == '{') {
                        val closeBrace = findMatchingBrace(text, openBrace)
                        i = emitCodeBlock(tokens, text, openBrace, closeBrace, baseOffset, ::lineOf)
                    } else {
                        i += 5
                    }
                }

                text[i] == '@' && text.getOrNull(i + 1) == '{' -> {
                    tokens += Token(TokenType.BRACKET, baseOffset + i + 1, 1, lineOf(i + 1))
                    val closeBrace = findMatchingBrace(text, i + 1)
                    i = emitCodeBlock(tokens, text, i + 1, closeBrace, baseOffset, ::lineOf)
                    if (closeBrace in 0 until text.length) {
                        tokens += Token(TokenType.BRACKET, baseOffset + closeBrace, 1, lineOf(closeBrace))
                        i = closeBrace + 1
                    }
                }

                text[i] == '@' && (text.getOrNull(i + 1).isIdentifierStart()) -> {
                    var end = i + 2
                    while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    val word = text.substring(i + 1, end)
                    if (word in DIRECTIVES) {
                        tokens += Token(TokenType.KEYWORD, baseOffset + i, end - i, lineOf(i))
                        i = end
                    } else {
                        tokens += Token(TokenType.STRING_TEMPLATE, baseOffset + i, end - i, lineOf(i))
                        i = end
                    }
                }

                text[i] == '<' && i + 1 < text.length &&
                    (text[i + 1].isLetter() || text[i + 1] in "/!?") -> {
                    val end = findTagEnd(text, i)
                    emitTag(tokens, text, i, end, baseOffset, ::lineOf)
                    i = end
                }

                else -> {
                    val nextMarkup = text.indexOf('<', i + 1)
                    val nextAt = text.indexOf('@', i + 1)
                    val candidates = listOf(nextMarkup, nextAt).filter { it >= 0 }
                    val end = candidates.minOrNull() ?: text.length
                    tokens += Token(TokenType.TEXT, baseOffset + i, end - i, lineOf(i))
                    i = end
                }
            }
        }
        return tokens.filter { text.getOrNull(it.start - baseOffset).let { ch -> ch == null || !ch.isWhitespace() } }
    }

    private fun emitCodeBlock(
        tokens: MutableList<Token>,
        text: String,
        openBrace: Int,
        closeBrace: Int,
        baseOffset: Int,
        lineOf: (Int) -> Int,
    ): Int {
        tokens += Token(TokenType.BRACKET, baseOffset + openBrace, 1, lineOf(openBrace))
        val bodyEnd = if (closeBrace > openBrace) closeBrace else text.length
        val body = text.substring(openBrace + 1, bodyEnd)
        val bodyStartOffset = openBrace + 1
        for (token in csharp.tokenize(body)) {
            val start = bodyStartOffset + token.start
            tokens += token.copy(start = baseOffset + start, line = lineOf(start))
        }
        if (closeBrace in (openBrace + 1)..text.length) {
            tokens += Token(TokenType.BRACKET, baseOffset + closeBrace, 1, lineOf(closeBrace))
            return closeBrace + 1
        }
        return text.length
    }

    private fun emitTag(
        tokens: MutableList<Token>,
        text: String,
        start: Int,
        end: Int,
        baseOffset: Int,
        lineOf: (Int) -> Int,
    ) {
        var i = start
        var tagNameDone = false
        while (i < end) {
            val c = text[i]
            when {
                c.isWhitespace() -> {
                    i++
                }

                c == '<' || c == '>' -> {
                    tokens += Token(TokenType.PUNCTUATION, baseOffset + i, 1, lineOf(i))
                    i++
                }

                c == '/' -> {
                    tokens += Token(TokenType.PUNCTUATION, baseOffset + i, 1, lineOf(i))
                    i++
                }

                c == '=' -> {
                    tokens += Token(TokenType.OPERATOR, baseOffset + i, 1, lineOf(i))
                    i++
                }

                c == '"' || c == '\'' -> {
                    var close = i + 1
                    while (close < end && text[close] != c) close++
                    val stop = if (close < end) close + 1 else end
                    tokens += Token(TokenType.STRING, baseOffset + i, stop - i, lineOf(i))
                    i = stop
                }

                c == '@' -> {
                    var close = i + 1
                    while (close < end && (text[close].isLetterOrDigit() || text[close] == '_')) close++
                    tokens += Token(TokenType.STRING_TEMPLATE, baseOffset + i, close - i, lineOf(i))
                    i = close
                }

                else -> {
                    var close = i
                    while (close < end && !text[close].isWhitespace() && text[close] !in "=<>\'\"/") close++
                    val stop = close.coerceAtLeast(i + 1)
                    val type = if (!tagNameDone) TokenType.TAG else TokenType.PROPERTY
                    tokens += Token(type, baseOffset + i, stop - i, lineOf(i))
                    tagNameDone = true
                    i = stop
                }
            }
        }
    }

    private fun findTagEnd(
        text: String,
        start: Int,
    ): Int {
        var i = start + 1
        var quote: Char? = null
        while (i < text.length) {
            val c = text[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else {
                when (c) {
                    '"', '\'' -> {
                        quote = c
                    }

                    '>' -> {
                        return i + 1
                    }

                    else -> {
                        i += 0
                    }
                }
            }
            i++
        }
        return text.length
    }

    private fun findMatchingBrace(
        text: String,
        openBrace: Int,
    ): Int {
        var depth = 0
        var i = openBrace
        while (i < text.length) {
            when {
                text.startsWith("//", i) -> {
                    val nl = text.indexOf('\n', i)
                    i = if (nl < 0) return -1 else nl
                    continue
                }

                text[i] == '"' -> {
                    i++
                    while (i < text.length && text[i] != '"') {
                        if (text[i] == '\\') i++
                        i++
                    }
                }

                text[i] == '{' -> {
                    depth++
                }

                text[i] == '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun nextNonWhitespace(
        text: String,
        start: Int,
    ): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun lineStarts(text: String): IntArray {
        val starts = mutableListOf(0)
        for (index in text.indices) if (text[index] == '\n') starts += index + 1
        return starts.toIntArray()
    }

    private fun isBoundary(char: Char?): Boolean = char == null || (!char.isLetterOrDigit() && char != '_')

    private fun Char?.isIdentifierStart(): Boolean = this != null && (isLetter() || this == '_')

    public companion object {
        /** Language identifier registered for Razor documents. */
        public const val LANGUAGE_ID: String = "razor"

        private val DIRECTIVES =
            setOf(
                "page",
                "model",
                "namespace",
                "using",
                "inject",
                "inherits",
                "layout",
                "rendermode",
                "implements",
                "typeparam",
                "attribute",
                "functions",
                "section",
                "if",
                "else",
                "for",
                "foreach",
                "while",
                "switch",
                "try",
                "await",
            )
    }
}
