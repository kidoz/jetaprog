package su.kidoz.jetaprog.editor.syntax.config

import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.TokenType

internal class HclLexer : ConfigLexer("hcl") {
    override fun ConfigLine.scan(state: LexerState): LexerState {
        var comment = state.inBlockComment
        var quoted = state.inMultilineString
        var marker = state.stringDelimiter
        val templates = state.hclTemplates.toMutableList()
        var depth = state.openBrackets
        if (marker.isNotEmpty() && templates.isEmpty() && text.trim() == marker) {
            emit(TokenType.STRING, text.length)
            return LexerState.Initial
        }
        while (index < text.length) {
            when {
                comment -> {
                    val end = text.indexOf("*/", index)
                    comment = end < 0
                    emit(TokenType.COMMENT_BLOCK, if (comment) text.length else end + 2)
                }

                quoted || (marker.isNotEmpty() && templates.isEmpty()) -> {
                    when {
                        at("\$\${") || at("%%{") -> {
                            emit(TokenType.STRING_ESCAPE, index + 3)
                        }

                        at("\${") || at("%{") -> {
                            templates.add(depth)
                            quoted = false
                            emit(TokenType.STRING_TEMPLATE, index + 2)
                        }

                        quoted && current == '\\' -> {
                            emit(TokenType.STRING_ESCAPE, minOf(text.length, index + 2))
                        }

                        quoted && current == '"' -> {
                            quoted = false
                            emit(TokenType.STRING)
                        }

                        else -> {
                            emit(TokenType.STRING, until(index + 1) { it in "$%" || (quoted && it in "\\\"") })
                        }
                    }
                }

                current.isWhitespace() -> {
                    emit(TokenType.WHITESPACE, until { !it.isWhitespace() })
                }

                current == '#' || at("//") -> {
                    emit(TokenType.COMMENT_LINE, text.length)
                }

                at("/*") -> {
                    comment = true
                    emit(TokenType.COMMENT_BLOCK, index + 2)
                }

                current == '"' -> {
                    quoted = true
                    emit(TokenType.STRING)
                }

                at("<<") && marker.isEmpty() && heredoc.matches(text.substring(index)) -> {
                    marker = text.substring(index + 2).removePrefix("-").trimEnd()
                    emit(TokenType.STRING, text.length)
                }

                current == '}' && templates.lastOrNull() == depth -> {
                    templates.removeAt(templates.lastIndex)
                    quoted = marker.isEmpty() || templates.isNotEmpty()
                    emit(TokenType.STRING_TEMPLATE)
                }

                current in "{}[]()" -> {
                    if (current == '{') depth++
                    if (current == '}') depth = (depth - 1).coerceAtLeast(0)
                    emit(TokenType.BRACKET)
                }

                current.isLetter() || current == '_' -> {
                    val end = until { !it.isLetterOrDigit() && it !in "_-" }
                    val word = text.substring(index, end)
                    val after = text.getOrNull(until(end) { !it.isWhitespace() })
                    val type =
                        when {
                            after == '=' -> TokenType.PROPERTY
                            after == '(' -> TokenType.FUNCTION
                            word in constants -> TokenType.CONSTANT
                            word in keywords -> TokenType.KEYWORD
                            else -> TokenType.IDENTIFIER
                        }
                    emit(type, end)
                }

                current in '0'..'9' -> {
                    emit(TokenType.NUMBER, number.matchAt(text, index)!!.range.last + 1)
                }

                else -> {
                    emit(if (current in ".,:") TokenType.PUNCTUATION else TokenType.OPERATOR)
                }
            }
        }
        return LexerState(
            inBlockComment = comment,
            inMultilineString = quoted,
            stringDelimiter = marker,
            openBrackets = depth,
            hclTemplates = templates,
        )
    }

    private companion object {
        val constants = setOf("true", "false", "null")
        val keywords =
            setOf(
                "resource",
                "data",
                "module",
                "variable",
                "locals",
                "provider",
                "output",
                "terraform",
                "dynamic",
                "for",
                "if",
                "in",
                "moved",
                "import",
                "removed",
                "check",
                "ephemeral",
                "action",
            )
        val number = Regex("[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
        val heredoc = Regex("<<-?[\\p{L}_][\\p{L}\\p{N}_-]*\\s*")
    }
}
