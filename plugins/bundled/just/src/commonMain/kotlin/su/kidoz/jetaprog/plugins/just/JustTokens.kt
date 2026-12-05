package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange

/** The kinds of token the justfile parser tells apart. */
internal enum class JustTokenKind {
    IDENTIFIER,
    STRING,
    NUMBER,
    SYMBOL,
}

/** A token of a statement. */
internal class JustToken(
    val kind: JustTokenKind,
    val start: Int,
    val end: Int,
    val text: String,
    /** Contents of a string literal, with its quotes and escapes resolved. */
    val value: String,
) {
    val range: OffsetRange get() = OffsetRange(start, end)

    val isIdentifier: Boolean get() = kind == JustTokenKind.IDENTIFIER

    val isString: Boolean get() = kind == JustTokenKind.STRING
}

/** A name, or a `::`-separated path to one in a submodule. */
internal class JustNamePath(
    /** The path as written, with any whitespace removed. */
    val path: String,
    /** Where the whole path is written. */
    val range: OffsetRange,
    /** Where the last name of the path is written. */
    val nameRange: OffsetRange,
)

private val OPENERS = setOf("(", "[", "{")
private val CLOSERS = setOf(")", "]", "}")

// `/` joins two paths, as `tmpdir / "build"`.
private val BINARY_OPERATORS = setOf("+", "/", "==", "!=", "&&", "||", "=~", "!~")

/** The tokens of one statement, with the readers the item parsers share. */
internal class JustTokens(
    private val text: String,
    private val tokens: List<JustToken>,
    /** End of the statement, where an empty expression is reported. */
    private val rangeEnd: Int,
) {
    private var index = 0

    /** The tokens still unread. */
    val remaining: Int get() = tokens.size - index

    fun peek(ahead: Int = 0): JustToken? = tokens.getOrNull(index + ahead)

    /** Reads the next token, or null when none remain. */
    fun next(): JustToken? = tokens.getOrNull(index++)

    /** The text of the token [ahead] tokens from here, or an empty string when none remains. */
    fun peekText(ahead: Int = 0): String = tokens.getOrNull(index + ahead)?.text.orEmpty()

    /** Reads the next token when its text is [expected]. */
    fun accept(expected: String): JustToken? = if (peekText() == expected) next() else null

    /** Whether the token [ahead] tokens from here has the text [expected]. */
    fun isAt(
        expected: String,
        ahead: Int = 0,
    ): Boolean = peekText(ahead) == expected

    /** Whether the token [ahead] tokens from here is an identifier. */
    fun isIdentifierAt(ahead: Int): Boolean = tokens.getOrNull(index + ahead)?.isIdentifier == true

    /** Whether the token [ahead] tokens from here is a string literal. */
    fun isStringAt(ahead: Int): Boolean = tokens.getOrNull(index + ahead)?.isString == true

    /** Whether a string prefix, as the `f` of `f"…"`, stands before the next token. */
    fun hasStringPrefix(): Boolean {
        val prefix = peek() ?: return false
        val string = peek(1) ?: return false
        return prefix.isIdentifier && string.isString && string.start == prefix.end
    }

    fun identifier(): JustToken? = peek()?.takeIf { it.isIdentifier }?.let { next() }

    fun string(): JustToken? = peek()?.takeIf { it.isString }?.let { next() }

    /** The rest of the statement, from the next token on. */
    fun rest(): JustExpression {
        val firstIndex = index
        while (index < tokens.size) index++
        return expressionAt(firstIndex)
    }

    /** One expression, up to the comma or closing bracket that ends it. */
    fun expression(): JustExpression {
        val firstIndex = index
        var depth = 0
        while (true) {
            val token = peek() ?: break
            if (depth == 0 && (token.text in CLOSERS || token.text == ",")) break
            if (token.text in OPENERS) depth++
            if (token.text in CLOSERS) depth--
            next()
        }
        return expressionAt(firstIndex)
    }

    /** One value: a literal, a name, a call, a prefixed string, or a bracketed expression. */
    fun value(): JustExpression? {
        val first = next() ?: return null
        var last = first
        when {
            // `!value` negates a list.
            first.text == "!" -> {
                last = followingValue() ?: last
            }

            // `name(…)` calls a function; `f"…"` and `x'…'` are prefixed strings.
            first.isIdentifier && (isAt("(") || hasStringPrefix()) -> {
                last = followingValue() ?: last
            }

            first.text in OPENERS -> {
                var depth = 1
                while (depth > 0) {
                    val token = next() ?: break
                    if (token.text in OPENERS) depth++
                    if (token.text in CLOSERS) depth--
                    last = token
                }
            }
        }
        // A lone string literal carries its contents.
        val literal = first.takeIf { it == last && it.isString }
        return JustExpression(text.substring(first.start, last.end), OffsetRange(first.start, last.end), literal?.value)
    }

    /** A dependency's argument: a value, or values joined by operators, as `arch + "-linux"`. */
    fun argument(): JustExpression? {
        val firstIndex = index
        val start = peek()?.start ?: rangeEnd
        value() ?: return null
        while (peekText() in BINARY_OPERATORS) {
            next()
            value() ?: break
        }
        val end = tokens.getOrNull(index - 1)?.end ?: start
        // A lone string literal carries its contents.
        val literal = tokens.getOrNull(firstIndex)?.takeIf { index == firstIndex + 1 && it.isString }
        return JustExpression(text.substring(start, end).trim(), OffsetRange(start, end), literal?.value)
    }

    /** A name, or a `::`-separated path to one in a submodule. */
    fun namepath(): JustNamePath? {
        val first = identifier() ?: return null
        val names = mutableListOf(first)
        while (accept("::") != null) {
            names += identifier() ?: break
        }
        val last = names.last()
        return JustNamePath(names.joinToString("::") { it.text }, OffsetRange(first.start, last.end), last.range)
    }

    /** The expression made of the tokens read since [firstIndex]. */
    private fun expressionAt(firstIndex: Int): JustExpression {
        val start = tokens.getOrNull(firstIndex)?.start ?: rangeEnd
        val end = if (index > firstIndex) tokens[index - 1].end else start
        // A lone string literal carries its contents.
        val literal = tokens.getOrNull(firstIndex)?.takeIf { index == firstIndex + 1 && it.isString }
        return JustExpression(text.substring(start, end).trim(), OffsetRange(start, end), literal?.value)
    }

    /** The value that follows one already read: a single token, or a bracketed group whole. */
    private fun followingValue(): JustToken? {
        val first = next() ?: return null
        if (first.text !in OPENERS) return first
        var depth = 1
        var last = first
        while (depth > 0) {
            val token = next() ?: break
            if (token.text in OPENERS) depth++
            if (token.text in CLOSERS) depth--
            last = token
        }
        return last
    }
}

/** Reads the tokens of a statement, skipping whitespace and comments. */
internal object JustScanner {
    private const val OPEN_BRACKETS = "([{"
    private const val CLOSE_BRACKETS = ")]}"
    private val TWO_CHARACTER_SYMBOLS = listOf(":=", "::", "&&", "||", "==", "!=", "=~", "!~")
    private const val MAX_ESCAPE_DIGITS = 6
    private const val MAX_CODE_POINT = 0x10FFFF
    private const val BMP_LIMIT = 0x10000
    private const val HIGH_SURROGATE_BASE = 0xD800
    private const val LOW_SURROGATE_BASE = 0xDC00
    private const val SURROGATE_BITS = 10
    private const val SURROGATE_MASK = 0x3FF

    /** Tokens between [start] and [end]. */
    fun scan(
        source: String,
        start: Int,
        end: Int,
    ): List<JustToken> {
        val tokens = mutableListOf<JustToken>()
        var index = start
        while (index < end) {
            val char = source[index]
            when {
                char.isWhitespace() || isContinuation(source, index) -> {
                    index = skipBlank(source, index)
                }

                char == '#' -> {
                    index = lineBreakAt(source, index)
                }

                char == '"' || char == '\'' || char == '`' -> {
                    val close = stringEnd(source, index)
                    val delimiter = stringDelimiter(source, index)
                    val inner = (close - delimiter.length).coerceAtLeast(index + delimiter.length)
                    val raw = source.substring(index + delimiter.length, inner)
                    tokens +=
                        JustToken(
                            JustTokenKind.STRING,
                            index,
                            close,
                            source.substring(index, close),
                            cookString(raw, char),
                        )
                    index = close
                }

                isIdentifierStart(char) -> {
                    var stop = index + 1
                    while (stop < end && isIdentifierPart(source[stop])) stop++
                    tokens += plain(JustTokenKind.IDENTIFIER, source, index, stop)
                    index = stop
                }

                char.isDigit() -> {
                    var stop = index + 1
                    while (stop < end && (source[stop].isDigit() || source[stop] == '.')) stop++
                    tokens += plain(JustTokenKind.NUMBER, source, index, stop)
                    index = stop
                }

                else -> {
                    val symbol = TWO_CHARACTER_SYMBOLS.firstOrNull { source.startsWith(it, index) }
                    val stop = if (symbol != null) index + 2 else index + 1
                    tokens += plain(JustTokenKind.SYMBOL, source, index, stop)
                    index = stop
                }
            }
        }
        return tokens
    }

    /**
     * End of the statement that begins at [start]: the end of its line, extended over the lines
     * whose brackets stay open or that end in a backslash.
     */
    fun statementEnd(
        source: String,
        start: Int,
    ): Int {
        var index = start
        var depth = 0
        while (index < source.length) {
            val char = source[index]
            when {
                isContinuation(source, index) -> {
                    index = skipBlank(source, index)
                }

                char == '#' -> {
                    index = lineBreakAt(source, index)
                }

                char == '"' || char == '\'' || char == '`' -> {
                    index = stringEnd(source, index)
                }

                char in OPEN_BRACKETS -> {
                    depth++
                    index++
                }

                char in CLOSE_BRACKETS -> {
                    depth = (depth - 1).coerceAtLeast(0)
                    index++
                }

                char == '\n' -> {
                    // Brackets left open while typing end at the next blank line.
                    if (depth == 0 || nextLineIsBlank(source, index)) return index
                    index++
                }

                else -> {
                    index++
                }
            }
        }
        return source.length
    }

    /**
     * Offset just past the string that starts at [start]. Strings of every kind may run over
     * several lines, as they may in `just`.
     */
    fun stringEnd(
        source: String,
        start: Int,
    ): Int {
        val quote = source[start]
        val delimiter = stringDelimiter(source, start)
        var index = start + delimiter.length
        while (index < source.length) {
            // Cooked strings process escape sequences, so `\"` does not end them.
            if (quote == '"' && source[index] == '\\') {
                index += 2
                continue
            }
            if (source.startsWith(delimiter, index)) return index + delimiter.length
            index++
        }
        return source.length
    }

    private fun stringDelimiter(
        source: String,
        start: Int,
    ): String {
        val quote = source[start].toString()
        return if (source.startsWith(quote.repeat(3), start)) quote.repeat(3) else quote
    }

    private fun plain(
        kind: JustTokenKind,
        source: String,
        start: Int,
        end: Int,
    ): JustToken = JustToken(kind, start, end, source.substring(start, end), source.substring(start, end))

    /** A backslash before a line break continues the statement on the next line. */
    private fun isContinuation(
        source: String,
        index: Int,
    ): Boolean =
        source[index] == '\\' && index + 1 < source.length && (source[index + 1] == '\n' || source[index + 1] == '\r')

    /** Offset of the next character that is neither blank nor a line continuation. */
    private fun skipBlank(
        source: String,
        from: Int,
    ): Int {
        var index = from
        while (index < source.length) {
            if (isContinuation(source, index)) {
                index++
            } else if (!source[index].isWhitespace()) {
                break
            }
            index++
        }
        return index
    }

    private fun lineBreakAt(
        source: String,
        from: Int,
    ): Int = source.indexOf('\n', from).let { if (it < 0) source.length else it }

    /** Whether the line after the line break at [newline] holds nothing but whitespace. */
    private fun nextLineIsBlank(
        source: String,
        newline: Int,
    ): Boolean = source.substring(newline + 1, lineBreakAt(source, newline + 1)).isBlank()

    /** Resolves the escapes of a cooked string: `\n`, `\r`, `\t`, `\\`, `\"`, `\u{…}`, and line breaks. */
    private fun cookString(
        raw: String,
        quote: Char,
    ): String {
        if (quote != '"' || '\\' !in raw) return raw
        val cooked = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val char = raw[index]
            if (char != '\\') {
                cooked.append(char)
                index++
                continue
            }
            val escaped = raw.getOrNull(index + 1)
            val escape = if (escaped == 'u') unicodeEscape(raw, index + 2) else null
            when {
                escaped == 'n' -> {
                    cooked.append('\n')
                    index += 2
                }

                escaped == 'r' -> {
                    cooked.append('\r')
                    index += 2
                }

                escaped == 't' -> {
                    cooked.append('\t')
                    index += 2
                }

                escaped == '\\' -> {
                    cooked.append('\\')
                    index += 2
                }

                escaped == '"' -> {
                    cooked.append('"')
                    index += 2
                }

                // A line break inside a string adds nothing.
                escaped == '\n' -> {
                    index += 2
                }

                escaped == '\r' && raw.getOrNull(index + 2) == '\n' -> {
                    index += 3
                }

                // A code point outside the basic plane is written as a surrogate pair.
                escape != null -> {
                    val value = escape.value
                    if (value < BMP_LIMIT) {
                        cooked.append(value.toChar())
                    } else {
                        val high = HIGH_SURROGATE_BASE + ((value - BMP_LIMIT) shr SURROGATE_BITS)
                        val low = LOW_SURROGATE_BASE + ((value - BMP_LIMIT) and SURROGATE_MASK)
                        cooked.append(high.toChar())
                        cooked.append(low.toChar())
                    }
                    index = escape.end
                }

                // An escape that does not parse is kept as written.
                else -> {
                    cooked.append(char)
                    index++
                }
            }
        }
        return cooked.toString()
    }

    /** The code point of the `\u{…}` escape whose braces begin at [brace], and where it ends. */
    private fun unicodeEscape(
        raw: String,
        brace: Int,
    ): CodePoint? {
        if (raw.getOrNull(brace) != '{') return null
        val close = raw.indexOf('}', brace + 1)
        if (close <= brace + 1) return null
        val hex = raw.substring(brace + 1, close)
        if (hex.length > MAX_ESCAPE_DIGITS || hex.any { !it.isDigit() && it.lowercaseChar() !in 'a'..'f' }) return null
        val code = hex.toIntOrNull(16) ?: return null
        if (code > MAX_CODE_POINT) return null
        return CodePoint(code, close + 1)
    }

    /** A code point and the offset just past the escape that wrote it. */
    private class CodePoint(
        val value: Int,
        val end: Int,
    )
}

/** Names in justfiles are `[A-Za-z_][A-Za-z0-9_-]*`, so `build-linux` is one word. */
private fun isIdentifierStart(char: Char): Boolean = char in 'a'..'z' || char in 'A'..'Z' || char == '_'

private fun isIdentifierPart(char: Char): Boolean = isIdentifierStart(char) || char.isDigit() || char == '-'
