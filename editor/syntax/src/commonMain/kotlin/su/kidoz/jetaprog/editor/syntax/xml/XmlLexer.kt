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
    ): Pair<List<Token>, LexerState> = XmlLine(text, startOffset, lineNumber, languageId == "msbuild").scan(state)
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
                    mode = special(">", i + 2)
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
                ">" to TokenType.KEYWORD,
            )
        val entity = Regex("""&[#\w.-]+;""")
        val expressions = Regex(entity.pattern + """|[$@%]\([^()]*\)""")
        val conditions =
            Regex(
                expressions.pattern + """|\b(?:And|Or)\b|\b\w+(?=\s*\()|==|!=|>=?|!""",
                RegexOption.IGNORE_CASE,
            )
    }
}
