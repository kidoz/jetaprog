package su.kidoz.jetaprog.editor.syntax.json

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.TokenType

/** A JSON grammar violation and its zero-based, end-exclusive source range. */
public data class JsonSyntaxError(
    val message: String,
    val range: TextRange,
)

/** Strict JSON validation for editor inspections and formatting. */
public object JsonSyntax {
    /** Returns the first RFC 8259 syntax error, or null for a complete JSON value. */
    public fun validate(text: String): JsonSyntaxError? {
        val scanner = JsonScanner(text)
        val grammar = JsonGrammar()
        var previousEnd = TextPosition.Zero
        while (true) {
            val token = scanner.next() ?: break
            scanner.error?.let { return it }
            val char = text[scanner.start]
            if (grammar.isTrailingComma(char)) {
                return JsonSyntaxError("Trailing comma in JSON", previousEnd.lastCharacter())
            }
            val problem = grammar.accept(token, char)
            if (problem != null) return JsonSyntaxError(problem, scanner.range())
            previousEnd = scanner.endPosition
        }
        val missing = grammar.expected.message ?: return null
        return JsonSyntaxError(missing, previousEnd.lastCharacter())
    }
}

// Anchor a missing token at the last visible character, even with trailing blank lines.
private fun TextPosition.lastCharacter(): TextRange = TextRange(withColumn((column - 1).coerceAtLeast(0)), this)

private enum class Expected(
    val message: String?,
) {
    ROOT("Expected a JSON value"),
    FIRST_KEY("Expected a double-quoted property name or '}'"),
    KEY("Expected a double-quoted property name"),
    COLON("Expected ':' after property name"),
    VALUE("Expected a JSON value"),
    OBJECT_END("Expected ',' or '}' after property value"),
    FIRST_ELEMENT("Expected a JSON value or ']'"),
    ELEMENT("Expected a JSON array element"),
    ARRAY_END("Expected ',' or ']' after array element"),
    DONE(null),
}

private class JsonGrammar {
    // Store where to resume after each nested container without using the call stack.
    private val parents = ArrayDeque<Expected>()
    var expected = Expected.ROOT
        private set

    fun isTrailingComma(char: Char): Boolean =
        (expected == Expected.KEY && char == '}') || (expected == Expected.ELEMENT && char == ']')

    fun accept(
        token: TokenType,
        char: Char,
    ): String? {
        expected =
            when (expected) {
                Expected.DONE -> {
                    return "Unexpected text after JSON value"
                }

                Expected.FIRST_KEY, Expected.KEY -> {
                    when {
                        char == '}' && expected == Expected.FIRST_KEY -> parents.removeLast()
                        token == TokenType.STRING -> Expected.COLON
                        else -> return expected.message
                    }
                }

                Expected.COLON -> {
                    if (char == ':') Expected.VALUE else return expected.message
                }

                Expected.OBJECT_END -> {
                    when (char) {
                        ',' -> Expected.KEY
                        '}' -> parents.removeLast()
                        else -> return expected.message
                    }
                }

                Expected.ARRAY_END -> {
                    when (char) {
                        ',' -> Expected.ELEMENT
                        ']' -> parents.removeLast()
                        else -> return expected.message
                    }
                }

                Expected.FIRST_ELEMENT, Expected.ELEMENT, Expected.ROOT, Expected.VALUE -> {
                    if (expected == Expected.FIRST_ELEMENT && char == ']') {
                        parents.removeLast()
                    } else {
                        value(token, char) ?: return invalidValue(char)
                    }
                }
            }
        return null
    }

    private fun value(
        token: TokenType,
        char: Char,
    ): Expected? {
        val after =
            when (expected) {
                Expected.ROOT -> Expected.DONE
                Expected.VALUE -> Expected.OBJECT_END
                else -> Expected.ARRAY_END
            }
        return when {
            char == '{' || char == '[' -> {
                parents.addLast(after)
                if (char == '{') Expected.FIRST_KEY else Expected.FIRST_ELEMENT
            }

            token == TokenType.STRING || token == TokenType.NUMBER || token == TokenType.CONSTANT -> {
                after
            }

            else -> {
                null
            }
        }
    }

    private fun invalidValue(char: Char): String? =
        when (char) {
            in '0'..'9', '-', '+', '.' -> "Invalid JSON number"
            '/' -> "Comments are not allowed in JSON"
            '\'' -> "JSON strings require double quotes"
            else -> expected.message
        }
}
