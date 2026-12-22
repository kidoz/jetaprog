package su.kidoz.jetaprog.editor.syntax.json

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Shared by highlighting and validation. Only the current token is retained. */
internal class JsonScanner(
    private val source: String,
) {
    var start = 0
        private set
    var end = 0
        private set
    var line = 0
        private set
    private var lineStart = 0
    var error: JsonSyntaxError? = null
        private set

    fun next(): TokenType? {
        skipWhitespace()
        start = end
        error = null
        if (start == source.length) return null
        return when (source[end++]) {
            '{', '}', '[', ']' -> TokenType.BRACKET
            ':', ',' -> TokenType.PUNCTUATION
            '"' -> string()
            else -> literal()
        }
    }

    private fun skipWhitespace() {
        while (end < source.length) {
            when (source[end]) {
                ' ', '\t' -> {
                    end++
                }

                '\r', '\n' -> {
                    if (source[end++] == '\r' && source.getOrNull(end) == '\n') end++
                    line++
                    lineStart = end
                }

                else -> {
                    return
                }
            }
        }
    }

    private fun literal(): TokenType {
        while (end < source.length && source[end] !in " \t\r\n{}[],:\"") end++
        val value = source.substring(start, end)
        return when {
            value == "true" || value == "false" || value == "null" -> TokenType.CONSTANT
            number.matches(value) -> TokenType.NUMBER
            else -> TokenType.UNKNOWN
        }
    }

    private fun string(): TokenType {
        while (end < source.length && source[end] !in "\r\n") {
            when (source[end++]) {
                '"' -> return TokenType.STRING
                '\\' -> escape()
                in '\u0000'..'\u001f' -> report("Escape control characters in JSON strings", end - 1)
            }
        }
        report("Unterminated JSON string", start)
        return TokenType.STRING
    }

    private fun escape() {
        val from = end - 1
        if (end == source.length || source[end] in "\r\n") {
            report("Incomplete JSON escape", from)
            return
        }
        when (source[end++]) {
            'u' -> {
                repeat(4) {
                    if (end == source.length || source[end] !in "0123456789abcdefABCDEF") {
                        report("Expected four hexadecimal digits after \\u", from)
                        return
                    }
                    end++
                }
            }

            !in "\"\\/bfnrt" -> {
                report("Invalid JSON escape", from)
            }
        }
    }

    private fun report(
        message: String,
        from: Int,
    ) {
        if (error == null) error = JsonSyntaxError(message, range(from))
    }

    val endPosition: TextPosition get() = TextPosition(line, end - lineStart)

    fun range(from: Int = start): TextRange = TextRange(TextPosition(line, from - lineStart), endPosition)

    private companion object {
        val number = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
    }
}
