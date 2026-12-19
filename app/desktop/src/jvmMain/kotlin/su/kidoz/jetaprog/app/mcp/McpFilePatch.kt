package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val MAX_EDITS = 200
internal const val MAX_WRITE_PREVIEW = 128 * 1024
private val editFields = listOf("startLine", "deleteCount", "text")

internal fun JsonObjectBuilder.fileEditSchema() {
    putJsonObject("edits") {
        put("type", "array")
        put(
            "description",
            "Non-overlapping edits against the original disk hash. Replace deleteCount lines at one-based startLine with exact text including line endings.",
        )
        put("minItems", 1)
        put("maxItems", MAX_EDITS)
        putJsonObject("items") {
            put("type", "object")
            put("additionalProperties", false)
            putJsonObject("properties") {
                positiveField("startLine")
                putJsonObject("deleteCount") {
                    put("type", "integer")
                    put("minimum", 0)
                }
                putJsonObject("text") { put("type", "string") }
            }
            putJsonArray("required") { editFields.forEach { add(it) } }
        }
    }
}

internal data class McpFilePatch(
    val content: String,
    val preview: String,
    val count: Int,
    val ranges: List<McpEditRange>,
)

private fun JsonObject.parseEdit(): FileEdit {
    require(size == editFields.size && keys.containsAll(editFields)) {
        "Each edit needs only startLine, deleteCount and text. Join continued text first."
    }
    val start = positiveInt("startLine") ?: error("Expected a positive startLine.")
    val count = (get("deleteCount") as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    require(count != null && count >= 0) { "Expected a non-negative deleteCount." }
    val replacement = sourceString("text") ?: error("Expected replacement text.")
    require(count > 0 || replacement.isNotEmpty()) { "An insertion needs non-empty text." }
    require(Charsets.UTF_8.newEncoder().canEncode(replacement)) { "Invalid Unicode in replacement text." }
    return FileEdit(start, count, replacement)
}

/** All positions refer to the unchanged disk file. Build one candidate and a preview of the same operations. */
internal fun JsonObject.filePatch(before: String): McpFilePatch {
    require(keys.all { it == "path" || it == "expectedSha256" || it == "edits" }) {
        "A line patch accepts only path, expectedSha256 and edits."
    }
    val items = get("edits") as? JsonArray
    require(items != null && items.size in 1..MAX_EDITS) { "Supply 1 to $MAX_EDITS edits." }
    val edits =
        items
            .map { (it as? JsonObject)?.parseEdit() ?: error("Expected a line edit object.") }
            .sortedBy { it.startLine }
    val original = before.fileLines().iterator()
    val content = StringBuilder(before.length)
    val preview = StringBuilder()
    val ranges = mutableListOf<McpEditRange>()
    var consumed = 0
    var nextLine = 1
    var previousStart = 0

    fun consume(): String {
        require(original.hasNext()) { "Edit is outside the original file." }
        nextLine++
        return original.next().also { consumed += it.length }
    }

    for (edit in edits) {
        require(edit.startLine >= nextLine && edit.startLine != previousStart) {
            "Edits must not overlap or share a startLine."
        }
        while (nextLine < edit.startLine) content.append(consume())
        previousStart = edit.startLine
        val start = consumed
        preview.appendLine("@@ line ${edit.startLine}, delete ${edit.deleteCount} @@")
        repeat(edit.deleteCount) { preview.reviewLine("-", consume()) }
        edit.text.fileLines().forEach { preview.reviewLine("+", it) }
        if (consumed - start != edit.text.length || !before.startsWith(edit.text, start)) {
            ranges +=
                McpEditRange(
                    start,
                    consumed,
                    content.length,
                    content.length + edit.text.length,
                    "Line ${edit.startLine}",
                )
        }
        content.append(edit.text)
    }
    original.forEach { content.append(it) }
    require(!before.contentEquals(content)) { "Patch makes no changes." }
    return McpFilePatch(content.toString(), preview.toString(), edits.size, ranges)
}

private fun StringBuilder.reviewLine(
    sign: String,
    line: String,
) {
    require(line.length <= MAX_WRITE_PREVIEW - length) { "Diff too large to review. Send a smaller edit." }
    // Quoting keeps CR, LF and the absence of a final terminator visible in the approval.
    append(sign).append(' ').appendLine(JsonPrimitive(line))
}
