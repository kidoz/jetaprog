package su.kidoz.jetaprog.mcp.server.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.CapabilitiesConfig
import su.kidoz.jetaprog.mcp.server.prompts.PromptsRegistry
import su.kidoz.jetaprog.mcp.server.resources.ResourceContent
import su.kidoz.jetaprog.mcp.server.resources.ResourcesManager
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Stateless MCP JSON-RPC 2.0 request handler.
 *
 * Translates a single incoming JSON-RPC message into a response object (or `null`
 * for notifications), dispatching `initialize`, `tools/list`, `tools/call`,
 * `resources/list`, `prompts/list` and `ping` against the registries. The transport
 * layer is responsible for delivery; this class is pure and unit-testable.
 */
public class McpDispatcher(
    private val serverInfo: ServerInfo,
    private val tools: ToolsRegistry,
    private val resources: ResourcesManager = ResourcesManager(),
    private val prompts: PromptsRegistry = PromptsRegistry(),
    private val capabilities: CapabilitiesConfig = CapabilitiesConfig(),
    private val streaming: Boolean = false,
) {
    /**
     * Handles one JSON-RPC [request], returning the response object, or `null` when
     * the message is a notification (no `id`) that needs no reply.
     */
    public suspend fun handle(request: JsonObject): JsonObject? {
        val method = request.stringValue("method")
        val id = request["id"]
        if (request.stringValue("jsonrpc") != "2.0" || method == null ||
            (id != null && (id !is JsonPrimitive || (!id.isString && id.longOrNull == null)))
        ) {
            return errorResponse(JsonNull, McpErrorCodes.INVALID_REQUEST, "Invalid JSON-RPC envelope")
        }
        if (id == null) return null
        if ("params" in request && request["params"] !is JsonObject) {
            return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Expected object parameters")
        }
        val enabled =
            when (method.substringBefore('/')) {
                "tools" -> capabilities.tools
                "resources" -> capabilities.resources
                "prompts" -> capabilities.prompts
                else -> true
            }
        if (!enabled) return errorResponse(id, McpErrorCodes.METHOD_NOT_FOUND, "Method unavailable")
        val params = request["params"] as? JsonObject
        val meta = params?.get("_meta") as? JsonObject
        val modern = meta?.stringValue("io.modelcontextprotocol/protocolVersion") == MCP_REQUEST_VERSION
        val response =
            when (method) {
                "server/discover" -> {
                    success(id, discoverResult())
                }

                "initialize" -> {
                    if (modern) {
                        errorResponse(id, McpErrorCodes.METHOD_NOT_FOUND, "Use server/discover")
                    } else {
                        success(id, initializeResult())
                    }
                }

                "ping" -> {
                    if (modern) return errorResponse(id, McpErrorCodes.METHOD_NOT_FOUND, "Use server/discover")
                    success(id, buildJsonObject {})
                }

                "tools/list" -> {
                    success(id, toolsListResult())
                }

                "tools/call" -> {
                    toolsCall(id, params, modern)
                }

                "subscriptions/listen" -> {
                    if (!modern || !streaming) return unavailable(id)
                    return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Invalid subscription filter")
                }

                "skills/list", "skills/get" -> {
                    if (!modern || !capabilities.resources) return unavailable(id)
                    val entries = resources.skills()
                    if (method == "skills/list") {
                        success(id, buildJsonObject { putJsonArray("skills") { entries.values.forEach { add(it) } } })
                    } else {
                        val entry =
                            entries[params.stringValue("uri")]
                                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Unknown skill URI")
                        success(id, buildJsonObject { put("skill", entry) })
                    }
                }

                "tasks/get", "tasks/update", "tasks/cancel" -> {
                    if (!modern || !capabilities.tools || !params.supports(TASKS)) return unavailable(id)
                    taskRequest(id, method, params)
                }

                "resources/list" -> {
                    success(id, resourcesListResult())
                }

                "resources/templates/list" -> {
                    // Only concrete project resources are registered.
                    success(id, buildJsonObject { putJsonArray("resourceTemplates") {} })
                }

                "resources/read" -> {
                    resourcesRead(id, params)
                }

                "prompts/list" -> {
                    success(id, promptsListResult())
                }

                "prompts/get" -> {
                    promptsGet(id, params)
                }

                else -> {
                    errorResponse(id, McpErrorCodes.METHOD_NOT_FOUND, "Unknown method: $method")
                }
            }
        val result = response["result"] as? JsonObject ?: return response
        if (!modern) return response
        val completed =
            buildJsonObject {
                result.forEach { (key, value) -> put(key, value) }
                if ("resultType" !in result) put("resultType", "complete")
                if (method in cacheableMethods) {
                    put("cacheScope", "private")
                    put("ttlMs", 0)
                }
                putJsonObject("_meta") { put("io.modelcontextprotocol/serverInfo", identity()) }
            }
        return success(id, completed)
    }

    private fun unavailable(id: JsonElement) = errorResponse(id, McpErrorCodes.METHOD_NOT_FOUND, "Method unavailable")

    private suspend fun taskRequest(
        id: JsonElement,
        method: String,
        params: JsonObject,
    ): JsonObject {
        val tasks = tools.tasks?.takeIf { it.available() } ?: return unavailable(id)
        val handle = params.stringValue("taskId")
        val snapshot =
            handle?.let { tasks.get(it) }
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Unknown or expired taskId.")
        return when {
            method == "tasks/get" -> success(id, snapshot)
            method == "tasks/update" -> errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Task has no pending input.")
            tasks.cancel(handle) -> success(id, buildJsonObject {})
            else -> errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Cancellation denied or task no longer running.")
        }
    }

    private fun identity(): JsonObject =
        buildJsonObject {
            put("name", serverInfo.name)
            put("version", serverInfo.version)
            serverInfo.title?.let { put("title", it) }
        }

    private fun initializeResult(modern: Boolean = false): JsonObject =
        buildJsonObject {
            put("protocolVersion", MCP_PROTOCOL_VERSION)
            putJsonObject("capabilities") {
                if (capabilities.tools) putJsonObject("tools") { put("listChanged", modern && streaming) }
                if (capabilities.resources) {
                    putJsonObject("resources") {
                        put("subscribe", modern && streaming)
                        put("listChanged", modern && streaming)
                    }
                }
                if (capabilities.prompts) putJsonObject("prompts") { put("listChanged", modern && streaming) }
                if (modern) {
                    putJsonObject("extensions") {
                        if (capabilities.resources && resources.skills().isNotEmpty()) putJsonObject(SKILLS) {}
                        if (capabilities.tools && tools.tasks?.available() == true) putJsonObject(TASKS) {}
                    }
                }
            }
            put("serverInfo", identity())
            if (capabilities.tools) {
                val names = tools.list().mapTo(mutableSetOf()) { it.name }
                tools.instructions?.invoke(names)?.let { put("instructions", it) }
            }
        }

    private fun discoverResult(): JsonObject =
        buildJsonObject {
            val info = initializeResult(modern = true)
            putJsonArray("supportedVersions") {
                add(MCP_REQUEST_VERSION)
                add(MCP_PROTOCOL_VERSION)
            }
            put("capabilities", info.getValue("capabilities"))
            info["instructions"]?.let { put("instructions", it) }
            putJsonObject("_meta") {
                put("io.modelcontextprotocol/serverInfo", info.getValue("serverInfo"))
            }
        }

    internal fun subscriptions(request: JsonObject): Subscription? =
        if (streaming) Subscription.create(request, capabilities, tools, resources, prompts) else null

    private fun toolsListResult(): JsonObject =
        buildJsonObject {
            putJsonArray("tools") {
                tools.list().forEach { add(it.descriptor()) }
            }
        }

    private suspend fun toolsCall(
        id: JsonElement,
        params: JsonObject?,
        modern: Boolean,
    ): JsonObject {
        val name =
            params?.stringValue("name")
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Missing tool name")
        val tool =
            tools.get(name)
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Unknown tool: $name")
        val arguments = params["arguments"] ?: JsonObject(emptyMap())
        if (arguments !is JsonObject) {
            return errorResponse(
                id,
                McpErrorCodes.INVALID_PARAMS,
                "Expected arguments object",
            )
        }
        val issue = tool.inputSchema.issue(arguments)
        if (issue != null) {
            val message = "$name $issue"
            return if (modern) {
                success(id, ToolResult.Error(message).toToolCallResult())
            } else {
                errorResponse(id, McpErrorCodes.INVALID_PARAMS, message)
            }
        }
        val choice = tool.choice?.invoke(arguments)
        val elicitation = params.clientCapabilities()?.get("elicitation") as? JsonObject
        val form = modern && elicitation?.get("form") is JsonObject
        val resolved =
            when {
                modern && "inputResponses" in params -> {
                    val selected = choice?.selection(params)
                    if (!form || choice == null || selected == null) {
                        return success(
                            id,
                            ToolResult.Error("Selection cancelled or no longer available.").toToolCallResult(),
                        )
                    }
                    JsonObject(arguments + (choice.field to JsonPrimitive(selected)))
                }

                choice != null && form -> {
                    return success(id, choice.request())
                }

                choice != null -> {
                    val message = "Pass ${choice.field}. Choices: ${choice.options}."
                    return success(id, ToolResult.Error(message).toToolCallResult())
                }

                else -> {
                    arguments
                }
            }
        val result = tools.execute(name, resolved)
        if (result is ToolResult.Success && tool.outputSchema != null &&
            !tool.outputSchema.accepts(result.structuredContent)
        ) {
            return errorResponse(id, McpErrorCodes.INTERNAL_ERROR, "Invalid tool output")
        }
        if (modern && result is ToolResult.Success && params.supports(TASKS)) {
            tools.tasks
                ?.takeIf { it.available() }
                ?.track(name, result)
                ?.let { return success(id, it) }
        }
        return success(id, result.toToolCallResult())
    }

    private fun resourcesListResult(): JsonObject =
        buildJsonObject {
            putJsonArray("resources") {
                resources.list().forEach { resource ->
                    add(
                        buildJsonObject {
                            put("uri", resource.uri)
                            put("name", resource.name)
                            put("description", resource.description)
                            put("mimeType", resource.mimeType)
                        },
                    )
                }
            }
        }

    private suspend fun resourcesRead(
        id: JsonElement,
        params: JsonObject?,
    ): JsonObject {
        val uri =
            params?.stringValue("uri")
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Missing resource URI")
        val resource =
            resources.get(uri)
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Resource not found: $uri")
        return resources.read(uri).fold(
            onSuccess = { content ->
                success(
                    id,
                    buildJsonObject {
                        putJsonArray("contents") {
                            add(resourceContent(resource.uri, resource.mimeType, content))
                        }
                    },
                )
            },
            onFailure = { error ->
                errorResponse(id, McpErrorCodes.INTERNAL_ERROR, error.message ?: "Resource read failed")
            },
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun resourceContent(
        uri: String,
        mimeType: String,
        content: ResourceContent,
    ): JsonObject =
        buildJsonObject {
            put("uri", uri)
            when (content) {
                is ResourceContent.Text -> {
                    put("mimeType", mimeType)
                    put("text", content.text)
                }

                is ResourceContent.Binary -> {
                    put("mimeType", content.mimeType)
                    put("blob", Base64.Default.encode(content.data))
                }
            }
        }

    private fun promptsListResult(): JsonObject =
        buildJsonObject {
            putJsonArray("prompts") {
                prompts.list().forEach { prompt ->
                    add(
                        buildJsonObject {
                            put("name", prompt.name)
                            put("description", prompt.description)
                            putJsonArray("arguments") {
                                prompt.arguments.forEach { argument ->
                                    add(
                                        buildJsonObject {
                                            put("name", argument.name)
                                            put("description", argument.description)
                                            put("required", argument.required)
                                        },
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }

    private suspend fun promptsGet(
        id: JsonElement,
        params: JsonObject?,
    ): JsonObject {
        val name =
            params?.stringValue("name")
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Missing prompt name")
        val prompt =
            prompts.get(name)
                ?: return errorResponse(id, McpErrorCodes.INVALID_PARAMS, "Prompt not found: $name")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        return prompts.generate(name, arguments).fold(
            onSuccess = { generated ->
                success(
                    id,
                    buildJsonObject {
                        put("description", prompt.description)
                        putJsonArray("messages") {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    putJsonObject("content") {
                                        put("type", "text")
                                        put("text", generated)
                                    }
                                },
                            )
                        }
                    },
                )
            },
            onFailure = { error ->
                errorResponse(id, McpErrorCodes.INTERNAL_ERROR, error.message ?: "Prompt generation failed")
            },
        )
    }

    private fun ToolResult.toToolCallResult(): JsonObject =
        when (this) {
            is ToolResult.Success -> {
                buildJsonObject {
                    put("content", content.toContentArray())
                    structuredContent?.let { put("structuredContent", it) }
                    put("isError", false)
                }
            }

            is ToolResult.Error -> {
                buildJsonObject {
                    putJsonArray("content") {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", message)
                            },
                        )
                    }
                    put("isError", true)
                }
            }
        }

    private fun List<ToolContent>.toContentArray() =
        buildJsonArray {
            this@toContentArray.forEach { item ->
                when (item) {
                    is ToolContent.Text -> {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", item.text)
                            },
                        )
                    }

                    is ToolContent.Image -> {
                        add(
                            buildJsonObject {
                                put("type", "image")
                                put("mimeType", item.mimeType)
                                put("data", Base64.Default.encode(item.data))
                            },
                        )
                    }
                }
            }
        }

    private fun success(
        id: JsonElement,
        result: JsonObject,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }

    private fun errorResponse(
        id: JsonElement,
        code: Int,
        message: String,
    ): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }
}

private val cacheableMethods =
    setOf(
        "skills/list",
        "skills/get",
        "server/discover",
        "tools/list",
        "prompts/list",
        "resources/list",
        "resources/read",
        "resources/templates/list",
    )

internal fun Tool.descriptor(): JsonObject =
    buildJsonObject {
        put("name", name)
        put("description", description)
        put("inputSchema", inputSchema)
        outputSchema?.let { put("outputSchema", it) }
        annotations?.let { hints ->
            putJsonObject("annotations") {
                hints.readOnlyHint?.let { put("readOnlyHint", it) }
                hints.destructiveHint?.let { put("destructiveHint", it) }
                hints.openWorldHint?.let { put("openWorldHint", it) }
                hints.idempotentHint?.let { put("idempotentHint", it) }
            }
        }
    }
