package su.kidoz.jetaprog.acp.adapters.common

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import su.kidoz.jetaprog.acp.protocol.ContentBlock

public fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Preserve links without opening arbitrary client-supplied paths. */
public fun ContentBlock.asPromptText(): String =
    when (this) {
        is ContentBlock.Text -> text
        is ContentBlock.ResourceLink -> "[$name]($uri)"
        is ContentBlock.Resource -> resource.uri + "\n" + requireNotNull(resource.text) { "Expected a text resource" }
        else -> error("Unsupported prompt content")
    }
