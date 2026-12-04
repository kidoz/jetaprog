package su.kidoz.jetaprog.common.completion

/**
 * Reads type names out of what language servers report: completion `detail` strings,
 * signature-help parameter labels, and hover text.
 *
 * Servers spell these differently per language (`fn len() -> usize`, `func(x int) string`,
 * `(x: number) => boolean`, `int (int x)`), so every reader is tolerant and answers null
 * whenever the text does not match a shape it recognises. A null is always safe: callers
 * then leave the completion list unfiltered rather than filter it wrongly.
 */
public object CompletionTypeExtractor {
    private val MODIFIER_PREFIXES =
        listOf(
            "public ",
            "private ",
            "protected ",
            "internal ",
            "static ",
            "final ",
            "const ",
            "constexpr ",
            "readonly ",
            "volatile ",
            "mutable ",
            "vararg ",
            "override ",
            "abstract ",
            "open ",
            "suspend ",
            "inline ",
            "lateinit ",
            "extern ",
            "pub ",
            "mut ",
            "ref ",
            "out ",
            "in ",
        )

    private val TYPE_TOKEN_PATTERN =
        Regex("""^[A-Za-z_][\w.:$]*(?:\s*<[^<>]*(?:<[^<>]*>[^<>]*)*>)?(?:\s*\[\s*])*(\?)?$""")

    /** One type in `Type name` form: qualified, generic or decorated with pointers. */
    private val PREFIXED_TYPE_PATTERN =
        Regex(
            """(?:unsigned\s+|signed\s+|long\s+|short\s+|const\s+)*[A-Za-z_][\w.:$]*""" +
                """(?:\s*<[^()=;{}]*>)?(?:\s*\[\s*])*(?:\s*[*&]+)?(?:\s+const)?""",
        )

    /** Go reports the name before the type: `var count int`, `field count int`. */
    private val GO_DECLARATION = Regex("""(?:^|\s)(?:var|const|field|param|local|global)\s+(\w+)\s+([^,)=]+)$""")

    /** Words that announce a value rather than name a type. */
    private val NON_TYPE_TOKENS =
        setOf(
            "auto",
            "var",
            "val",
            "let",
            "const",
            "fun",
            "fn",
            "func",
            "def",
            "class",
            "interface",
            "object",
            "enum",
            "struct",
            "package",
            "import",
            "return",
            "decltype",
            "void",
            "mut",
            "field",
            "param",
            "property",
            "local",
            "global",
            "self",
            "this",
        )

    /** Lower-case type names, which tell a Go `count int` apart from an untyped `a`. */
    private val LOWER_CASE_TYPES =
        setOf(
            "int",
            "long",
            "short",
            "byte",
            "float",
            "double",
            "bool",
            "boolean",
            "char",
            "str",
            "string",
            "number",
            "usize",
            "isize",
            "i8",
            "i16",
            "i32",
            "i64",
            "i128",
            "u8",
            "u16",
            "u32",
            "u64",
            "u128",
            "f32",
            "f64",
            "error",
        )

    /**
     * The type a completion would contribute, read from the item's `detail`.
     *
     * @return The type name, or null when [detail] is absent or is not a type the reader
     *   recognises.
     */
    public fun extractFromDetail(detail: String?): String? = detail?.let(::parseTypeExpression)

    /**
     * The type of a parameter, read from its signature-help label
     * (for example `count: Int = 0`, `const char *name`, `ctx context.Context`).
     */
    public fun extractParameterType(parameterLabel: String): String? {
        val withoutDefault = splitTopLevel(parameterLabel, '=').first().trim()
        if (withoutDefault.isEmpty()) return null

        val cleaned = stripLeadingModifiers(withoutDefault)
        // Colon-style parameter: `name: Type` (Kotlin, TypeScript, Rust, Python, Swift)
        val colonIdx = indexOfTopLevel(cleaned, ':')
        if (colonIdx > 0 && !isDoubleColonAt(cleaned, colonIdx)) {
            return normalizeTypeToken(typeTextAfter(cleaned, colonIdx + 1))
        }

        // Ellipsis of Java varargs (`String... args`)
        val stripped = cleaned.replace("...", "").trim()
        val tokens = splitByTopLevelWhitespace(stripped)
        return when {
            tokens.isEmpty() -> null
            tokens.size == 1 -> bareParameterToken(tokens[0])
            else -> extractMultiTokenParameterType(tokens)
        }
    }

    /**
     * The type of [symbolName], read from hover text.
     *
     * Hover shows a declaration, and declarations read differently per language: the
     * type follows the name (`val count: Int`, `let n: usize`, `count: number`), precedes
     * it (`int count`, `private final String title`), or follows it keyword-style in Go
     * (`var count int`). The name anchors all three, so a signature line such as
     * `fun render(title: String): Int` yields `String` for `title` rather than the
     * function's return type.
     *
     * @return The type name, or null when the hover does not declare a type for the symbol.
     */
    public fun extractFromHover(
        hoverText: String,
        symbolName: String,
    ): String? {
        val (rawLine, fromCodeBlock) = firstCodeLine(hoverText) ?: return null
        return readDeclaredType(stripLeadingAnnotationsAndParens(rawLine), symbolName, allowPrefixed = fromCodeBlock)
    }

    /**
     * The type [symbolName] is declared with on [declarationLine], a line of source,
     * such as the line go-to-definition lands on.
     *
     * @return The type name, or null when the line declares no type for the symbol.
     */
    public fun extractFromDeclaration(
        declarationLine: String,
        symbolName: String,
    ): String? = readDeclaredType(declarationLine.trim(), symbolName, allowPrefixed = true)

    private fun readDeclaredType(
        line: String,
        symbolName: String,
        allowPrefixed: Boolean,
    ): String? {
        val name = symbolName.trim()
        if (name.isEmpty() || !name.all { it.isLetterOrDigit() || it == '_' } || line.isEmpty()) return null

        colonTypedName(line, name)?.let { return it }
        goTypedName(line, name)?.let { return it }
        // `Type name` needs a code block: in prose, the last word is just the last word.
        return if (allowPrefixed) prefixedTypeName(line, name) else null
    }

    private fun parseTypeExpression(raw: String): String? {
        val firstLine =
            raw
                .lineSequence()
                .firstOrNull()
                ?.trim()
                .orEmpty()
        if (firstLine.isEmpty()) return null

        val cleaned = stripLeadingAnnotationsAndParens(firstLine)
        if (cleaned.isEmpty()) return null

        // Arrow return type: `fn len(&self) -> usize`, `(x: number) => boolean`
        extractAfterTopLevelArrow(cleaned)?.let { return normalizeTypeToken(it) }

        // Function with trailing colon return type: `substring(start: number): string`
        extractColonReturnAfterParens(cleaned)?.let { return normalizeTypeToken(it) }

        // Go function signature: `func(x int) string`
        extractGoFuncReturn(cleaned)?.let { return normalizeTypeToken(it) }

        // Property colon notation: `val name: String?`, `(property) User.name: string`
        val colonIdx = indexOfTopLevel(cleaned, ':')
        if (colonIdx > 0 && !isDoubleColonAt(cleaned, colonIdx)) {
            normalizeTypeToken(typeTextAfter(cleaned, colonIdx + 1))?.let { return it }
        }

        // C/C++/Java function signature: `int (int x)` or `boolean equals(Object o)`
        val parenIdx = indexOfTopLevel(cleaned, '(')
        if (parenIdx > 0) {
            val beforeParen = stripLeadingModifiers(cleaned.substring(0, parenIdx).trim())
            val tokens = splitByTopLevelWhitespace(beforeParen)
            if (tokens.size == 1) {
                return normalizeTypeToken(tokens[0])
            }
            if (tokens.size >= 2) {
                // `boolean equals` -> the return type is everything before the method name
                return normalizeTypeToken(tokens.dropLast(1).joinToString(" "))
            }
        }

        return normalizeTypeToken(cleaned)
    }

    /** A single unqualified token is a type only when it does not look like a plain name. */
    private fun bareParameterToken(token: String): String? {
        val typeLike =
            token.contains('.') ||
                token.first().isUpperCase() ||
                token.trimEnd('?', ']', '[') in LOWER_CASE_TYPES
        return if (typeLike) normalizeTypeToken(token) else null
    }

    private fun extractMultiTokenParameterType(tokens: List<String>): String? {
        // In C/C++/Java the type precedes the name (`const std::string &name`, `List<String> items`);
        // in Go it follows it (`ctx context.Context`, `count int`).
        val leadingCandidate = normalizeTypeToken(tokens.dropLast(1).joinToString(" "))
        val trailingCandidate = normalizeTypeToken(tokens.last())
        return when {
            leadingCandidate != null && looksLikeIdentifierOnly(tokens.last()) -> leadingCandidate
            trailingCandidate != null -> trailingCandidate
            else -> leadingCandidate
        }
    }

    private fun looksLikeIdentifierOnly(token: String): Boolean {
        val stripped = token.trimStart('*', '&')
        return stripped.isNotEmpty() &&
            stripped.first().isLowerCase() &&
            stripped.all { it.isLetterOrDigit() || it == '_' } &&
            stripped !in LOWER_CASE_TYPES
    }

    /** `name: Type`, wherever the name is declared on the line. */
    private fun colonTypedName(
        line: String,
        name: String,
    ): String? {
        var from = 0
        while (true) {
            val idx = line.indexOf(name, from)
            if (idx < 0) return null
            from = idx + name.length
            if (!isWordBoundaryBefore(line, idx) || !isWordBoundaryAfter(line, from)) continue

            var colon = from
            while (colon < line.length && line[colon].isWhitespace()) colon++
            if (colon >= line.length || line[colon] != ':') continue
            if (colon + 1 < line.length && line[colon + 1] == ':') continue

            normalizeTypeToken(typeTextAfter(line, colon + 1))?.let { return it }
        }
    }

    /** `var name Type`, `field name Type` as Go reports them. */
    private fun goTypedName(
        line: String,
        name: String,
    ): String? {
        val match = GO_DECLARATION.find(line) ?: return null
        if (match.groupValues[1] != name) return null
        return normalizeTypeToken(match.groupValues[2])
    }

    /** `Type name` as the Java and C/C++ servers render a declaration. */
    private fun prefixedTypeName(
        line: String,
        name: String,
    ): String? {
        val declaration =
            splitTopLevel(line, '=')
                .first()
                .trim()
                .trimEnd(';')
                .trim()
        if (!declaration.endsWith(name)) return null
        val beforeName = declaration.dropLast(name.length)
        if (beforeName.isEmpty()) return null
        val separator = beforeName.last()
        if (!separator.isWhitespace() && separator != '*' && separator != '&') return null

        val typeSource = stripLeadingModifiers(beforeName)
        if (!PREFIXED_TYPE_PATTERN.matches(typeSource)) return null
        return normalizeTypeToken(typeSource)
    }

    /** The name is its own word: not the tail of a longer identifier or a member access. */
    private fun isWordBoundaryBefore(
        text: String,
        index: Int,
    ): Boolean {
        if (index == 0) return true
        val previous = text[index - 1]
        return !(previous.isLetterOrDigit() || previous == '_' || previous == '.')
    }

    private fun isWordBoundaryAfter(
        text: String,
        index: Int,
    ): Boolean {
        if (index >= text.length) return true
        val next = text[index]
        return !(next.isLetterOrDigit() || next == '_')
    }

    /**
     * The text of a type starting at [start], up to the delimiter that ends it at the
     * surrounding nesting level: a comma, a closing bracket, an initializer or a body.
     * Empty when nothing precedes the delimiter.
     */
    private fun typeTextAfter(
        text: String,
        start: Int,
    ): String {
        var depth = 0
        var i = start
        while (i < text.length) {
            val ch = text[i]
            if (depth == 0 &&
                (ch == ',' || ch == ')' || ch == ';' || ch == '{' || ch == '}' || ch == '=')
            ) {
                break
            }
            when {
                // An arrow is not a closing angle bracket
                (ch == '-' || ch == '=') && i + 1 < text.length && text[i + 1] == '>' -> {
                    i += 2
                }

                ch == '(' || ch == '<' || ch == '[' -> {
                    depth++
                    i++
                }

                ch == ')' || ch == '>' || ch == ']' -> {
                    if (depth > 0) depth--
                    i++
                }

                else -> {
                    i++
                }
            }
        }
        return text.substring(start, i).trim()
    }

    private fun extractAfterTopLevelArrow(text: String): String? {
        var depthParen = 0
        var depthAngle = 0
        var depthBracket = 0
        var lastArrowEnd = -1

        var i = 0
        while (i < text.length - 1) {
            when (text[i]) {
                '(' -> depthParen++
                ')' -> if (depthParen > 0) depthParen--
                '<' -> depthAngle++
                '>' -> if (depthAngle > 0) depthAngle--
                '[' -> depthBracket++
                ']' -> if (depthBracket > 0) depthBracket--
            }
            if (depthParen == 0 && depthAngle == 0 && depthBracket == 0) {
                val two = text.substring(i, i + 2)
                if (two == "->" || two == "=>") {
                    lastArrowEnd = i + 2
                    i += 2
                    continue
                }
            }
            i++
        }

        if (lastArrowEnd < 0) return null
        return text.substring(lastArrowEnd).trim().takeIf { it.isNotEmpty() }
    }

    private fun extractColonReturnAfterParens(text: String): String? {
        val openParen = indexOfTopLevel(text, '(')
        if (openParen < 0) return null
        val closeParen = findMatchingCloseParen(text, openParen) ?: return null
        val tail = text.substring(closeParen + 1).trim()
        if (!tail.startsWith(':')) return null
        return tail.substring(1).trim().takeIf { it.isNotEmpty() }
    }

    private fun extractGoFuncReturn(text: String): String? {
        if (!text.startsWith("func(") && !text.startsWith("func ")) return null
        // The parameter list is the last parenthesised group: a method signature
        // such as `func (r *Reader) Read() error` opens with its receiver list.
        val openParen = lastIndexOfTopLevel(text, '(')
        if (openParen < 0) return null
        val closeParen = findMatchingCloseParen(text, openParen) ?: return null
        val tail = text.substring(closeParen + 1).trim()
        if (tail.isEmpty() || tail.startsWith('(')) return null
        return tail
    }

    private fun lastIndexOfTopLevel(
        text: String,
        target: Char,
    ): Int {
        var depthParen = 0
        var found = -1
        for (i in text.indices) {
            val ch = text[i]
            if (ch == target && depthParen == 0) {
                found = i
            }
            when (ch) {
                '(' -> depthParen++
                ')' -> if (depthParen > 0) depthParen--
            }
        }
        return found
    }

    private fun findMatchingCloseParen(
        text: String,
        openParen: Int,
    ): Int? {
        var depth = 0
        for (i in openParen until text.length) {
            when (text[i]) {
                '(' -> {
                    depth++
                }

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun normalizeTypeToken(raw: String): String? {
        var candidate = raw.trim().trimEnd(',', ';')
        // Strip Rust/C reference prefixes (`&mut `, `&'a `, `&`, `*const `, `*mut `)
        candidate = candidate.removePrefix("*const ").removePrefix("*mut ").trim()
        if (candidate.startsWith('&')) {
            candidate = candidate.drop(1).trim()
            if (candidate.startsWith('\'')) {
                candidate = candidate.substringAfter(' ', "").trim()
            }
            candidate = candidate.removePrefix("mut ").trim()
        }
        candidate = stripLeadingModifiers(candidate)
        // Strip trailing C/C++ pointers, references, and `const`
        candidate = candidate.removeSuffix(" const").trim()
        candidate = candidate.trimEnd('*', '&', ' ')
        // Strip common C integer qualifiers (`unsigned int` -> `int`)
        candidate = candidate.removePrefix("unsigned ").removePrefix("signed ").trim()

        if (candidate.isEmpty() || candidate in NON_TYPE_TOKENS) return null

        if (!TYPE_TOKEN_PATTERN.matches(candidate)) return null
        return candidate
    }

    private fun stripLeadingModifiers(text: String): String {
        var current = text.trim()
        var changed = true
        while (changed) {
            changed = false
            for (prefix in MODIFIER_PREFIXES) {
                if (current.startsWith(prefix)) {
                    current = current.removePrefix(prefix).trimStart()
                    changed = true
                }
            }
        }
        return current
    }

    private fun stripLeadingAnnotationsAndParens(text: String): String {
        var current = text.trim()
        // Strip leading category tags such as `(property) ` or `(local variable) `
        while (current.startsWith('(')) {
            val close = current.indexOf(')')
            if (close <= 0) break
            val inside = current.substring(1, close)
            if (inside.all { it.isLetter() || it == ' ' }) {
                current = current.substring(close + 1).trimStart()
            } else {
                break
            }
        }
        return current
    }

    /** The first code line of [hoverText], and whether it sits inside a fenced code block. */
    private fun firstCodeLine(hoverText: String): Pair<String, Boolean>? {
        val lines = hoverText.lines()
        var inFence = false
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.startsWith("```")) {
                inFence = !inFence
                continue
            }
            if (inFence && line.isNotEmpty()) {
                return line to true
            }
        }
        val plain =
            lines
                .map { it.trim().trim('`') }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("---") }
                ?: return null
        return plain to false
    }

    private fun isDoubleColonAt(
        text: String,
        index: Int,
    ): Boolean =
        (index + 1 < text.length && text[index + 1] == ':') ||
            (index > 0 && text[index - 1] == ':')

    private fun indexOfTopLevel(
        text: String,
        target: Char,
    ): Int {
        var depthParen = 0
        var depthAngle = 0
        var depthBracket = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch == target && depthParen == 0 && depthAngle == 0 && depthBracket == 0) {
                return i
            }
            when (ch) {
                '(' -> depthParen++
                ')' -> if (depthParen > 0) depthParen--
                '<' -> depthAngle++
                '>' -> if (depthAngle > 0) depthAngle--
                '[' -> depthBracket++
                ']' -> if (depthBracket > 0) depthBracket--
            }
        }
        return -1
    }

    private fun splitTopLevel(
        text: String,
        delimiter: Char,
    ): List<String> {
        val parts = mutableListOf<String>()
        var depthParen = 0
        var depthAngle = 0
        var depthBracket = 0
        var start = 0
        for (i in text.indices) {
            val ch = text[i]
            when (ch) {
                '(' -> {
                    depthParen++
                }

                ')' -> {
                    if (depthParen > 0) depthParen--
                }

                '<' -> {
                    depthAngle++
                }

                '>' -> {
                    if (depthAngle > 0) depthAngle--
                }

                '[' -> {
                    depthBracket++
                }

                ']' -> {
                    if (depthBracket > 0) depthBracket--
                }

                delimiter -> {
                    if (depthParen == 0 && depthAngle == 0 && depthBracket == 0) {
                        parts += text.substring(start, i)
                        start = i + 1
                    }
                }
            }
        }
        parts += text.substring(start)
        return parts
    }

    private fun splitByTopLevelWhitespace(text: String): List<String> {
        val parts = mutableListOf<String>()
        var depthAngle = 0
        var depthBracket = 0
        var start = -1
        for (i in text.indices) {
            val ch = text[i]
            when {
                ch.isWhitespace() && depthAngle == 0 && depthBracket == 0 -> {
                    if (start >= 0) {
                        parts += text.substring(start, i)
                        start = -1
                    }
                }

                else -> {
                    if (start < 0) start = i
                    when (ch) {
                        '<' -> depthAngle++
                        '>' -> if (depthAngle > 0) depthAngle--
                        '[' -> depthBracket++
                        ']' -> if (depthBracket > 0) depthBracket--
                    }
                }
            }
        }
        if (start >= 0) parts += text.substring(start)
        return parts
    }
}
