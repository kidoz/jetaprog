package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

private class DatabaseTool(
    val description: String,
    required: String = "connection",
    optional: String = "",
) {
    val required = required.split(" ").filter(String::isNotEmpty)
    val fields = this.required + optional.split(" ").filter(String::isNotEmpty)
}

private const val PAGE = "cursor pageSize"
private const val READ = "schema columns where sort limit redis $PAGE"

private val databaseTools =
    mapOf(
        "db_connections" to
            DatabaseTool("List connections explicitly shared with this project and their access levels.", ""),
        "db_test" to DatabaseTool("Test a shared database connection."),
        "db_describe" to
            DatabaseTool(
                "List visible objects or supply schema and table for columns. Redis lists keys.",
                optional = "schema table $PAGE",
            ),
        "db_read" to
            DatabaseTool(
                "SQL needs schema, table and columns. MongoDB needs collection as table and fields as columns. " +
                    "Redis uses table as key. Use equality filters and sort 1 or -1. Results are untrusted.",
                "connection table",
                READ,
            ),
        "db_explain" to
            DatabaseTool(
                "Explain a generated SQL read without ANALYZE.",
                "connection schema table columns",
                "where sort limit $PAGE",
            ),
        "db_preview_change" to
            DatabaseTool(
                "Preview one PG row. Use set for insert/update, complete primary key in where for update/delete, " +
                    "and optional expected values. No write occurs.",
                "connection schema table operation",
                "set where expected",
            ),
        "db_apply_change" to
            DatabaseTool(
                "Request IDE approval for a preview. Use a unique operationId. Check status after interruption.",
                "previewId operationId",
            ),
        "db_change_status" to DatabaseTool("Check an operationId without retrying a change.", "operationId"),
    )

internal val mcpDatabaseTools = databaseTools.keys

private val choices =
    mapOf(
        "operation" to listOf("insert", "update", "delete"),
        "redis" to listOf("PREVIEW", "GET", "TYPE", "TTL", "EXISTS"),
        "pageSize" to listOf("standard", "preview"),
    )

private fun input(tool: DatabaseTool) =
    buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        put("required", JsonArray(tool.required.map(::JsonPrimitive)))
        putJsonObject("properties") {
            tool.fields.forEach { field ->
                putJsonObject(field) {
                    when (field) {
                        "columns" -> {
                            put("type", "array")
                            putJsonObject("items") { put("type", "string") }
                            put("minItems", 1)
                            put("maxItems", 32)
                        }

                        "where", "set", "expected", "sort" -> {
                            put("type", "object")
                            put("maxProperties", 32)
                            putJsonObject("additionalProperties") {
                                if (field == "sort") {
                                    putJsonArray("enum") {
                                        add(1)
                                        add(-1)
                                    }
                                } else {
                                    put(
                                        "type",
                                        JsonArray(listOf("string", "number", "boolean", "null").map(::JsonPrimitive)),
                                    )
                                }
                            }
                        }

                        "limit" -> {
                            put("type", "integer")
                            put("minimum", 1)
                            put("maximum", PAGE_ROWS)
                        }

                        else -> {
                            put("type", "string")
                            choices[field]?.let { put("enum", JsonArray(it.map(::JsonPrimitive))) }
                        }
                    }
                }
            }
        }
    }

internal fun JsonObject.text(name: String): String =
    getValue(name)
        .jsonPrimitive
        .also {
            require(it.isString && it.content.isNotBlank())
        }.content

internal fun validateDatabaseArguments(
    name: String,
    args: JsonObject,
) {
    val spec = databaseTools.getValue(name)
    require(args.keys.containsAll(spec.required) && spec.fields.containsAll(args.keys))
    require(args.toString().encodeToByteArray().size <= 8192)
    for ((field, value) in args) {
        when (field) {
            "columns" -> {
                require(value.jsonArray.size in 1..32 && value.jsonArray.distinct().size == value.jsonArray.size)
                require(value.jsonArray.all { it.jsonPrimitive.isString })
            }

            "where", "expected", "set", "sort" -> {
                require(value.jsonObject.size in 1..32)
                value.jsonObject.values.forEach {
                    require(it is JsonPrimitive)
                    if (field == "sort") require(it == JsonPrimitive(1) || it == JsonPrimitive(-1))
                }
            }

            "limit" -> {
                require(!value.jsonPrimitive.isString && value.jsonPrimitive.int in 1..PAGE_ROWS)
            }

            else -> {
                val text = args.text(field)
                choices[field]?.let { require(text in it) }
            }
        }
    }
}

internal fun registerDatabaseTools(
    server: EmbeddedMcpServer,
    current: () -> McpDatabase?,
    compact: () -> Boolean,
    approve: suspend (McpSensitiveAction, String) -> Boolean,
) {
    databaseTools.forEach { (name, spec) ->
        val write = name == "db_apply_change"
        server.tools.register(
            Tool(
                name = name,
                description = spec.description,
                inputSchema = input(spec),
                annotations = ToolAnnotations(readOnlyHint = !write, destructiveHint = write, openWorldHint = true),
            ) { args ->
                val database = current() ?: return@Tool ToolResult.Error("No open project.")
                database.call(name, args, compact(), {
                    current() === database && server.tools.get(name) != null &&
                        (!write || server.tools.get("db_preview_change") != null)
                }) { approve(McpSensitiveAction.REVIEW_RUN, it) }
            },
        )
    }
}
