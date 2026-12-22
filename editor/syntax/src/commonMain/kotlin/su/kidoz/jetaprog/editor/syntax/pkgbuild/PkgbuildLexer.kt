package su.kidoz.jetaprog.editor.syntax.pkgbuild

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Bash syntax used in Arch Linux build recipes. No shell is invoked. */
public class PkgbuildLexer : Lexer {
    override val languageId: String = "pkgbuild"

    override fun tokenize(text: String): TokenList {
        val tokens = mutableListOf<Token>()
        var state = LexerState.Initial
        var offset = 0
        text.splitToSequence('\n').forEachIndexed { line, value ->
            val (items, next) = tokenizeLine(value, line, offset, state)
            tokens += items
            state = next
            offset += value.length + 1
        }
        return TokenList(tokens)
    }

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> = RecipeLine(text, lineNumber, startOffset).scan(state)
}

private val keywords =
    setOf(
        "if",
        "then",
        "else",
        "elif",
        "fi",
        "for",
        "in",
        "do",
        "done",
        "while",
        "until",
        "case",
        "esac",
        "function",
        "select",
        "return",
        "break",
        "continue",
        "local",
        "export",
        "declare",
        "readonly",
        "unset",
        "cd",
        "echo",
        "printf",
        "exit",
        "set",
        "shopt",
        "pushd",
        "popd",
        "true",
        "false",
    )
private val functionArgs = Regex("""\s*\(\s*\)""")
private val hereDoc = Regex("""<<-?\s*(['"]?)(\w+)\1""")
private val parameter = Regex("""\$(?:[a-zA-Z_]\w*|[0-9@*#?$!_-])""")

private class RecipeLine(
    private val text: String,
    private val line: Int,
    private val offset: Int,
) {
    private val tokens = mutableListOf<Token>()
    private var pos = 0
    private var quote: Char? = null
    private var terminator: String? = null

    fun scan(state: LexerState): Pair<List<Token>, LexerState> {
        val delimiter = state.stringDelimiter
        if (delimiter.startsWith("<<")) {
            emit(TokenType.STRING, text.length)
            val end = text.trimStart('\t').removeSuffix("\r") == delimiter.drop(2)
            return tokens to if (end) LexerState.Initial else state
        }
        quote = delimiter.singleOrNull()
        while (pos < text.length) {
            val c = text[pos]
            when {
                quote != null -> stringPart()
                c.isWhitespace() -> pos++
                c == '#' && atWordStart() -> emit(TokenType.COMMENT_LINE, text.length)
                c == '"' || c == '\'' || c == '`' -> stringPart(opening = true)
                c == '$' -> expansion()
                c == '\\' -> escape()
                text.startsWith("+=", pos) -> emit(TokenType.OPERATOR, pos + 2)
                text.startsWith("<<", pos) -> redirect()
                c in "()" || (c in "{}" && atWordStart() && atWordEnd(pos + 1)) -> emit(TokenType.BRACKET)
                c in "=|&<>!" -> emit(TokenType.OPERATOR)
                c == ';' -> emit(TokenType.PUNCTUATION)
                else -> word()
            }
        }
        val next = terminator ?: quote?.toString() ?: return tokens to LexerState.Initial
        return tokens to LexerState(inMultilineString = true, stringDelimiter = next)
    }

    private fun emit(
        type: TokenType,
        end: Int = pos + 1,
    ) {
        if (end > pos) tokens.add(Token(type, offset + pos, end - pos, line))
        pos = end
    }

    private fun atWordStart(): Boolean = pos == 0 || text[pos - 1].isWhitespace() || text[pos - 1] in "();|&<>"

    private fun atWordEnd(index: Int): Boolean =
        index == text.length || text[index].isWhitespace() || text[index] in "();|&<>"

    private fun isAssignment(end: Int): Boolean = text.startsWith("=", end) || text.startsWith("+=", end)

    private fun afterFunctionKeyword(): Boolean {
        val last = tokens.lastOrNull() ?: return false
        return last.type == TokenType.KEYWORD && text.startsWith("function", last.start - offset)
    }

    private fun word() {
        var end = pos + 1
        while (end < text.length && !atWordEnd(end) && text[end] !in "\"'`$\\=" && !text.startsWith("+=", end)) {
            end++
        }
        val value = text.substring(pos, end)
        val type =
            when {
                isAssignment(end) && PkgbuildFields.base(value) != null -> TokenType.PROPERTY
                functionArgs.matchesAt(text, end) || afterFunctionKeyword() -> TokenType.FUNCTION
                value in keywords -> TokenType.KEYWORD
                value == "SKIP" -> TokenType.CONSTANT
                value.all { it.isDigit() } -> TokenType.NUMBER
                else -> TokenType.IDENTIFIER
            }
        emit(type, end)
    }

    private fun redirect() {
        val match = hereDoc.matchAt(text, pos)
        if (match != null) terminator = "<<" + match.groupValues[2]
        emit(TokenType.OPERATOR, pos + 2)
    }

    private fun escape() = emit(TokenType.STRING_ESCAPE, minOf(pos + 2, text.length))

    private fun stringPart(opening: Boolean = false) {
        if (opening) quote = text[pos]
        var end = if (opening) pos + 1 else pos
        while (end < text.length) {
            val c = text[end]
            if (c == quote) {
                quote = null
                end++
                break
            }
            if (quote != '\'' && (c == '\\' || c == '$')) break
            end++
        }
        when {
            end > pos -> emit(TokenType.STRING, end)
            text[pos] == '\\' -> escape()
            else -> expansion()
        }
    }

    private fun expansion() {
        val opener = text.getOrNull(pos + 1)
        if (opener != '{' && opener != '(') {
            val match = parameter.matchAt(text, pos)
            if (match != null) {
                emit(TokenType.PARAMETER, match.range.last + 1)
            } else {
                emit(if (quote == null) TokenType.TEXT else TokenType.STRING)
            }
            return
        }

        // Keep substitutions together so their quotes, spaces and braces do not end the enclosing word.
        val closer = if (opener == '{') '}' else ')'
        var depth = 1
        var innerQuote: Char? = null
        var end = pos + 2
        while (end < text.length && depth > 0) {
            val c = text[end++]
            when {
                c == '\\' && innerQuote != '\'' && end < text.length -> end++
                c == innerQuote -> innerQuote = null
                innerQuote != null -> continue
                c == '\'' || c == '"' -> innerQuote = c
                c == opener -> depth++
                c == closer -> depth--
            }
        }
        emit(TokenType.PARAMETER, end)
    }
}
