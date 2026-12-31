package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.lsp.protocol.ServerCapabilities
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File
import java.io.IOException
import java.net.URISyntaxException

internal fun workspaceLanguageTool(
    name: String,
    description: String,
    current: () -> ProjectSession?,
    compact: () -> Boolean,
): Tool {
    val status = name == "lsp_status"
    return Tool(
        name = name,
        description = description,
        annotations = ToolAnnotations(readOnlyHint = true),
        inputSchema =
            if (status) {
                objectSchema("path" to "Optional project file", required = emptyList()) { pageFields() }
            } else {
                objectSchema("query" to "Nonblank symbol search", required = listOf("query")) { pageFields() }
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        val guard = WorkspacePathGuard { session.projectPath }
        val cursor = args.sourceString("cursor")
        require("cursor" !in args || cursor != null) { "Expected a page cursor." }
        val small = compact()
        val result =
            if (status) {
                val path = args.sourceString("path")?.let { guard.resolve(it) }
                require("path" !in args || (path != null && File(path).isFile)) { "Expected a project file." }
                val page = McpPage("status:${session.projectPath}:$path:$small", cursor, small)
                session.serverReport(path, page)
            } else {
                val query = args.sourceString("query")?.trim()
                require(!query.isNullOrEmpty() && query.length <= 256) { "Supply a query of 1 to 256 characters." }
                val page = McpPage("workspace:${session.projectPath}:$query:$small", cursor, small)
                session.workspaceSymbols(query, guard, page)
            }
        if (current() !== session) ToolResult.Error("Project changed.") else result
    }
}

private suspend fun ProjectSession.serverReport(
    path: String?,
    page: McpPage,
): ToolResult {
    val uri = path?.let { fileUri(it) }
    val language = path?.let { languageRegistry.openDocuments.value[uri] ?: languageOf(it) }
    val editor = path?.let { editorViewModel.openDocumentContent(it) }
    for (server in languageRegistry.serverStatus(language, uri, editor)) {
        page.addItem(
            buildJsonObject {
                put("name", server.name.bytePreview(128).displayText())
                put("running", server.running)
                putJsonArray("languages") { server.languages.forEach { add(it) } }
                server.synchronizedWithEditor?.let { put("synchronized", it) }
                putJsonArray("capabilities") { server.capabilities?.methods()?.forEach { add(it) } }
            },
        )
    }
    val result = page.finish("No registered servers.", rowsKey = "servers")
    if (result !is ToolResult.Success || language == null) return result
    return structured(
        buildJsonObject {
            requireNotNull(result.structuredContent).forEach { (key, value) -> put(key, value) }
            put("language", language)
            put("open", editor != null)
        },
    )
}

private fun ServerCapabilities.methods(): List<String> =
    buildList {
        if (diagnosticProvider is JsonObject ||
            diagnosticProvider == JsonPrimitive(true)
        ) {
            add("textDocument/diagnostic")
        }
        if (completionProvider != null) add("textDocument/completion")
        if (signatureHelpProvider != null) add("textDocument/signatureHelp")
        if (hoverProvider == true) add("textDocument/hover")
        if (definitionProvider == true) add("textDocument/definition")
        if (typeDefinitionProvider == true) add("textDocument/typeDefinition")
        if (referencesProvider == true) add("textDocument/references")
        if (implementationProvider == true) add("textDocument/implementation")
        if (documentSymbolProvider == true) add("textDocument/documentSymbol")
        if (codeActionProvider == true) add("textDocument/codeAction")
        if (documentFormattingProvider == true) add("textDocument/formatting")
        if (renameProvider == true) add("textDocument/rename")
        if (callHierarchyProvider == true) add("textDocument/prepareCallHierarchy")
        if (typeHierarchyProvider == true) add("textDocument/prepareTypeHierarchy")
        if (workspaceSymbolProvider == true) add("workspace/symbol")
        if (inlayHintProvider == true) add("textDocument/inlayHint")
    }

private suspend fun ProjectSession.workspaceSymbols(
    query: String,
    guard: WorkspacePathGuard,
    page: McpPage,
): ToolResult {
    val root = File(projectPath).canonicalFile
    val symbols = languageRegistry.searchWorkspaceSymbols(query)
    var skipped = 0
    for (symbol in symbols.distinct().take(PAGE_ROWS)) {
        val file = guard.symbolFile(symbol.location.uri)
        val start = symbol.location.range.start
        if (file == null || start.line !in 0 until Int.MAX_VALUE || start.character !in 0 until Int.MAX_VALUE) {
            skipped++
            continue
        }
        page.addItem(
            buildJsonObject {
                put("name", symbol.name.bytePreview(512).displayText())
                put("kind", symbol.kind.name)
                put("path", file.relativeTo(root).invariantSeparatorsPath)
                put("line", start.line + 1)
                put("column", start.character + 1)
            },
        )
    }
    return page
        .finish("No project symbols.", skipped, symbolLimitReached = symbols.size > PAGE_ROWS, rowsKey = "locations")
}

private fun WorkspacePathGuard.symbolFile(uri: String): File? =
    try {
        if (uri.startsWith("file://")) File(resolve(uri.filePath())).takeIf { it.isFile } else null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: WorkspacePathException) {
        null
    } catch (_: URISyntaxException) {
        null
    } catch (_: IOException) {
        null
    }
