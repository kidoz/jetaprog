package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.agent.computeReviewHunks
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File

internal fun ProjectSession.dirtyEditor(path: String): Boolean =
    editorViewModel.state.value.tabs.any {
        (it.isDirty || it.replacementPreview != null) && it.uri.value.startsWith("file://") &&
            File(it.uri.value.filePath()).canonicalPath == path
    }

internal suspend fun ProjectSession.readMcpFile(
    fileSystem: FileSystem,
    path: String,
    args: JsonObject,
): ToolResult {
    val source = args.sourceString("source") ?: "disk"
    val content =
        when (source) {
            "disk" -> fileSystem.readText(path).getOrThrow()
            "editor" -> editorViewModel.openDocumentContent(path) ?: return ToolResult.Error("File is not open.")
            else -> return ToolResult.Error("Choose disk or editor.")
        }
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
    val hash = sourceSha256(content)
    val revision = sourceSha256("$path:$source:$start:$end:$hash")
    val cursor = args.sourceString("cursor")
    val offset = cursor?.substringBefore(':')?.toIntOrNull() ?: 0
    if (cursor != null && (
            cursor != "$offset:$revision" || offset !in 1 until selection.length ||
                selection[offset].isLowSurrogate()
        )
    ) {
        return ToolResult.Error("Invalid or stale cursor. Read the file again.")
    }
    val slice = selection.substring(offset, offset + minOf(PREVIEW_BYTES, selection.length - offset))
    val bytes = slice.dropLast(if (slice.lastOrNull()?.isHighSurrogate() == true) 1 else 0).encodeToByteArray()
    var length = minOf(bytes.size, PREVIEW_BYTES)
    while (length < bytes.size && (bytes[length].toInt() and 0xc0) == 0x80) length--
    val preview = bytes.decodeToString(endIndex = length)
    val next = offset + preview.length
    val clipped = next < selection.length
    val data =
        buildJsonObject {
            put("path", File(path).relativeTo(File(projectPath).canonicalFile).invariantSeparatorsPath)
            put("source", source)
            put("dirty", dirtyEditor(path))
            put("sourceSha256", hash)
            put("text", preview)
            put("clipped", clipped)
            if (clipped) put("nextCursor", "$next:$revision")
        }
    return structured(data, if (clipped) "$preview\nnextCursor: $next:$revision" else preview)
}

internal fun writePreview(
    before: String?,
    after: String,
): String {
    val old = before?.split('\n').orEmpty()
    val new = after.split('\n')
    if (old.size.toLong() * new.size > 2_000_000L) {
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
