package su.kidoz.jetaprog.acp.adapters.claude

import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.asPromptText
import su.kidoz.jetaprog.acp.adapters.common.sessionControls
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.adapters.common.validateChoice
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.AvailableCommand
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.ModelInfo
import su.kidoz.jetaprog.acp.protocol.PromptRequest
import su.kidoz.jetaprog.acp.protocol.SessionMode
import su.kidoz.jetaprog.acp.protocol.SessionModeState
import su.kidoz.jetaprog.acp.protocol.SessionModelState

internal val interactiveFlags =
    listOf(
        "-p",
        "--verbose",
        "--input-format",
        "stream-json",
        "--output-format",
        "stream-json",
        "--include-partial-messages",
        "--await-initialize",
        "--strict-mcp-config",
        "--permission-prompt-tool",
        "stdio",
    )

private val modes =
    listOf(
        SessionMode("manual", "Manual", "Ask whenever Claude Code requires approval"),
        SessionMode("plan", "Plan", "Explore and plan changes"),
        SessionMode("acceptEdits", "Accept edits", "Allow Claude Code to edit files without prompting"),
    )

internal data class ClaudeSettings(
    val models: SessionModelState,
    val commands: List<AvailableCommand>,
    val effortLevels: Map<String, List<String>>,
    val mode: String = "manual",
    val effort: String = "default",
) {
    val permissions = SessionModeState(mode, modes)
    private val levels = effortLevels[models.currentModelId].orEmpty()
    val options =
        sessionControls(
            models,
            permissions,
            mapOf("default" to "Default") + levels.associateWith { it.replaceFirstChar(Char::uppercase) },
            effort.takeIf { levels.isNotEmpty() },
        )

    fun changed(
        key: String,
        value: String,
    ): ClaudeSettings {
        options.validateChoice(key, value)
        return when (key) {
            "mode" -> {
                copy(mode = value)
            }

            "effort" -> {
                copy(effort = value)
            }

            else -> {
                copy(
                    models = models.copy(currentModelId = value),
                    effort = effort.takeIf { it in effortLevels[value].orEmpty() } ?: "default",
                )
            }
        }
    }

    fun flags(): List<String> =
        buildList {
            addAll(interactiveFlags)
            if (effort != "default") addAll(listOf("--effort", effort))
            addAll(listOf("--permission-mode", mode))
            if (models.currentModelId != "default") addAll(listOf("--model", models.currentModelId))
        }
}

internal fun JsonObject.claudeSettings(): ClaudeSettings {
    val commands =
        (get("commands") as? JsonArray)
            .orEmpty()
            .mapNotNull { item ->
                val command = item as? JsonObject ?: return@mapNotNull null
                val name =
                    command.string("name")?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                AvailableCommand(name, command.string("description"))
            }.distinctBy { it.name }
    val levels = mutableMapOf<String, List<String>>()
    val choices =
        (get("models") as? JsonArray).orEmpty().mapNotNull {
            val model = it.jsonObject
            val id = model.string("value")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            if (model["supportsEffort"] != JsonPrimitive(false)) {
                levels[id] =
                    (model["supportedEffortLevels"] as? JsonArray)
                        .orEmpty()
                        .mapNotNull { (it as? JsonPrimitive)?.content }
                        .filter { it in setOf("low", "medium", "high", "xhigh", "max") }
            }
            ModelInfo(id, model.string("displayName") ?: id, model.string("description"))
        }
    val all =
        if (choices.any { it.modelId == "default" }) {
            choices
        } else {
            listOf(ModelInfo("default", "Default")) +
                choices
        }
    return ClaudeSettings(SessionModelState(all, "default"), commands, levels)
}

/** Send headers and environment values through stdin, never through an argument or temporary file. */
internal suspend fun AcpTransport.initializeClaude(servers: List<McpServer>): JsonObject {
    val init =
        buildJsonObject {
            put("type", "control_request")
            put("request_id", "init")
            putJsonObject("request") {
                put("subtype", "initialize")
                if (servers.isNotEmpty()) {
                    putJsonObject("mcpServers") {
                        servers.forEach { server ->
                            putJsonObject(server.name) {
                                when (server) {
                                    is McpServer.Stdio -> {
                                        put("type", "stdio")
                                        put("command", server.command)
                                        put("args", JsonArray(server.args.map { JsonPrimitive(it) }))
                                        putJsonObject("env") { server.env.forEach { put(it.name, it.value) } }
                                    }

                                    is McpServer.Http -> {
                                        put("type", "http")
                                        put("url", server.url)
                                        putJsonObject("headers") { server.headers.forEach { put(it.name, it.value) } }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    send(init.toString())
    val response =
        withTimeoutOrNull(30_000) {
            incoming.firstOrNull { line ->
                val event = Json.parseToJsonElement(line).jsonObject
                event.string("type") == "control_response" &&
                    event["response"]?.jsonObject?.string("request_id") == "init"
            }
        } ?: error("Claude Code did not initialize. Check the CLI version and login.")
    val envelope =
        Json
            .parseToJsonElement(response)
            .jsonObject
            .getValue("response")
            .jsonObject
    check(envelope.string("subtype") == "success") { "Claude Code refused initialization" }
    val payload = envelope.getValue("response").jsonObject
    check(servers.isEmpty() || payload["mcp_servers_applied"] == JsonPrimitive(true)) {
        "Claude rejected the MCP configuration"
    }
    return payload
}

internal fun PromptRequest.claudeMessage(): JsonObject =
    buildJsonObject {
        put("type", "user")
        putJsonObject("message") {
            put("role", "user")
            put(
                "content",
                JsonArray(
                    prompt.map { block ->
                        buildJsonObject {
                            if (block is ContentBlock.Image) {
                                put("type", "image")
                                putJsonObject("source") {
                                    put("type", "base64")
                                    put("media_type", block.mimeType)
                                    put("data", block.data)
                                }
                            } else {
                                put("type", "text")
                                put("text", block.asPromptText())
                            }
                        }
                    },
                ),
            )
        }
    }
