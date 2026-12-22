package su.kidoz.jetaprog.editor.syntax.xml

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.scanLines

/** XML with optional MSBuild expressions in attribute values and element content. */
public class XmlLexer(
    override val languageId: String = "xml",
) : Lexer {
    override fun tokenize(text: String): TokenList = scanLines(text)

    override fun tokenizeLine(
        text: String,
        lineNumber: Int,
        startOffset: Int,
        state: LexerState,
    ): Pair<List<Token>, LexerState> =
        XmlLine(text.removeSuffix("\r"), startOffset, lineNumber, languageId == "msbuild").scan(state)
}

private class XmlLine(
    private val text: String,
    private val offset: Int,
    private val line: Int,
    private val msbuild: Boolean,
) {
    private val tokens = mutableListOf<Token>()
    private var i = 0

    private fun emit(
        type: TokenType,
        end: Int,
    ) {
        if (end > i) tokens.add(Token(type, offset + i, end - i, line))
        i = end
    }

    /** The delimiter records the pending closing sequence or the position inside an opening tag. */
    fun scan(state: LexerState): Pair<List<Token>, LexerState> {
        var mode = state.stringDelimiter
        while (i < text.length) {
            val c = text[i]
            when {
                mode.startsWith("<!") -> {
                    mode = declaration(mode, i)
                }

                mode in specialEnds -> {
                    mode = special(mode, i)
                }

                mode.startsWith('"') || mode.startsWith('\'') -> {
                    val end = text.indexOf(mode.first(), i)
                    value(if (end < 0) text.length else end, TokenType.STRING, mode.length > 1)
                    if (end >= 0) {
                        emit(TokenType.STRING, i + 1)
                        mode = "tag"
                    }
                }

                c.isWhitespace() -> {
                    i++
                }

                text.startsWith("<!--", i) -> {
                    mode = special("-->", i + 4)
                }

                text.startsWith("<![CDATA[", i) -> {
                    mode = special("]]>", i + 9)
                }

                text.startsWith("<?", i) -> {
                    mode = special("?>", i + 2)
                }

                text.startsWith("<!", i) -> {
                    mode = declaration("<!", i + 2)
                }

                c == '<' -> {
                    emit(TokenType.PUNCTUATION, i + if (text.startsWith("</", i)) 2 else 1)
                    mode = "name"
                }

                mode.isEmpty() -> {
                    value(text.indexOf('<', i).let { if (it < 0) text.length else it }, TokenType.TEXT)
                }

                c == '>' || text.startsWith("/>", i) -> {
                    emit(TokenType.PUNCTUATION, i + if (c == '>') 1 else 2)
                    mode = ""
                }

                c == '"' || c == '\'' -> {
                    mode = c.toString() + if (mode == "condition") "condition" else ""
                    emit(TokenType.STRING, i + 1)
                }

                c == '=' -> {
                    emit(TokenType.OPERATOR, i + 1)
                }

                else -> {
                    var end = i + 1
                    while (end < text.length && !text[end].isWhitespace() && text[end] !in "<>/=\"'") end++
                    val name = text.substring(i, end)
                    val tag = mode == "name"
                    emit(if (tag) tagType(name) else TokenType.PARAMETER, end)
                    mode = if (!tag && name == "Condition") "condition" else "tag"
                }
            }
        }
        return tokens to LexerState(stringDelimiter = mode, inBlockComment = mode == "-->")
    }

    private fun special(
        delimiter: String,
        from: Int,
    ): String {
        val end = text.indexOf(delimiter, from)
        emit(specialEnds.getValue(delimiter), if (end < 0) text.length else end + delimiter.length)
        return if (end < 0) delimiter else ""
    }

    // A declaration can span lines. Keep its subset marker and any pending quote, comment
    // or processing instruction terminator together in the line cache.
    private fun declaration(
        mode: String,
        from: Int,
    ): String {
        var subset = mode.startsWith("<![")
        var pending = mode.drop(if (subset) 3 else 2)
        var pos = from
        while (pos < text.length) {
            when {
                pending.isNotEmpty() -> {
                    val end = text.indexOf(pending, pos)
                    if (end < 0) break
                    pos = end + pending.length
                    pending = ""
                    continue
                }

                text.startsWith("<!--", pos) -> {
                    pending = "-->"
                    pos += 4
                    continue
                }

                text.startsWith("<?", pos) -> {
                    pending = "?>"
                    pos += 2
                    continue
                }

                text[pos] == '"' || text[pos] == '\'' -> {
                    pending = text[pos].toString()
                }

                text[pos] == '[' -> {
                    subset = true
                }

                text[pos] == ']' -> {
                    subset = false
                }

                text[pos] == '>' && !subset -> {
                    emit(TokenType.KEYWORD, pos + 1)
                    return ""
                }
            }
            pos++
        }
        emit(TokenType.KEYWORD, text.length)
        return (if (subset) "<![" else "<!") + pending
    }

    private fun tagType(name: String): TokenType =
        when {
            !msbuild -> TokenType.TAG
            name in structural -> TokenType.KEYWORD
            name in items -> TokenType.TYPE
            else -> TokenType.PROPERTY
        }

    private fun value(
        end: Int,
        type: TokenType,
        condition: Boolean = false,
    ) {
        val matcher =
            when {
                !msbuild -> entity
                condition -> conditions
                else -> expressions
            }
        val start = i
        for (match in matcher.findAll(text.substring(start, end))) {
            emit(type, start + match.range.first)
            val token =
                when (match.value.first()) {
                    '$' -> {
                        TokenType.PROPERTY
                    }

                    '@' -> {
                        TokenType.TYPE
                    }

                    '%' -> {
                        TokenType.ANNOTATION
                    }

                    '&' -> {
                        TokenType.CONSTANT
                    }

                    else -> {
                        if (match.value.first().isLetter() && match.value.lowercase() !in listOf("and", "or")) {
                            TokenType.FUNCTION
                        } else {
                            TokenType.OPERATOR
                        }
                    }
                }
            emit(token, start + match.range.last + 1)
        }
        emit(type, end)
    }

    private companion object {
        val structural =
            setOf(
                "Project",
                "PropertyGroup",
                "ItemGroup",
                "Target",
                "Import",
                "ImportGroup",
                "Choose",
                "When",
                "Otherwise",
                "UsingTask",
                "ItemDefinitionGroup",
                "Sdk",
                "Output",
                "OnError",
                "ProjectExtensions",
            )
        val items =
            setOf("PackageReference", "PackageVersion", "ProjectReference", "Reference", "Compile", "None", "Content")
        val specialEnds =
            mapOf(
                "-->" to TokenType.COMMENT_BLOCK,
                "]]>" to TokenType.STRING,
                "?>" to TokenType.KEYWORD,
            )

        // XML 1.0 (fifth edition), productions 4, 4a, 66 and 68.
        const val NAME_START =
            ":A-Z_a-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u02FF\u0370-\u037D\u037F-\u1FFF" +
                "\u200C-\u200D\u2070-\u218F\u2C00-\u2FEF\u3001-\uD7FF\uF900-\uFDCF\uFDF0-\uFFFD" +
                "\uD800\uDC00-\uDB7F\uDFFF"
        const val NAME_CHAR = "$NAME_START.0-9\u00B7\u0300-\u036F\u203F-\u2040-"
        val entity = Regex("""&(?:#(?:[0-9]+|x[0-9A-Fa-f]+)|[$NAME_START][$NAME_CHAR]*);""")
        val expressions = Regex(entity.pattern + """|[$@%]\([^()]*\)""")
        val conditions =
            Regex(
                expressions.pattern + """|\b(?:[Aa][Nn][Dd]|[Oo][Rr])\b|\b\w+(?=\s*\()|==|!=|>=?|!""",
            )
    }
}
