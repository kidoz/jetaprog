package su.kidoz.jetaprog.plugins.just

import su.kidoz.jetaprog.common.text.OffsetRange

/**
 * Reads the top-level items of a justfile, following the item grammar of `just` itself.
 *
 * A line that is not understood is skipped instead of reported, so a file can be indexed while it
 * is still being typed. Recipe lines are not parsed: they are shell text, which `just` only
 * interpolates.
 */
public object JustfileParser {
    /** Parses [content]. */
    public fun parse(content: String): Justfile = JustParsing(content).parse()
}

/** What the first tokens of a line introduce. */
private enum class JustLineKind {
    ALIAS,
    ASSIGNMENT,
    IMPORT,
    MODULE,
    SETTING,
    FUNCTION,
    RECIPE,

    /** `unexport NAME`, which removes an imported variable and adds nothing to the file. */
    UNEXPORT,
}

/** Reads the items of one file, line by line. */
private class JustParsing(
    private val text: String,
) {
    private val items = mutableListOf<JustItem>()

    /** Attributes read above the item that comes next. */
    private val attributes = mutableListOf<JustAttribute>()

    /** Attributes that no item follows. */
    private val danglingAttributes = mutableListOf<JustAttribute>()

    /** Comment written on the line above the next item, without a blank line in between. */
    private var pendingDoc: String? = null

    fun parse(): Justfile {
        var offset = 0
        while (offset < text.length) {
            val lineEnd = lineBreakAt(offset)
            val first = firstNonBlank(offset, lineEnd)
            when {
                // A blank line, or an indented line outside any recipe, belongs to no item.
                first == lineEnd || first > offset -> {
                    dropAttributes()
                    pendingDoc = null
                    offset = lineEnd + 1
                }

                text[first] == '#' -> {
                    pendingDoc = commentText(first, lineEnd)
                    offset = lineEnd + 1
                }

                text[first] == '[' -> {
                    offset = parseAttributes(first) + 1
                }

                else -> {
                    offset = parseItem(first)
                }
            }
        }
        return Justfile(text, items, danglingAttributes + attributes)
    }

    /** The comment on the line ending at [lineEnd], unless it is the shebang-like first line. */
    private fun commentText(
        start: Int,
        lineEnd: Int,
    ): String? {
        val firstLine = start == 0 && items.isEmpty() && attributes.isEmpty()
        if (firstLine && text.startsWith("#!", start)) return null
        return text.substring(start + 1, lineEnd).trim().ifEmpty { null }
    }

    /** Reads the attribute lines that begin at [start]; returns where the last of them ends. */
    private fun parseAttributes(start: Int): Int {
        val end = JustScanner.statementEnd(text, start)
        val tokens = JustTokens(text, JustScanner.scan(text, start, end), end)
        while (tokens.accept("[") != null) {
            do {
                parseAttribute(tokens)?.let(attributes::add)
            } while (tokens.accept(",") != null)
            tokens.accept("]")
        }
        return end
    }

    private fun parseAttribute(tokens: JustTokens): JustAttribute? {
        val name =
            tokens.identifier() ?: run {
                tokens.next()
                return null
            }
        val arguments = mutableListOf<JustExpression>()
        val keys = mutableListOf<JustKeyArgument>()
        if (tokens.accept(":") != null) {
            arguments += tokens.expression()
        } else if (tokens.accept("(") != null) {
            if (tokens.accept(")") == null) {
                do {
                    parseAttributeArgument(tokens, name.text, arguments, keys)
                } while (tokens.accept(",") != null)
                tokens.accept(")")
            }
        }
        return JustAttribute(name.text, name.range, arguments, keys)
    }

    /**
     * One argument of an attribute: a keyword argument while the attribute takes them and one is
     * written, and a positional argument otherwise.
     */
    private fun parseAttributeArgument(
        tokens: JustTokens,
        name: String,
        arguments: MutableList<JustExpression>,
        keys: MutableList<JustKeyArgument>,
    ) {
        val next = tokens.peek() ?: return
        val takesKeys =
            JustAttributes
                .find(name)
                ?.keys
                ?.orEmpty()
                ?.isNotEmpty() == true
        if (takesKeys && next.isIdentifier && !tokens.hasStringPrefix()) {
            tokens.next()
            val value = if (tokens.accept("=") != null) tokens.expression() else null
            keys += JustKeyArgument(next.text, next.range, value)
        } else {
            arguments += tokens.expression()
        }
    }

    /** Reads the item that begins at [start]; returns where it ends. */
    private fun parseItem(start: Int): Int {
        val end = JustScanner.statementEnd(text, start)
        val tokens = JustTokens(text, JustScanner.scan(text, start, end), end)
        val first = tokens.peek() ?: return end + 1
        if (!first.isIdentifier) {
            // `@recipe:` runs without echoing its lines.
            return if (first.text == "@" && tokens.next() != null) {
                parseRecipe(tokens, start, end, quiet = true)
            } else {
                skipLine(end)
            }
        }
        return when (lineKind(tokens)) {
            JustLineKind.ALIAS -> parseAlias(tokens, start, end)
            JustLineKind.ASSIGNMENT -> parseVariable(tokens, start, end)
            JustLineKind.IMPORT -> parseImport(tokens, start, end)
            JustLineKind.MODULE -> parseModule(tokens, start, end)
            JustLineKind.SETTING -> parseSetting(tokens, start, end)
            JustLineKind.FUNCTION -> parseFunction(tokens, start, end)
            JustLineKind.RECIPE -> parseRecipe(tokens, start, end, quiet = false)
            JustLineKind.UNEXPORT -> skipLine(end)
        }
    }

    /** What the line introduces, decided from its first tokens the way `just` decides it. */
    private fun lineKind(tokens: JustTokens): JustLineKind {
        // A keyword only introduces its item when what follows completes one. It is a recipe
        // name otherwise, as the `set` of `set foo:` is.
        val keyword = tokens.peekText()
        // `name :=` follows the keyword, as in `export name := "value"`.
        val namesAssignment = tokens.isIdentifierAt(1) && tokens.isAt(":=", 2)
        // Nothing follows the name, as in `mod tools` or `set quiet`.
        val endsWithName = tokens.remaining == 2 && tokens.isIdentifierAt(1)
        // A string follows the keyword, as in `import 'common.just'`, or a name, as in `mod tools 'tools.just'`.
        val namesString = tokens.isStringAt(1) || (tokens.isIdentifierAt(1) && tokens.isStringAt(2))
        // A word may stand between the name and the string, as in `mod deploy Run it 'deploy.just'`.
        val wordThenString = tokens.isIdentifierAt(1) && tokens.isIdentifierAt(2) && tokens.isStringAt(3)
        return when {
            keyword == "alias" && namesAssignment -> JustLineKind.ALIAS

            (keyword == "eager" || keyword == "export") && namesAssignment -> JustLineKind.ASSIGNMENT

            keyword == "unexport" && endsWithName -> JustLineKind.UNEXPORT

            keyword == "import" && (tokens.isAt("?", 1) || namesString) -> JustLineKind.IMPORT

            keyword == "mod" && (
                tokens.isAt(
                    "?",
                    1,
                ) || endsWithName || namesString || wordThenString
            ) -> JustLineKind.MODULE

            keyword == "set" && (endsWithName || namesAssignment) -> JustLineKind.SETTING

            tokens.isAt("(", 1) -> JustLineKind.FUNCTION

            tokens.isAt(":=", 1) -> JustLineKind.ASSIGNMENT

            else -> JustLineKind.RECIPE
        }
    }

    private fun parseRecipe(
        tokens: JustTokens,
        start: Int,
        end: Int,
        quiet: Boolean,
    ): Int {
        val name = tokens.identifier() ?: return skipLine(end)
        val private = isPrivate(name.text)
        val doc = takeDoc()
        val parameters = mutableListOf<JustParameter>()
        while (true) {
            val next = tokens.peek() ?: break
            // `+name` and `*name` take a varying number of arguments.
            val kind =
                when (next.text) {
                    "+" -> JustParameterKind.ONE_OR_MORE
                    "*" -> JustParameterKind.ZERO_OR_MORE
                    else -> JustParameterKind.SINGLE
                }
            if (kind != JustParameterKind.SINGLE) tokens.next()
            parameters += parseParameter(tokens, kind) ?: break
        }
        tokens.accept(":")
        val bodyStart = (end + 1).coerceAtMost(text.length)
        val bodyEnd = bodyEnd(end)
        val firstLineEnd = lineBreakAt(bodyStart).coerceAtLeast(bodyStart)
        items +=
            JustRecipe(
                offset = start,
                endOffset = bodyEnd,
                attributes = takeAttributes(),
                name = name.text,
                nameRange = name.range,
                quiet = quiet,
                doc = doc,
                private = private,
                parameters = parameters,
                dependencies = parseDependencies(tokens),
                shebang = text.substring(bodyStart, firstLineEnd).trimStart().startsWith("#!"),
                body = OffsetRange(bodyStart, bodyEnd),
            )
        return bodyEnd
    }

    private fun parseParameter(
        tokens: JustTokens,
        kind: JustParameterKind,
    ): JustParameter? {
        if (kind == JustParameterKind.SINGLE && !tokens.isIdentifierAt(0) && !tokens.isAt("$")) return null
        val export = tokens.accept("$") != null
        val name = tokens.identifier() ?: return null
        // A default is a single value: a literal, a name, a call, or a bracketed expression.
        val default = if (tokens.accept("=") != null) tokens.value() else null
        return JustParameter(name.text, name.range, kind, export, default)
    }

    private fun parseDependencies(tokens: JustTokens): List<JustDependency> {
        val dependencies = mutableListOf<JustDependency>()
        var subsequent = false
        while (true) {
            val next = tokens.peek() ?: break
            val dependency =
                when {
                    next.isIdentifier -> tokens.namepath()?.let { dependency(it, subsequent) }
                    next.text == "(" || next.text == "*" -> parseArgumentDependency(tokens, subsequent)
                    else -> null
                }
            if (dependency == null) break
            dependencies += dependency
            // `b: a && c` runs `c` after `b` instead of before it.
            if (!subsequent && tokens.accept("&&") != null) subsequent = true
        }
        return dependencies
    }

    /** A dependency with arguments, as `(build "main")`, or `*(build *args)` with `set lists`. */
    private fun parseArgumentDependency(
        tokens: JustTokens,
        subsequent: Boolean,
    ): JustDependency? {
        tokens.accept("*")
        if (tokens.accept("(") == null) return null
        val path = tokens.namepath() ?: return null
        val arguments = mutableListOf<JustExpression>()
        while (tokens.accept(")") == null) {
            tokens.accept("*")
            arguments += tokens.argument() ?: break
        }
        return dependency(path, subsequent, arguments)
    }

    private fun parseVariable(
        tokens: JustTokens,
        start: Int,
        end: Int,
    ): Int {
        val export = tokens.accept("export") != null
        val eager = tokens.accept("eager") != null
        val name = tokens.identifier() ?: return skipLine(end)
        tokens.accept(":=")
        val private = isPrivate(name.text)
        items +=
            JustVariable(
                offset = start,
                endOffset = after(end),
                attributes = takeAttributes(),
                name = name.text,
                nameRange = name.range,
                export = export,
                eager = eager,
                private = private,
                value = tokens.rest(),
            )
        return end + 1
    }

    private fun parseAlias(
        tokens: JustTokens,
        start: Int,
        end: Int,
    ): Int {
        tokens.next()
        val name = tokens.identifier() ?: return skipLine(end)
        tokens.accept(":=")
        val target = tokens.namepath() ?: return skipLine(end)
        val private = isPrivate(name.text)
        items +=
            JustAlias(
                offset = start,
                endOffset = after(end),
                attributes = takeAttributes(),
                name = name.text,
                nameRange = name.range,
                target = target.path,
                targetRange = target.range,
                private = private,
            )
        return end + 1
    }

    private fun parseImport(
        tokens: JustTokens,
        start: Int,
        end: Int,
    ): Int {
        tokens.next()
        val optional = tokens.accept("?") != null
        val path = tokens.string() ?: return skipLine(end)
        items +=
            JustImport(
                offset = start,
                endOffset = after(end),
                attributes = takeAttributes(),
                path = path.value,
                pathRange = path.range,
                optional = optional,
            )
        return end + 1
    }

    private fun parseModule(
        tokens: JustTokens,
        start: Int,
        end: Int,
    ): Int {
        tokens.next()
        val optional = tokens.accept("?") != null
        val name = tokens.identifier() ?: return skipLine(end)
        // The module's file is found by the name alone unless a path is written.
        val path = tokens.string()
        val private = isPrivate(name.text)
        val doc = takeDoc()
        items +=
            JustModule(
                offset = start,
                endOffset = after(end),
                attributes = takeAttributes(),
                name = name.text,
                nameRange = name.range,
                path = path?.value,
                pathRange = path?.range,
                optional = optional,
                doc = doc,
                private = private,
            )
        return end + 1
    }

    private fun parseSetting(
        tokens: JustTokens,
        start: Int,
        end: Int,
    ): Int {
        tokens.next()
        val name = tokens.identifier() ?: return skipLine(end)
        val value = if (tokens.accept(":=") != null) tokens.rest() else null
        items +=
            JustSetting(
                offset = start,
                endOffset = after(end),
                attributes = takeAttributes(),
                name = name.text,
                nameRange = name.range,
                value = value,
            )
        return end + 1
    }

    /** `name(parameter, …) := body`, which needs `set unstable`. */
    private fun parseFunction(
        tokens: JustTokens,
        start: Int,
        end: Int,
    ): Int {
        val name = tokens.identifier() ?: return skipLine(end)
        if (tokens.accept("(") == null) return skipLine(end)
        val parameters = mutableListOf<JustParameter>()
        while (tokens.accept(")") == null) {
            val parameter = tokens.identifier() ?: break
            parameters += JustParameter(parameter.text, parameter.range, JustParameterKind.SINGLE)
            tokens.accept(",")
        }
        tokens.accept(":=")
        items +=
            JustFunction(
                offset = start,
                endOffset = after(end),
                attributes = takeAttributes(),
                name = name.text,
                nameRange = name.range,
                parameters = parameters,
                value = tokens.rest(),
            )
        return end + 1
    }

    private fun dependency(
        path: JustNamePath,
        subsequent: Boolean,
        arguments: List<JustExpression> = emptyList(),
    ): JustDependency = JustDependency(path.path, path.range, path.nameRange, arguments, subsequent)

    /** Offset just past the line break that ends a statement at [end], or the end of the file. */
    private fun after(end: Int): Int = (end + 1).coerceAtMost(text.length)

    /** Leaves a line that is no item behind, along with the comments and attributes above it. */
    private fun skipLine(end: Int): Int {
        attributes.clear()
        pendingDoc = null
        return end + 1
    }

    /** Keeps the attributes no item follows, so they can be reported, and clears the pending ones. */
    private fun dropAttributes() {
        danglingAttributes += attributes
        attributes.clear()
    }

    /** Hands the pending attributes to the item being built. */
    private fun takeAttributes(): List<JustAttribute> {
        val taken = attributes.toList()
        attributes.clear()
        pendingDoc = null
        return taken
    }

    /** The item's documentation: `[doc(…)]` replaces the comment, and `[doc]` alone removes it. */
    private fun takeDoc(): String? {
        val doc = attributes.firstOrNull { it.name == JustAttributes.DOC } ?: return pendingDoc
        return doc.argument?.value
    }

    /** Whether `just --list` hides an item named [name]: its name starts with `_`, or it has `[private]`. */
    private fun isPrivate(name: String): Boolean =
        name.startsWith("_") || attributes.any { it.name == JustAttributes.PRIVATE }

    /**
     * End of the recipe body that follows a header line ending at [headerEnd]: through the blank
     * and indented lines below it, up to the next line that starts in the first column. Blank
     * lines at the end are left out.
     */
    private fun bodyEnd(headerEnd: Int): Int {
        var offset = headerEnd + 1
        var end = after(headerEnd)
        while (offset < text.length) {
            val lineEnd = lineBreakAt(offset)
            val first = firstNonBlank(offset, lineEnd)
            // A line that starts in the first column begins the next item.
            if (first < lineEnd && first == offset) break
            // Blank lines only belong to the body when a recipe line follows them.
            if (first < lineEnd) end = after(lineEnd)
            offset = lineEnd + 1
        }
        return end
    }

    private fun lineBreakAt(offset: Int): Int = text.indexOf('\n', offset).let { if (it < 0) text.length else it }

    /** Offset of the first character that is neither blank nor a line break in `[from, to)`. */
    private fun firstNonBlank(
        from: Int,
        to: Int,
    ): Int {
        var offset = from
        while (offset < to && text[offset].isWhitespace()) offset++
        return offset
    }
}
