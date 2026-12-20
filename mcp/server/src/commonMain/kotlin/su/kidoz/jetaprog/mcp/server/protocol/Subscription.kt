package su.kidoz.jetaprog.mcp.server.protocol

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.CapabilitiesConfig
import su.kidoz.jetaprog.mcp.server.prompts.PromptsRegistry
import su.kidoz.jetaprog.mcp.server.resources.ResourcesManager
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry

/** One request-scoped stream. Compare only opted-in values and never send their contents. */
internal class Subscription private constructor(
    private val id: JsonPrimitive,
    private val filter: JsonObject,
    private val watches: List<Watch>,
) {
    private class Watch(
        val method: String,
        val uri: String? = null,
        val read: () -> Any?,
    )

    suspend fun listen(send: suspend (String) -> Unit) {
        val previous = watches.map { it.read() }.toMutableList()
        send(event("notifications/subscriptions/acknowledged", filter, null))
        var idle = 0
        while (true) {
            delay(1000)
            watches.forEachIndexed { index, watch ->
                val value = watch.read()
                if (previous[index] != value) {
                    previous[index] = value
                    if (value != null) {
                        send(event(watch.method, null, watch.uri))
                        idle = 0
                    }
                }
            }
            if (++idle >= 10) {
                send(": keepalive\n\n")
                idle = 0
            }
        }
    }

    private fun event(
        method: String,
        notifications: JsonElement?,
        uri: String?,
    ): String {
        val message =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                putJsonObject("params") {
                    putJsonObject("_meta") { put("io.modelcontextprotocol/subscriptionId", id) }
                    if (notifications != null) put("notifications", notifications)
                    if (uri != null) put("uri", uri)
                }
            }
        return "data: $message\n\n"
    }

    companion object {
        fun create(
            request: JsonObject,
            capabilities: CapabilitiesConfig,
            tools: ToolsRegistry,
            resources: ResourcesManager,
            prompts: PromptsRegistry,
        ): Subscription? {
            val id = request["id"] as? JsonPrimitive ?: return null
            if (request.stringValue("jsonrpc") != "2.0" || (!id.isString && id.longOrNull == null)) return null
            val params = request["params"] as? JsonObject ?: return null
            val filter = params["notifications"] as? JsonObject ?: return null
            val watches = mutableListOf<Watch>()
            for ((key, value) in filter) {
                if (key == "resourceSubscriptions") {
                    if (!capabilities.resources || value !is JsonArray || value.size > 64) return null
                    for (entry in value.distinct()) {
                        val uri = (entry as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
                        if (resources.get(uri) == null) return null
                        watches += Watch("notifications/resources/updated", uri) { resources.revision(uri) }
                    }
                    continue
                }
                if (value == JsonPrimitive(false)) continue
                if (value != JsonPrimitive(true)) return null
                watches +=
                    when {
                        key == "toolsListChanged" && capabilities.tools -> {
                            Watch("notifications/tools/list_changed") { tools.list().map { it.descriptor() } }
                        }

                        key == "resourcesListChanged" && capabilities.resources -> {
                            Watch("notifications/resources/list_changed") { resources.list() }
                        }

                        key == "promptsListChanged" && capabilities.prompts -> {
                            Watch("notifications/prompts/list_changed") { prompts.list() }
                        }

                        else -> {
                            return null
                        }
                    }
            }
            return Subscription(id, filter, watches)
        }
    }
}
