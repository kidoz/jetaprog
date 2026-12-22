package su.kidoz.jetaprog.plugins.python.frameworks

internal data class TemplatePlaceholder(
    val root: String,
    val isAuto: Boolean,
    val positionIndex: Int?,
    val pathParts: List<String>,
    val fieldOffset: Int,
    val rootLength: Int,
    val formatSpec: String?,
)

internal data class ParsedTemplate(
    val placeholders: List<TemplatePlaceholder>,
    val error: String? = null,
    val errorOffset: Int = 0,
)

/**
 * Parses brace templates following Python `string.Formatter.parse` plus the
 * constraints structguru's guarded formatter enforces.
 */
internal object PythonTemplateParser {
    private val specSizesRegex = Regex("""(?:.[<>=^]|[<>=^])?[-+ ]?z?#?0?(\d*)[_,]?(?:\.(\d*))?""")
    const val MAX_FORMAT_SIZE: Int = 1024

    fun parse(
        template: String,
        sensitiveKeys: Set<String> = DEFAULT_SENSITIVE_KEYS,
    ): ParsedTemplate {
        val placeholders = mutableListOf<TemplatePlaceholder>()
        var autoIndex = 0
        var autoNumbering: Boolean? = null
        var i = 0
        while (i < template.length) {
            when (template[i]) {
                '{' -> {
                    if (i + 1 < template.length && template[i + 1] == '{') {
                        i += 2
                        continue
                    }
                    val close = findFieldEnd(template, i + 1)
                    if (close < 0) {
                        return ParsedTemplate(emptyList(), "Expected '}' before end of string template", i)
                    }
                    val inner = template.substring(i + 1, close)
                    val fieldResult = parseField(inner, i + 1, sensitiveKeys, placeholders)
                    if (fieldResult.error !=
                        null
                    ) {
                        return ParsedTemplate(emptyList(), fieldResult.error, fieldResult.errorOffset)
                    }
                    val isAuto = fieldResult.isAutoRoot
                    if (isAuto) {
                        if (autoNumbering == false) {
                            return ParsedTemplate(emptyList(), "Cannot mix automatic and manual field numbering", i)
                        }
                        autoNumbering = true
                    } else if (fieldResult.isManualIndex) {
                        if (autoNumbering == true) {
                            return ParsedTemplate(emptyList(), "Cannot mix automatic and manual field numbering", i)
                        }
                        autoNumbering = false
                    }
                    val rootField = fieldResult.field
                    if (rootField != null) {
                        val positioned =
                            when {
                                isAuto -> {
                                    rootField.copy(positionIndex = autoIndex++)
                                }

                                fieldResult.isManualIndex -> {
                                    rootField.copy(
                                        positionIndex = rootField.root.toIntOrNull(),
                                    )
                                }

                                else -> {
                                    rootField
                                }
                            }
                        placeholders.add(positioned)
                    }
                    i = close + 1
                }

                '}' -> {
                    if (i + 1 < template.length && template[i + 1] == '}') {
                        i += 2
                        continue
                    }
                    return ParsedTemplate(emptyList(), "Single '}' encountered in format string", i)
                }

                else -> {
                    i++
                }
            }
        }
        return ParsedTemplate(placeholders.sortedBy { it.fieldOffset })
    }

    private data class FieldResult(
        val field: TemplatePlaceholder? = null,
        val isAutoRoot: Boolean = false,
        val isManualIndex: Boolean = false,
        val error: String? = null,
        val errorOffset: Int = 0,
    )

    private fun parseField(
        inner: String,
        innerOffset: Int,
        sensitiveKeys: Set<String>,
        out: MutableList<TemplatePlaceholder>,
    ): FieldResult {
        val colonOrBang = findTopLevelSeparator(inner)
        val fieldName = if (colonOrBang >= 0) inner.substring(0, colonOrBang) else inner
        var after = inner.substring(if (colonOrBang >= 0) colonOrBang else inner.length)
        var conversion: Char? = null
        if (after.startsWith('!')) {
            if (after.length <
                2
            ) {
                return FieldResult(error = "Invalid conversion specification", errorOffset = innerOffset)
            }
            conversion = after[1]
            if (conversion !in setOf('s', 'r', 'a')) {
                return FieldResult(
                    error = "Unknown conversion specifier '$conversion'",
                    errorOffset =
                        innerOffset + colonOrBang + 1,
                )
            }
            after = after.substring(2)
            if (after.isNotEmpty() && !after.startsWith(':')) {
                return FieldResult(error = "Expected ':' or '}' after conversion", errorOffset = innerOffset)
            }
        }
        val spec = if (after.startsWith(':')) after.substring(1) else null

        val rootEnd = fieldName.indexOfFirst { it == '.' || it == '[' }.let { if (it < 0) fieldName.length else it }
        val root = fieldName.substring(0, rootEnd)
        val parts = parsePathParts(fieldName.substring(rootEnd))
        val fieldOffset = innerOffset

        val sensitive = { name: String -> name.lowercase() in sensitiveKeys }
        val isSensitivePath = sensitive(root) || parts.any(sensitive)
        val blockedPrivate = parts.any { it.startsWith('_') }
        if (blockedPrivate && !isSensitivePath) {
            return FieldResult(
                error = "Private attributes or indices are blocked in log templates: {$fieldName}",
                errorOffset = fieldOffset,
            )
        }

        if (spec != null) {
            val literalSpec = spec.replace(Regex("""\{[^{}]*}"""), "x")
            val match = specSizesRegex.matchEntire(literalSpec)
            if (match != null) {
                for (group in match.groupValues.drop(1)) {
                    if (group.length >= 5 ||
                        (group.isNotEmpty() && group.toIntOrNull() != null && group.toInt() > MAX_FORMAT_SIZE)
                    ) {
                        return FieldResult(
                            error = "Log format width and precision are limited to $MAX_FORMAT_SIZE",
                            errorOffset = fieldOffset,
                        )
                    }
                }
            }
            val nested = parse(spec, sensitiveKeys)
            if (nested.error != null) {
                return FieldResult(
                    error = nested.error,
                    errorOffset =
                        fieldOffset + (inner.length - spec.length) + nested.errorOffset,
                )
            }
            for (np in nested.placeholders) {
                val shifted = np.copy(fieldOffset = fieldOffset + (inner.length - spec.length) + np.fieldOffset)
                if (!isRootSensitive(shifted, sensitiveKeys)) out.add(shifted)
            }
        }

        if (isSensitivePath) {
            return FieldResult(isAutoRoot = root.isEmpty())
        }
        val isAuto = root.isEmpty()
        val isManual = root.isNotEmpty() && root.all { it.isDigit() }
        return FieldResult(
            field = TemplatePlaceholder(root, isAuto, null, parts, fieldOffset, root.length, spec),
            isAutoRoot = isAuto,
            isManualIndex = isManual,
        )
    }

    private fun isRootSensitive(
        field: TemplatePlaceholder,
        sensitiveKeys: Set<String>,
    ): Boolean = (listOf(field.root) + field.pathParts).any { it.lowercase() in sensitiveKeys }

    private fun findFieldEnd(
        template: String,
        from: Int,
    ): Int {
        var i = from
        var depth = 0
        while (i < template.length) {
            when (template[i]) {
                '{' -> {
                    depth++
                }

                '}' -> {
                    if (depth == 0) return i
                    depth--
                }
            }
            i++
        }
        return -1
    }

    private fun findTopLevelSeparator(inner: String): Int {
        var bracketDepth = 0
        for (i in inner.indices) {
            when (inner[i]) {
                '[' -> bracketDepth++
                ']' -> bracketDepth--
                '!', ':' -> if (bracketDepth == 0) return i
            }
        }
        return -1
    }

    private fun parsePathParts(suffix: String): List<String> {
        val parts = mutableListOf<String>()
        var i = 0
        while (i < suffix.length) {
            when (suffix[i]) {
                '.' -> {
                    val start = i + 1
                    var end = start
                    while (end < suffix.length && suffix[end] != '.' && suffix[end] != '[') end++
                    parts.add(suffix.substring(start, end))
                    i = end
                }

                '[' -> {
                    val end = suffix.indexOf(']', i + 1)
                    if (end < 0) {
                        parts.add(suffix.substring(i + 1))
                        i = suffix.length
                    } else {
                        parts.add(suffix.substring(i + 1, end).trim('\'', '"'))
                        i = end + 1
                    }
                }

                else -> {
                    i++
                }
            }
        }
        return parts
    }

    val DEFAULT_SENSITIVE_KEYS: Set<String> =
        setOf(
            "password",
            "passwd",
            "passphrase",
            "pwd",
            "secret",
            "secret_key",
            "client_secret",
            "secret_access_key",
            "token",
            "api_key",
            "apikey",
            "api-key",
            "x-api-key",
            "access_token",
            "refresh_token",
            "auth_token",
            "id_token",
            "jwt",
            "authorization",
            "cookie",
            "set-cookie",
            "session_id",
            "session_key",
            "credential",
            "credentials",
            "credit_card",
            "ssn",
            "private_key",
        )
}
