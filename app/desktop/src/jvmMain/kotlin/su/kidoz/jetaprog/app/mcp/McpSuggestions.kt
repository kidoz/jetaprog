package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.toTextPosition

internal suspend fun LanguageRegistry.completions(
    document: TextDocument,
    position: TextPosition,
    hash: String,
    page: McpPage,
): ToolResult {
    val list = provideCompletions(document, position, CompletionContext(CompletionTriggerKind.Invoked))
    page.revision(list.isIncomplete.toString())
    for (item in list.items) {
        page.addItem(
            buildJsonObject {
                put("completionId", item.selectionId(document, position, hash))
                put("label", item.label.bytePreview(512).displayText())
                put("kind", item.kind.name)
                item.detail?.let { put("detail", it.bytePreview(512).displayText()) }
            },
        )
    }
    val result = page.finish("No completions.", rowsKey = "items")
    if (result !is ToolResult.Success) return result
    return structured(
        buildJsonObject {
            requireNotNull(result.structuredContent).forEach { (key, value) -> put(key, value) }
            put("isIncomplete", list.isIncomplete)
        },
    )
}

internal suspend fun LanguageRegistry.actions(
    document: TextDocument,
    range: TextRange,
    hash: String,
    page: McpPage,
    enabled: (String) -> Boolean,
): ToolResult {
    // The LSP adapter attaches its own diagnostics. Never resolve a deferred action or dispatch a command.
    for (action in provideCodeActions(document, range, CodeActionContext(emptyList()))) {
        page.addItem(
            buildJsonObject {
                put("title", action.title.bytePreview(512).displayText())
                action.kind?.let { put("kind", it.name) }
                put("isPreferred", action.isPreferred)
                action.reviewId(document, range, hash)?.let { id ->
                    put("actionId", id)
                    action.refactoring()?.takeIf(enabled)?.let { put("refactoring", it) }
                }
            },
        )
    }
    return page.finish("No actions.", rowsKey = "actions")
}

internal suspend fun LanguageRegistry.hints(
    document: TextDocument,
    args: JsonObject,
    scope: String,
    small: Boolean,
): ToolResult {
    val text = document.getText()
    val index = TextLineIndex(text)
    val lines = args.selectedLines(index, text.length)
    val range = TextRange(TextPosition(lines.first, 0), index.positionAt(index.lineStart(lines.last + 1)))
    val page = McpPage("$scope:$range", args.sourceString("cursor"), small)
    for (hint in provideInlayHints(document, range)) {
        if (hint.position.line !in lines || hint.position.character < 0) continue
        val position = hint.position.toTextPosition()
        if (index.checkedOffset(text, position) == null) continue
        page.addItem(
            buildJsonObject {
                put("line", position.line + 1)
                put("column", position.column + 1)
                put("label", hint.label.bytePreview(512).displayText())
                when (hint.kind) {
                    1 -> put("kind", "type")
                    2 -> put("kind", "parameter")
                }
            },
        )
    }
    return page.finish("No hints.", rowsKey = "hints")
}

internal fun TextLineIndex.checkedOffset(
    text: String,
    position: TextPosition,
): Int? {
    val offset = offsetAt(position)
    if (positionAt(offset) != position || text.getOrNull(offset)?.isLowSurrogate() == true) return null
    return offset
}
