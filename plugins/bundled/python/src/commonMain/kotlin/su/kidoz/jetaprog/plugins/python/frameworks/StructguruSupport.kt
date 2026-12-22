package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lint.engine.LintContext
import su.kidoz.jetaprog.lint.model.AbstractLintRule
import su.kidoz.jetaprog.lint.model.LintCategory
import su.kidoz.jetaprog.lint.model.LintResult
import su.kidoz.jetaprog.lint.model.LintRuleDescriptor
import su.kidoz.jetaprog.lint.model.LintRuleId
import su.kidoz.jetaprog.lint.model.LintSeverity
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.services.TextDocument

internal object StructguruCatalog {
    val levelChoices: List<Pair<String, String>> =
        listOf(
            "NOTSET" to "0 — pass all levels",
            "TRACE" to "5 — trace detail",
            "DEBUG" to "10 — debug messages",
            "INFO" to "20 — informational (default)",
            "SUCCESS" to "20 — alias of INFO for thresholds",
            "WARNING" to "30 — warnings",
            "WARN" to "30 — alias of WARNING",
            "ERROR" to "40 — errors",
            "EXCEPTION" to "40 — alias of ERROR for thresholds",
            "CRITICAL" to "50 — critical errors",
            "FATAL" to "50 — alias of CRITICAL for thresholds",
        )

    val formatChoices: List<Pair<String, String>> =
        listOf(
            "json" to "Compact structured JSON output (default)",
            "console" to "Pretty colored console output for development",
        )
    val targetChoices: List<Pair<String, String>> =
        listOf(
            "stdout" to "Write rendered output to standard output (default)",
            "null" to "Discard rendered output",
            "memory" to "Keep rendered output in memory",
        )
    val overflowChoices: List<Pair<String, String>> =
        listOf(
            "block" to "Block producers when the writer queue is full (default)",
            "drop" to "Drop log records when the writer queue is full",
        )

    val logMethods: Set<String> =
        setOf("trace", "debug", "info", "success", "warning", "warn", "error", "critical", "fatal", "exception")
    val controlKwargs: Set<String> = setOf("exc_info", "stack_info")

    val envKeys: List<Triple<String, String, String?>> =
        listOf(
            Triple("STRUCTGURU_SERVICE", "Application service name attached to every record", null),
            Triple("STRUCTGURU_LEVEL", "Minimum log level name or non-negative integer", "level"),
            Triple("STRUCTGURU_TARGET", "Output target", "target"),
            Triple("STRUCTGURU_FORMAT", "Renderer format", "format"),
            Triple("STRUCTGURU_SAMPLE_RATE", "Sampling rate between 0.0 and 1.0", "sample"),
            Triple("STRUCTGURU_RATE_LIMIT", "Rate limit as MAX or MAX/PERIOD (e.g. 100/60s)", null),
            Triple("STRUCTGURU_AUTOCONFIGURE", "Configure runtime on import: 1/0, true/false, yes/no, on/off", "bool"),
            Triple("LOG_LEVEL", "Compatibility fallback for STRUCTGURU_LEVEL", "level"),
        )

    fun choicesForKind(kind: String): List<Pair<String, String>> =
        when (kind) {
            "level" -> levelChoices
            "format" -> formatChoices
            "target" -> targetChoices
            "overflow" -> overflowChoices
            else -> emptyList()
        }

    fun isStructguruImport(text: String): Boolean = STRUCTGURU_IMPORT_REGEX.containsMatchIn(text)

    fun loggerReceivers(text: String): Set<String> {
        val receivers = mutableSetOf("logger")
        for (match in ALIAS_IMPORT_REGEX.findAll(text)) {
            receivers.add(match.groupValues[1])
        }
        val assignRegex = Regex("""\b([A-Za-z_]\w*)\s*=\s*(?:${receivers.joinToString("|")})\b""")
        for (match in assignRegex.findAll(text)) {
            receivers.add(match.groupValues[1])
        }
        return receivers
    }

    fun activeSensitiveKeys(index: PythonSourceIndex): Set<String> {
        for (call in index.calls.reversed()) {
            if (call.shortName !in setOf("configure", "update")) continue
            val arg = call.arguments.firstOrNull { it.name == "sensitive_keys" } ?: continue
            val value = arg.valueText.trim()
            if (value == "None") return emptySet()
            if (value.startsWith('[') || value.startsWith('(') || value.startsWith('{')) {
                val tokens =
                    index.strings.filter {
                        it.start >= arg.valueStart && it.end <= arg.valueEnd &&
                            it.value != null
                    }
                if (tokens.isNotEmpty() && tokens.all { it.prefix.isEmpty() }) {
                    return tokens.mapNotNull { it.value?.lowercase() }.toSet()
                }
            }
        }
        return PythonTemplateParser.DEFAULT_SENSITIVE_KEYS
    }

    private val STRUCTGURU_IMPORT_REGEX =
        Regex("""(?:from\s+structguru(?:\.[\w.]+)?\s+import\s+\w+|import\s+structguru\b)""")
    private val ALIAS_IMPORT_REGEX = Regex("""from\s+structguru\s+import\s+logger\s+as\s+([A-Za-z_]\w*)""")
}

internal fun isStructguruConfigCall(call: PythonCall): Boolean {
    val short = call.shortName
    if (short in setOf("configure", "update", "Settings", "set_level")) {
        return call.callee in setOf(short) || call.callee.startsWith("structguru.")
    }
    if (short in setOf("add", "catch")) {
        val receiver = call.callee.substringBeforeLast('.', "")
        return receiver == "logger" || receiver.startsWith("structguru")
    }
    return false
}

internal fun structguruCompletionAt(
    document: TextDocument,
    position: TextPosition,
): CompletionList? {
    val text = document.getText()
    if (!StructguruCatalog.isStructguruImport(text)) return null
    val offset = document.offsetAt(position).coerceIn(0, text.length)
    val index = PythonSourceIndex(text)

    val call = index.enclosingCall(offset) { isStructguruConfigCall(it) } ?: return null
    val arg = call.arguments.firstOrNull { offset in it.valueStart..it.valueEnd && it.name != null } ?: return null
    val choices =
        when (arg.name) {
            "level" -> StructguruCatalog.levelChoices
            "format" -> if (call.shortName != "add") StructguruCatalog.formatChoices else return null
            "target" -> if (call.shortName != "add") StructguruCatalog.targetChoices else return null
            "overflow" -> if (call.shortName != "add") StructguruCatalog.overflowChoices else return null
            else -> return null
        }

    val literal = arg.stringLiteral
    val quoted = literal != null && offset >= literal.contentStart && offset <= literal.contentEnd
    val items =
        if (quoted) {
            val range = TextRange(document.positionAt(literal.contentStart), document.positionAt(literal.contentEnd))
            choices.map { (value, help) ->
                CompletionItem(
                    label = value,
                    kind = CompletionItemKind.Value,
                    detail = help.substringBefore(' '),
                    documentation = help,
                    insertText = value,
                    range = range,
                    priority = 10,
                )
            }
        } else {
            val range = TextRange(document.positionAt(arg.valueStart), document.positionAt(arg.valueEnd))
            choices.map { (value, help) ->
                CompletionItem(
                    label = value,
                    kind = CompletionItemKind.Value,
                    detail = help.substringBefore(' '),
                    documentation = help,
                    insertText = "\"$value\"",
                    range = range,
                    priority = 10,
                )
            }
        }
    return CompletionList(items)
}

internal fun structguruHoverAt(
    document: TextDocument,
    position: TextPosition,
): Hover? {
    val text = document.getText()
    if (!StructguruCatalog.isStructguruImport(text)) return null
    val offset = document.offsetAt(position).coerceIn(0, text.length)
    val index = PythonSourceIndex(text)
    val call = index.enclosingCall(offset) { isStructguruConfigCall(it) } ?: return null
    val arg =
        call.arguments.firstOrNull { arg ->
            val eq = (arg.start until arg.valueStart).firstOrNull { text[it] == '=' }
            arg.name != null && eq != null && offset in arg.start until eq
        } ?: return null
    val docs =
        when (arg.name) {
            "level" -> {
                "**level**: Log threshold name or non-negative integer (default `\"INFO\"`).\n\n" +
                    StructguruCatalog.levelChoices.joinToString("\n") { (n, d) -> "- `$n` ($d)" }
            }

            "format" -> {
                "**format**: Output renderer (default `\"json\"`).\n\n- `json`: Compact structured JSON\n- `console`: Pretty colored console output"
            }

            "target" -> {
                "**target**: Native output destination (default `\"stdout\"`).\n\n- `stdout`\n- `null`\n- `memory`\n\nFile output is configured with `file_path=`."
            }

            "overflow" -> {
                "**overflow**: Queue behavior when full (default `\"block\"`): `block` or `drop`."
            }

            else -> {
                return null
            }
        }
    val eqPos = (arg.start until arg.valueStart).firstOrNull { text[it] == '=' } ?: return null
    return Hover(
        contents = listOf(MarkedString.Markdown(docs)),
        range = TextRange(document.positionAt(arg.start), document.positionAt(eqPos)),
    )
}

internal class StructguruFormatRule :
    AbstractLintRule(
        LintRuleDescriptor(
            id = LintRuleId.of("python", "structguru-format-args"),
            name = "Structguru log template placeholders",
            description = "Checks structguru brace placeholders against call arguments and structguru template limits",
            category = LintCategory.CORRECTNESS,
            defaultSeverity = LintSeverity.WARNING,
            languages = listOf("python"),
        ),
    ) {
    override suspend fun check(context: LintContext): List<LintResult> {
        val content = context.content
        if (!StructguruCatalog.isStructguruImport(content)) return emptyList()
        val index = PythonSourceIndex(content)
        val receivers = StructguruCatalog.loggerReceivers(content)
        val sensitive = StructguruCatalog.activeSensitiveKeys(index)
        val results = mutableListOf<LintResult>()

        for (call in index.calls) {
            val dot = call.callee.lastIndexOf('.')
            if (dot <= 0 || call.shortName !in StructguruCatalog.logMethods) continue
            val receiver = call.callee.substring(0, dot)
            val receiverTail = receiver.substringAfterLast('.')
            if (receiver !in receivers && receiverTail !in receivers && receiver != "logger") continue
            if (call.arguments.any { it.isStarArgs && it.name == null }) continue

            val positional = call.arguments.filter { it.name == null && !it.isStarArgs }
            if (positional.isEmpty()) continue
            val msgArg = positional.first()
            val literal = msgArg.stringLiteral ?: continue
            val templateText = literal.value ?: continue
            if ('{' !in templateText && '}' !in templateText) continue

            val extraPositional = positional.drop(1)
            val kwargNames = call.arguments.mapNotNull { it.name }.toSet()
            val formatKwargs = kwargNames - StructguruCatalog.controlKwargs
            if (extraPositional.isEmpty() && formatKwargs.isEmpty()) continue

            val template = PythonTemplateParser.parse(templateText, sensitive)
            val literalOffsetDelta = templateText.length == (literal.contentEnd - literal.contentStart)
            if (template.error != null) {
                val range = stringRange(context, literal, template.errorOffset, literalOffsetDelta)
                results.add(
                    createResult(
                        "Log template fails structguru formatting (${template.error}); structguru logs the unformatted template",
                        range,
                    ),
                )
                continue
            }

            for (field in template.placeholders) {
                val indexPos = field.positionIndex
                val missing =
                    when {
                        field.isAuto || indexPos != null -> {
                            val i = indexPos ?: -1
                            i < 0 || i >= extraPositional.size
                        }

                        else -> {
                            field.root !in kwargNames
                        }
                    }
                if (!missing) continue
                val label =
                    when {
                        field.isAuto -> "{}"
                        indexPos != null -> "{${field.root}}"
                        else -> "{${field.root}}"
                    }
                val message: String
                val hint: String
                if (indexPos != null || field.isAuto) {
                    hint = "Pass an extra positional argument after the message."
                    message =
                        "Template placeholder $label needs extra positional argument ${(indexPos ?: -1) + 1}; structguru logs the raw template. $hint"
                } else {
                    hint = "Pass `${field.root}=...` or remove the placeholder from the message."
                    message =
                        "Template placeholder $label has no matching argument; structguru logs the raw template. $hint"
                }
                results.add(
                    createResult(
                        message,
                        stringRange(context, literal, field.fieldOffset, literalOffsetDelta, field.rootLength),
                    ),
                )
            }
        }
        return results
    }

    private fun stringRange(
        context: LintContext,
        literal: PythonStringToken,
        relativeOffset: Int,
        exactOffset: Boolean,
        length: Int = 1,
    ) = if (exactOffset) {
        val start = (literal.contentStart + relativeOffset).coerceIn(literal.contentStart, literal.contentEnd)
        val end = (start + length.coerceAtLeast(1)).coerceAtMost(literal.contentEnd)
        context.rangeFromOffsets(start, end)
    } else {
        context.rangeFromOffsets(literal.start, literal.end)
    }
}
