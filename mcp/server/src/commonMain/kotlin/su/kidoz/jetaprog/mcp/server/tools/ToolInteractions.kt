package su.kidoz.jetaprog.mcp.server.tools

import kotlinx.serialization.json.JsonObject

/** A choice between current identifiers. Selecting an option never replaces authorization. */
public data class ToolChoice(
    val field: String,
    val message: String,
    val options: Map<String, String>,
)

/** Adapts a tool's existing asynchronous operation to negotiated MCP Tasks. */
public interface ToolTasks {
    /** True only while the underlying operation and status query are permitted. */
    public fun available(): Boolean

    /** Track a successfully dispatched operation, or retain the ordinary result. */
    public fun track(
        tool: String,
        result: ToolResult.Success,
    ): JsonObject?

    /** Return a detailed task snapshot for an authorized handle. */
    public fun get(id: String): JsonObject?

    /** Request cancellation of this operation only. */
    public suspend fun cancel(id: String): Boolean
}
