package su.kidoz.jetaprog.editor.syntax.highlighting

import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenType

/**
 * Converts LSP semantic tokens to editor Token objects.
 *
 * LSP semantic tokens are encoded as a flat array of integers:
 * [deltaLine, deltaChar, length, tokenType, modifiers] × N
 */
public object SemanticTokenConverter {
    /**
     * Decode LSP semantic tokens from delta-encoded format.
     *
     * @param data The encoded token data from LSP response
     * @param tokenTypes The token type legend from the server
     * @param lineOffsets Offset of each line in the document (for computing absolute offsets)
     * @return List of Token objects
     */
    public fun decode(
        data: List<Int>,
        tokenTypes: List<String>,
        lineOffsets: List<Int>,
    ): List<Token> {
        if (data.isEmpty()) return emptyList()

        val tokens = mutableListOf<Token>()

        var line = 0
        var char = 0

        var i = 0
        while (i + 4 < data.size) {
            val deltaLine = data[i]
            val deltaChar = data[i + 1]
            val length = data[i + 2]
            val tokenTypeIndex = data[i + 3]
            // val modifierBits = data[i + 4] // Modifiers available for future use

            // Update position
            if (deltaLine > 0) {
                line += deltaLine
                char = deltaChar
            } else {
                char += deltaChar
            }

            // Map LSP token type to our TokenType
            val lspType = tokenTypes.getOrNull(tokenTypeIndex)
            val tokenType = mapSemanticType(lspType)

            if (tokenType != null && line in lineOffsets.indices && length > 0) {
                val absoluteOffset = lineOffsets[line] + char
                val lineEnd = lineOffsets.getOrNull(line + 1)?.minus(1) ?: Int.MAX_VALUE
                if (absoluteOffset >= 0 && absoluteOffset < lineEnd) {
                    tokens.add(
                        Token(
                            type = tokenType,
                            start = absoluteOffset,
                            length = length.coerceAtMost(lineEnd - absoluteOffset),
                            line = line,
                        ),
                    )
                }
            }

            i += 5
        }

        return tokens
    }

    /**
     * Simplified decode without line offsets.
     * Uses character position within line instead of absolute offset.
     */
    public fun decodeSimple(
        data: List<Int>,
        tokenTypes: List<String>,
    ): List<SemanticToken> {
        if (data.isEmpty()) return emptyList()

        val tokens = mutableListOf<SemanticToken>()

        var line = 0
        var char = 0

        var i = 0
        while (i + 4 < data.size) {
            val deltaLine = data[i]
            val deltaChar = data[i + 1]
            val length = data[i + 2]
            val tokenTypeIndex = data[i + 3]
            val modifierBits = data[i + 4]

            // Update position
            if (deltaLine > 0) {
                line += deltaLine
                char = deltaChar
            } else {
                char += deltaChar
            }

            val lspType = tokenTypes.getOrNull(tokenTypeIndex)
            val tokenType = mapSemanticType(lspType)

            if (tokenType != null) {
                tokens.add(
                    SemanticToken(
                        line = line,
                        startChar = char,
                        length = length,
                        type = tokenType,
                        modifiers = modifierBits,
                    ),
                )
            }

            i += 5
        }

        return tokens
    }

    /**
     * Map LSP semantic token type to our TokenType.
     */
    public fun mapSemanticType(lspType: String?): TokenType? =
        when (lspType) {
            "keyword", "controlKeyword" -> TokenType.KEYWORD

            "modifier" -> TokenType.MODIFIER

            "type", "class", "interface", "enum", "struct", "typeParameter", "recordClass", "recordStruct",
            "delegate",
            -> TokenType.TYPE

            "namespace", "module" -> TokenType.TYPE

            "function", "method", "macro", "extensionMethod" -> TokenType.FUNCTION

            "variable" -> TokenType.IDENTIFIER

            "property", "field", "event" -> TokenType.PROPERTY

            "parameter" -> TokenType.PARAMETER

            "enumMember", "constant" -> TokenType.CONSTANT

            "string", "stringVerbatim", "regexp", "regexText" -> TokenType.STRING

            "stringEscapeCharacter", "regexSelfEscapedCharacter" -> TokenType.STRING_ESCAPE

            "number" -> TokenType.NUMBER

            "comment" -> TokenType.COMMENT_LINE

            in XML_DOC_TYPES -> TokenType.COMMENT_DOC

            "operator", "operatorOverloaded" -> TokenType.OPERATOR

            "punctuation" -> TokenType.PUNCTUATION

            "decorator" -> TokenType.ANNOTATION

            "jsonPropertyName", "jsonConstructorName" -> TokenType.PROPERTY

            "jsonString" -> TokenType.STRING

            "jsonNumber" -> TokenType.NUMBER

            "jsonKeyword" -> TokenType.KEYWORD

            "jsonComment" -> TokenType.COMMENT_LINE

            "preprocessorText" -> TokenType.KEYWORD

            else -> null
        }

    private val XML_DOC_TYPES =
        setOf(
            "xmlDocCommentAttributeName",
            "xmlDocCommentAttributeQuotes",
            "xmlDocCommentAttributeValue",
            "xmlDocCommentCDataSection",
            "xmlDocCommentComment",
            "xmlDocCommentDelimiter",
            "xmlDocCommentEntityReference",
            "xmlDocCommentName",
            "xmlDocCommentProcessingInstruction",
            "xmlDocCommentText",
        )
}

/**
 * Semantic token with line-relative positioning.
 */
public data class SemanticToken(
    val line: Int,
    val startChar: Int,
    val length: Int,
    val type: TokenType,
    val modifiers: Int = 0,
) {
    val endChar: Int get() = startChar + length

    /**
     * Check if this token overlaps with another on the same line.
     */
    public fun overlaps(other: SemanticToken): Boolean {
        if (line != other.line) return false
        return startChar < other.endChar && endChar > other.startChar
    }
}
