package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

/** A client can shorten the budget for a query, including all nested calls in a batch. */
internal fun Tool.withDeadline(): Tool {
    val field =
        buildJsonObject {
            put("type", "integer")
            put("minimum", 1)
            put("maximum", 120000)
            put("description", "Optional time budget in milliseconds")
        }
    val properties = JsonObject(inputSchema.getValue("properties").jsonObject + ("timeoutMs" to field))
    return copy(
        inputSchema = JsonObject(inputSchema + ("properties" to properties)),
        handler = { args ->
            if ("timeoutMs" !in args) {
                handler(args)
            } else {
                val timeout = args.positiveInt("timeoutMs")
                require(timeout != null && timeout <= 120000) { "Expected timeoutMs from 1 to 120000." }
                withTimeoutOrNull(timeout.toLong()) { handler(args) }
                    ?: ToolResult.Error("Language query timed out after $timeout ms.")
            }
        },
    )
}
