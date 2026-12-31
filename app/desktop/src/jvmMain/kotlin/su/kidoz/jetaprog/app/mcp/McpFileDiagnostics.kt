package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.toTextPosition

internal suspend fun LanguageRegistry.fileDiagnostics(
    content: String,
    page: McpPage,
): ToolResult {
    val reports = snapshotDiagnostics()
    if (reports.none { it.diagnostics != null }) {
        return ToolResult.Error("No current diagnostics. Open the file and wait for versioned or pull diagnostics.")
    }
    val index = TextLineIndex(content)
    var incomplete = 0
    var invalid = 0
    for (report in reports) {
        val diagnostics = report.diagnostics
        val mode = if (report.pulled) "pull" else "publish"
        page.revision("${report.server}:$mode:${report.version}:${diagnostics?.size}")
        if (diagnostics == null) {
            incomplete++
            continue
        }
        for (item in diagnostics) {
            if (!item.validRange(content, index)) {
                invalid++
                continue
            }
            page.addItem(
                buildJsonObject {
                    put(
                        "server",
                        report.server
                            .substringBefore(" · ")
                            .bytePreview(128)
                            .displayText(),
                    )
                    put("version", report.version)
                    put("mode", mode)
                    put("line", item.range.start.line + 1)
                    put("column", item.range.start.character + 1)
                    put("endLine", item.range.end.line + 1)
                    put("endColumn", item.range.end.character + 1)
                    put("message", item.message.bytePreview(1024).displayText())
                    item.severity?.let { put("severity", it.name) }
                    item.code?.let { put("code", it.bytePreview(128).displayText()) }
                    item.source?.let { put("source", it.bytePreview(128).displayText()) }
                },
            )
        }
    }
    val result = page.finish("No diagnostics.", rowsKey = "diagnostics")
    if (result !is ToolResult.Success) return result
    return structured(
        buildJsonObject {
            requireNotNull(result.structuredContent).forEach { (key, value) -> put(key, value) }
            put("complete", incomplete == 0 && invalid == 0)
            put("receivedReports", reports.size - incomplete)
            reports.singleOrNull()?.let { report ->
                put("mode", if (report.pulled) "pull" else "publish")
                put("version", report.version)
            }
            put("missingReports", incomplete)
            put("invalidRanges", invalid)
        },
    )
}

private fun LspDiagnostic.validRange(
    content: String,
    index: TextLineIndex,
): Boolean {
    if (range.start.line < 0 || range.end.line < 0 || range.start.character < 0 || range.end.character < 0) return false
    val start = index.checkedOffset(content, range.start.toTextPosition()) ?: return false
    val end = index.checkedOffset(content, range.end.toTextPosition()) ?: return false
    return start <= end
}
