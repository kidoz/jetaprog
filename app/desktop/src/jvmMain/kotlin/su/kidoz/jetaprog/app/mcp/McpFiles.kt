package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.agent.computeReviewHunks
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File

internal const val MAX_REVIEW_CELLS = 2_000_000L

internal fun ProjectSession.dirtyEditor(path: String): Boolean =
    editorViewModel.state.value.tabs.any {
        (it.isDirty || it.replacementPreview != null) && it.uri.value.startsWith("file://") &&
            File(it.uri.value.filePath()).canonicalPath == path
    }

internal suspend fun ProjectSession.readMcpFile(
    fileSystem: FileSystem,
    path: String,
    args: JsonObject,
    compact: Boolean,
    history: McpFileHistory,
): ToolResult {
    if ("since" in args && ("startLine" in args || "endLine" in args)) {
        return ToolResult.Error("File synchronization requires a whole file. Omit startLine and endLine.")
    }
    if ("since" in args && "pageSize" in args) return ToolResult.Error("Omit pageSize with since.")
    val small = args.previewPage(compact) ?: return ToolResult.Error("Invalid pageSize.")
    val source = args.sourceString("source") ?: "disk"
    val content =
        when (source) {
            "disk" -> fileSystem.readText(path).getOrThrow()
            "editor" -> editorViewModel.openDocumentContent(path) ?: return ToolResult.Error("File is not open.")
            else -> return ToolResult.Error("Choose disk or editor.")
        }
    val hash = sourceSha256(content)
    val metadata =
        buildJsonObject {
            put("path", File(path).relativeTo(File(projectPath).canonicalFile).invariantSeparatorsPath)
            put("source", source)
            put("dirty", dirtyEditor(path))
            put("sourceSha256", hash)
        }
    if ("since" in args) return history.read(this, path, content, metadata, args, compact)
    val start = if ("startLine" in args) args.positiveInt("startLine") ?: 0 else 1
    val end = if ("endLine" in args) args.positiveInt("endLine") ?: 0 else Int.MAX_VALUE
    if (start < 1 || end < start) return ToolResult.Error("Invalid one-based line range.")
    val selection =
        if (start == 1 && end == Int.MAX_VALUE) {
            content
        } else {
            content
                .lineSequence()
                .drop(start - 1)
                .take(end - start + 1)
                .joinToString("\n")
        }
    val revision = sourceSha256("$path:$source:$start:$end:$small:$hash")
    val cursor = args.sourceString("cursor")
    val offset = cursor?.substringBefore(':')?.toIntOrNull() ?: 0
    if (cursor != null && (
            cursor != "$offset:$revision" || offset !in 1 until selection.length ||
                selection[offset].isLowSurrogate()
        )
    ) {
        return ToolResult.Error("Invalid or stale cursor. Read the file again.")
    }
    val byteLimit = if (small) COMPACT_BYTES else PREVIEW_BYTES
    val preview = selection.fileChunk(offset, byteLimit)
    val next = offset + preview.length
    val clipped = next < selection.length
    val data =
        buildJsonObject {
            metadata.forEach { (key, value) -> put(key, value) }
            put("text", preview)
            put("clipped", clipped)
            if (clipped) put("nextCursor", "$next:$revision")
        }
    // Preserve raw source in its own block for clients that cannot see structuredContent.
    val details = JsonObject(data - "text")
    return ToolResult.Success(listOf(ToolContent.Text(preview), ToolContent.Text(details.toString())), data)
}

/** Return a lossless UTF-8 page ending on a code point boundary. */
internal fun String.fileChunk(
    offset: Int,
    byteLimit: Int,
): String {
    val slice = substring(offset, offset + minOf(byteLimit, length - offset))
    val bytes = slice.dropLast(if (slice.lastOrNull()?.isHighSurrogate() == true) 1 else 0).encodeToByteArray()
    var end = minOf(bytes.size, byteLimit)
    while (end < bytes.size && (bytes[end].toInt() and 0xc0) == 0x80) end--
    return bytes.decodeToString(endIndex = end)
}

internal fun writePreview(
    before: String?,
    after: String,
): String {
    val old = before?.split('\n').orEmpty()
    val new = after.split('\n')
    if (old.size.toLong() * new.size > MAX_REVIEW_CELLS) {
        return old.joinToString("\n") { "- $it" } + "\n" + new.joinToString("\n") { "+ $it" }
    }
    val hunks = computeReviewHunks(old, new)
    return buildString {
        for (hunk in hunks) {
            appendLine("@@ -${hunk.oldStart},${hunk.oldCount} +${hunk.newStart},${hunk.newCount} @@")
            hunk.oldLines.forEach { appendLine("- $it") }
            hunk.newLines.forEach { appendLine("+ $it") }
        }
    }
}
