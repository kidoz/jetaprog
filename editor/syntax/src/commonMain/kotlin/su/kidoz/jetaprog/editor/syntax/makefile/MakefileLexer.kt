package su.kidoz.jetaprog.editor.syntax.makefile

import su.kidoz.jetaprog.editor.syntax.Lexer
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType

/** Immutable context at a physical line boundary, shared by highlighting and inspections. */
@ConsistentCopyVisibility
public data class MakefileState internal constructor(
    internal val prefix: Char? = '\t',
    internal val inRule: Boolean = false,
    internal val defines: Int = 0,
    internal val continuation: Part? = null,
    internal val delimiters: String = "",
)

internal enum class Part { HEAD, PREREQUISITES, VALUE, DIRECTIVE, RECIPE, COMMENT, BODY }

/** Line-based GNU Make highlighting. Recipe text stays opaque except for Make expansions. */
public class MakefileLexer : Lexer {
    override val languageId: String = "makefile"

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
        val line = MakeLine(text, state.makefile ?: MakefileState())
        val next =
            line.scan { type, start, end ->
                tokens.add(Token(type, startOffset + start, end - start, lineNumber))
            }
        if (line.isAssignment) {
            for ((index, token) in tokens.withIndex()) {
                if (token.start >= startOffset + line.separator) break
                if (token.type == TokenType.FUNCTION) tokens[index] = token.copy(type = TokenType.PROPERTY)
            }
        }
        return tokens to LexerState(makefile = next)
    }
}

private val assignments = listOf(":::=", "::=", ":=", "?=", "+=", "!=", "=")
private val separators = listOf("&::", "&:", "::", ":")
private val targetVariable = Regex("[a-zA-Z0-9_.-]+")
private val modifiers = setOf("override", "export", "private", "unexport")
internal val conditions = setOf("ifeq", "ifneq", "ifdef", "ifndef")
private val directives =
    conditions +
        setOf(
            "else",
            "endif",
            "include",
            "-include",
            "sinclude",
            "vpath",
            "define",
            "endef",
            "undefine",
            "load",
            "-load",
        )

/** One pass over a physical line. Only top-level separators can change the kind of statement. */
internal class MakeLine(
    source: String,
    val previous: MakefileState,
) {
    val text = source.removeSuffix("\r")
    val first = text.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) text.length else it }
    val continued = text.takeLastWhile { it == '\\' }.length % 2 != 0
    var directive = ""
    var directiveStart = first
    var comment = text.length
    var separator = -1
    private var operator = ""
    private var targetAssignment = false
    val isAssignment: Boolean get() = operator in assignments
    val hasName: Boolean get() = separator > nameStart
    val unclosedReference: Boolean get() = delimiters.isNotEmpty()
    var referenceStart = -1
    var literal = false
    private var part = previous.continuation ?: Part.HEAD
    private var pos = 0
    private val delimiters = StringBuilder(previous.delimiters)
    private var nameStart = first
    private var emit: ((TokenType, Int, Int) -> Unit)? = null

    fun scan(output: ((TokenType, Int, Int) -> Unit)? = null): MakefileState {
        emit = output
        if (previous.continuation == null) startStatement()
        while (pos < text.length) {
            when {
                part == Part.COMMENT -> {
                    take(TokenType.COMMENT_LINE, text.length)
                }

                delimiters.isNotEmpty() -> {
                    reference()
                }

                text[pos] == '$' -> {
                    expansion()
                }

                text[pos].isWhitespace() -> {
                    whitespace()
                }

                part == Part.RECIPE || part == Part.BODY -> {
                    rawText()
                }

                text[pos] == '#' -> {
                    comment = pos
                    part = Part.COMMENT
                }

                else -> {
                    makeText()
                }
            }
        }
        if (delimiters.isEmpty()) referenceStart = -1
        return nextState()
    }

    private fun startStatement() {
        val prefixed = text.isNotEmpty() && text[0] == previous.prefix
        if (previous.defines > 0) {
            part = Part.BODY
            if (prefixed || !isDefinitionBoundary()) return
        } else if (prefixed && previous.inRule) {
            take(if (text[0].isWhitespace()) TokenType.WHITESPACE else TokenType.MODIFIER, 1)
            startRecipe()
            return
        }
        if (first > 0) take(TokenType.WHITESPACE, first)
        while (pos < text.length) {
            val end = wordEnd(pos)
            val word = text.substring(pos, end)
            if (word !in directives && word !in modifiers) break
            var next = end
            while (next < text.length && text[next].isWhitespace()) next++
            if (assignments.any { text.startsWith(it, next) } || text.getOrNull(next) == ':') break
            directiveStart = pos
            directive = word
            take(TokenType.KEYWORD, end)
            if (next > end) take(TokenType.WHITESPACE, next)
            nameStart = pos
            if (word !in modifiers) {
                part = Part.DIRECTIVE
                break
            }
        }
    }

    private fun isDefinitionBoundary(): Boolean {
        var index = first
        while (index < text.length) {
            val end = wordEnd(index)
            val word = text.substring(index, end)
            if (word !in modifiers) return word == "define" || word == "endef"
            index = end
            while (index < text.length && text[index].isWhitespace()) index++
        }
        return false
    }

    private fun wordEnd(start: Int): Int {
        var end = start
        while (end < text.length && !text[end].isWhitespace() && text[end] != '#') end++
        return end
    }

    private fun nextState(): MakefileState {
        val inRule =
            when {
                separator >= 0 -> operator in separators && !targetAssignment
                directive == "define" || directive in modifiers -> false
                else -> previous.inRule
            }
        val depth =
            when (directive) {
                "define" -> previous.defines + 1
                "endef" -> (previous.defines - 1).coerceAtLeast(0)
                else -> previous.defines
            }
        return MakefileState(
            prefix = recipePrefix(),
            inRule = inRule,
            defines = depth,
            continuation = if (continued) part else null,
            delimiters = if (continued) delimiters.toString() else "",
        )
    }

    // A computed prefix cannot be inferred without evaluating the file.
    private fun recipePrefix(): Char? {
        if (!isAssignment || text.substring(nameStart, separator).trim() != ".RECIPEPREFIX") {
            return previous.prefix
        }
        val value = text.substring(separator + operator.length, comment).trimStart()
        return when {
            operator == "!=" || value.startsWith('$') || continued -> null
            value.isEmpty() -> '\t'
            else -> value.first()
        }
    }

    private fun symbolAt(index: Int): String? {
        val c = text[index]
        return when {
            part == Part.PREREQUISITES && c in ";|:" -> {
                c.toString()
            }

            part != Part.HEAD || c !in ":=!?+&" -> {
                null
            }

            else -> {
                assignments.firstOrNull { text.startsWith(it, index) }
                    ?: separators.firstOrNull { text.startsWith(it, index) }
            }
        }
    }

    private fun makeText() {
        val symbol = symbolAt(pos)
        if (symbol != null) {
            consumeOperator(symbol)
            return
        }
        if (text[pos] == '\\' && pos == text.lastIndex) {
            take(TokenType.OPERATOR, pos + 1)
            return
        }
        val start = pos
        while (pos < text.length) {
            val c = text[pos]
            if (c.isWhitespace() || c == '$' || c == '#' || symbolAt(pos) != null) break
            if (c == '\\') {
                if (pos == text.lastIndex) break
                if (text[pos + 1] != '$') pos++
            }
            pos++
        }
        if (part == Part.HEAD) literal = true
        val type =
            when (part) {
                Part.HEAD -> TokenType.FUNCTION
                Part.PREREQUISITES -> TokenType.IDENTIFIER
                Part.DIRECTIVE -> TokenType.PARAMETER
                else -> TokenType.STRING
            }
        emit?.invoke(type, start, pos)
    }

    private fun consumeOperator(symbol: String) {
        val header = part == Part.HEAD
        if (header) {
            separator = pos
            operator = symbol
            part = if (isAssignment) Part.VALUE else Part.PREREQUISITES
        }
        take(TokenType.OPERATOR, pos + symbol.length)
        if (symbol == ";") startRecipe()
        if (header && part == Part.PREREQUISITES) readTargetAssignment()
    }

    // A target-specific assignment such as "debug: CFLAGS += -g" cannot introduce a recipe.
    private fun readTargetAssignment() {
        whitespace()
        while (pos < text.length) {
            val end = wordEnd(pos)
            if (text.substring(pos, end) !in modifiers) break
            take(TokenType.KEYWORD, end)
            whitespace()
        }
        val name = targetVariable.matchAt(text, pos)?.value ?: return
        var index = pos + name.length
        while (index < text.length && text[index].isWhitespace()) index++
        val assignment = assignments.firstOrNull { text.startsWith(it, index) } ?: return
        take(TokenType.PROPERTY, pos + name.length)
        whitespace()
        take(TokenType.OPERATOR, pos + assignment.length)
        targetAssignment = true
        part = Part.VALUE
    }

    private fun startRecipe() {
        part = Part.RECIPE
        whitespace()
        while (pos < text.length && text[pos] in "@-+") take(TokenType.MODIFIER, pos + 1)
    }

    private fun rawText() {
        val start = pos
        while (pos < text.length && text[pos] != '$' && !text[pos].isWhitespace()) pos++
        emit?.invoke(TokenType.STRING, start, pos)
    }

    private fun whitespace() {
        val start = pos
        while (pos < text.length && text[pos].isWhitespace()) pos++
        if (pos > start) emit?.invoke(TokenType.WHITESPACE, start, pos)
    }

    private fun expansion() {
        when (text.getOrNull(pos + 1)) {
            '(', '{' -> {
                referenceStart = pos
                delimiters.append(text[pos + 1])
                pos += 2
                reference(referenceStart)
            }

            '$' -> {
                take(TokenType.STRING_ESCAPE, pos + 2)
            }

            else -> {
                take(TokenType.PARAMETER, minOf(pos + 2, text.length))
            }
        }
    }

    // Match nested references and balanced parentheses in function arguments without recursion.
    private fun reference(start: Int = pos) {
        while (pos < text.length && delimiters.isNotEmpty()) {
            val c = text[pos++]
            val open = delimiters.last()
            when {
                c == '$' && pos < text.length && text[pos] in "({" -> delimiters.append(text[pos++])
                c == open -> delimiters.append(c)
                c == (if (open == '(') ')' else '}') -> delimiters.deleteAt(delimiters.lastIndex)
            }
        }
        emit?.invoke(TokenType.PARAMETER, start, pos)
    }

    private fun take(
        type: TokenType,
        end: Int,
    ) {
        emit?.invoke(type, pos, end)
        pos = end
    }
}
