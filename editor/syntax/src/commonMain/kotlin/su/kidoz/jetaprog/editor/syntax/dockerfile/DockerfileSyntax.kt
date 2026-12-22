package su.kidoz.jetaprog.editor.syntax.dockerfile

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.syntax.json.JsonScanner
import su.kidoz.jetaprog.editor.syntax.json.JsonSyntax

/** A Dockerfile error with a zero-based, end-exclusive range in the original document. */
public data class DockerfileSyntaxError(
    val message: String,
    val range: TextRange,
)

/** Static checks for the standard Dockerfile frontend, using only the document buffer. */
public object DockerfileSyntax {
    /** Returns syntax errors in source order without resolving images, files or build arguments. */
    public fun validate(lines: List<String>): List<DockerfileSyntaxError> = Inspection().check(lines)
}

private class Inspection {
    private val errors = mutableListOf<DockerfileSyntaxError>()
    private val directives = mutableSetOf<String>()
    private val openings = ArrayDeque<TextRange>()
    private var stage = false
    private var statement = Statement()

    fun check(lines: List<String>): List<DockerfileSyntaxError> {
        var state = DockerfileState()
        for ((index, source) in lines.withIndex()) {
            val line = DockerLine(source, state)
            val next = line.scan()
            val directive = line.directive
            if (directive != null && !checkDirective(index, directive)) return emptyList()
            if (next.bodies.size < state.bodies.size) openings.removeFirst()
            for (opening in line.openings) openings.addLast(range(index, opening))
            line.instructionEnd?.let { end ->
                statement.append(index, line.text, end)
                if (next.continuation == null) finish(next.escape)
            }
            state = next
        }
        if (state.continuation != null) finish(state.escape)
        openings.firstOrNull()?.let { errors.add(DockerfileSyntaxError("Unterminated here-document", it)) }
        return errors.sortedBy { it.range.start.line }
    }

    private fun finish(escape: Char) {
        val content = statement.source.toString()
        val start = if (content.startsWith('\uFEFF')) 1 else 0
        val parts = words(content, start, content.length, null, escape).toList()
        if (parts.isNotEmpty()) {
            val name = parts.first().value.uppercase()
            if (name == "FROM") stage = true
            statement.check(name, parts, stage)?.let { errors.add(it) }
        }
        statement = Statement()
    }

    // A custom frontend can replace the whole grammar, including the instruction set.
    private fun checkDirective(
        index: Int,
        match: MatchResult,
    ): Boolean {
        val key = match.groupValues[1].lowercase()
        val value = match.groupValues[2]
        if (key == "syntax" && !standardFrontend.matches(value.substringBefore(' '))) return false
        if (!directives.add(key)) {
            errors.add(DockerfileSyntaxError("Duplicate $key directive", range(index, match.groups[1]!!.range)))
        } else if (key == "escape" && value !in escapes) {
            errors.add(
                DockerfileSyntaxError(
                    "Expected backslash or backtick after escape=",
                    range(index, match.groups[2]!!.range),
                ),
            )
        }
        return true
    }

    private fun range(
        index: Int,
        span: IntRange,
    ) = TextRange(TextPosition(index, span.first), TextPosition(index, span.last + 1))

    private companion object {
        val standardFrontend = Regex("""(?:docker\.io/)?docker/dockerfile(?::[^@]+)?(?:@.+)?""")
    }
}

/** Joined instruction text with a source mapping for each non-comment physical line. */
private class Statement {
    val source = StringBuilder()
    private val lines = mutableListOf<TextPosition>()

    fun append(
        index: Int,
        text: String,
        end: Int,
    ) {
        lines += TextPosition(index, source.length)
        source.append(text, 0, end)
    }

    private fun position(offset: Int): TextPosition {
        val origin = lines.last { it.column <= offset }
        return TextPosition(origin.line, offset - origin.column)
    }

    private fun error(
        message: String,
        word: Word,
    ) = error(message, word.start, word.end)

    private fun error(
        message: String,
        start: Int,
        end: Int,
    ): DockerfileSyntaxError {
        val last = position(end - 1)
        return DockerfileSyntaxError(message, TextRange(position(start), last.withColumn(last.column + 1)))
    }

    fun check(
        name: String,
        parts: List<Word>,
        stage: Boolean,
    ): DockerfileSyntaxError? {
        val keyword = parts.first()
        if (name !in instructions) return error("Unknown Dockerfile instruction $name", keyword)
        if (!stage && name != "ARG") return error("Only ARG may precede the first FROM", keyword)
        var first = 1
        while (first < parts.size && parts[first].value.startsWith("--")) {
            if (parts[first++].value == "--") break
        }
        val args = parts.subList(first, parts.size)
        if (args.isEmpty() && name !in optionalArguments) return error("$name requires an argument", parts.last())
        return when (name) {
            "FROM" -> checkFrom(args)
            "ONBUILD" -> checkTrigger(args.first())
            "HEALTHCHECK" -> checkHealth(args)
            "ARG", "ENV", "LABEL" -> checkAssignment(name, args, parts.take(first))
            in arrayCommands -> checkArray(name, args)
            else -> null
        }
    }

    private fun checkFrom(args: List<Word>): DockerfileSyntaxError? =
        when {
            args.size == 1 -> null
            !args[1].value.equals("AS", true) -> error("Expected AS after the base image", args[1])
            args.size == 2 -> error("Expected a stage name after AS", args[1])
            !stageName.matches(args[2].value) -> error("Invalid build stage name", args[2])
            args.size > 3 -> error("Unexpected argument after stage name", args[3])
            else -> null
        }

    private fun checkTrigger(trigger: Word): DockerfileSyntaxError? =
        when (val name = trigger.value.uppercase()) {
            "ONBUILD", "FROM", "MAINTAINER" -> error("$name cannot be used with ONBUILD", trigger)
            else -> null
        }

    private fun checkHealth(args: List<Word>): DockerfileSyntaxError? =
        when (args.first().value.uppercase()) {
            "NONE" -> {
                if (args.size > 1) error("HEALTHCHECK NONE takes no arguments", args[1]) else null
            }

            "CMD" -> {
                if (args.size == 1) {
                    error("Missing command after HEALTHCHECK CMD", args.first())
                } else {
                    checkArray("HEALTHCHECK", args.drop(1))
                }
            }

            else -> {
                error("Expected CMD or NONE after HEALTHCHECK", args.first())
            }
        }

    private fun checkAssignment(
        name: String,
        args: List<Word>,
        prefix: List<Word>,
    ): DockerfileSyntaxError? {
        if (prefix.any { it.value == "--unset" }) return null
        if (name != "ARG" && '=' !in args.first().value) {
            return if (args.size == 1) error("Expected a value after the $name key", args.first()) else null
        }
        for (arg in args) {
            if (arg.value.startsWith('=')) return error("Missing $name key", arg)
            if (name != "ARG" && '=' !in arg.value) return error("Expected key=value in $name", arg)
        }
        return null
    }

    private fun checkArray(
        name: String,
        args: List<Word>,
    ): DockerfileSyntaxError? {
        val first = args.firstOrNull() ?: return null
        val offset = first.start
        if (source[offset] != '[') {
            if (name == "SHELL") return error("SHELL requires a JSON string array", first)
            // The non-JSON COPY and ADD parser splits even quoted paths on whitespace.
            if (name in copyCommands && first.value.any { it.isWhitespace() }) return null
            return checkCount(name, args.size, args.last())
        }
        val json = source.substring(offset)
        val problem = JsonSyntax.validate(json)
        // Except for SHELL, syntactically invalid JSON can be shell form, e.g. RUN [ -f file ].
        if (problem != null) {
            if (name != "SHELL") return checkCount(name, args.size, args.last())
            return error(problem.message, offset + problem.range.start.column, offset + problem.range.end.column)
        }
        val scanner = JsonScanner(json)
        scanner.next()
        var count = 0
        while (scanner.next() != null) {
            when (json[scanner.start]) {
                ']' -> break
                ',' -> continue
                '"' -> count++
                else -> return error("Expected a string in $name array", offset + scanner.start, offset + scanner.end)
            }
        }
        return checkCount(name, count, args.last())
    }

    private fun checkCount(
        name: String,
        count: Int,
        last: Word,
    ): DockerfileSyntaxError? =
        when {
            name in copyCommands && count < 2 -> error("$name requires a source and destination", last)
            count == 0 && name !in optionalArguments -> error("$name requires a nonempty string array", last)
            else -> null
        }

    private companion object {
        val stageName = Regex("[a-zA-Z][a-zA-Z0-9._-]*")
        val copyCommands = setOf("COPY", "ADD")
        val optionalArguments = setOf("CMD", "ENTRYPOINT", "RUN")
        val arrayCommands = copyCommands + optionalArguments + setOf("SHELL", "VOLUME")
    }
}
