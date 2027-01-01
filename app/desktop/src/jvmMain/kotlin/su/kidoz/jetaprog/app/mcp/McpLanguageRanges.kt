package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.refactoring.RenamePreparation
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.toTextRange

internal fun JsonObjectBuilder.coordinates(range: TextRange) {
    put("line", range.start.line + 1)
    put("column", range.start.column + 1)
    put("endLine", range.end.line + 1)
    put("endColumn", range.end.column + 1)
}

internal fun TextRange.checkedOffsets(
    text: String,
    index: TextLineIndex,
): Pair<Int, Int> {
    require(start >= TextPosition.Zero && start.column >= 0 && end.column >= 0 && end >= start)
    val from = index.checkedOffset(text, start)
    val to = index.checkedOffset(text, end)
    require(from != null && to != null) { "Invalid provider range." }
    return from to to
}

internal suspend fun ProjectSession.prepareSymbol(
    document: TextDocument,
    path: String,
    position: TextPosition,
): ToolResult {
    val text = document.getText()
    val index = TextLineIndex(text)
    val range =
        if (path.endsWith(".kt") || path.endsWith(".kts")) {
            val result = renameService.prepare(path, position, text)
            if (result is RenamePreparation.Unavailable) return ToolResult.Error(result.reason)
            val offset = index.offsetAt(position)
            val item =
                (result as RenamePreparation.Ready)
                    .plan.occurrences[path]
                    .orEmpty()
                    .singleOrNull { offset in it.startOffset..it.endOffset }
                    ?: return ToolResult.Error("No unique Kotlin identifier here.")
            TextRange(index.positionAt(item.startOffset), index.positionAt(item.endOffset))
        } else {
            val uri = document.uri.value
            val server = languageRegistry.renameProvider(document.languageId.value, uri, text)
            server?.prepareRename(uri, position)?.toTextRange()
                ?: return ToolResult.Error("Open the document and select a renameable identifier.")
        }
    val (from, to) = range.checkedOffsets(text, index)
    val name = text.substring(from, to)
    val atCaret = position in range.start..range.end && range.start.line == range.end.line
    require(atCaret && renameIdentifier.matches(name)) {
        "Only a plain identifier at the requested position can be renamed."
    }
    return structured(
        buildJsonObject {
            put("oldName", name)
            coordinates(range)
        },
    )
}

internal suspend fun LanguageRegistry.highlights(
    document: TextDocument,
    position: TextPosition,
    page: McpPage,
): ToolResult {
    val text = document.getText()
    val index = TextLineIndex(text)
    val highlights = snapshotHighlights(position) ?: return ToolResult.Error("No current highlight report.")
    for (item in highlights) {
        val range = item.range.toTextRange()
        range.checkedOffsets(text, index)
        page.addItem(
            buildJsonObject {
                coordinates(range)
                put("kind", item.kind?.name ?: "Text")
            },
        )
    }
    return page.finish("No highlights.", rowsKey = "highlights")
}

internal suspend fun LanguageRegistry.tokens(
    text: String,
    args: JsonObject,
    scope: String,
    small: Boolean,
): ToolResult {
    val index = TextLineIndex(text)
    val lines = args.selectedLines(index, text.length)
    val page = McpPage("$scope:$lines", args.sourceString("cursor"), small)
    val (data, legend) = snapshotTokens() ?: return ToolResult.Error("No full tokens from a synchronized server.")
    require(data.size % 5 == 0) { "Incomplete semantic token stream." }
    var line = 0
    var column = 0
    for (i in data.indices step 5) {
        val delta = data[i]
        val shift = data[i + 1]
        val length = data[i + 2]
        val type = legend.tokenTypes.getOrNull(data[i + 3])
        val bits = data[i + 4]
        require(delta >= 0 && shift >= 0 && length > 0 && type != null && bits >= 0) { "Invalid semantic token." }
        line = Math.addExact(line, delta)
        column = if (delta == 0) Math.addExact(column, shift) else shift
        if (line !in lines) continue
        val end = Math.addExact(column, length)
        val range = TextRange(TextPosition(line, column), TextPosition(line, end))
        range.checkedOffsets(text, index)
        page.addItem(
            buildJsonObject {
                put("line", line + 1)
                put("column", column + 1)
                put("length", length)
                put("type", type.bytePreview(128).displayText())
                if (bits != 0) {
                    putJsonArray("modifiers") {
                        for (bit in 0..30) {
                            if (bits and (1 shl bit) != 0) {
                                add(legend.tokenModifiers[bit].bytePreview(64).displayText())
                            }
                        }
                    }
                }
            },
        )
    }
    return page.finish("No tokens.", rowsKey = "tokens")
}

internal fun JsonObject.selectedLines(
    index: TextLineIndex,
    length: Int,
): IntRange {
    val last = index.positionAt(length).line + 1
    val start = if ("startLine" in this) positiveInt("startLine") ?: 0 else 1
    val end = if ("endLine" in this) positiveInt("endLine") ?: 0 else last
    require(start in 1..last && end in start..last) { "Invalid line range." }
    return (start - 1) until end
}
