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
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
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
    tools: ToolsRegistry,
): Tool {
    val status = name != "workspace_symbols"
    return Tool(
        name = name,
        description = description,
        annotations = ToolAnnotations(readOnlyHint = true),
        followUps =
            when (name) {
                "lsp_health" -> mapOf(RESTART to "Request recovery with restart_language_server.")
                "lsp_status" -> mapOf("lsp_health" to "See lsp_health for failures and timeouts.")
                else -> emptyMap()
            },
        inputSchema =
            if (name == "lsp_health") {
                objectSchema(
                    "path" to "Optional project file",
                    "tool" to "Request latency and failure statistics for one enabled tool instead",
                    required = emptyList(),
                ) { pageFields() }
            } else if (status) {
                objectSchema("path" to "Optional project file", required = emptyList()) { pageFields() }
            } else {
                objectSchema("query" to "Nonblank symbol search", required = listOf("query")) { pageFields() }
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        if (name == "lsp_health" && "tool" in args) {
            require("path" !in args && "cursor" !in args) { "Use tool alone for statistics." }
            val tool = requireNotNull(args.sourceString("tool"))
            val stats = requireNotNull(tools.statistics(tool)) { "Unknown or disabled tool." }
            return@Tool structured(
                buildJsonObject {
                    put("tool", tool)
                    put("calls", stats.calls)
                    put("failures", stats.failures)
                    put("cancellations", stats.cancellations)
                    put("meanMs", stats.totalMillis / stats.calls.coerceAtLeast(1))
                    put("maxMs", stats.maxMillis)
                },
            )
        }
        val guard = WorkspacePathGuard { session.projectPath }
        val cursor = args.sourceString("cursor")
        require("cursor" !in args || cursor != null) { "Expected a page cursor." }
        val small = compact()
        val result =
            if (status) {
                val path = args.sourceString("path")?.let { guard.resolve(it) }
                require("path" !in args || (path != null && File(path).isFile)) { "Expected a project file." }
                val page = McpPage("$name:${session.projectPath}:$path:$small", cursor, small)
                if (name == "lsp_health") session.healthReport(path, page) else session.serverReport(path, page)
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
        if (semanticTokensProvider?.full == true) add("textDocument/semanticTokens/full")
        if (documentHighlightProvider == true) add("textDocument/documentHighlight")
        if (completionProvider?.resolveProvider == true) add("completionItem/resolve")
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

internal const val RESTART = "restart_language_server"

private fun ProjectSession.healthReport(
    path: String?,
    page: McpPage,
): ToolResult {
    val uri = path?.let { fileUri(it) }
    val language = path?.let { languageRegistry.openDocuments.value[uri] ?: languageOf(it) }
    for (server in languageRegistry.serverHealth(language, uri)) {
        page.addItem(
            buildJsonObject {
                put(
                    "name",
                    server.name
                        .substringBefore(" · ")
                        .bytePreview(128)
                        .displayText(),
                )
                put("state", server.state)
                put("timeouts", server.timeouts)
                put("automaticRestarts", server.automaticRestarts)
                server.advice?.let { put("advice", it) }
                server.serverId?.let { put("serverId", it) }
                server.failure?.let { put("errorType", it.bytePreview(128).displayText()) }
                putJsonArray("languages") { server.languages.forEach { add(it) } }
            },
        )
    }
    return page.finish("No server activity.", rowsKey = "servers")
}

internal fun restartLanguageServer(
    current: () -> ProjectSession?,
    enabled: () -> Boolean,
    approve: suspend (String) -> Boolean,
): Tool =
    Tool(
        name = RESTART,
        description = "Request approval to restart one registered server by serverId and resynchronize open files.",
        annotations = ToolAnnotations(readOnlyHint = false, destructiveHint = true),
        inputSchema = objectSchema("serverId" to "Current server ID", required = listOf("serverId")),
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")

        fun allowed() = current() === session && enabled() && session.workspaceTrust.trusted
        require(allowed()) { "Requires workspace trust and enabled health and restart tools." }
        val id = args.sourceString("serverId")
        require(id != null && args.size == 1) { "Supply only serverId." }
        val registry = session.languageRegistry
        val target =
            registry.serverHealth().singleOrNull { it.serverId == id }
                ?: return@Tool ToolResult.Error("Unknown or expired server ID.")
        val name = target.name.removeSuffix(" · ${session.projectPath}").replace(session.projectPath, ".")
        if (!approve("Restart language server ${name.displayText()} and resynchronize open files?")) {
            return@Tool ToolResult.Error("Restart denied.")
        }
        val next =
            try {
                registry.restartServer(id, ::allowed)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@Tool ToolResult.Error("Restart failed or registration changed. Check server health.")
            }
        structured(
            buildJsonObject {
                put("status", "restarted")
                put("serverId", next)
            },
        )
    }
