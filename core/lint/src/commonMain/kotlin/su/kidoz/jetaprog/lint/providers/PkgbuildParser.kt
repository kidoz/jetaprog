package su.kidoz.jetaprog.lint.providers

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.LexerState
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.pkgbuild.PkgbuildFields
import su.kidoz.jetaprog.editor.syntax.pkgbuild.PkgbuildLexer

internal data class RecipeValue(
    val raw: String,
    val range: TextRange,
) {
    // Only check literal values. Quoted substitutions normally contribute one array element.
    val literal: String?
        get() =
            when {
                raw.startsWith("'") && raw.endsWith("'") -> raw.removeSurrounding("'")
                raw.any { it in "$`\\" } -> null
                else -> raw.removeSurrounding("\"")
            }

    val mayExpand: Boolean
        get() = literal == null && (!raw.startsWith('"') || "[@]" in raw || "$@" in raw)
}

internal class RecipeField(
    val name: String,
    val range: TextRange,
    val array: Boolean,
    val values: MutableList<RecipeValue>,
)

/** Read top-level declarations only. Assignments within package functions can override global metadata. */
internal class PkgbuildParser(
    private val lines: List<String>,
    private val report: (String, TextRange) -> Unit,
) {
    val fields = mutableMapOf<String, RecipeField>()
    val functions = mutableSetOf<String>()
    private val braces = ArrayDeque<Token>()
    private val statement = mutableListOf<Token>()
    private var arrayStart: Token? = null
    private var firstToken: Token? = null
    val anchor: TextRange get() = firstToken?.range ?: TextRange.Empty
    private var pendingFunction: Token? = null

    private val Token.text: String get() = lines[line].substring(start, end)
    private val Token.range: TextRange get() = TextRange(TextPosition(line, start), TextPosition(line, end))

    fun parse() {
        val lexer = PkgbuildLexer()
        var state = LexerState.Initial
        var stringStart: Token? = null
        for ((index, line) in lines.withIndex()) {
            val (tokens, next) = lexer.tokenizeLine(line, index, 0, state)
            if (next.inMultilineString && !state.inMultilineString) {
                stringStart = tokens.lastOrNull { it.type == TokenType.STRING } ?: tokens.lastOrNull()
            }
            state = next
            val continuation = tokens.lastOrNull()?.text == "\\"
            for (token in tokens) {
                if (token.type == TokenType.COMMENT_LINE || token.text == "\\") continue
                if (firstToken == null) firstToken = token
                accept(token)
            }
            if (arrayStart == null && !state.inMultilineString && !continuation) finishStatement()
        }
        if (state.inMultilineString) {
            report(
                "Unterminated quoted string or here-document",
                stringStart?.range ?: TextRange.Empty,
            )
        }
        arrayStart?.let { report("Missing ')' to close the array", it.range) }
        braces.lastOrNull()?.let { report("Missing '}' to close the function body", it.range) }
        pendingFunction?.let { report("Missing body for ${it.text}()", it.range) }
    }

    private fun accept(token: Token) {
        // A following function's parentheses cannot close an unfinished metadata array.
        val openArray = arrayStart
        if (openArray != null && token.type == TokenType.FUNCTION) {
            report("Missing ')' to close the array", openArray.range)
            arrayStart = null
            statement.clear()
        }
        if (token.type == TokenType.BRACKET && token.text == "{") {
            if (braces.isEmpty()) {
                finishStatement()
                pendingFunction = null
            }
            braces.addLast(token)
        } else if (token.type == TokenType.BRACKET && token.text == "}") {
            if (braces.removeLastOrNull() == null) report("Unexpected '}'", token.range)
        } else if (braces.isEmpty()) {
            if (token.type == TokenType.PUNCTUATION) {
                finishStatement()
                return
            }
            if (token.type == TokenType.BRACKET) {
                if (token.text == "(" && statement.lastOrNull()?.text in listOf("=", "+=")) arrayStart = token
                if (token.text == ")") arrayStart = null
            }
            statement.add(token)
        }
    }

    private fun finishStatement() {
        if (statement.isEmpty()) return
        val first = statement.first()
        val function = if (first.text == "function") statement.getOrNull(1) else first
        if (function?.type == TokenType.FUNCTION) {
            functions.add(function.text)
            pendingFunction = function
        } else if (PkgbuildFields.base(first.text) != null && statement.getOrNull(1)?.text in listOf("=", "+=")) {
            assignment(first, statement[1])
        }
        statement.clear()
    }

    private fun assignment(
        key: Token,
        operator: Token,
    ) {
        val name = key.text
        val first = statement.getOrNull(2)
        if (key.end != operator.start || (first != null && operator.end != first.start && first.line == key.line)) {
            report("Remove whitespace around '${operator.text}' in the $name assignment", key.range)
        }
        val array = first?.text == "("
        val end = if (array && statement.last().text == ")") statement.lastIndex else statement.size
        val values = mutableListOf<RecipeValue>()
        var i = if (array) 3 else 2
        while (i < end) {
            val start = statement[i++]
            var last = start
            while (i < end && statement[i].line == last.line && statement[i].start == last.end) {
                last = statement[i++]
            }
            val range = TextRange(start.range.start, last.range.end)
            values.add(RecipeValue(lines[start.line].substring(start.start, last.end), range))
        }
        if (!array && values.size > 1 && values[0].range.end.line == values[1].range.start.line) {
            report("Quote the value of $name if it contains spaces", values[1].range)
        }
        val previous = fields[name]
        if (operator.text == "+=" && previous != null && previous.array && array) {
            previous.values.addAll(values)
        } else {
            fields[name] = RecipeField(name, key.range, array, values)
        }
    }
}
