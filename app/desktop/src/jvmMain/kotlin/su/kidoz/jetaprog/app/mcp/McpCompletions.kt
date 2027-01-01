package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.completion.SnippetExpander
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.support.LanguageRegistry

// Exclude opaque resolve payloads: many servers allocate a fresh request handle per list.
internal fun CompletionItem.selectionId(
    document: TextDocument,
    position: TextPosition,
    hash: String,
): String =
    sourceSha256(
        listOf(document.uri.value, hash, position, providerId, label, kind, containerTypeName, insertText, range)
            .joinToString("\u0000"),
    ).take(24)

internal suspend fun LanguageRegistry.completionEdits(
    document: TextDocument,
    args: JsonObject,
    hash: String,
): Pair<CompletionItem, List<TextEdit>> {
    val position = requireNotNull(args.symbolPosition()) { "Repeat the original completion position." }
    val id = requireNotNull(args.sourceString("completionId")) { "Choose a completionId." }
    val text = document.getText()
    val index = TextLineIndex(text)
    val offset = requireNotNull(index.checkedOffset(text, position)) { "Invalid completion position." }
    val list = provideCompletions(document, position, CompletionContext(CompletionTriggerKind.Invoked))
    val selected =
        list.items.singleOrNull { it.selectionId(document, position, hash) == id }
            ?: error("Stale or ambiguous completion. Query again.")
    val item = resolveSnapshotCompletion(selected)
    val insertion = if (item.insertTextIsSnippet) SnippetExpander.expand(item.insertText).text else item.insertText
    val range =
        item.range ?: run {
            var prefix = offset
            while (prefix > 0 && text[prefix - 1].isJavaIdentifierPart()) prefix--
            TextRange(index.positionAt(prefix), position)
        }
    require(range.start.line == range.end.line && position in range.start..range.end) {
        "Completion does not cover the caret."
    }
    require(item.additionalTextEdits.size < MAX_BATCH_EDITS && insertion.isNotEmpty())
    val edits = listOf(TextEdit(range, insertion)) + item.additionalTextEdits.map { TextEdit(it.range, it.newText) }
    require(edits.distinctBy { it.range.start }.size == edits.size) { "Ambiguous completion edits." }
    text.formatted(edits)
    return item to edits
}

internal suspend fun LanguageRegistry.completionDetails(
    document: TextDocument,
    args: JsonObject,
    hash: String,
    limit: Int,
): ToolResult {
    val (item, edits) = completionEdits(document, args, hash)
    val data =
        buildJsonObject {
            put("completionId", args.sourceString("completionId"))
            put("label", item.label.bytePreview(512).displayText())
            item.detail?.let { put("detail", it.bytePreview(512).displayText()) }
            item.documentation?.let {
                val doc = it.bytePreview(limit / 2)
                put("documentation", doc.displayText())
                if (doc != it) put("documentationClipped", true)
            }
            putJsonArray("edits") {
                for (edit in edits) {
                    addJsonObject {
                        coordinates(edit.range)
                        put("text", edit.newText)
                    }
                }
            }
        }
    require(data.toString().encodeToByteArray().size <= limit) { "Completion exceeds the response limit." }
    return structured(data)
}
