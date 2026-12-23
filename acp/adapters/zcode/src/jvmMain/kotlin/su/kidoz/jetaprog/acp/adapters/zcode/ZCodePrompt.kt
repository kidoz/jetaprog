package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.acp.adapters.common.asPromptText
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.PromptRequest
import java.util.Base64

private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
private const val MAX_IMAGES = 4

internal fun PromptRequest.sendParams(
    settings: ZCodeSettings,
    revision: Long?,
): JsonObject {
    val images = prompt.filterIsInstance<ContentBlock.Image>()
    require(images.isEmpty() || settings.supportsImages) { "Select an image-capable ZCode model first." }
    require(images.size <= MAX_IMAGES) { "ZCode accepts up to four images per message." }
    val text = prompt.filterNot { it is ContentBlock.Image }.joinToString("\n") { it.asPromptText() }
    return buildJsonObject {
        put("sessionId", sessionId)
        put("content", text)
        revision?.let { put("expectedRevision", it) }
        if (images.isNotEmpty()) {
            putJsonArray("attachments") {
                images.forEachIndexed { index, image -> add(image.attachment(index)) }
            }
        }
    }
}

private fun ContentBlock.Image.attachment(index: Int): JsonObject {
    val mime = mimeType.lowercase()
    require(mime in setOf("image/png", "image/jpeg", "image/gif", "image/webp")) { "Unsupported ZCode image format" }
    val size = Base64.getDecoder().decode(data).size
    require(size in 1..MAX_IMAGE_BYTES) { "Expected a non-empty image up to 5 MiB" }
    return buildJsonObject {
        put("kind", "image")
        put("mimeType", mime)
        put("filename", "image-${index + 1}.${mime.substringAfter('/')}")
        put("sizeBytes", size)
        put("dataBase64", data)
    }
}

internal fun JsonObject.compactParams(): JsonObject? {
    val text = string("content")?.trim() ?: return null
    if (text != "/compact" && !text.startsWith("/compact ")) return null
    require("attachments" !in this) { "Remove attachments before compacting the conversation." }
    val params = this
    return buildJsonObject {
        put("sessionId", params.getValue("sessionId"))
        params["expectedRevision"]?.let { put("expectedRevision", it) }
        val instructions = text.removePrefix("/compact").trim()
        if (instructions.isNotEmpty()) put("instructions", instructions)
    }
}
