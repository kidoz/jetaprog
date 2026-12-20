package su.kidoz.jetaprog.mcp.server.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.tools.ToolChoice

internal const val TASKS = "io.modelcontextprotocol/tasks"
internal const val SKILLS = "io.modelcontextprotocol/skills"

internal fun JsonObject.clientCapabilities(): JsonObject? =
    (get("_meta") as? JsonObject)?.get("io.modelcontextprotocol/clientCapabilities") as? JsonObject

internal fun JsonObject.supports(extension: String): Boolean =
    (clientCapabilities()?.get("extensions") as? JsonObject)?.get(extension) is JsonObject

internal fun ToolChoice.selection(params: JsonObject): String? {
    val answers = params["inputResponses"] as? JsonObject ?: return null
    val answer = answers["choice"] as? JsonObject ?: return null
    if (answer.stringValue("action") != "accept") return null
    return (answer["content"] as? JsonObject)?.stringValue(field)?.takeIf { it in options }
}

internal fun ToolChoice.request(): JsonObject =
    buildJsonObject {
        put("resultType", "input_required")
        putJsonObject("inputRequests") {
            putJsonObject("choice") {
                put("method", "elicitation/create")
                putJsonObject("params") {
                    put("mode", "form")
                    put("message", message)
                    putJsonObject("requestedSchema") {
                        put("type", "object")
                        putJsonArray("required") { add(JsonPrimitive(field)) }
                        putJsonObject("properties") {
                            putJsonObject(field) {
                                put("type", "string")
                                putJsonArray("oneOf") {
                                    options.forEach { (id, title) ->
                                        add(
                                            buildJsonObject {
                                                put("const", id)
                                                put("title", title)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
