package su.kidoz.jetaprog.editor.completion.smart

import su.kidoz.jetaprog.common.completion.CompletionTypeExtractor

/**
 * Infers the type expected at a completion position from surrounding code and,
 * when available, from language-server signature help or hover results.
 *
 * Syntactic inference handles contexts where the expected type is visible in the
 * source (typed declarations, conditions, `return` statements inside typed
 * functions, `throw` statements). Contexts that need semantic knowledge — call
 * arguments and assignments to already-declared variables — are surfaced via
 * [isInCallArguments] / [findAssignmentTargetOffset] and resolved via
 * [fromSignatureHelp] / [fromHover].
 */
public object ExpectedTypeInference {
    /**
     * Optional trailing partial expression being typed at the caret:
     * empty, an identifier prefix (`to`), or a receiver chain (`"hello".le`, `user.getName().tr`).
     * Deliberately rejects unclosed `(` so `val x: Int = foo(|)` does not masquerade as an
     * assignment RHS and instead delegates to call-argument inference.
     */
    private const val PARTIAL_EXPR =
        """(?:(?:(?:"[^"]*"|'[^']*'|[A-Za-z_]\w*(?:\([^()]*\))?)\s*\??\.\s*)*[A-Za-z_0-9]*)?\s*$"""

    private const val TYPE_EXPR =
        """[A-Za-z_][\w.:]*(?:\s*<[^<>]*(?:<[^<>]*>[^<>]*)*>)?""" +
            """(?:\s*\[\s*])*(?:\s*[*&]+)?\??"""

    /** `val name: Type = <partial>` / `var name: Type = <partial>` */
    private val KOTLIN_DECLARATION =
        Regex("""\b(?:val|var)\s+\w+\s*:\s*($TYPE_EXPR)\s*=\s*$PARTIAL_EXPR""")

    /** `let/const [mut] name: Type = <partial>` (TypeScript / Rust) */
    private val LET_TYPED_DECLARATION =
        Regex("""\b(?:let|const)\s+(?:mut\s+)?\w+\s*:\s*($TYPE_EXPR)\s*=\s*$PARTIAL_EXPR""")

    /** `var name Type = <partial>` (Go) */
    private val GO_DECLARATION =
        Regex("""\bvar\s+\w+\s+($TYPE_EXPR)\s*=\s*$PARTIAL_EXPR""")

    /** `name: Type = <partial>` at statement start (Python type-annotated assignment) */
    private val PYTHON_TYPED_DECLARATION =
        Regex("""^\s*\w+\s*:\s*($TYPE_EXPR)\s*=\s*$PARTIAL_EXPR""")

    /** `Type name = <partial>` including `const`, pointers, references and generics (C/C++/Java). */
    private val C_FAMILY_DECLARATION =
        Regex(
            """(?:^|[;{}(,])\s*(?:const\s+|constexpr\s+|static\s+|final\s+|mutable\s+|volatile\s+|auto\s+)*""" +
                """([A-Za-z_][\w.:]*(?:\s*<[^<>]*(?:<[^<>]*>[^<>]*)*>)?(?:\s*[*&]+)?)\s+[*&]*\w+\s*=\s*$PARTIAL_EXPR""",
        )

    /** Assignment to something already declared: `lhs = <partial>`. */
    private val BARE_ASSIGNMENT =
        Regex("""(?:^|[;{}])\s*([A-Za-z_][\w.\[\]>-]*)\s*=\s*$PARTIAL_EXPR""")

    /** Boolean condition: `if (<partial>`, `else if (a && <partial>`, `while (!<partial>`. */
    private val CONDITION_CONTEXT =
        Regex("""(?:^|[;{}])\s*(?:else\s+)?(?:if|while)\s*\(\s*(?:[^()=<>]*?(?:&&|\|\||!)\s*)?$PARTIAL_EXPR""")

    /** Return statement: `return <partial>`. */
    private val RETURN_CONTEXT = Regex("""(?:^|[;{}])\s*return\s+$PARTIAL_EXPR""")

    /** Throw statement: `throw [new] <partial>`. */
    private val THROW_CONTEXT = Regex("""(?:^|[;{}])\s*throw\s+(?:new\s+)?$PARTIAL_EXPR""")

    /** Enclosing function signatures for `return` type lookup. */
    private val KOTLIN_FUN_RETURN =
        Regex("""\bfun\s+(?:<[^<>]*>\s*)?(?:[\w.<>?]+\.)?\w+\s*\([^)]*\)\s*:\s*($TYPE_EXPR)\s*$""")

    private val ARROW_FUN_RETURN =
        Regex("""\b(?:fn|def)\s+\w+(?:\s*<[^<>]*>)?\s*\([^)]*\)\s*->\s*($TYPE_EXPR)\s*:?\s*$""")

    private val TS_FUN_RETURN =
        Regex("""\bfunction\s+\w+(?:\s*<[^<>]*>)?\s*\([^)]*\)\s*:\s*($TYPE_EXPR)\s*$""")

    private val C_JAVA_FUN_RETURN =
        Regex(
            """(?:^|[;{}])\s*(?:(?:public|private|protected|static|final|synchronized|abstract|virtual|inline|""" +
                """constexpr|const|override)\s+)*""" +
                """([A-Za-z_][\w.:]*(?:\s*<[^<>]*(?:<[^<>]*>[^<>]*)*>)?(?:\s*[*&]+)?)\s+\w+\s*\([^)]*\)""" +
                """\s*(?:const\s*)?(?:throws\s+[\w.,\s]+)?$""",
        )

    /** Type names and keywords that carry no filtering value. */
    private val UNINFORMATIVE =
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
            "function",
            "return",
            "decltype",
            "void",
            "Unit",
            "None",
            // Everything is assignable to these, so they narrow nothing
            "any",
            "unknown",
            "dynamic",
            "if",
            "else",
            "while",
            "for",
            "when",
            "switch",
            "catch",
            "try",
            "do",
        )

    /** Control-flow keywords that take parentheses but are not function calls. */
    private val CONTROL_KEYWORDS = setOf("if", "while", "for", "when", "switch", "catch", "synchronized", "return")

    /** Maximum backward character scan when checking whether the caret sits inside a multi-line call. */
    private const val MAX_CALL_SCAN_WINDOW = 512

    /**
     * Infers the expected type at [offset] in [content].
     *
     * @return The inferred context, or [ExpectedTypeContext.None] when nothing reliable
     *   can be read from the surrounding text.
     */
    public fun inferAt(
        content: String,
        offset: Int,
    ): ExpectedTypeContext {
        val safe = offset.coerceIn(0, content.length)
        val statement = currentStatement(content, safe)
        if (statement.isBlank()) return ExpectedTypeContext.None

        inferDeclarationType(statement)?.let { return it }

        if (CONDITION_CONTEXT.containsMatchIn(statement)) {
            return ExpectedTypeContext(
                expectedType = TypeInfo.Boolean,
                contextKind = TypeContextKind.Condition,
                allowsNull = false,
            )
        }

        if (THROW_CONTEXT.containsMatchIn(statement)) {
            return ExpectedTypeContext(
                expectedType = TypeInfo.Throwable,
                contextKind = TypeContextKind.Throw,
                allowsNull = false,
            )
        }

        if (RETURN_CONTEXT.containsMatchIn(statement)) {
            val returnType = findEnclosingReturnType(content, safe)
            return if (returnType != null) {
                ExpectedTypeContext(
                    expectedType = returnType,
                    contextKind = TypeContextKind.Return,
                    allowsNull = returnType.isNullable,
                )
            } else {
                ExpectedTypeContext(contextKind = TypeContextKind.Return)
            }
        }

        if (BARE_ASSIGNMENT.containsMatchIn(statement)) {
            // The variable exists but its type is not written here; resolving it needs the
            // language server, so report the context without a type.
            return ExpectedTypeContext(contextKind = TypeContextKind.Assignment)
        }

        return ExpectedTypeContext.None
    }

    /**
     * The thing being assigned to in a bare assignment such as `total = <caret>` or
     * `this.total = <caret>`.
     *
     * @property offset Document offset of the target's identifier (`total`), for a hover query.
     * @property name The identifier itself, to recognise its declaration in the hover text.
     */
    public data class AssignmentTarget(
        val offset: Int,
        val name: String,
    )

    /**
     * Finds the assignment target to the left of [offset] in [content].
     *
     * @return The target, or null when [offset] does not sit on a bare assignment. Indexed
     *   targets (`items[0] = `) are not returned: they expect the element type, which the
     *   container's own type does not give.
     */
    public fun findAssignmentTarget(
        content: String,
        offset: Int,
    ): AssignmentTarget? {
        val safe = offset.coerceIn(0, content.length)
        val statementStart = currentStatementStart(content, safe)
        val statement = content.substring(statementStart, safe)
        val match = BARE_ASSIGNMENT.find(statement) ?: return null
        val group = match.groups[1] ?: return null
        val lhsText = group.value
        val identifierStartInLhs = lhsText.lastIndexOf('.') + 1
        val name = lhsText.substring(identifierStartInLhs)
        if (name.isEmpty() || !name.all { it.isLetterOrDigit() || it == '_' } || name[0].isDigit()) {
            return null
        }
        val targetOffset = statementStart + group.range.first + identifierStartInLhs
        return AssignmentTarget(targetOffset, name).takeIf { it.offset < safe }
    }

    /**
     * Returns whether [offset] sits inside an unclosed function/method call argument
     * list (for example `compute(a, <caret>`), excluding control-flow headers such as
     * `if (` or `while (`.
     */
    public fun isInCallArguments(
        content: String,
        offset: Int,
    ): Boolean {
        val safe = offset.coerceIn(0, content.length)
        val openParen = findEnclosingUnclosedParen(content, safe) ?: return false
        var cursor = openParen - 1
        while (cursor >= 0 && content[cursor].isWhitespace()) cursor--
        if (cursor < 0) return false
        // Skip optional generic call arguments like `foo<String>(`
        if (content[cursor] == '>') {
            cursor = skipBalancedAnglesBackward(content, cursor) ?: return false
            while (cursor >= 0 && content[cursor].isWhitespace()) cursor--
            if (cursor < 0) return false
        }
        val end = cursor + 1
        while (cursor >= 0 && (content[cursor].isLetterOrDigit() || content[cursor] == '_')) {
            cursor--
        }
        val callee = content.substring(cursor + 1, end)
        return callee.isNotEmpty() && callee !in CONTROL_KEYWORDS
    }

    /**
     * Builds an [ExpectedTypeContext] from LSP signature-help parameter labels.
     *
     * @param activeParameterLabel Label of the active parameter in the active signature.
     * @param alternativeParameterLabels Corresponding parameter labels from overloaded signatures.
     * @param parameterIndex Zero-based index of the active parameter.
     */
    public fun fromSignatureHelp(
        activeParameterLabel: String?,
        alternativeParameterLabels: List<String> = emptyList(),
        parameterIndex: Int? = null,
    ): ExpectedTypeContext {
        val primaryType =
            activeParameterLabel
                ?.let { CompletionTypeExtractor.extractParameterType(it) }
                ?.let { parseInformativeType(it) }

        val alternatives =
            alternativeParameterLabels
                .mapNotNull { label ->
                    CompletionTypeExtractor.extractParameterType(label)?.let { parseInformativeType(it) }
                }.distinct()

        val resolvedPrimary = primaryType ?: alternatives.firstOrNull() ?: return ExpectedTypeContext.None
        val remainingAlternatives = alternatives.filterNot { it == resolvedPrimary }
        val paramName = activeParameterLabel?.let { extractParameterName(it) }

        return ExpectedTypeContext(
            expectedType = resolvedPrimary,
            contextKind = TypeContextKind.Argument,
            parameterName = paramName,
            parameterIndex = parameterIndex,
            allowsNull = resolvedPrimary.isNullable,
            alternativeTypes = remainingAlternatives,
        )
    }

    /**
     * Builds an [ExpectedTypeContext] from LSP hover text, for resolving the left-hand
     * side of a bare assignment.
     *
     * @param symbolName The identifier that was hovered, so its declaration is found in
     *   the hover text even when that text is a whole signature line.
     * @return The context, or [ExpectedTypeContext.None] when the hover declares no type.
     */
    public fun fromHover(
        hoverText: String,
        symbolName: String,
    ): ExpectedTypeContext {
        val rawType = CompletionTypeExtractor.extractFromHover(hoverText, symbolName)
        return assignmentContext(rawType)
    }

    /**
     * Builds an [ExpectedTypeContext] from the source line a symbol's declaration is on,
     * for a server whose hover declares no type but whose go-to-definition lands on it.
     *
     * @return The context, or [ExpectedTypeContext.None] when the line declares no type.
     */
    public fun fromDeclarationLine(
        declarationLine: String,
        symbolName: String,
    ): ExpectedTypeContext {
        val rawType = CompletionTypeExtractor.extractFromDeclaration(declarationLine, symbolName)
        return assignmentContext(rawType)
    }

    private fun assignmentContext(rawType: String?): ExpectedTypeContext {
        val parsed = rawType?.let { parseInformativeType(it) } ?: return ExpectedTypeContext.None
        return ExpectedTypeContext(
            expectedType = parsed,
            contextKind = TypeContextKind.Assignment,
            allowsNull = parsed.isNullable,
        )
    }

    private fun inferDeclarationType(statement: String): ExpectedTypeContext? {
        KOTLIN_DECLARATION.find(statement)?.let { return contextFor(it.groupValues[1]) }
        LET_TYPED_DECLARATION.find(statement)?.let { return contextFor(it.groupValues[1]) }
        GO_DECLARATION.find(statement)?.let { return contextFor(it.groupValues[1]) }
        PYTHON_TYPED_DECLARATION.find(statement)?.let { return contextFor(it.groupValues[1]) }
        C_FAMILY_DECLARATION.find(statement)?.let { return contextFor(it.groupValues[1]) }
        return null
    }

    private fun findEnclosingReturnType(
        content: String,
        offset: Int,
    ): TypeInfo? {
        // First scan brace-delimited enclosing headers (Kotlin, Java, C/C++, Rust, TypeScript)
        var braceDepth = 0
        var i = offset - 1
        while (i >= 0) {
            when (content[i]) {
                '}' -> {
                    braceDepth++
                }

                '{' -> {
                    if (braceDepth == 0) {
                        val header = extractHeaderBeforeBrace(content, i)
                        extractReturnTypeFromHeader(header)?.let { return it }
                    } else {
                        braceDepth--
                    }
                }
            }
            i--
        }

        // Fall back to indentation-based Python `def foo(...) -> Type:` headers
        return findEnclosingPythonReturnType(content, offset)
    }

    private fun extractHeaderBeforeBrace(
        content: String,
        braceOffset: Int,
    ): String {
        var start = braceOffset - 1
        while (start >= 0 && content[start] != '{' && content[start] != '}' && content[start] != ';') {
            start--
        }
        return content
            .substring(start + 1, braceOffset)
            .replace('\n', ' ')
            .trim()
    }

    private fun extractReturnTypeFromHeader(header: String): TypeInfo? {
        if (header.isEmpty()) return null
        KOTLIN_FUN_RETURN.find(header)?.let { return parseInformativeType(it.groupValues[1]) }
        ARROW_FUN_RETURN.find(header)?.let { return parseInformativeType(it.groupValues[1]) }
        TS_FUN_RETURN.find(header)?.let { return parseInformativeType(it.groupValues[1]) }
        C_JAVA_FUN_RETURN.find(header)?.let { return parseInformativeType(it.groupValues[1]) }
        return null
    }

    private fun findEnclosingPythonReturnType(
        content: String,
        offset: Int,
    ): TypeInfo? {
        val lines = content.substring(0, offset).lines()
        if (lines.size < 2) return null
        val currentIndent = lines.last().takeWhile { it == ' ' || it == '\t' }.length
        for (idx in lines.size - 2 downTo 0) {
            val line = lines[idx]
            if (line.isBlank()) continue
            val indent = line.takeWhile { it == ' ' || it == '\t' }.length
            if (indent < currentIndent && line.trimStart().startsWith("def ")) {
                return ARROW_FUN_RETURN.find(line.trim())?.let { parseInformativeType(it.groupValues[1]) }
            }
        }
        return null
    }

    private fun findEnclosingUnclosedParen(
        content: String,
        offset: Int,
    ): Int? {
        val scanStart = (offset - MAX_CALL_SCAN_WINDOW).coerceAtLeast(0)
        var depthParen = 0
        var depthBracket = 0
        var inString: Char? = null

        var i = offset - 1
        while (i >= scanStart) {
            val ch = content[i]
            if (inString != null) {
                if (ch == inString && (i == 0 || content[i - 1] != '\\')) {
                    inString = null
                }
                i--
                continue
            }
            when (ch) {
                ';', '{', '}' -> {
                    return null
                }

                '"', '\'' -> {
                    inString = ch
                }

                ')' -> {
                    depthParen++
                }

                '(' -> {
                    if (depthParen == 0 && depthBracket == 0) return i
                    if (depthParen > 0) depthParen--
                }

                ']' -> {
                    depthBracket++
                }

                '[' -> {
                    if (depthBracket > 0) depthBracket--
                }
            }
            i--
        }
        return null
    }

    private fun skipBalancedAnglesBackward(
        content: String,
        closeAngleOffset: Int,
    ): Int? {
        var depth = 0
        var i = closeAngleOffset
        while (i >= 0) {
            when (content[i]) {
                '>' -> {
                    depth++
                }

                '<' -> {
                    depth--
                    if (depth == 0) return i - 1
                }

                ';', '{', '}', '\n' -> {
                    return null
                }
            }
            i--
        }
        return null
    }

    private fun extractParameterName(parameterLabel: String): String? {
        val withoutDefault = parameterLabel.substringBefore('=').trim()
        val colonIdx = withoutDefault.indexOf(':')
        if (colonIdx > 0 && (colonIdx + 1 >= withoutDefault.length || withoutDefault[colonIdx + 1] != ':')) {
            return withoutDefault
                .substring(0, colonIdx)
                .trim()
                .substringAfterLast(' ')
                .takeIf { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch == '_' } }
        }
        val lastToken = withoutDefault.substringAfterLast(' ').trimStart('*', '&')
        return lastToken.takeIf {
            withoutDefault.contains(' ') &&
                it.isNotEmpty() &&
                it.first().isLowerCase() &&
                it.all { ch -> ch.isLetterOrDigit() || ch == '_' }
        }
    }

    private fun currentStatement(
        content: String,
        offset: Int,
    ): String = content.substring(currentStatementStart(content, offset), offset)

    /**
     * The start offset of the current statement before [offset], delimited by `;`,
     * braces, and line breaks so earlier declarations are not matched.
     */
    private fun currentStatementStart(
        content: String,
        offset: Int,
    ): Int {
        var start = offset
        while (start > 0) {
            val char = content[start - 1]
            if (char == ';' || char == '{' || char == '}' || char == '\n') break
            start--
        }
        return start
    }

    private fun contextFor(rawType: String): ExpectedTypeContext {
        val parsed =
            parseInformativeType(rawType) ?: return ExpectedTypeContext(contextKind = TypeContextKind.Assignment)
        return ExpectedTypeContext(
            expectedType = parsed,
            contextKind = TypeContextKind.Assignment,
            allowsNull = parsed.isNullable,
        )
    }

    private fun parseInformativeType(rawType: String): TypeInfo? {
        val normalised = rawType.trim().trimEnd('*', '&', ':', ' ')
        if (normalised.isEmpty() || normalised in UNINFORMATIVE) return null
        return TypeInfo.parse(normalised)
    }
}
