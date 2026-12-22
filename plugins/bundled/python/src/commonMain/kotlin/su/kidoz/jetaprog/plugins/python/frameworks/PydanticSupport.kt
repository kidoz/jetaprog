package su.kidoz.jetaprog.plugins.python.frameworks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.api.services.WorkspaceEdit

internal data class PydanticEnvVar(
    val name: String,
    val fieldName: String,
    val type: String?,
    val description: String,
)

/**
 * Pure-Kotlin helpers for Pydantic model actions and JSON schema generation.
 */
public object PydanticSupport {
    private val identifierRegex = Regex("[A-Za-z_]\\w*")
    private val pythonKeywords =
        setOf(
            "False",
            "None",
            "True",
            "and",
            "as",
            "assert",
            "async",
            "await",
            "break",
            "class",
            "continue",
            "def",
            "del",
            "elif",
            "else",
            "except",
            "finally",
            "for",
            "from",
            "global",
            "if",
            "import",
            "in",
            "is",
            "lambda",
            "nonlocal",
            "not",
            "or",
            "pass",
            "raise",
            "return",
            "try",
            "while",
            "with",
            "yield",
        )

    internal fun hasPydanticImport(text: String): Boolean =
        Regex("""(?:from|import)\s+pydantic\b""").containsMatchIn(text)

    private val configKeyRenames =
        mapOf(
            "orm_mode" to "from_attributes",
            "allow_population_by_field_name" to "populate_by_name",
        )

    private fun renameConfigValue(
        key: String,
        rawValue: String,
    ): Pair<String, String>? {
        val value = rawValue.trim().trimEnd(',')
        if (key == "allow_mutation") {
            val inverted =
                when (value) {
                    "True" -> "False"
                    "False" -> "True"
                    else -> return null
                }
            return "frozen" to inverted
        }
        if (key in setOf("fields", "validate_all")) {
            if (key == "validate_all") return "validate_assignment" to value
            return null
        }
        val mapped = configKeyRenames[key] ?: key
        return mapped to value
    }

    internal fun v1ConfigCodeAction(
        document: TextDocument,
        selStart: Int,
        selEnd: Int,
        index: PythonSourceIndex,
    ): CodeAction? {
        if (!hasPydanticImport(index.text)) return null
        val text = index.text
        for (cls in index.classes) {
            if (!cls.hasBase("BaseModel") && !cls.hasBase("BaseSettings")) continue
            val configCls =
                index.classes.firstOrNull {
                    it.name == "Config" && it.indent.length > cls.indent.length &&
                        it.startLineOffset >= cls.bodyStart && it.bodyEnd <= cls.bodyEnd
                } ?: continue
            if (selStart > configCls.bodyEnd || selEnd < configCls.startLineOffset) continue

            val body = text.substring(configCls.bodyStart, configCls.bodyEnd)
            val bodyIndent =
                body
                    .lines()
                    .firstOrNull { it.isNotBlank() && !it.trim().startsWith('#') }
                    ?.takeWhile { it == ' ' || it == '\t' }
                    ?: (configCls.indent + "    ")
            val entries = mutableListOf<String>()
            for (line in body.lines()) {
                if (line.takeWhile { it == ' ' || it == '\t' } != bodyIndent) continue
                val trimmed = line.trim()
                if (trimmed.startsWith('#')) continue
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val key = trimmed.substring(0, eq).trim()
                if (!identifierRegex.matches(key)) continue
                val pair = renameConfigValue(key, trimmed.substring(eq + 1)) ?: continue
                entries.add("${pair.first}=${pair.second}")
            }
            val newLine = "${configCls.indent}model_config = ConfigDict(${entries.joinToString(", ")})"
            val uri = document.uri.value
            val edits = mutableListOf<TextEdit>()
            val fromImportRegex = Regex("""from\s+pydantic\s+import\s+([^\n]+)""")
            val existingPydanticImport = fromImportRegex.find(text)
            if (!Regex("""\bConfigDict\b""").containsMatchIn(text)) {
                if (existingPydanticImport != null) {
                    val namesStart =
                        existingPydanticImport.range.first +
                            existingPydanticImport.value.indexOf(existingPydanticImport.groupValues[1])
                    val namesEnd = existingPydanticImport.range.last + 1
                    val existingNames = existingPydanticImport.groupValues[1].split(',').map { it.trim() }
                    val updated = (existingNames + "ConfigDict").joinToString(", ")
                    val range = TextRange(document.positionAt(namesStart), document.positionAt(namesEnd))
                    edits.add(TextEdit(range, updated))
                } else {
                    var insertPos = 0
                    val futureImport =
                        Regex(
                            """^from\s+__future__\s+import\s+[^\n]+\n""",
                            RegexOption.MULTILINE,
                        ).find(text)
                    if (futureImport != null) insertPos = futureImport.range.last + 1
                    edits.add(
                        TextEdit(
                            TextRange(document.positionAt(insertPos), document.positionAt(insertPos)),
                            "from pydantic import ConfigDict\n",
                        ),
                    )
                }
            }
            edits.add(
                TextEdit(
                    TextRange(document.positionAt(configCls.startLineOffset), document.positionAt(configCls.bodyEnd)),
                    newLine,
                ),
            )
            return CodeAction(
                title = "Convert class Config to model_config = ConfigDict(...)",
                kind = CodeActionKind.RefactorRewrite,
                edit = WorkspaceEdit(mapOf(uri to edits)),
            )
        }
        return null
    }

    internal fun settingsEnvVars(text: String): List<PydanticEnvVar> {
        if ("BaseSettings" !in text && "pydantic_settings" !in text) return emptyList()
        val index = PythonSourceIndex(text)
        val result = mutableListOf<PydanticEnvVar>()
        for (cls in index.classes) {
            if (!cls.hasBase("BaseSettings")) continue
            val classBody = text.substring(cls.bodyStart, cls.bodyEnd.coerceAtMost(text.length))
            val prefix = extractEnvPrefix(index, cls.bodyStart, cls.bodyEnd)
            for (line in classBody.lines()) {
                val trimmed = line.trim()
                val m = Regex("""^([A-Za-z_]\w*)\s*(?::([^=]+))?(?:=\s*(.+))?$""").find(trimmed) ?: continue
                val fieldName = m.groupValues[1]
                if (fieldName in setOf("model_config", "class")) continue
                val type = m.groupValues[2].trim().ifBlank { null }
                val defaultPart = m.groupValues[3]
                val aliasMatch = Regex("""(?:alias|validation_alias|env)\s*=\s*["']([^"']+)["']""").find(defaultPart)
                val envName = aliasMatch?.groupValues?.get(1) ?: (prefix + fieldName).uppercase()
                result.add(PydanticEnvVar(envName, fieldName, type, "From ${cls.name}.$fieldName"))
            }
        }
        return result.distinctBy { it.name }
    }

    private fun extractEnvPrefix(
        index: PythonSourceIndex,
        from: Int,
        to: Int,
    ): String {
        for (call in index.calls) {
            if (call.start < from || call.closeParen > to) continue
            if (call.shortName !in setOf("SettingsConfigDict", "dict")) continue
            val prefixArg = call.arguments.firstOrNull { it.name == "env_prefix" } ?: continue
            return prefixArg.stringLiteral?.value.orEmpty()
        }
        val body = index.text.substring(from, to)
        val rawMatch = Regex("""env_prefix\s*=\s*["']([^"']*)["']""").find(body)
        return rawMatch?.groupValues?.get(1).orEmpty()
    }

    /**
     * Generates Pydantic v2 `BaseModel` classes from a JSON document.
     *
     * Nested objects become nested `BaseModel` classes defined above their
     * referencing class. Fails with a readable message when JSON cannot be parsed
     * or is not an object / array of objects.
     */
    public fun jsonToModel(
        jsonText: String,
        rootClassName: String = "GeneratedModel",
    ): Result<String> {
        val root =
            runCatching { Json.parseToJsonElement(jsonText) }.getOrElse { error ->
                return Result.failure(
                    IllegalArgumentException(
                        "Invalid JSON: ${error.message?.lineSequence()?.firstOrNull() ?: "parse error"}",
                    ),
                )
            }
        val rootObject =
            when (root) {
                is JsonObject -> {
                    root
                }

                is JsonArray -> {
                    root.filterIsInstance<JsonObject>().mergeObjectsOrNull()
                        ?: return Result.failure(IllegalArgumentException("JSON root array contains no objects"))
                }

                else -> {
                    return Result.failure(IllegalArgumentException("JSON root must be an object or array of objects"))
                }
            }
        val safeRootName =
            toPascalCase(rootClassName).takeIf { identifierRegex.matches(it) && it !in pythonKeywords }
                ?: "GeneratedModel"
        val generator = ModelGenerator()
        generator.emitObject(safeRootName, rootObject)
        val allClasses = generator.emitted.toList()
        val usesOptional = allClasses.any { "Optional[" in it }
        val usesField = allClasses.any { "Field(" in it }
        val usesConfig = allClasses.any { "model_config" in it }
        val typingNames = listOf("Any") + if (usesOptional) listOf("Optional") else emptyList()
        val pydanticNames =
            listOf("BaseModel") +
                listOfNotNull(if (usesField) "Field" else null, if (usesConfig) "ConfigDict" else null)
        val typingPart = "from typing import ${typingNames.joinToString(", ")}\n"
        val pydanticPart = "from pydantic import ${pydanticNames.joinToString(", ")}\n"
        return Result.success("$typingPart$pydanticPart\n\n" + allClasses.joinToString("\n\n") + "\n")
    }

    private fun List<JsonObject>.mergeObjectsOrNull(): JsonObject? {
        if (isEmpty()) return null
        val keys = flatMap { it.keys }.distinct()
        return JsonObject(
            keys.associateWith { key ->
                val values = mapNotNull { it[key] }.filter { it !is JsonNull }
                when (val first = values.firstOrNull()) {
                    null -> JsonNull
                    is JsonObject -> values.filterIsInstance<JsonObject>().mergeObjectsOrNull() ?: first
                    is JsonArray -> JsonArray(values.flatMap { (it as? JsonArray)?.toList().orEmpty() })
                    else -> first
                }
            },
        )
    }

    private fun toPascalCase(raw: String): String =
        raw
            .split('_', '-', ' ')
            .filter { it.isNotBlank() }
            .joinToString("") { part -> part.replaceFirstChar { it.uppercaseChar() } }

    private class ModelGenerator {
        val emitted = mutableListOf<String>()
        private val usedNames = mutableSetOf<String>()

        fun emitObject(
            preferredName: String,
            obj: JsonObject,
        ): String {
            val className = uniqueName(preferredName)
            val lines = mutableListOf("class $className(BaseModel):")
            var usesAlias = false
            val fields = mutableListOf<String>()
            for ((key, value) in obj) {
                val baseFieldName = sanitizeField(key)
                val needsAlias = baseFieldName != key
                if (needsAlias) usesAlias = true
                val fieldType = typeFor(value, preferredNameFor(key))
                if (fieldType.endsWith("| None") || fieldType.startsWith("Optional[")) {
                    val optionalType =
                        if (fieldType.startsWith(
                                "Optional[",
                            )
                        ) {
                            fieldType
                        } else {
                            fieldType.removeSuffix(" | None").let {
                                "Optional<$it>"
                            }
                        }
                    val defaultOrAlias =
                        if (needsAlias) {
                            " = Field(default=None, alias=\"$key\")"
                        } else {
                            " = None"
                        }
                    fields.add("    $baseFieldName: $optionalType$defaultOrAlias")
                } else if (needsAlias) {
                    fields.add("    $baseFieldName: $fieldType = Field(alias=\"$key\")")
                } else {
                    fields.add("    $baseFieldName: $fieldType")
                }
            }
            if (fields.isEmpty()) {
                lines.add("    pass")
            } else {
                if (usesAlias) {
                    lines.add("    model_config = ConfigDict(populate_by_name=True)")
                    lines.add("")
                }
                lines.addAll(fields)
            }
            emitted.add(lines.joinToString("\n"))
            return className
        }

        private fun preferredNameFor(key: String): String = toPascalCase(key)

        private fun typeFor(
            value: JsonElement,
            nestedNameHint: String,
        ): String =
            when (value) {
                is JsonNull -> {
                    "Optional[Any]"
                }

                is JsonObject -> {
                    emitObject(nestedNameHint, value)
                }

                is JsonArray -> {
                    val nonNull = value.filter { it !is JsonNull }
                    val objSamples = nonNull.filterIsInstance<JsonObject>()
                    val type =
                        when {
                            nonNull.isEmpty() -> {
                                "Any"
                            }

                            objSamples.isNotEmpty() -> {
                                emitObject(
                                    singularize(nestedNameHint),
                                    objSamples.mergeObjectsOrNull() ?: objSamples.first(),
                                )
                            }

                            else -> {
                                nonNull.map { primitiveType(it as JsonPrimitive) }.distinct().let { types ->
                                    if (types.size ==
                                        1
                                    ) {
                                        types.first()
                                    } else {
                                        "Any"
                                    }
                                }
                            }
                        }
                    "list[$type]"
                }

                is JsonPrimitive -> {
                    primitiveType(value)
                }
            }

        private fun primitiveType(p: JsonPrimitive): String {
            if (p.isString) return "str"
            if (p.booleanOrNull != null) return "bool"
            if (p.longOrNull != null) return "int"
            if (p.doubleOrNull != null) return "float"
            return "str"
        }

        private fun sanitizeField(key: String): String {
            if (identifierRegex.matches(key) && key !in pythonKeywords) return key
            val snake =
                buildString {
                    for (ch in key) {
                        when {
                            ch.isLetterOrDigit() || ch == '_' -> append(ch)
                            else -> append('_')
                        }
                    }
                }.trim('_').ifBlank { "field" }
            val prefixed = if (snake.first().isDigit()) "field_$snake" else snake
            return if (prefixed in pythonKeywords) "${prefixed}_" else prefixed
        }

        private fun uniqueName(base: String): String {
            val clean = if (identifierRegex.matches(base) && base !in pythonKeywords) base else "NestedModel"
            var name = clean
            var i = 2
            while (name in usedNames) name = "$clean$i"
            usedNames.add(name)
            return name
        }

        private fun singularize(name: String): String =
            when {
                name.length > 3 && name.endsWith("ies") -> name.dropLast(3) + "y"
                name.length > 3 && name.endsWith('s') && !name.endsWith("ss") -> name.dropLast(1)
                else -> name
            }
    }
}
