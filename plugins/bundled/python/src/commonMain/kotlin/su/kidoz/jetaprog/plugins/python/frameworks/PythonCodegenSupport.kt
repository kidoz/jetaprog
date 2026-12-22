package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit

/** Pure Python code-generation and string-conversion assists returned as editor CodeActions. */
internal object PythonCodegenSupport {
    private val percentToken = Regex("""%(\(([^)]+)\))?([sdrioefx%])""")
    private val fieldLine = Regex("""^\s+([A-Za-z_]\w*)\s*:\s*([^=\n#]+?)(?:\s*=\s*([^\n#]+))?\s*$""")

    fun codeActions(
        text: String,
        uri: String,
        selStart: Int,
        selEnd: Int,
        workspaceClassMethods: Map<String, List<String>> = emptyMap(),
    ): List<CodeAction> {
        val index = PythonSourceIndex(text)
        val result = mutableListOf<CodeAction>()

        fStringAction(text, uri, selStart, selEnd, index)?.let { result.add(it) }

        val anchor = selStart
        val cls =
            index.classes.firstOrNull { it.startLineOffset <= anchor && anchor <= it.bodyEnd + 1 }
                ?: index.classes.firstOrNull {
                    anchor in it.bodyStart..it.bodyEnd
                }

        if (cls != null) {
            val methodsInClass = index.functions.filter { it.start >= cls.bodyStart && it.start <= cls.bodyEnd }
            val methodIndent = cls.indent + "    "
            val hasInit = methodsInClass.any { it.name == "__init__" }
            val fields = classFields(text, cls)
            if (!hasInit && fields.isNotEmpty()) {
                val params =
                    fields.joinToString(", ") { (name, type, default) ->
                        val base = if (type.isNotBlank()) "$name: $type" else name
                        if (default != null) "$base = $default" else base
                    }
                val assigns = fields.joinToString("\n") { (name) -> "$methodIndent    self.$name = $name" }
                val body = "$methodIndent" + "def __init__(self, $params):\n$assigns\n"
                val insertAt = insertionPointInClass(text, cls, index.strings)
                result.add(
                    editAction(
                        text,
                        uri,
                        insertAt,
                        insertAt,
                        body,
                        "Generate __init__ from ${fields.size} class fields",
                    ),
                )
            }

            if (cls.bases.isNotEmpty()) {
                val initFn = methodsInClass.firstOrNull { it.name == "__init__" }
                if (initFn == null) {
                    val body = "${methodIndent}def __init__(self):\n$methodIndent    super().__init__()\n\n"
                    val insertAt = insertionPointInClass(text, cls, index.strings)
                    result.add(
                        editAction(text, uri, insertAt, insertAt, body, "Add __init__ calling super().__init__()"),
                    )
                } else {
                    val initBodyText = text.substring(initFn.bodyStart, initFn.bodyEnd.coerceAtLeast(initFn.bodyStart))
                    if ("super(" !in initBodyText) {
                        val bodyIndent = lineIndentAt(text, initFn.bodyStart).ifBlank { methodIndent + "    " }
                        result.add(
                            editAction(
                                text,
                                uri,
                                initFn.bodyStart,
                                initFn.bodyStart,
                                "${bodyIndent}super().__init__()\n",
                                "Insert super().__init__() call",
                            ),
                        )
                    }
                }

                val existingNames = methodsInClass.map { it.name }.toSet()
                val missing =
                    cls.bases
                        .flatMap { base ->
                            workspaceClassMethods[base.substringBefore('[').substringAfterLast('.').trim()].orEmpty()
                        }.distinct()
                        .filter { it !in existingNames && it !in setOf("__init__", "__repr__") && !it.startsWith("__") }
                        .sorted()
                if (missing.isNotEmpty()) {
                    val stubs =
                        missing.joinToString("\n\n") { name ->
                            "${methodIndent}def $name(self, *args, **kwargs):\n$methodIndent    raise NotImplementedError"
                        } + "\n"
                    val insertAt = insertionPointInClass(text, cls, index.strings)
                    result.add(
                        editAction(
                            text,
                            uri,
                            insertAt,
                            insertAt,
                            stubs,
                            "Implement ${missing.size} base class method(s)",
                        ),
                    )
                }
            }
        }

        val fn =
            index.functions.firstOrNull { anchor in it.start..it.colonOffset + 2 }
                ?: index.functions.firstOrNull { it.start <= anchor && anchor <= it.bodyEnd }
        if (fn != null) {
            docstringInsertion(text, uri, fn, index.strings)?.let { result.add(it) }
        }

        return result
    }

    private fun fStringAction(
        text: String,
        uri: String,
        selStart: Int,
        selEnd: Int,
        index: PythonSourceIndex,
    ): CodeAction? {
        val anchor = selStart
        val candidates =
            index.strings.filter { token ->
                val touchesSelection =
                    (token.end >= selStart && token.start <= selEnd.coerceAtLeast(selStart)) ||
                        lineOf(text, token.start) == lineOf(text, anchor)
                touchesSelection &&
                    !token.isFString &&
                    token.value != null &&
                    ('b' !in token.prefix.lowercase()) &&
                    '\\' !in text.substring(token.contentStart, token.contentEnd)
            }
        for (token in candidates) {
            var p = token.end
            while (p < text.length && index.mask[p].isWhitespace()) p++
            val inner = text.substring(token.contentStart, token.contentEnd)

            if (p < text.length && index.mask[p] == '%' && index.mask.getOrNull(p + 1) != '=') {
                var rhsStart = p + 1
                while (rhsStart < text.length && index.mask[rhsStart].isWhitespace()) rhsStart++
                val rhsEnd = exprEndOnLine(index.mask, rhsStart)
                val rhs = text.substring(rhsStart, rhsEnd).trim()
                val converted =
                    if (rhs.startsWith("(") && rhs.endsWith(")")) {
                        percentTemplate(inner, splitTopLevelArgs(rhs.substring(1, rhs.length - 1)), emptyMap())
                    } else {
                        percentTemplate(inner, listOf(rhs), emptyMap())
                    }
                if (converted != null) {
                    return editAction(text, uri, token.start, rhsEnd, converted, "Convert % formatting to f-string")
                }
            }

            if (index.mask.startsWith(".format", p)) {
                var q = p + ".format".length
                while (q < text.length && index.mask[q].isWhitespace()) q++
                if (q < text.length && index.mask[q] == '(') {
                    val close = matchingClose(index.mask, q)
                    if (close > q) {
                        val argsList = splitTopLevelArgs(text.substring(q + 1, close)).filter { it.isNotBlank() }
                        val positional = argsList.filterNot { isKeywordArg(it) }
                        val named =
                            argsList
                                .filter { isKeywordArg(it) }
                                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
                        val converted = formatTemplate(inner, positional, named)
                        if (converted != null) {
                            return editAction(
                                text,
                                uri,
                                token.start,
                                close + 1,
                                converted,
                                "Convert str.format() to f-string",
                            )
                        }
                    }
                }
            }
        }
        return null
    }

    /** Convert percent-template format with positional or named arguments into an f-string literal. */
    fun percentTemplate(
        template: String,
        positional: List<String>,
        named: Map<String, String>,
    ): String? {
        if ('%' in percentToken.replace(template, "")) return null
        val sb = StringBuilder()
        var last = 0
        var positionalUsed = 0
        for (match in percentToken.findAll(template)) {
            sb.append(escapeBraces(template.substring(last, match.range.first)))
            val groupName = match.groupValues[2]
            val spec = match.groupValues[3]
            if (spec == "%" && groupName.isEmpty()) {
                sb.append('%')
            } else {
                val argExpr =
                    if (groupName.isNotEmpty()) {
                        named[groupName] ?: return null
                    } else {
                        positional.getOrNull(positionalUsed) ?: return null
                    }
                if (groupName.isEmpty()) positionalUsed++
                val fmt =
                    when (spec) {
                        "r" -> "!r"
                        "f" -> ":.6f"
                        else -> ""
                    }
                sb
                    .append('{')
                    .append(cleanExpr(argExpr))
                    .append(fmt)
                    .append('}')
            }
            last = match.range.last + 1
        }
        if (named.isEmpty() && positionalUsed != positional.size) return null
        if (named.isNotEmpty() && positional.isNotEmpty()) return null
        sb.append(escapeBraces(template.substring(last)))
        return quoteFString(sb.toString())
    }

    /** Convert `str.format` template with `{}`, `{0}` and `{name}` fields to an f-string literal. */
    fun formatTemplate(
        template: String,
        positional: List<String>,
        named: Map<String, String>,
    ): String? {
        val sb = StringBuilder()
        var i = 0
        var autoIndex = 0
        while (i < template.length) {
            when {
                template.startsWith("{{", i) -> {
                    sb.append("{{")
                    i += 2
                }

                template.startsWith("}}", i) -> {
                    sb.append("}}")
                    i += 2
                }

                template[i] == '{' -> {
                    val close = template.indexOf('}', i + 1)
                    if (close < 0) return null
                    val field = template.substring(i + 1, close)
                    if ('{' in field) return null
                    val key = field.substringBefore(':').substringBefore('!').trim()
                    val suffix = field.substring(key.length)
                    val argExpr =
                        when {
                            key.isEmpty() -> positional.getOrNull(autoIndex++) ?: return null
                            key.all { it.isDigit() } -> positional.getOrNull(key.toInt()) ?: return null
                            else -> named[key] ?: return null
                        }
                    sb
                        .append('{')
                        .append(cleanExpr(argExpr))
                        .append(suffix)
                        .append('}')
                    i = close + 1
                }

                template[i] == '}' -> {
                    return null
                }

                else -> {
                    sb.append(template[i])
                    i++
                }
            }
        }
        return quoteFString(sb.toString())
    }

    private fun cleanExpr(expr: String): String {
        val t = expr.trim()
        return if (Regex("""^[A-Za-z0-9_.\[\]'"]+$""").matches(t)) t else "($t)"
    }

    private fun escapeBraces(text: String): String = text.replace("{", "{{").replace("}", "}}")

    private fun quoteFString(body: String): String? =
        when {
            '"' !in body -> "f\"$body\""
            '\'' !in body -> "f'$body'"
            else -> null
        }

    private fun classFields(
        text: String,
        cls: PythonClass,
    ): List<Triple<String, String, String?>> {
        val allLines = text.split('\n')
        val startLine = text.substring(0, cls.bodyStart.coerceIn(0, text.length)).count { it == '\n' }
        val endLine = text.substring(0, cls.bodyEnd.coerceIn(0, text.length)).count { it == '\n' } + 1
        return allLines
            .subList(startLine.coerceAtLeast(0), endLine.coerceAtMost(allLines.size))
            .mapNotNull { line ->
                val match = fieldLine.matchEntire(line) ?: return@mapNotNull null
                val name = match.groupValues[1]
                if (name.startsWith('_')) return@mapNotNull null
                Triple(name, match.groupValues[2].trim(), match.groupValues[3].trim().takeIf { it.isNotEmpty() })
            }
    }

    private fun insertionPointInClass(
        text: String,
        cls: PythonClass,
        strings: List<PythonStringToken>,
    ): Int {
        val firstBodyToken = strings.firstOrNull { it.start == cls.bodyStart && it.end <= cls.bodyEnd }
        if (firstBodyToken != null) {
            val lineEnd = text.indexOf('\n', firstBodyToken.end).let { if (it < 0) text.length else it + 1 }
            return lineEnd.coerceAtMost(text.length)
        }
        return cls.bodyStart.coerceIn(0, text.length)
    }

    private fun docstringInsertion(
        text: String,
        uri: String,
        fn: PythonFunction,
        strings: List<PythonStringToken>,
    ): CodeAction? {
        val bodyStart = fn.bodyStart.coerceIn(0, text.length)
        val firstNonSpace =
            (bodyStart until fn.bodyEnd.coerceAtMost(text.length)).firstOrNull { !text[it].isWhitespace() }
                ?: return null
        if (strings.any { it.start == firstNonSpace }) return null
        val indent = lineIndentAt(text, bodyStart).ifBlank { fn.indent + "    " }
        val args =
            fn.parameters.mapNotNull { it.parameterName }.filter {
                it !in setOf("self", "cls") &&
                    !it.startsWith('*')
            }
        val hasReturn = fn.returnType != null && fn.returnType != "None"
        val lines = mutableListOf<String>()
        lines.add("${indent}\"\"\"Summary for ${fn.name}.")
        if (args.isNotEmpty() || hasReturn) lines.add("")
        if (args.isNotEmpty()) {
            lines.add("${indent}Args:")
            args.forEach { lines.add("$indent    $it: ") }
            if (hasReturn) lines.add("")
        }
        if (hasReturn) {
            lines.add("${indent}Returns:")
            lines.add("$indent    Result of ${fn.name}.")
        }
        lines.add("${indent}\"\"\"")
        val insertion = lines.joinToString("\n") + "\n"
        return editAction(text, uri, bodyStart, bodyStart, insertion, "Add Google-style docstring for ${fn.name}")
    }

    private fun editAction(
        text: String,
        uri: String,
        startOffset: Int,
        endOffset: Int,
        newText: String,
        title: String,
    ): CodeAction =
        CodeAction(
            title = title,
            kind = CodeActionKind.Refactor,
            edit =
                WorkspaceEdit(
                    mapOf(
                        uri to
                            listOf(
                                TextEdit(
                                    range = TextRange(offsetToPos(text, startOffset), offsetToPos(text, endOffset)),
                                    newText = newText,
                                ),
                            ),
                    ),
                ),
        )

    private fun offsetToPos(
        text: String,
        offset: Int,
    ): TextPosition {
        val safe = offset.coerceIn(0, text.length)
        val before = text.take(safe)
        val line = before.count { it == '\n' }
        return TextPosition(line, safe - before.lastIndexOf('\n') - 1)
    }

    private fun lineOf(
        text: String,
        offset: Int,
    ): Int = text.take(offset.coerceIn(0, text.length)).count { it == '\n' }

    private fun lineIndentAt(
        text: String,
        offset: Int,
    ): String {
        val start = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)) + 1
        return text.substring(start.coerceIn(0, text.length), offset.coerceIn(0, text.length)).takeWhile {
            it == ' ' ||
                it == '\t'
        }
    }

    private fun isKeywordArg(arg: String): Boolean =
        Regex("""^[A-Za-z_]\w*\s*=[^=].*""", RegexOption.DOT_MATCHES_ALL).matches(arg.trim())

    private fun exprEndOnLine(
        mask: String,
        start: Int,
    ): Int {
        var depth = 0
        var i = start
        while (i < mask.length) {
            val ch = mask[i]
            when {
                ch in "([{" -> {
                    depth++
                }

                ch in ")]}" -> {
                    if (depth == 0) return i
                    depth--
                }

                (ch == '\n' || ch == '#' || ch == ';') && depth <= 0 -> {
                    return i
                }
            }
            i++
        }
        return mask.length
    }

    private fun matchingClose(
        mask: String,
        openIndex: Int,
    ): Int {
        var depth = 0
        for (i in openIndex until mask.length) {
            when (mask[i]) {
                '(' -> {
                    depth++
                }

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun splitTopLevelArgs(raw: String): List<String> {
        val parts = mutableListOf<String>()
        var depth = 0
        var quote: Char? = null
        var start = 0
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (quote != null) {
                if (ch == '\\') {
                    i += 2
                    continue
                }
                if (ch == quote) quote = null
            } else {
                when (ch) {
                    '\'', '"' -> {
                        quote = ch
                    }

                    '(', '[', '{' -> {
                        depth++
                    }

                    ')', ']', '}' -> {
                        depth--
                    }

                    ',' -> {
                        if (depth == 0) {
                            parts.add(raw.substring(start, i).trim())
                            start = i + 1
                        }
                    }
                }
            }
            i++
        }
        val tail = raw.substring(start).trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return parts
    }
}
