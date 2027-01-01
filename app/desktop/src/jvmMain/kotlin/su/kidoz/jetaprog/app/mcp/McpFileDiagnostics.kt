package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.toTextPosition

// Only diagnostic identifiers with a specific unused-declaration meaning. Unnecessary
// tags, text matching and absence of references cannot establish safe deletion.
private val unusedCodes =
    setOf(
        "unused-private-field",
        "unused-variable",
        "unused-import",
        "unused-argument",
        "unused-function",
        "unused-parameter",
        "unused_variable",
        "unused_variables",
        "unused_parameter",
        "unused_import",
        "unused_imports",
        "unused_private_member",
        "unused_local_variable",
        "unused_symbol",
        "unusedvar",
        "unusedparams",
        "nounusedvars",
        "no-unused-vars",
        "@typescript-eslint/no-unused-vars",
        "cs0168",
        "cs0219",
        "cs0414",
        "ide0051",
        "ide0060",
        "f401",
        "f841",
        "reportunusedimport",
        "reportunusedvariable",
        "reportunusedfunction",
        "reportunusedclass",
    )

private fun LspDiagnostic.unusedSymbol(): Boolean {
    val id = code?.removePrefix("-W")?.lowercase() ?: return false
    if (id in unusedCodes) return true
    return when (source?.lowercase()) {
        "ts", "typescript", "js" -> {
            id in setOf("6133", "6192", "6196", "6198")
        }

        "java" -> {
            id in
                setOf(
                    "268435844",
                    "536870973",
                    "536870974",
                    "570425421",
                    "603979894",
                    "603979910",
                    "553648135",
                )
        }

        else -> {
            false
        }
    }
}

internal suspend fun LanguageRegistry.fileDiagnostics(
    content: String,
    page: LanguageReport,
    unusedOnly: Boolean,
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
            if (unusedOnly && !item.unusedSymbol()) continue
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
                    if (!page.tracking) put("version", report.version)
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
    if (page.tracking && (incomplete > 0 || invalid > 0)) {
        return ToolResult.Error("Incomplete diagnostic report. Wait for synchronization before tracking changes.")
    }
    val result = page.finish("No diagnostics.", rowsKey = if (unusedOnly) "findings" else "diagnostics")
    if (result !is ToolResult.Success) return result
    return structured(
        buildJsonObject {
            requireNotNull(result.structuredContent).forEach { (key, value) -> put(key, value) }
            if (unusedOnly) put("coverage", "recognized_diagnostics_only")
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
