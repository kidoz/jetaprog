package su.kidoz.jetaprog.mcp.server.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal fun JsonObject.stringValue(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.accepts(value: JsonElement?): Boolean = value != null && issue(value) == null

/** Report the first failing path without echoing argument values. */
internal fun JsonObject.issue(
    value: JsonElement,
    path: String = "arguments",
): String? {
    val choices = get("enum") as? JsonArray
    if (choices != null && value !in choices) return "$path must be one of $choices."
    val type = stringValue("type")
    val scalar = value as? JsonPrimitive
    val wrong = "$path must be of type $type."
    when (type) {
        "object" -> {
            return if (value is JsonObject) objectIssue(value, path) else wrong
        }

        "array" -> {
            return if (value is JsonArray) arrayIssue(value, path) else wrong
        }

        "integer" -> {
            val number = scalar?.takeUnless { it.isString }?.intOrNull ?: return wrong
            limit("minimum")?.let { if (number < it) return "$path must be at least $it." }
            limit("maximum")?.let { if (number > it) return "$path must be at most $it." }
        }

        "string" -> {
            if (scalar?.isString != true) return wrong
            limit("maxLength")?.let { if (scalar.content.length > it) return "$path exceeds $it characters." }
        }

        "boolean" -> {
            if (scalar == null || scalar.isString || scalar.booleanOrNull == null) return wrong
        }
    }
    return null
}

private fun JsonObject.objectIssue(
    value: JsonObject,
    path: String,
): String? {
    val required = get("required") as? JsonArray
    required?.forEach {
        val key = (it as JsonPrimitive).content
        if (key !in value) return "$path.$key is required."
    }
    val properties = get("properties") as? JsonObject
    for ((key, item) in value) {
        val schema = properties?.get(key) as? JsonObject
        if (schema == null && get("additionalProperties") == JsonPrimitive(false)) {
            return "$path contains an unknown field. Allowed fields: ${properties?.keys.orEmpty()}."
        }
        schema?.issue(item, "$path.$key")?.let { return it }
    }
    return null
}

private fun JsonObject.arrayIssue(
    value: JsonArray,
    path: String,
): String? {
    limit("minItems")?.let { if (value.size < it) return "$path requires at least $it items." }
    limit("maxItems")?.let { if (value.size > it) return "$path allows at most $it items." }
    if (get("uniqueItems") == JsonPrimitive(true) &&
        value.distinct().size != value.size
    ) {
        return "$path requires unique items."
    }
    val schema = get("items") as? JsonObject ?: return null
    value.forEachIndexed { index, item -> schema.issue(item, "$path[$index]")?.let { return it } }
    return null
}

private fun JsonObject.limit(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull
