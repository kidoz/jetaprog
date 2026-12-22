package su.kidoz.jetaprog.editor.syntax.makefile

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange

/** A Makefile syntax issue with zero-based, end-exclusive editor coordinates. */
public data class MakefileSyntaxError(
    val message: String,
    val range: TextRange,
)

/** Static checks for the current buffer, without reading includes or expanding Make functions. */
public object MakefileSyntax {
    /** Checks line structure, variable references and paired directives. */
    public fun validate(lines: List<String>): List<MakefileSyntaxError> = Inspection().check(lines)
}

private class Inspection {
    private val errors = mutableListOf<MakefileSyntaxError>()
    private val definitions = ArrayDeque<TextRange>()
    private val conditionals = ArrayDeque<Conditional>()
    private var reference: TextRange? = null

    private class Conditional(
        val opening: TextRange,
        var hasElse: Boolean = false,
    )

    fun check(lines: List<String>): List<MakefileSyntaxError> {
        var state = MakefileState()
        for ((index, source) in lines.withIndex()) {
            val line = MakeLine(source, state)
            state = line.scan()
            if (line.referenceStart >= 0) reference = range(index, line.referenceStart, 2)
            if (state.delimiters.isEmpty()) {
                if (line.unclosedReference && line.previous.defines == 0) {
                    reference?.let { report("Unterminated variable or function reference", it) }
                }
                reference = null
            }
            if (line.previous.continuation != null) continue
            when {
                line.directive.isNotEmpty() -> checkDirective(line, index)
                line.isAssignment && !line.hasName -> report("Missing variable name", range(index, line.separator))
                line.literal && line.separator < 0 && !line.continued -> missingSeparator(line, index)
            }
        }
        for (opening in definitions) report("Missing endef for define", opening)
        for (conditional in conditionals) report("Missing endif for conditional", conditional.opening)
        return errors
    }

    private fun checkDirective(
        line: MakeLine,
        index: Int,
    ) {
        val word = line.directive
        val location = range(index, line.directiveStart, word.length)
        val argument = line.text.substring(line.directiveStart + word.length, line.comment).trim()
        when (word) {
            "define" -> {
                definitions.addLast(location)
                if (argument.isEmpty()) report("Missing variable name after define", location)
            }

            "endef" -> {
                if (definitions.removeLastOrNull() == null) report("Unexpected endef without define", location)
            }

            in conditions -> {
                conditionals.addLast(Conditional(location))
                if (!line.continued) checkCondition(word, argument, location)
            }

            "else" -> {
                checkElse(argument, location, line.continued)
            }

            "endif" -> {
                if (conditionals.removeLastOrNull() == null) {
                    report("Unexpected endif without a conditional", location)
                }
            }
        }
    }

    private fun checkElse(
        argument: String,
        location: TextRange,
        continued: Boolean,
    ) {
        val conditional = conditionals.lastOrNull()
        val keyword = argument.takeWhile { !it.isWhitespace() }
        when {
            conditional == null -> report("Unexpected else without a conditional", location)
            conditional.hasElse -> report("Duplicate else in conditional", location)
            argument.isEmpty() -> conditional.hasElse = true
            keyword !in conditions -> report("Invalid else condition", location)
            !continued -> checkCondition(keyword, argument.drop(keyword.length).trimStart(), location)
        }
    }

    private fun checkCondition(
        word: String,
        argument: String,
        location: TextRange,
    ) {
        if (argument.isEmpty()) {
            report("Missing condition after $word", location)
        } else if (word == "ifeq" || word == "ifneq") {
            val pair = argument.startsWith('(') && ',' in argument && argument.endsWith(')')
            val quoted = argument.first() in "\"'" && argument.last() in "\"'"
            if (!pair && !quoted) report("Expected two arguments for $word", location)
        }
    }

    private fun missingSeparator(
        line: MakeLine,
        index: Int,
    ) {
        val prefix = line.previous.prefix ?: return
        val expected = if (prefix == '\t') "a tab" else "'$prefix'"
        when {
            line.text.startsWith(prefix) -> {
                report("Recipe without a preceding target", range(index, 0))
            }

            line.previous.inRule && line.first > 0 -> {
                report("Start the recipe with $expected instead of spaces", range(index, 0, line.first))
            }

            else -> {
                report("Missing separator in Makefile", range(index, line.first))
            }
        }
    }

    private fun report(
        message: String,
        range: TextRange,
    ) {
        errors.add(MakefileSyntaxError(message, range))
    }

    private fun range(
        line: Int,
        start: Int,
        length: Int = 1,
    ): TextRange = TextRange(TextPosition(line, start), TextPosition(line, start + length))
}
