package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.editorconfig.EditorConfigResolver
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit

/** Convert a single snapshot's UTF-16 changes into the same line patch used by edit_files. */
internal suspend fun ProjectSession.formatPreview(
    document: TextDocument,
    path: String,
    scope: String,
    cursor: String?,
    small: Boolean,
): ToolResult {
    val before = document.getText()
    val after = before.formatted(formattingChanges(document, path))
    val edits = lineChanges(before, after)
    val hash = sourceSha256(after)
    val page =
        editPage(edits, cursor, "$scope:$hash", small)
            ?: return ToolResult.Error("Invalid or stale cursor. Restart the query.")
    return structured(
        buildJsonObject {
            put("status", if (edits.isEmpty()) "no_edits" else "preview")
            put("proposedSha256", hash)
            put("edits", JsonArray(page.parts.map { it.json() }))
            put("total", edits.size)
            page.next?.let { put("nextCursor", it) }
        },
    )
}

internal suspend fun ProjectSession.formattingChanges(
    document: TextDocument,
    path: String,
): List<TextEdit> {
    val config = EditorConfigResolver(projectPath).resolveForPath(path)
    val options =
        FormattingOptions(
            tabSize = (config.indentSize ?: config.tabWidth ?: 4).coerceIn(1, 32),
            insertSpaces = config.indentStyle?.lowercase() != "tab",
            trimTrailingWhitespace = config.trimTrailingWhitespace ?: true,
            insertFinalNewline = config.insertFinalNewline ?: true,
            documentUri = document.uri.value,
        )
    return languageRegistry.provideFormatting(document, options)
}

internal suspend fun lineChanges(
    before: String,
    after: String,
): List<FileEdit> {
    val original = before.terminatedLines() ?: error("Too many lines to preview.")
    val formatted = after.terminatedLines() ?: error("Too many formatted lines to preview.")
    val context = currentCoroutineContext()
    return fileEdits(original, formatted, formatted) { context.ensureActive() }
}

internal fun String.formatted(changes: List<TextEdit>): String {
    val index = TextLineIndex(this)
    val output = StringBuilder()
    var offset = 0
    for (change in changes.sortedBy { it.range.start }) {
        val start = index.checkedOffset(this, change.range.start)
        val end = index.checkedOffset(this, change.range.end)
        require(start != null && end != null && start >= offset && end >= start) {
            "Formatter returned overlapping or invalid ranges."
        }
        require('\u0000' !in change.newText && Charsets.UTF_8.newEncoder().canEncode(change.newText)) {
            "Invalid formatted text."
        }
        require(output.length.toLong() + start - offset + change.newText.length <= SOURCE_LIMIT) {
            "Formatted source is too large."
        }
        output.append(this, offset, start).append(change.newText)
        offset = end
    }
    require(output.length + length - offset <= SOURCE_LIMIT) { "Formatted source is too large." }
    return output.append(this, offset, length).toString()
}
