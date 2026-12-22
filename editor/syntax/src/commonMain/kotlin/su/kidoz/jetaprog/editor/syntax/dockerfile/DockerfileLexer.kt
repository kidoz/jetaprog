package su.kidoz.jetaprog.editor.syntax.dockerfile

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Context at a physical line boundary, independent of absolute document offsets. */
@ConsistentCopyVisibility
public data class DockerfileState internal constructor(
    internal val header: Boolean = true,
    internal val escape: Char = '\\',
    internal val continuation: Instruction? = null,
    internal val bodies: List<HereDoc> = emptyList(),
)

internal data class Instruction(
    val name: String = "",
    val flags: Boolean = true,
    val exec: Boolean = false,
    val quote: Char? = null,
)

internal data class HereDoc(
    val name: String,
    val stripTabs: Boolean,
)

/** Highlights standard Dockerfile instructions without interpreting embedded scripts. */
public class DockerfileLexer : Lexer {
    override val languageId: String = "dockerfile"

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
        val tokens = mutableListOf<Token>()
        val line = DockerLine(text, state.dockerfile ?: DockerfileState())
        val next =
            line.scan { type, start, end ->
                if (end > start) tokens.add(Token(type, startOffset + start, end - start, lineNumber))
            }
        return tokens to LexerState(dockerfile = next)
    }
}

internal val instructions =
    setOf(
        "ADD",
        "ARG",
        "CMD",
        "COPY",
        "ENTRYPOINT",
        "ENV",
        "EXPOSE",
        "FROM",
        "HEALTHCHECK",
        "LABEL",
        "MAINTAINER",
        "ONBUILD",
        "RUN",
        "SHELL",
        "STOPSIGNAL",
        "USER",
        "VOLUME",
        "WORKDIR",
    )

internal typealias Emit = (TokenType, Int, Int) -> Unit

/** Shared line classification. Comments and empty lines preserve pending continuations. */
internal class DockerLine(
    source: String,
    private val previous: DockerfileState,
) {
    val text = source.removeSuffix("\r")
    private val first = text.indexOfFirst { !it.isWhitespace() && it != '\uFEFF' }
    var directive: MatchResult? = null
        private set
    var instructionEnd: Int? = null
        private set
    val openings = mutableListOf<IntRange>()

    fun scan(emit: Emit? = null): DockerfileState {
        val body = previous.bodies.firstOrNull()
        if (body != null && previous.continuation == null) {
            val value = if (body.stripTabs) text.trimStart('\t') else text
            val closes = value == body.name
            emit?.invoke(if (closes) TokenType.MODIFIER else TokenType.STRING, 0, text.length)
            return if (closes) previous.copy(bodies = previous.bodies.subList(1, previous.bodies.size)) else previous
        }
        if (first < 0) return previous.copy(header = false)
        if (text[first] == '#') return comment(emit)

        val escape = previous.escape
        val last = text.indexOfLast { !it.isWhitespace() }
        val continued = text[last] == escape && text.getOrNull(last - 1) != escape
        val end = if (continued) last else text.length
        instructionEnd = end
        var instruction = previous.continuation ?: Instruction()
        val bodies = mutableListOf<HereDoc>()
        for (word in words(text, first, end, instruction.quote, escape)) {
            val here = if (instruction.name in bodyCommands && instruction.quote == null) word.hereDoc() else null
            if (here != null) {
                bodies += here
                openings += word.start until word.end
                emit?.invoke(TokenType.MODIFIER, word.start, word.end)
            } else if (emit != null) {
                word.highlight(instruction, escape, emit)
            }
            instruction = instruction.after(word)
        }
        if (continued) emit?.invoke(TokenType.STRING_ESCAPE, last, last + 1)
        return DockerfileState(
            header = false,
            escape = escape,
            continuation = if (continued) instruction else null,
            bodies = if (bodies.isEmpty()) previous.bodies else previous.bodies + bodies,
        )
    }

    private fun comment(emit: Emit?): DockerfileState {
        val match = if (previous.header) headerPattern.matchEntire(text) else null
        if (match == null) {
            emit?.invoke(TokenType.COMMENT_LINE, first, text.length)
            return previous.copy(header = false)
        }
        directive = match
        emit?.invoke(TokenType.ANNOTATION, first, text.length)
        val value = match.groupValues[2]
        return if (match.groupValues[1].equals("escape", true) && value in escapes) {
            previous.copy(escape = value.single())
        } else {
            previous
        }
    }

    private companion object {
        val headerPattern = Regex("""[\s\uFEFF]*#\s*(syntax|escape|check)\s*=\s*(\S.*?)\s*""", RegexOption.IGNORE_CASE)
        val bodyCommands = setOf("RUN", "COPY", "ADD")
    }
}

internal val escapes = setOf("\\", "`")

private fun Instruction.after(word: Word): Instruction =
    when {
        name.isEmpty() || name == "ONBUILD" -> Instruction(word.value.uppercase())
        flags && word.value.startsWith("--") -> copy(flags = word.value != "--", quote = word.quote)
        name == "HEALTHCHECK" && flags && word.value.equals("CMD", true) -> Instruction("CMD")
        else -> copy(flags = false, quote = word.quote, exec = isExecArray(word))
    }

private fun Instruction.isExecArray(word: Word): Boolean =
    exec || (flags && name in execCommands && (word.value == "[" || word.value.startsWith("[\"")))

private val execCommands = setOf("RUN", "ENTRYPOINT", "CMD", "SHELL")

private fun Word.highlight(
    instruction: Instruction,
    escape: Char,
    emit: Emit,
) {
    val command = instruction.name
    val keyword =
        when (command) {
            "", "ONBUILD" -> value.uppercase() in instructions
            "FROM" -> value.equals("AS", true)
            "HEALTHCHECK" -> value.equals("CMD", true) || value.equals("NONE", true)
            else -> false
        }
    when {
        keyword -> {
            emit(TokenType.KEYWORD, start, end)
        }

        instruction.flags && value.startsWith("--") -> {
            val equals = value.indexOf('=')
            if (equals < 0) {
                emit(TokenType.PARAMETER, start, end)
            } else {
                emit(TokenType.PARAMETER, start, start + equals)
                emit(TokenType.OPERATOR, start + equals, start + equals + 1)
                highlightParts(equals + 1, null, escape, true, emit)
            }
        }

        else -> {
            val exec = instruction.isExecArray(this)
            highlightParts(0, instruction.quote, if (exec) '\\' else escape, !exec, emit)
        }
    }
}

private fun Word.highlightParts(
    from: Int,
    initial: Char?,
    escape: Char,
    expand: Boolean,
    emit: Emit,
) {
    var quote = initial
    var offset = from
    var part = from

    fun flush(until: Int) {
        if (part < until) {
            emit(if (quote == null) TokenType.IDENTIFIER else TokenType.STRING, start + part, start + until)
        }
        part = until
    }
    while (offset < value.length) {
        val char = value[offset]
        when {
            char == escape && quote != '\'' -> {
                offset += 2
                continue
            }

            char == quote -> {
                flush(offset + 1)
                quote = null
            }

            quote == null && (char == '"' || char == '\'') -> {
                flush(offset)
                quote = char
            }

            expand && char == '$' && quote != '\'' -> {
                val match = variable.matchAt(value, offset)
                if (match != null) {
                    flush(offset)
                    offset = match.range.last + 1
                    emit(TokenType.STRING_TEMPLATE, start + part, start + offset)
                    part = offset
                    continue
                }
            }

            quote == null && char in "[],=" -> {
                flush(offset)
                val type =
                    when (char) {
                        '[', ']' -> TokenType.BRACKET
                        '=' -> TokenType.OPERATOR
                        else -> TokenType.PUNCTUATION
                    }
                emit(type, start + offset, start + offset + 1)
                part++
            }
        }
        offset++
    }
    flush(value.length)
}

private val variable = Regex("""\$(?:[a-zA-Z_][a-zA-Z_0-9]*|\{[^{}]*})""")
