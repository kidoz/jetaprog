package su.kidoz.jetaprog.editor.syntax.json

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Highlights strict JSON. A broken string ends at the line boundary while editing. */
public class JsonLexer : Lexer {
    override val languageId: String = "json"

    override fun tokenize(text: String): TokenList = TokenList(tokens(text, 0, 0))

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> = tokens(text, lineNumber, startOffset) to LexerState.Initial

    private fun tokens(
        text: String,
        line: Int,
        offset: Int,
    ): List<Token> =
        buildList {
            val scanner = JsonScanner(text)
            while (true) {
                val kind = scanner.next() ?: break
                val type = if (kind == TokenType.STRING && isKey(text, scanner.end)) TokenType.PROPERTY else kind
                add(Token(type, offset + scanner.start, scanner.end - scanner.start, line + scanner.line))
            }
        }

    private fun isKey(
        text: String,
        end: Int,
    ): Boolean {
        var next = end
        while (next < text.length && text[next] in " \t") next++
        return text.getOrNull(next) == ':'
    }
}
