package su.kidoz.jetaprog.app.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

internal data class HttpRequestSpec(
    val id: String,
    val name: String,
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String = "",
)

internal data class HttpResponseData(
    val statusCode: Int,
    val reason: String,
    val headers: Map<String, String>,
    val body: String,
    val elapsedMs: Long,
)

internal data class HttpFileDocument(
    val variables: Map<String, String>,
    val requests: List<HttpRequestSpec>,
)

internal object HttpClientSupport {
    private val varDef = Regex("""^@([A-Za-z_]\w*)\s*=\s*(.+)$""")
    private val placeholder = Regex("""\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}""")
    private val fieldLine = Regex("""^\s+([A-Za-z_]\w*)\s*:\s*([^=\n#]+?)(?:\s*=\s*([^\n#]+))?\s*$""")
    private val literalValue = Regex("""Literal\[\s*(['"][^'"]+['"])""")
    private val prettyJson = Json { prettyPrint = true }

    fun parseHttpFile(text: String): HttpFileDocument {
        val lines = text.replace("\r\n", "\n").split('\n')
        val variables = mutableMapOf<String, String>()
        val blocks = mutableListOf<Pair<String?, List<String>>>()
        var current = mutableListOf<String>()
        var currentTitle: String? = null
        var seenFirstBlock = false

        fun flushBlock() {
            if (current.any { it.isNotBlank() }) blocks.add(currentTitle to current.toList())
            current = mutableListOf()
            currentTitle = null
        }

        for (line in lines) {
            if (line.trimStart().startsWith("###")) {
                flushBlock()
                seenFirstBlock = true
                currentTitle =
                    line
                        .trimStart()
                        .removePrefix("###")
                        .trim()
                        .ifBlank { null }
                continue
            }
            if (!seenFirstBlock) {
                val varMatch = varDef.find(line)
                if (varMatch != null) {
                    variables[varMatch.groupValues[1]] = varMatch.groupValues[2].trim()
                    continue
                }
            }
            current.add(line)
        }
        flushBlock()

        val requests = mutableListOf<HttpRequestSpec>()
        blocks.forEachIndexed { blockIdx, blockPair ->
            val customTitle = blockPair.first
            val cleanLines = blockPair.second
            var i = 0
            while (i < cleanLines.size &&
                (
                    cleanLines[i].isBlank() || cleanLines[i].trimStart().startsWith('#') ||
                        cleanLines[i].trimStart().startsWith("//")
                )
            ) {
                i++
            }
            if (i >= cleanLines.size) return@forEachIndexed
            val requestLine = cleanLines[i].trim()
            val tokens = requestLine.split(Regex("\\s+"))
            val (method, url) =
                if (tokens.size >= 2 && tokens[0].all { it.isLetter() }) {
                    tokens[0].uppercase() to tokens.drop(1).joinToString(" ")
                } else {
                    "GET" to requestLine
                }
            if (url.isBlank()) return@forEachIndexed
            i++

            val headers = linkedMapOf<String, String>()
            while (i < cleanLines.size && cleanLines[i].isNotBlank()) {
                val h = cleanLines[i]
                if (':' in h && !h.trimStart().startsWith('#')) {
                    val key = h.substringBefore(':').trim()
                    val value = h.substringAfter(':').trim()
                    if (key.isNotEmpty()) headers[key] = value
                }
                i++
            }
            while (i < cleanLines.size && cleanLines[i].isBlank()) i++
            val body = cleanLines.subList(i, cleanLines.size).joinToString("\n").trimEnd()

            val name = customTitle ?: "$method ${url.take(60)}"
            requests.add(
                HttpRequestSpec(
                    id = "req-${blockIdx + 1}-$method-${url.hashCode().toUInt()}",
                    name = name,
                    method = method,
                    url = url,
                    headers = headers,
                    body = body,
                ),
            )
        }
        return HttpFileDocument(variables, requests)
    }

    fun formatHttpFile(
        variables: Map<String, String>,
        requests: List<HttpRequestSpec>,
    ): String =
        buildString {
            variables.forEach { (k, v) -> append('@').append(k).append(" = ").appendLine(v) }
            if (variables.isNotEmpty()) appendLine()
            requests.forEachIndexed { idx, req ->
                if (idx > 0 || variables.isNotEmpty()) appendLine("### ${req.name}")
                appendLine("${req.method.uppercase()} ${req.url}")
                for ((k, v) in req.headers) appendLine("$k: $v")
                if (req.body.isNotBlank()) {
                    appendLine()
                    appendLine(req.body.trimEnd())
                }
            }
        }

    fun substituteVariables(
        text: String,
        variables: Map<String, String>,
    ): String =
        placeholder.replace(text) { match ->
            variables[match.groupValues[1]] ?: match.value
        }

    fun applyAuthHeaders(
        headers: Map<String, String>,
        bearerToken: String = "",
        basicCredentials: String = "",
    ): Map<String, String> {
        val result = headers.toMutableMap()
        when {
            bearerToken.isNotBlank() -> {
                result["Authorization"] = "Bearer ${bearerToken.trim()}"
            }

            basicCredentials.isNotBlank() && ':' in basicCredentials -> {
                val encoded = Base64.getEncoder().encodeToString(basicCredentials.toByteArray(Charsets.UTF_8))
                result["Authorization"] = "Basic $encoded"
            }
        }
        return result
    }

    fun parseHeadersBlock(block: String): Map<String, String> =
        block
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith('#') && ':' in it }
            .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }

    fun formatHeadersBlock(headers: Map<String, String>): String =
        headers.entries.joinToString("\n") {
            "${it.key}: ${it.value}"
        }

    fun substituteSpec(
        spec: HttpRequestSpec,
        variables: Map<String, String>,
    ): HttpRequestSpec =
        spec.copy(
            url = substituteVariables(spec.url, variables),
            headers = spec.headers.mapValues { substituteVariables(it.value, variables) },
            body = substituteVariables(spec.body, variables),
        )

    /** Build a sample JSON body from a Pydantic model's type annotations and defaults. */
    fun sampleBodyForModel(
        source: String,
        modelClassName: String? = null,
    ): String? {
        val fieldsByClass = pydanticClassFields(source)
        if (fieldsByClass.isEmpty()) return null
        val selectedClass =
            modelClassName?.let { name -> fieldsByClass[name] } ?: fieldsByClass.values.firstOrNull()
                ?: return null
        val jsonObj = buildObjectFromFields(selectedClass, fieldsByClass, depth = 0)
        return prettyJson.encodeToString(JsonElement.serializer(), jsonObj)
    }

    private fun buildObjectFromFields(
        fields: List<Triple<String, String, String?>>,
        allFields: Map<String, List<Triple<String, String, String?>>>,
        depth: Int,
    ): JsonObject =
        buildJsonObject {
            for ((name, typeRaw, default) in fields) {
                val value = sampleValueForType(typeRaw, default, allFields, depth)
                put(name, value)
            }
        }

    private fun sampleValueForType(
        typeRaw: String,
        default: String?,
        allFields: Map<String, List<Triple<String, String, String?>>>,
        depth: Int,
    ): JsonElement {
        val t = typeRaw.trim()
        val cleanDefault = default?.trim()?.takeIf { !it.startsWith("Field(") && it != "None" }
        if (cleanDefault != null) {
            literalToJsonElement(cleanDefault)?.let { return it }
        }
        if (t.startsWith("Optional[") && t.endsWith(']')) {
            return sampleValueForType(t.removePrefix("Optional[").removeSuffix("]"), null, allFields, depth)
        }
        val unionClean = if ("|" in t) t.substringBefore('|').trim() else t
        val lit = literalValue.find(unionClean)
        if (lit != null) return JsonPrimitive(lit.groupValues[1].removeSurrounding("\"").removeSurrounding("'"))

        val base = unionClean.substringBefore('[').substringAfterLast('.').trim()
        return when (base) {
            "str" -> {
                JsonPrimitive("example")
            }

            "int" -> {
                JsonPrimitive(1)
            }

            "float" -> {
                JsonPrimitive(1.0)
            }

            "bool" -> {
                JsonPrimitive(true)
            }

            "bytes" -> {
                JsonPrimitive("")
            }

            "datetime" -> {
                JsonPrimitive("2025-01-01T00:00:00Z")
            }

            "date" -> {
                JsonPrimitive("2025-01-01")
            }

            "UUID" -> {
                JsonPrimitive("00000000-0000-0000-0000-000000000001")
            }

            "EmailStr" -> {
                JsonPrimitive("user@example.com")
            }

            "Any" -> {
                JsonNull
            }

            "list", "List", "Sequence", "set" -> {
                val inner = unionClean.substringAfter('[', "").substringBeforeLast(']', "")
                buildJsonArray {
                    if (inner.isNotBlank() && depth < 3) {
                        add(sampleValueForType(inner, null, allFields, depth + 1))
                    }
                }
            }

            "dict", "Dict", "Mapping" -> {
                buildJsonObject { }
            }

            else -> {
                val nested = allFields[unionClean.substringAfterLast('.')]
                if (nested != null && depth < 3) {
                    buildObjectFromFields(nested, allFields, depth + 1)
                } else {
                    JsonPrimitive("")
                }
            }
        }
    }

    private fun literalToJsonElement(literal: String): JsonElement? {
        val trimmed = literal.trim().removeSuffix(",")
        if (trimmed.startsWith("\"") || trimmed.startsWith("'")) {
            return JsonPrimitive(trimmed.trim('"', '\''))
        }
        if (trimmed == "True") return JsonPrimitive(true)
        if (trimmed == "False") return JsonPrimitive(false)
        trimmed.toIntOrNull()?.let { return JsonPrimitive(it) }
        trimmed.toDoubleOrNull()?.let { return JsonPrimitive(it) }
        return null
    }

    private val classHeaderRegex = Regex("""(?m)^class\s+([A-Za-z_]\w*)[^\n:]*:""")

    private fun pydanticClassFields(source: String): Map<String, List<Triple<String, String, String?>>> {
        val out = mutableMapOf<String, List<Triple<String, String, String?>>>()
        val headers = classHeaderRegex.findAll(source).toList()
        for ((idx, header) in headers.withIndex()) {
            val startLineEnd = source.indexOf('\n', header.range.first).let { if (it < 0) source.length else it + 1 }
            val nextClassStart = headers.getOrNull(idx + 1)?.range?.first ?: source.length
            var bodyEnd = nextClassStart
            var cursor = startLineEnd
            while (cursor < nextClassStart) {
                val lineEnd =
                    source.indexOf('\n', cursor).let {
                        if (it <
                            0
                        ) {
                            nextClassStart
                        } else {
                            minOf(it + 1, nextClassStart)
                        }
                    }
                val line = source.substring(cursor, lineEnd)
                if (line.isNotBlank() && line.first().isLetterOrDigit()) {
                    bodyEnd = cursor
                    break
                }
                cursor = lineEnd
            }
            if (bodyEnd < startLineEnd) continue
            val body = source.substring(startLineEnd, bodyEnd)
            val fields = mutableListOf<Triple<String, String, String?>>()
            for (line in body.lines()) {
                val m = fieldLine.matchEntire(line) ?: continue
                val name = m.groupValues[1]
                if (name == "model_config" || name.startsWith('_')) continue
                val default = m.groupValues[3].trim().ifBlank { null }
                fields.add(Triple(name, m.groupValues[2].trim(), default))
            }
            if (fields.isNotEmpty()) out.putIfAbsent(header.groupValues[1], fields)
        }
        return out
    }

    fun prettyJsonOrSelf(text: String): String {
        val trimmed = text.trim()
        if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) return text
        return runCatching {
            val element = prettyJson.parseToJsonElement(text)
            prettyJson.encodeToString(JsonElement.serializer(), element)
        }.getOrDefault(text)
    }
}
