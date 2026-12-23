package su.kidoz.jetaprog.acp.adapters.codex

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.asPromptText
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.McpServer

internal fun threadOptions(
    cwd: String,
    servers: List<McpServer>,
    id: String? = null,
): JsonObject =
    buildJsonObject {
        id?.let { put("threadId", it) }
        put("cwd", cwd)
        put("sandbox", "read-only")
        put("approvalPolicy", "on-request")
        put("approvalsReviewer", "user")
        if (servers.isNotEmpty()) {
            putJsonObject("config") {
                putJsonObject("mcp_servers") {
                    for (server in servers) put(server.name, server.configuration())
                }
            }
        }
    }

private fun McpServer.configuration(): JsonObject =
    buildJsonObject {
        when (val server = this@configuration) {
            is McpServer.Http -> {
                put("url", server.url)
                putJsonObject("http_headers") {
                    server.headers.forEach { put(it.name, it.value) }
                }
            }

            is McpServer.Stdio -> {
                put("command", server.command)
                put("args", JsonArray(server.args.map { JsonPrimitive(it) }))
                putJsonObject("env") {
                    server.env.forEach { put(it.name, it.value) }
                }
            }
        }
    }

internal fun ContentBlock.codexInput(): JsonObject =
    buildJsonObject {
        when (val block = this@codexInput) {
            is ContentBlock.Image -> {
                put("type", "image")
                put("url", "data:${block.mimeType};base64,${block.data}")
            }

            else -> {
                put("type", "text")
                put("text", block.asPromptText())
            }
        }
    }
