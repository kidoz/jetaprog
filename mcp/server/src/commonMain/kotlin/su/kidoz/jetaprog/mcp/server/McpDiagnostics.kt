package su.kidoz.jetaprog.mcp.server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.mcp.server.protocol.stringValue

/** A completed request. Only locally known operation names and numeric metadata are retained. */
public data class McpRequest(
    /** Completion time in Unix milliseconds. */
    val completedAt: Long,
    /** Known method or tool name, or a generic label for untrusted input. */
    val operation: String,
    /** Elapsed time including dispatch, approval and encoding. */
    val durationMillis: Long,
    /** Encoded JSON body size, excluding HTTP headers. */
    val responseBytes: Int,
    /** HTTP response status. */
    val status: Int,
    /** JSON-RPC error code, if present. */
    val errorCode: Int? = null,
    /** Whether a tool returned an execution error inside an otherwise successful response. */
    val toolError: Boolean = false,
) {
    /** Includes protocol and execution errors even on HTTP success. */
    public val failed: Boolean get() = status >= 400 || errorCode != null || toolError
}

/** Bounded, process-local history for one embedded server. Never retains request or response bodies. */
public class McpDiagnostics internal constructor(
    private val knownTool: (String) -> Boolean = { false },
) {
    private val records = MutableStateFlow<List<McpRequest>>(emptyList())

    /** Most recent completions first. */
    public val history: StateFlow<List<McpRequest>> = records.asStateFlow()

    /** Forget completed requests. Requests still in flight can complete afterwards. */
    public fun clear() {
        records.value = emptyList()
    }

    internal fun record(request: McpRequest) {
        records.update { listOf(request) + it.take(LIMIT - 1) }
    }

    internal fun operation(request: JsonObject): String {
        val method = request.stringValue("method")
        if (method == "tools/call") {
            val name = (request["params"] as? JsonObject)?.stringValue("name")
            return name?.takeIf(knownTool) ?: method
        }
        return method?.takeIf { it in METHODS } ?: "Unknown request"
    }

    private companion object {
        const val LIMIT = 50
        val METHODS =
            setOf(
                "initialize",
                "notifications/initialized",
                "ping",
                "server/discover",
                "skills/list",
                "skills/get",
                "tasks/get",
                "tasks/update",
                "tasks/cancel",
                "subscriptions/listen",
                "tools/list",
                "resources/list",
                "resources/templates/list",
                "resources/read",
                "prompts/list",
                "prompts/get",
            )
    }
}
