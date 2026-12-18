package su.kidoz.jetaprog.mcp.server.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal fun JsonObject.stringValue(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Checks the subset of JSON Schema used by the bundled tool contracts. */
internal fun JsonObject.accepts(value: JsonElement?): Boolean {
    if (value == null) return false
    val choices = get("enum") as? JsonArray
    if (choices != null && value !in choices) return false
    val scalar = value as? JsonPrimitive
    return when (stringValue("type")) {
        "object" -> {
            if (value !is JsonObject) return false
            val required = get("required") as? JsonArray
            if (required?.any { (it as JsonPrimitive).content !in value } == true) return false
            val properties = get("properties") as? JsonObject
            value.all { (key, item) ->
                (properties?.get(key) as? JsonObject)?.accepts(item)
                    ?: (get("additionalProperties") != JsonPrimitive(false))
            }
        }

        "array" -> {
            if (value !is JsonArray ||
                value.size !in (limit("minItems") ?: 0)..(limit("maxItems") ?: Int.MAX_VALUE)
            ) {
                return false
            }
            if (get("uniqueItems") == JsonPrimitive(true) && value.distinct().size != value.size) return false
            val schema = get("items") as? JsonObject
            schema == null || value.all { schema.accepts(it) }
        }

        "integer" -> {
            scalar != null && !scalar.isString &&
                (scalar.intOrNull ?: return false) in
                (limit("minimum") ?: Int.MIN_VALUE)..(limit("maximum") ?: Int.MAX_VALUE)
        }

        "string" -> {
            scalar?.isString == true && scalar.content.length <= (limit("maxLength") ?: Int.MAX_VALUE)
        }

        "boolean" -> {
            scalar != null && !scalar.isString && scalar.booleanOrNull != null
        }

        else -> {
            true
        }
    }
}

private fun JsonObject.limit(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull
