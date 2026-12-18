package su.kidoz.jetaprog.mcp.server.transport

import io.ktor.http.Headers
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.McpErrorCodes
import su.kidoz.jetaprog.mcp.server.protocol.stringValue
import java.util.Base64

internal const val VERSION_HEADER = "MCP-Protocol-Version"
private const val VERSION_KEY = "io.modelcontextprotocol/protocolVersion"
private const val HEADER_MISMATCH = -32020
private const val UNSUPPORTED = -32022

internal fun JsonObject.metadataError(headers: Headers): JsonObject? {
    val params = get("params") as? JsonObject
    val meta = params?.get("_meta") as? JsonObject
    val version = headers[VERSION_HEADER]
    val method = stringValue("method")

    fun error(
        code: Int,
        message: String,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", this@metadataError["id"] ?: JsonNull)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
                if (code == UNSUPPORTED) {
                    putJsonObject("data") {
                        put("requested", version)
                        putJsonArray("supported") {
                            add(MCP_REQUEST_VERSION)
                            add(MCP_PROTOCOL_VERSION)
                        }
                    }
                }
            }
        }
    if (headers.getAll(VERSION_HEADER).orEmpty().size > 1) return error(HEADER_MISMATCH, "Duplicate protocol version")
    if (version != null && version != MCP_PROTOCOL_VERSION && version != MCP_REQUEST_VERSION) {
        return error(UNSUPPORTED, "Unsupported protocol version")
    }
    val modern = version == MCP_REQUEST_VERSION || meta?.containsKey(VERSION_KEY) == true || method == "server/discover"
    if (!modern) return null
    if (meta?.stringValue(VERSION_KEY) == null && version == MCP_REQUEST_VERSION) {
        return error(McpErrorCodes.INVALID_PARAMS, "Missing protocol version in metadata")
    }
    if (version != MCP_REQUEST_VERSION || meta?.stringValue(VERSION_KEY) != version ||
        method == null || headers.getAll("Mcp-Method")?.singleOrNull() != method
    ) {
        return error(HEADER_MISMATCH, "Protocol version or method mismatch")
    }
    val key =
        when (method) {
            "tools/call", "prompts/get" -> "name"
            "resources/read" -> "uri"
            else -> null
        }
    if (key != null) {
        val name = headers.getAll("Mcp-Name")?.singleOrNull()?.decodedName()
        if (name == null || name != params.stringValue(key)) return error(HEADER_MISMATCH, "Mcp-Name mismatch")
    }
    val info = meta["io.modelcontextprotocol/clientInfo"] as? JsonObject
    val invalidIdentity =
        "io.modelcontextprotocol/clientInfo" in meta &&
            (info?.stringValue("name") == null || info.stringValue("version") == null)
    if (invalidIdentity ||
        meta["io.modelcontextprotocol/clientCapabilities"] !is JsonObject
    ) {
        return error(McpErrorCodes.INVALID_PARAMS, "Missing client metadata")
    }
    return null
}

private fun String.decodedName(): String? {
    if (!startsWith("=?base64?")) return this
    if (!endsWith("?=")) return null
    return runCatching {
        Base64.getDecoder().decode(removePrefix("=?base64?").dropLast(2)).decodeToString(throwOnInvalidSequence = true)
    }.getOrNull()
}
