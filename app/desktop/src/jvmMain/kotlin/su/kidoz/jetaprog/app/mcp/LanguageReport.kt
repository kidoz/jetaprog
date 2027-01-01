package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

/** Keep ordinary pages streaming. Incremental clients get structured rows from the bounded change history. */
internal class LanguageReport(
    private val session: ProjectSession,
    private val args: JsonObject,
    private val small: Boolean,
    private val scope: String,
    stream: String,
    private val history: McpChangeHistory,
) {
    val tracking = "since" in args
    private val key = "$stream:${args["startLine"]}:${args["endLine"]}"
    private val page = McpPage(scope, args.sourceString("cursor"), small)
    private val rows = mutableListOf<String>()
    private var chars = 0
    private val revisions = StringBuilder()

    fun revision(value: String) {
        if (tracking) revisions.append(value.length).append(':').append(value) else page.revision(value)
    }

    fun addItem(item: JsonObject) {
        if (!tracking) return page.addItem(item)
        val row = item.toString()
        chars += row.length
        require(
            rows.size < MAX_CHANGE_ROWS && chars <= MAX_CHANGE_CHARS &&
                row.encodeToByteArray().size <= COMPACT_BYTES - 2,
        ) {
            "Report too large for change tracking. Narrow the range or omit since and cursor."
        }
        rows.add(row)
    }

    suspend fun finish(
        empty: String,
        rowsKey: String,
    ): ToolResult {
        if (!tracking) return page.finish(empty, rowsKey = rowsKey)
        val result = history.query(session, args, small, rows.asSequence(), key, "$scope:$revisions")
        if (result !is ToolResult.Success) return result
        val data = requireNotNull(result.structuredContent)
        return structured(
            JsonObject(
                data.mapValues { (_, value) ->
                    if (value is JsonArray) {
                        JsonArray(value.map { Json.parseToJsonElement(it.jsonPrimitive.content) })
                    } else {
                        value
                    }
                },
            ),
        )
    }
}
