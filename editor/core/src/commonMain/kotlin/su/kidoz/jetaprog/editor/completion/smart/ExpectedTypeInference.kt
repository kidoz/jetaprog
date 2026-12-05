package su.kidoz.jetaprog.editor.completion.smart

import su.kidoz.jetaprog.common.completion.CompletionTypeExtractor

/**
 * Infers the type expected at a completion position from surrounding code and,
 * when available, from what a language server or the source itself declares.
 *
 * Syntactic inference handles contexts where the expected type is visible in the
 * source (typed declarations, conditions, `return` statements inside typed
 * functions, `throw` statements). Contexts that need semantic knowledge — call
 * arguments and assignments to already-declared variables — are surfaced via
 * [findCallSite] / [findAssignmentTarget] and resolved through signature help and
 * hover ([fromSignatureHelp] / [fromHover]) or, where a server offers neither,
 * through the declaration go-to-definition lands on ([fromCalleeDeclarations] /
 * [fromDeclarationLine]).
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

    /** An argument passed by name, as the only thing between a comma and the caret: `title = `. */
    private val NAMED_ARGUMENT = Regex("""^([A-Za-z_]\w*)\s*=\s*$""")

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

    /** Maximum forward character scan when reading a declaration's parameter list. */
    private const val MAX_DECLARATION_SCAN = 2_048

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
     * The call whose argument list the caret sits in.
     *
     * @property calleeOffset Document offset of the callee's identifier (`render`), for a
     *   definition query.
     * @property argumentIndex Zero-based position of the argument being typed.
     * @property argumentName The argument's name when it is passed by name
     *   (`render(title = `), or null when it is passed positionally.
     */
    public data class CallSite(
        val calleeOffset: Int,
        val argumentIndex: Int,
        val argumentName: String? = null,
    )

    /**
     * Finds the call whose argument list contains [offset], such as `compute(a, <caret>` or
     * `render(title = <caret>`. Control-flow headers such as `if (` or `while (` are not calls.
     *
     * @return The call site, or null when [offset] does not sit in a call's argument list.
     */
    public fun findCallSite(
        content: String,
        offset: Int,
    ): CallSite? {
        val safe = offset.coerceIn(0, content.length)
        val openParen = findEnclosingUnclosedParen(content, safe) ?: return null
        val calleeOffset = calleeStartBefore(content, openParen) ?: return null

        var argumentIndex = 0
        var bracketDepth = 0
        var angleDepth = 0
        var argumentStart = openParen + 1
        var inString: Char? = null
        var i = argumentStart
        while (i < safe) {
            val ch = content[i]
            if (inString != null) {
                if (ch == inString && content[i - 1] != '\\') inString = null
            } else {
                when {
                    ch == '"' || ch == '\'' -> {
                        inString = ch
                    }

                    // A comma only separates arguments at the list's own nesting level
                    ch == ',' && bracketDepth == 0 && angleDepth == 0 -> {
                        argumentIndex++
                        argumentStart = i + 1
                    }

                    ch == '(' || ch == '[' || ch == '{' -> {
                        bracketDepth++
                    }

                    ch == ')' || ch == ']' || ch == '}' -> {
                        if (bracketDepth > 0) bracketDepth--
                    }

                    // Type arguments (`mapOf<String, Int>`) nest; a spaced `<` is a comparison
                    ch == '<' && content[i - 1].let { it.isLetterOrDigit() || it == '_' || it == '>' } -> {
                        angleDepth++
                    }

                    // Counted separately, so the `>` of a lambda's `->` closes nothing
                    ch == '>' && angleDepth > 0 -> {
                        angleDepth--
                    }
                }
            }
            i++
        }
        val argument = content.substring(argumentStart, safe).trim()
        return CallSite(calleeOffset, argumentIndex, NAMED_ARGUMENT.matchEntire(argument)?.groupValues?.getOrNull(1))
    }

    /** The start of the identifier that names the function called with the `(` at [openParen]. */
    private fun calleeStartBefore(
        content: String,
        openParen: Int,
    ): Int? {
        var cursor = openParen - 1
        while (cursor >= 0 && content[cursor].isWhitespace()) cursor--
        if (cursor < 0) return null
        // Skip optional generic call arguments like `foo<String>(`
        if (content[cursor] == '>') {
            cursor = skipBalancedAnglesBackward(content, cursor) ?: return null
            while (cursor >= 0 && content[cursor].isWhitespace()) cursor--
            if (cursor < 0) return null
        }
        val end = cursor + 1
        while (cursor >= 0 && (content[cursor].isLetterOrDigit() || content[cursor] == '_')) {
            cursor--
        }
        val start = cursor + 1
        val callee = content.substring(start, end)
        return start.takeIf { callee.isNotEmpty() && callee !in CONTROL_KEYWORDS }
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
    ): ExpectedTypeContext = argumentContext(activeParameterLabel, alternativeParameterLabels, parameterIndex)

    /**
     * Builds an [ExpectedTypeContext] from the declared parameter list of a call's callee,
     * for a server that offers no signature help: go-to-definition leads from the call to
     * the declaration, and the parameter is read off it.
     *
     * @param declarationOffsets Offsets in [content] at which the callee's declaration name
     *   starts. Several mean an overloaded name whose overloads were not told apart; each
     *   parameter they declare for this argument becomes an alternative.
     * @return The context, or [ExpectedTypeContext.None] when no declaration types the argument.
     */
    public fun fromCalleeDeclarations(
        content: String,
        declarationOffsets: Collection<Int>,
        call: CallSite,
    ): ExpectedTypeContext {
        val selected =
            declarationOffsets
                .mapNotNull { parameterLabelsOfDeclaration(content, it) }
                .mapNotNull { labels -> parameterIndexIn(labels, call)?.let { index -> index to labels[index] } }
                .distinct()
        val primary = selected.firstOrNull() ?: return ExpectedTypeContext.None
        return argumentContext(primary.second, selected.drop(1).map { it.second }, primary.first)
    }

    /**
     * The parameter list of the function declared at [declarationStart], the offset go-to-definition
     * landed on: each parameter as written (`title: String`, `vararg items: Int`).
     *
     * @return The parameters, or null when no parameter list follows on that line (a property,
     *   a class without a primary constructor) or the list is never closed.
     */
    private fun parameterLabelsOfDeclaration(
        content: String,
        declarationStart: Int,
    ): List<String>? {
        val openParen = parameterListStart(content, declarationStart) ?: return null
        val closeParen = matchingCloseParen(content, openParen) ?: return null

        val inner = content.substring(openParen + 1, closeParen).trim()
        if (inner.isEmpty()) return emptyList()
        return splitAtTopLevelCommas(inner)
    }

    /**
     * The `(` opening the parameter list declared after [declarationStart]: the first one on
     * that line outside type arguments, with a name directly before it. That holds for plain
     * functions, extension functions (`fun <T> List<T>.map(`) and primary constructors alike.
     */
    private fun parameterListStart(
        content: String,
        declarationStart: Int,
    ): Int? {
        var angleDepth = 0
        for (i in declarationStart until minOf(content.length, declarationStart + MAX_DECLARATION_SCAN)) {
            when (content[i]) {
                '(' -> if (angleDepth == 0) return i.takeIf { nameBefore(content, it) != null }

                '<' -> angleDepth++

                '>' -> if (angleDepth > 0) angleDepth--

                // The header ended, or what follows the name is a type annotation, not a list
                '\n', '=', '{', ';', ':' -> return null
            }
        }
        return null
    }

    /** The start of the identifier that sits, ignoring blanks and type arguments, right before [offset]. */
    private fun nameBefore(
        content: String,
        offset: Int,
    ): Int? {
        var cursor = offset - 1
        while (cursor >= 0 && content[cursor].isWhitespace()) cursor--
        // Type arguments written after the name: `parse<T>(`, Rust's `fn f<'a>(`
        if (cursor >= 0 && content[cursor] == '>') {
            cursor = skipBalancedAnglesBackward(content, cursor) ?: return null
            while (cursor >= 0 && content[cursor].isWhitespace()) cursor--
        }
        val end = cursor + 1
        while (cursor >= 0 && (content[cursor].isLetterOrDigit() || content[cursor] == '_')) cursor--
        return (cursor + 1).takeIf { it < end }
    }

    /** The position in [labels] of the parameter that [call] passes its argument to. */
    private fun parameterIndexIn(
        labels: List<String>,
        call: CallSite,
    ): Int? {
        val name = call.argumentName
        if (name == null) return call.argumentIndex.takeIf { it in labels.indices }
        return labels.indexOfFirst { extractParameterName(it) == name }.takeIf { it >= 0 }
    }

    private fun argumentContext(
        primaryLabel: String?,
        alternativeLabels: List<String>,
        parameterIndex: Int?,
    ): ExpectedTypeContext {
        val primaryType = primaryLabel?.let(::typeOfParameter)
        val alternatives = alternativeLabels.mapNotNull(::typeOfParameter).distinct()

        val resolvedPrimary = primaryType ?: alternatives.firstOrNull() ?: return ExpectedTypeContext.None
        return ExpectedTypeContext(
            expectedType = resolvedPrimary,
            contextKind = TypeContextKind.Argument,
            parameterName = primaryLabel?.let { extractParameterName(it) },
            parameterIndex = parameterIndex,
            allowsNull = resolvedPrimary.isNullable,
            alternativeTypes = alternatives.filterNot { it == resolvedPrimary },
        )
    }

    private fun typeOfParameter(label: String): TypeInfo? =
        CompletionTypeExtractor.extractParameterType(label)?.let { parseInformativeType(it) }

    /** The `)` closing the `(` at [openParen], or null when none closes it nearby. */
    private fun matchingCloseParen(
        content: String,
        openParen: Int,
    ): Int? {
        var depth = 0
        var inString: Char? = null
        for (i in openParen until minOf(content.length, openParen + MAX_DECLARATION_SCAN)) {
            val ch = content[i]
            if (inString != null) {
                if (ch == inString && content[i - 1] != '\\') inString = null
                continue
            }
            when (ch) {
                '"', '\'' -> {
                    inString = ch
                }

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

    private fun splitAtTopLevelCommas(text: String): List<String> {
        val parts = mutableListOf<String>()
        var bracketDepth = 0
        var angleDepth = 0
        var inString: Char? = null
        var start = 0
        for (i in text.indices) {
            val ch = text[i]
            if (inString != null) {
                if (ch == inString && text[i - 1] != '\\') inString = null
                continue
            }
            when {
                ch == '"' || ch == '\'' -> {
                    inString = ch
                }

                ch == ',' && bracketDepth == 0 && angleDepth == 0 -> {
                    parts += text.substring(start, i)
                    start = i + 1
                }

                ch == '(' || ch == '[' || ch == '{' -> {
                    bracketDepth++
                }

                ch == ')' || ch == ']' || ch == '}' -> {
                    if (bracketDepth > 0) bracketDepth--
                }

                ch == '<' && i > 0 && (text[i - 1].isLetterOrDigit() || text[i - 1] == '_' || text[i - 1] == '>') -> {
                    angleDepth++
                }

                ch == '>' && angleDepth > 0 -> {
                    angleDepth--
                }
            }
        }
        parts += text.substring(start)
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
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

    /**
     * The `(` of the argument list that is still open at [offset], or null when the caret is
     * not inside one. A closed block (`run({ x -> x }, <caret>`) is skipped over; a block
     * that is still open (`list.map { <caret>`) ends the statement instead.
     */
    private fun findEnclosingUnclosedParen(
        content: String,
        offset: Int,
    ): Int? {
        val scanStart = (offset - MAX_CALL_SCAN_WINDOW).coerceAtLeast(0)
        var depthParen = 0
        var depthBracket = 0
        var depthBrace = 0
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
            val atTopLevel = depthParen == 0 && depthBracket == 0 && depthBrace == 0
            when (ch) {
                // A statement ends here, unless it is inside something being skipped over
                ';' -> {
                    if (atTopLevel) return null
                }

                '{' -> {
                    if (depthBrace == 0) return null else depthBrace--
                }

                '}' -> {
                    depthBrace++
                }

                '"', '\'' -> {
                    inString = ch
                }

                ')' -> {
                    depthParen++
                }

                '(' -> {
                    if (atTopLevel) return i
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
