package su.kidoz.jetaprog.plugins.python.frameworks

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionItemKind
import su.kidoz.jetaprog.common.completion.CompletionList
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.plugins.api.services.TextDocument

internal object DotEnvCompletion {
    fun completeDotEnv(
        document: TextDocument,
        position: TextPosition,
        extraVars: List<PydanticEnvVar>,
    ): CompletionList? {
        val line = document.getLine(position.line)
        val col = position.column.coerceIn(0, line.length)
        val before = line.take(col)
        if (before.trimStart().startsWith('#')) return null
        val eq = before.indexOf('=')
        return if (eq >= 0) {
            completeDotEnvValue(line, position.line, col, before.substring(0, eq).removePrefix("export").trim())
        } else {
            val prefix = before.trim().removePrefix("export").trim()
            if (prefix.any { it.isWhitespace() } && !before.trimStart().startsWith("export")) return null
            val already =
                document
                    .getText()
                    .lines()
                    .mapNotNull { l ->
                        if ('=' !in l ||
                            l.trimStart().startsWith('#')
                        ) {
                            null
                        } else {
                            l.substringBefore('=').removePrefix("export").trim()
                        }
                    }.toSet()
            val items = mutableListOf<CompletionItem>()
            for ((key, doc, _) in StructguruCatalog.envKeys) {
                if (key !in already && key.startsWith(prefix, ignoreCase = true)) {
                    items.add(
                        CompletionItem(
                            label = key,
                            kind = CompletionItemKind.Variable,
                            documentation = doc,
                            insertText = "$key=",
                            priority = 10,
                        ),
                    )
                }
            }
            for (env in extraVars) {
                if (env.name !in already && env.name.startsWith(prefix, ignoreCase = true)) {
                    items.add(
                        CompletionItem(
                            label = env.name,
                            kind = CompletionItemKind.Variable,
                            detail = env.type,
                            documentation = env.description,
                            insertText = "${env.name}=",
                            priority = 9,
                        ),
                    )
                }
            }
            return if (items.isEmpty()) null else CompletionList(items)
        }
    }

    private fun completeDotEnvValue(
        line: String,
        lineNumber: Int,
        col: Int,
        key: String,
    ): CompletionList? {
        val kind = StructguruCatalog.envKeys.firstOrNull { it.first == key }?.third ?: return null
        val eq = line.indexOf('=')
        if (eq < 0 || col < eq) return null
        var valueStart = eq + 1
        while (valueStart < line.length && line[valueStart] == ' ') valueStart++
        val quote =
            if (valueStart < line.length &&
                (line[valueStart] == '"' || line[valueStart] == '\'')
            ) {
                line[valueStart]
            } else {
                null
            }
        if (quote != null) valueStart++
        if (col < valueStart) return null
        var valueEnd = valueStart
        while (valueEnd < line.length && line[valueEnd] != '#' && (quote == null || line[valueEnd] != quote) &&
            (quote != null || line[valueEnd] != ' ')
        ) {
            valueEnd++
        }
        val prefix = line.substring(valueStart, col.coerceIn(valueStart, line.length))
        val choices =
            when (kind) {
                "level" -> StructguruCatalog.levelChoices
                "format" -> StructguruCatalog.formatChoices
                "target" -> StructguruCatalog.targetChoices
                "bool" -> listOf("1" to "Enabled", "0" to "Disabled", "true" to "Enabled", "false" to "Disabled")
                else -> return null
            }
        val range =
            TextRange(TextPosition(lineNumber, valueStart), TextPosition(lineNumber, valueEnd.coerceAtLeast(col)))
        val items =
            choices
                .filter { it.first.startsWith(prefix, ignoreCase = true) }
                .map { (value, desc) ->
                    CompletionItem(
                        label = value,
                        kind = CompletionItemKind.Value,
                        documentation = desc,
                        insertText = value,
                        range = range,
                    )
                }
        return if (items.isEmpty()) null else CompletionList(items)
    }

    fun completePythonEnvLookup(
        document: TextDocument,
        position: TextPosition,
        extraVars: List<PydanticEnvVar>,
    ): CompletionList? {
        val text = document.getText()
        val offset = document.offsetAt(position).coerceIn(0, text.length)
        val index = PythonSourceIndex(text)
        val literal =
            index.strings.firstOrNull { offset in it.contentStart..it.contentEnd && it.value != null } ?: return null
        val before = index.text.take(literal.start).trimEnd()
        val isEnvLookup =
            before.endsWith("os.environ[") || before.endsWith("environ[") ||
                before.endsWith("os.getenv(") || before.endsWith("getenv(") || before.endsWith("os.environ.get(") ||
                before.endsWith("environ.get(")
        if (!isEnvLookup) return null

        val range = TextRange(document.positionAt(literal.contentStart), document.positionAt(literal.contentEnd))
        val items = mutableListOf<CompletionItem>()
        for ((key, doc, _) in StructguruCatalog.envKeys) {
            items.add(
                CompletionItem(
                    label = key,
                    kind = CompletionItemKind.Constant,
                    documentation = doc,
                    insertText = key,
                    range = range,
                    priority = 5,
                ),
            )
        }
        for (env in extraVars) {
            items.add(
                CompletionItem(
                    label = env.name,
                    kind = CompletionItemKind.Constant,
                    detail = env.type,
                    documentation = env.description,
                    insertText = env.name,
                    range = range,
                    priority = 6,
                ),
            )
        }
        return CompletionList(items)
    }

    fun isDotEnvDocument(document: TextDocument): Boolean =
        document.languageId == LanguageId.DOTENV || document.fileName == ".env" || document.fileName.startsWith(".env.")
}
