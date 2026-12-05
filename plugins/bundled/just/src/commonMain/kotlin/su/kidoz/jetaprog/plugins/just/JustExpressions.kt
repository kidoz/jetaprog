package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange

/** A function called in an expression. */
internal class JustCall(
    val name: String,
    val range: OffsetRange,
    /** How many arguments the call passes. */
    val arguments: Int,
)

/** A variable named in an expression, which is neither called nor a keyword. */
internal class JustNameReference(
    val name: String,
    val range: OffsetRange,
)

/** The variables an expression names and the functions it calls. */
internal class JustReferences {
    val variables = mutableListOf<JustNameReference>()
    val calls = mutableListOf<JustCall>()
}

/** An expression of a justfile, and the names of the parameters it may use. */
internal class JustExpressionSite(
    /** Where the expression is written. */
    val range: OffsetRange,
    val parameters: Set<String>,
)

/** Every expression of the file: values, defaults, dependency arguments, and body interpolations. */
internal fun JustSource.expressionSites(): List<JustExpressionSite> {
    val sites = mutableListOf<JustExpressionSite>()
    for (variable in justfile.variables) sites += JustExpressionSite(variable.value.range, emptySet())
    for (function in justfile.functions) sites += parameterSites(function)
    // A flag's value is `true` or `false`, which the item checks judge on their own.
    for (setting in justfile.settings) {
        if (JustSettings.find(setting.name)?.kind != JustSettingKind.FLAG) {
            setting.value?.let { sites += JustExpressionSite(it.range, emptySet()) }
        }
    }
    for (recipe in justfile.recipes) {
        // A parameter's default is evaluated before any argument is bound, so it names no parameter.
        for (parameter in recipe.parameters) {
            parameter.default?.let { sites += JustExpressionSite(it.range, emptySet()) }
        }
        sites += parameterSites(recipe)
    }
    return sites
}

/**
 * The expressions of a recipe or a function in which its parameters may be named: the body of a
 * function, and the arguments a recipe passes to its dependencies and the `{{ … }}` of its lines.
 */
internal fun JustSource.parameterSites(owner: JustItem): List<JustExpressionSite> {
    val text = justfile.content
    val parameters =
        when (owner) {
            is JustRecipe -> owner.parameters
            is JustFunction -> owner.parameters
            else -> return emptyList()
        }.map { it.name }.toSet()
    val sites = mutableListOf<JustExpressionSite>()
    if (owner is JustFunction) sites += JustExpressionSite(owner.value.range, parameters)
    if (owner is JustRecipe) {
        for (dependency in owner.dependencies) {
            for (argument in dependency.arguments) sites += JustExpressionSite(argument.range, parameters)
        }
        // The lines of the body interpolate `{{ … }}`, which may name the parameters.
        var lineStart = owner.body.startOffset
        while (lineStart < owner.body.endOffset) {
            val lineEnd = lineEndIn(text, lineStart, owner.body.endOffset)
            for (interpolation in interpolations(text, lineStart, lineEnd)) {
                sites += JustExpressionSite(interpolation, parameters)
            }
            lineStart = lineEnd + 1
        }
    }
    return sites
}

/** A `::`-separated path written in a file, as a dependency's `foo::bar` or an alias target. */
internal class JustPathUse(
    /** The names of the path, in order. */
    val names: List<String>,
    /** Where each name is written. */
    val ranges: List<OffsetRange>,
    /** Whether the last name may name a module, which the target of an alias may. */
    val moduleLast: Boolean,
)

/** Every `::`-separated path the file writes: what its recipes depend on, and what its aliases invoke. */
internal fun JustSource.pathUses(): List<JustPathUse> {
    val text = justfile.content
    val uses = mutableListOf<JustPathUse>()

    fun use(
        range: OffsetRange,
        moduleLast: Boolean,
    ) {
        val tokens = JustScanner.scan(text, range.startOffset, range.endOffset).filter { it.isIdentifier }
        uses += JustPathUse(tokens.map { it.text }, tokens.map { it.range }, moduleLast)
    }
    for (recipe in justfile.recipes) {
        for (dependency in recipe.dependencies) use(dependency.range, moduleLast = false)
    }
    for (alias in justfile.aliases) use(alias.targetRange, moduleLast = true)
    return uses
}

/** End of the line that starts at [offset], but no further than [limit]. */
internal fun lineEndIn(
    text: String,
    offset: Int,
    limit: Int,
): Int {
    val newline = text.indexOf('\n', offset)
    return if (newline < 0 || newline > limit) limit else newline
}

/** The words of expressions that are not names. */
private val EXPRESSION_KEYWORDS: Set<String> = setOf("if", "else", "true", "false")

/** Finds the variables and functions that the expression written in [range] of [source] uses. */
internal fun references(
    source: String,
    range: OffsetRange,
): JustReferences {
    val references = JustReferences()
    collect(source, range.startOffset, range.endOffset, references)
    return references
}

/**
 * Collects the references in the expression between [start] and [end].
 *
 * A name is a call when `(` follows it, a string prefix when a string literal does, as the `x`
 * of `x'…'`, and a variable otherwise. The interpolations of a format string, `f"…{{ x }}…"`,
 * are expressions of their own.
 */
private fun collect(
    source: String,
    start: Int,
    end: Int,
    references: JustReferences,
) {
    val tokens = JustScanner.scan(source, start, end)
    for ((index, token) in tokens.withIndex()) {
        if (token.isString) {
            val prefix = tokens.getOrNull(index - 1)
            if (prefix?.text == "f" && prefix.end == token.start) {
                for (interpolation in interpolations(source, token.start + 1, token.end - 1)) {
                    collect(source, interpolation.startOffset, interpolation.endOffset, references)
                }
            }
            continue
        }
        if (!token.isIdentifier || token.text in EXPRESSION_KEYWORDS) continue
        val next = tokens.getOrNull(index + 1)
        when {
            next?.isString == true && next.start == token.end -> Unit
            next?.text == "(" -> references.calls += JustCall(token.text, token.range, argumentCount(tokens, index + 1))
            else -> references.variables += JustNameReference(token.text, token.range)
        }
    }
}

/** How many arguments the call whose parenthesis is the token at [open] passes. */
private fun argumentCount(
    tokens: List<JustToken>,
    open: Int,
): Int {
    var depth = 1
    var commas = 0
    for (index in open + 1 until tokens.size) {
        when (tokens[index].text) {
            "(", "[", "{" -> {
                depth++
            }

            ")", "]", "}" -> {
                if (--depth == 0) {
                    return if (index == open + 1) 0 else commas + 1
                }
            }

            "," -> {
                if (depth == 1) commas++
            }
        }
    }
    // A call left open while typing has all the arguments written so far.
    return commas + 1
}

/** The expressions inside the complete `{{ … }}` interpolations between [start] and [end]. */
internal fun interpolations(
    source: String,
    start: Int,
    end: Int,
): List<OffsetRange> {
    val ranges = mutableListOf<OffsetRange>()
    var index = start
    while (index < end) {
        when {
            // `{{{{` writes a literal `{{`.
            source.startsWith("{{{{", index) -> {
                index += 4
            }

            source.startsWith("{{", index) -> {
                val close = interpolationEnd(source, index + 2, end)
                // What follows an interpolation left open is not an expression.
                if (close == end) return ranges
                ranges += OffsetRange(index + 2, close)
                index = close + 2
            }

            else -> {
                index++
            }
        }
    }
    return ranges
}

/** Where the interpolation that begins at [start] closes, past the strings inside it. */
private fun interpolationEnd(
    source: String,
    start: Int,
    end: Int,
): Int {
    var index = start
    while (index < end) {
        val quote = source[index]
        if (quote == '\'' || quote == '"' || quote == '`') {
            index = JustScanner.stringEnd(source, index).coerceAtMost(end)
        } else if (source.startsWith("}}", index)) {
            return index
        } else {
            index++
        }
    }
    return end
}
