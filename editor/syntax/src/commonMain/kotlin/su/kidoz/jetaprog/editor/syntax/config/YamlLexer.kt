package su.kidoz.jetaprog.editor.syntax.config

import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.TokenType

internal class YamlLexer : ConfigLexer("yaml") {
    override fun ConfigLine.scan(state: LexerState): LexerState {
        val indent = until { !it.isWhitespace() }
        if (state.yamlBlock != null && (indent > state.yamlBlock || indent == text.length)) {
            emit(TokenType.STRING, text.length)
            return state
        }
        var quote = state.stringDelimiter.firstOrNull()
        var depth = state.openBrackets
        var block: Int? = null
        while (index < text.length) {
            when {
                quote != null || current == '"' || current == '\'' -> {
                    val delimiter = quote ?: current
                    var end = if (quote == null) index + 1 else index
                    quote = delimiter
                    while (end < text.length) {
                        val ch = text[end++]
                        if (ch == '\\' && delimiter == '"' && end < text.length) {
                            end++
                        } else if (ch == delimiter) {
                            if (ch == '\'' && text.getOrNull(end) == '\'') {
                                end++
                            } else {
                                quote = null
                                break
                            }
                        }
                    }
                    emit(if (text.getOrNull(end) == ':') TokenType.PROPERTY else TokenType.STRING, end)
                }

                current.isWhitespace() -> {
                    emit(TokenType.WHITESPACE, until { !it.isWhitespace() })
                }

                current == '#' -> {
                    emit(TokenType.COMMENT_LINE, text.length)
                }

                index == 0 && (at("---") || at("...")) && text.getOrNull(3)?.isWhitespace() != false -> {
                    emit(TokenType.KEYWORD, 3)
                }

                current in "[{]}" -> {
                    depth = (depth + if (current in "[{") 1 else -1).coerceAtLeast(0)
                    emit(TokenType.BRACKET)
                }

                current in "|>" && depth == 0 -> {
                    block = indent
                    emit(TokenType.OPERATOR, until { it.isWhitespace() })
                }

                current == ':' || current == ',' || (current in "-?" && next?.isWhitespace() != false) -> {
                    emit(TokenType.PUNCTUATION)
                }

                current in "!&*" -> {
                    emit(TokenType.ANNOTATION, until { it.isWhitespace() || it in "[]{}," })
                }

                else -> {
                    var end = index + 1
                    while (end < text.length) {
                        val ch = text[end]
                        if (depth > 0 && ch in "[]{},") break
                        if (ch == ':' && (depth > 0 || text.getOrNull(end + 1)?.isWhitespace() != false)) break
                        if (ch == '#' && text[end - 1].isWhitespace()) break
                        end++
                    }
                    while (end > index && text[end - 1].isWhitespace()) end--
                    val value = text.substring(index, end)
                    val type =
                        when {
                            text.getOrNull(end) == ':' -> TokenType.PROPERTY
                            value.lowercase() in constants -> TokenType.CONSTANT
                            value.toDoubleOrNull() != null -> TokenType.NUMBER
                            else -> TokenType.STRING
                        }
                    emit(type, end)
                }
            }
        }
        return LexerState(yamlBlock = block, stringDelimiter = quote?.toString().orEmpty(), openBrackets = depth)
    }

    private companion object {
        val constants = setOf("true", "false", "null", "~")
    }
}
