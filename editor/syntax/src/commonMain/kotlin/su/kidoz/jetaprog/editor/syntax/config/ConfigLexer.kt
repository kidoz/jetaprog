package su.kidoz.jetaprog.editor.syntax.config

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

internal abstract class ConfigLexer(
    override val languageId: String,
) : Lexer {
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
    ): Pair<List<Token>, LexerState> {
        val line = ConfigLine(text.removeSuffix("\r"), lineNumber, startOffset)
        val next = line.scan(state)
        return line.tokens to next
    }

    abstract fun ConfigLine.scan(state: LexerState): LexerState
}

internal class ConfigLine(
    val text: String,
    private val line: Int,
    private val offset: Int,
) {
    val tokens = mutableListOf<Token>()
    var index = 0
        private set
    val current get() = text[index]
    val next get() = text.getOrNull(index + 1)

    fun at(value: String) = text.startsWith(value, index)

    fun emit(
        type: TokenType,
        end: Int = index + 1,
    ) {
        if (end > index) tokens.add(Token(type, offset + index, end - index, line))
        index = end
    }

    fun until(
        from: Int = index,
        stop: (Char) -> Boolean,
    ): Int {
        var i = from
        while (i < text.length && !stop(text[i])) i++
        return i
    }
}
