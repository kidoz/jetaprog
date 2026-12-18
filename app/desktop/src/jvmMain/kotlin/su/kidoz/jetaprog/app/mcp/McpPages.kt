package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.security.MessageDigest

internal const val PREVIEW_BYTES = 32 * 1024
private const val PAGE_ROWS = 200

internal fun JsonObjectBuilder.pageFields() {
    putJsonObject("cursor") {
        put("type", "string")
        put("description", "Continue the same query using nextCursor. Omit for the first page.")
    }
}

internal fun JsonObjectBuilder.positiveField(name: String) {
    putJsonObject(name) {
        put("type", "integer")
        put("minimum", 1)
    }
}

internal fun structured(
    data: JsonObject,
    text: String = data.toString(),
): ToolResult.Success = ToolResult.Success(listOf(ToolContent.Text(text)), data)

/** A bounded page. Hash all rows, including those outside the page, to reject stale continuations. */
internal class McpPage(
    scope: String,
    private val cursor: String?,
) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val start = cursor?.substringBefore(':')?.toIntOrNull() ?: 0
    private val lines = mutableListOf<String>()
    private var bytes = 0
    private var total = 0
    private var clipped = false
    private var full = false

    init {
        revision(scope)
    }

    fun revision(value: String) {
        val data = value.encodeToByteArray()
        digest.update("${data.size}:".encodeToByteArray())
        digest.update(data)
    }

    fun add(row: String) {
        revision(row)
        if (total++ < start || full) return
        val preview = row.bytePreview(PREVIEW_BYTES)
        val size = preview.encodeToByteArray().size + if (lines.isEmpty()) 0 else 1
        if (lines.size == PAGE_ROWS || bytes + size > PREVIEW_BYTES) {
            full = true
            return
        }
        bytes += size
        lines += preview
        if (preview != row) clipped = true
    }

    fun finish(
        empty: String,
        skipped: Int = 0,
    ): ToolResult {
        revision(skipped.toString())
        val hash = digest.digest().toHexString()
        if (cursor != null && (cursor != "$start:$hash" || start !in 1 until total)) {
            return ToolResult.Error("Invalid or stale cursor. Restart the query.")
        }
        val end = start + lines.size
        val next = if (end < total) "$end:$hash" else null
        val result =
            buildJsonObject {
                put("text", lines.joinToString("\n"))
                put("total", total)
                put("skippedFiles", skipped)
                put("clipped", clipped)
                next?.let { put("nextCursor", it) }
            }
        val message =
            buildString {
                append(if (lines.isEmpty()) empty else lines.joinToString("\n"))
                if (skipped > 0) append("\nIncomplete coverage. Skipped $skipped files.")
                if (clipped) append("\nLong preview clipped.")
                next?.let { append("\nnextCursor: $it") }
            }
        return structured(result, message)
    }
}

internal fun String.bytePreview(limit: Int): String {
    val bytes = take(limit).encodeToByteArray()
    if (bytes.size <= limit && length <= limit) return this
    var end = minOf(bytes.size, limit - 3)
    while (end < bytes.size && end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
    return bytes.decodeToString(endIndex = end) + "…"
}
