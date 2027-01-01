package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry

internal const val LANGUAGE_BATCH = "language_batch"
private const val MAX_QUERIES = 8
private val sharedKeys = setOf("source", "path", "dirty", "sourceSha256")
private val batchMembers =
    insightTools.keys + languageTools.keys - setOf("lsp_status", "lsp_health", "workspace_symbols")

internal fun languageBatch(
    tools: ToolsRegistry,
    current: () -> ProjectSession?,
    compact: () -> Boolean,
): Tool =
    Tool(
        name = LANGUAGE_BATCH,
        description = "Send 1–8 queries or auto=true for hover, fixes and related project lines.",
        annotations = ToolAnnotations(readOnlyHint = true),
        inputSchema =
            objectSchema(
                "path" to "One project file for every query",
                "expectedSha256" to "Optional source revision",
                required = listOf("path"),
            ) {
                positiveField("line")
                positiveField("column")
                putJsonObject("auto") {
                    put("type", "boolean")
                    put(
                        "description",
                        "Select read-only queries at line and column or the active caret. Requires read_file.",
                    )
                }
                putJsonObject("brief") {
                    put("type", "boolean")
                    put(
                        "description",
                        "Return token and highlight tuples with columns. Omit false clipped and zero skippedFiles.",
                    )
                }
                putJsonObject("queries") {
                    put("type", "array")
                    put("minItems", 1)
                    put("maxItems", MAX_QUERIES)
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("tool") { put("type", "string") }
                            putJsonObject("arguments") { put("type", "object") }
                        }
                        putJsonArray("required") { add(JsonPrimitive("tool")) }
                    }
                }
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        if (args["auto"] == JsonPrimitive(true)) return@Tool tools.languageContext(session, current, args)
        require("auto" !in args || args["auto"] == JsonPrimitive(false)) { "Expected boolean auto." }
        val path = requireNotNull(args.sourceString("path"))
        val brief = args["brief"] == JsonPrimitive(true)
        require(brief || "brief" !in args || args["brief"] == JsonPrimitive(false)) { "Expected boolean brief." }
        val queries = args["queries"] as? JsonArray
        require(queries != null && queries.size in 1..MAX_QUERIES) { "Supply 1 to 8 queries." }
        val calls =
            queries.map { query ->
                require(query is JsonObject)
                val name = query.sourceString("tool")
                require(name != null && name in batchMembers && tools.get(name)?.annotations?.readOnlyHint == true) {
                    "Expected an enabled read-only document language query."
                }
                val fields = query["arguments"] ?: buildJsonObject {}
                require(fields is JsonObject && "path" !in fields && "expectedSha256" !in fields)
                name to fields
            }
        var shared: Map<String, JsonElement>? = null
        val rows = mutableListOf<JsonObject>()
        val limit = if (compact()) COMPACT_BYTES * 2 else PREVIEW_BYTES
        var remaining = limit
        for ((name, fields) in calls) {
            check(current() === session && tools.get(LANGUAGE_BATCH) != null)
            val input =
                buildJsonObject {
                    put("path", path)
                    (shared?.get("sourceSha256") ?: args["expectedSha256"])?.let { put("expectedSha256", it) }
                    fields.forEach { (key, value) -> put(key, value) }
                }
            val result = tools.execute(name, input)
            if (result is ToolResult.Error) return@Tool ToolResult.Error("$name failed. ${result.message}")
            val data = requireNotNull((result as ToolResult.Success).structuredContent)
            val metadata = data.filterKeys { it in sharedKeys }
            require(shared == null || shared == metadata) { "Source changed during batch." }
            shared = metadata
            val fieldsOut = (data - sharedKeys) + ("tool" to JsonPrimitive(name))
            val row = if (brief) briefRow(fieldsOut) else JsonObject(fieldsOut)
            remaining -= row.toString().encodeToByteArray().size
            require(remaining >= 0) { "Batch too large. Narrow the queries." }
            rows.add(row)
        }
        check(current() === session && tools.get(LANGUAGE_BATCH) != null && calls.all { tools.get(it.first) != null })
        val batch = JsonObject(requireNotNull(shared) + ("results" to JsonArray(rows)))
        require(batch.toString().encodeToByteArray().size <= limit) { "Batch too large. Narrow the queries." }
        structured(batch)
    }

private fun briefRow(fields: Map<String, JsonElement>): JsonObject {
    val result = fields.toMutableMap()
    result.remove("clipped", JsonPrimitive(false))
    result.remove("skippedFiles", JsonPrimitive(0))
    val key =
        when (fields["tool"]) {
            JsonPrimitive("semantic_tokens") -> "tokens"
            JsonPrimitive("document_highlights") -> "highlights"
            else -> return JsonObject(result)
        }
    // Incremental token reports have entries or added/removed arrays instead.
    val rows = (fields[key] as? JsonArray ?: return JsonObject(result)).map { it as JsonObject }
    if (rows.isEmpty()) return JsonObject(result)
    val columns = rows.flatMap { it.keys }.distinct()
    result["columns"] = JsonArray(columns.map { JsonPrimitive(it) })
    result[key] =
        JsonArray(rows.map { row -> JsonArray(columns.map { row[it] ?: kotlinx.serialization.json.JsonNull }) })
    return JsonObject(result)
}
