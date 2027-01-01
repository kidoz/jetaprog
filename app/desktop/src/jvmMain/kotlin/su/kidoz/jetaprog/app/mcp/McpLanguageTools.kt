package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpContext
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpTriggerKind
import java.io.File

internal val languageTools =
    mapOf(
        "lsp_health" to "Inspect server state, startup failures and timeouts without starting anything.",
        "semantic_tokens" to "List classified tokens with UTF-16 lengths. Optional inclusive startLine and endLine.",
        "document_highlights" to "List read, write and text occurrences in this document.",
        "prepare_rename" to "Check the selected identifier and return its rename range without editing.",
        "resolve_completion" to "Resolve completionId at the original position for details and proposed edits.",
        "find_unused_symbols" to "List recognized unused-symbol diagnostics for the open file.",
        "get_file_diagnostics" to "Pull diagnostics or wait for a versioned report for the current open file.",
        "lsp_status" to "List servers and capabilities, optionally for a file. Starts nothing.",
        "workspace_symbols" to "Search running language servers for symbols in project files.",
        "code_actions" to "List fixes and refactorings. Optional exclusive endLine and endColumn.",
        "get_completions" to "List completion suggestions at the caret without applying edits.",
        "format_document" to "Preview formatting as line edits. Collect all pages before review.",
        "inlay_hints" to "List type and parameter hints for the file or an inclusive startLine to endLine interval.",
        "get_hover" to "Get type, declaration and documentation at a symbol.",
        "signature_help" to "Show overloads inside a call. Active signature and parameter indices start at zero.",
        "document_symbols" to "List the file outline with nesting depth and project locations.",
        "go_to_type_definition" to "Find the declaration of a symbol's type in the project.",
    )

internal const val SOURCE_LIMIT = 4 * 1024 * 1024
private const val STALE = "Source or language server changed. Reread the file and retry after synchronization."
private const val UNAVAILABLE = "No result. Check the position, open the file and wait for language support."

internal fun languageTool(
    name: String,
    description: String,
    files: FileSystem,
    current: () -> ProjectSession?,
    compact: () -> Boolean,
    tools: ToolsRegistry,
): Tool {
    if (name in setOf("lsp_status", "lsp_health", "workspace_symbols")) {
        return workspaceLanguageTool(name, description, current, compact, tools)
    }
    val history =
        if (name in
            setOf("semantic_tokens", "get_file_diagnostics", "find_unused_symbols")
        ) {
            McpChangeHistory()
        } else {
            null
        }
    val whole =
        name in
            setOf(
                "document_symbols",
                "format_document",
                "inlay_hints",
                "get_file_diagnostics",
                "semantic_tokens",
                "find_unused_symbols",
            )
    val paged = whole || name in setOf("get_completions", "code_actions", "document_highlights")
    val coordinates = if (whole) "" else " Use a one-based line and UTF-16 column."
    val sourceHint =
        when (name) {
            "get_file_diagnostics", "find_unused_symbols" -> ""
            "semantic_tokens", "document_highlights" -> " Requires a synchronized open file."
            else -> " Uses the open buffer when available, otherwise disk."
        }
    return Tool(
        name = name,
        description = "$description$coordinates$sourceHint",
        annotations = ToolAnnotations(readOnlyHint = true),
        followUps =
            when (name) {
                "prepare_rename" -> mapOf("rename_symbol" to "Preview changes with rename_symbol.")
                "document_highlights" -> mapOf("find_references" to "Use find_references across files.")
                "get_completions" -> mapOf("resolve_completion" to "Send a completionId to resolve_completion.")
                "resolve_completion" -> mapOf("apply_completion" to "Review using apply_completion.")
                "code_actions" -> mapOf("apply_code_action" to "Preview a returned actionId with apply_code_action.")
                "format_document" -> mapOf("apply_formatting" to "Use apply_formatting for a reviewed edit.")
                "get_file_diagnostics" -> mapOf("code_actions" to "Check code_actions at the reported position.")
                else -> emptyMap()
            },
        inputSchema =
            objectSchema(
                "path" to "Project file",
                "expectedSha256" to "Optional sourceSha256 from read_file for the same source",
                required =
                    when {
                        whole -> listOf("path")
                        name == "resolve_completion" -> listOf("path", "line", "column", "completionId")
                        else -> listOf("path", "line", "column")
                    },
            ) {
                if (history != null) {
                    changeFields()
                } else if (paged) {
                    pageFields()
                }
                if (name == "code_actions") {
                    contextField()
                    positiveField("endLine")
                    positiveField("endColumn")
                }
                if (name == "resolve_completion") putJsonObject("completionId") { put("type", "string") }
                if (name == "inlay_hints" || name == "semantic_tokens") {
                    positiveField("startLine")
                    positiveField("endLine")
                }
                if (!whole) {
                    positiveField("line")
                    positiveField("column")
                }
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        val guard = WorkspacePathGuard { session.projectPath }
        val relative = args.sourceString("path") ?: return@Tool ToolResult.Error("Missing path.")
        val path = guard.resolve(relative)
        val file = File(path)
        val editor = session.editorViewModel.openDocumentContent(path)

        suspend fun disk(): String? =
            if (file.isFile && file.length() <= SOURCE_LIMIT) files.readText(path).getOrNull() else null

        val content = editor ?: disk() ?: return@Tool ToolResult.Error("Expected a readable project file up to 4 MiB.")
        if (content.length > SOURCE_LIMIT || '\u0000' in content) return@Tool ToolResult.Error("Unsupported source.")
        val hash = sourceSha256(content)
        if ("expectedSha256" in args && args.sourceString("expectedSha256") != hash) return@Tool ToolResult.Error(STALE)
        if ("cursor" in args && (!paged || args.sourceString("cursor") == null)) {
            return@Tool ToolResult.Error("Expected a page cursor.")
        }
        val position = args.symbolPosition()
        if (!whole && (position == null || !content.containsPosition(position))) {
            return@Tool ToolResult.Error("Expected a valid one-based line and UTF-16 column.")
        }
        val registry = session.languageRegistry
        val language = registry.openDocuments.value[fileUri(path)] ?: session.sourceLanguage(path, content)
        val document = SnapshotTextDocument.of(path, LanguageId(language), content)
        val source = if (editor == null) "disk" else "editor"
        val small = compact()
        val limit = if (small) COMPACT_BYTES else PREVIEW_BYTES
        val cursor = args.sourceString("cursor")
        val scope = "$name:$path:$hash:$source:$small"

        fun report(): LanguageReport =
            LanguageReport(session, args, small, scope, "$name:$path:$source", requireNotNull(history))
        val result =
            registry.querySnapshot(document) {
                when (name) {
                    "document_symbols" -> {
                        val page = McpPage(scope, cursor, small)
                        val items = session.navigationService.getFileStructure(path)
                        if (items.isEmpty()) {
                            return@querySnapshot ToolResult.Error("No outline. Check indexing and language support.")
                        }
                        page.outline(items, file, session.projectPath)
                    }

                    "get_completions" -> {
                        val page = McpPage("$scope:$position", cursor, small)
                        registry.completions(document, requireNotNull(position), hash, page)
                    }

                    "resolve_completion" -> {
                        registry.completionDetails(document, args, hash, limit)
                    }

                    "semantic_tokens" -> {
                        registry.tokens(content, args, report())
                    }

                    "prepare_rename" -> {
                        session.prepareSymbol(document, path, requireNotNull(position))
                    }

                    "document_highlights" -> {
                        val page = McpPage("$scope:$position", cursor, small)
                        registry.highlights(document, requireNotNull(position), page)
                    }

                    "code_actions" -> {
                        val range = args.actionRange(content)
                        require("contextPaths" !in args || tools.get("read_file") != null) {
                            "Enable read_file for context."
                        }
                        val choices = session.reviewableActions(document, range, hash, args, files)
                        check("contextPaths" !in args || tools.get("read_file") != null) { "Context read disabled." }
                        val key = if ("contextPaths" in args) "$scope:$range:${choices.hash}" else "$scope:$range"
                        choices.actions(document, range, McpPage(key, cursor, small)) {
                            tools.get(it) != null
                        }
                    }

                    "get_file_diagnostics", "find_unused_symbols" -> {
                        registry.fileDiagnostics(content, report(), name == "find_unused_symbols")
                    }

                    "inlay_hints" -> {
                        registry.hints(document, args, scope, small)
                    }

                    "format_document" -> {
                        session.formatPreview(document, path, scope, cursor, small)
                    }

                    "go_to_type_definition" -> {
                        session.typeLocation(path, requireNotNull(position), guard, small)
                    }

                    "get_hover" -> {
                        registry.provideHover(document, requireNotNull(position))?.result(limit)
                    }

                    "signature_help" -> {
                        registry
                            .provideSignatureHelp(
                                document,
                                requireNotNull(position),
                                SignatureHelpContext(SignatureHelpTriggerKind.Invoked),
                            )?.result(limit, if (small) COMPACT_ROWS else PAGE_ROWS)
                    }

                    else -> {
                        error("Unknown language query.")
                    }
                } ?: ToolResult.Error(UNAVAILABLE)
            } ?: return@Tool ToolResult.Error(STALE)
        if (result !is ToolResult.Success) return@Tool result
        if (guard.resolve(relative) != path || (editor == null && disk() != content) ||
            current() !== session || session.editorViewModel.openDocumentContent(path) != editor
        ) {
            return@Tool ToolResult.Error(STALE)
        }
        val data =
            buildJsonObject {
                put("path", file.relativeTo(File(session.projectPath).canonicalFile).invariantSeparatorsPath)
                put("source", source)
                put("dirty", session.dirtyEditor(path))
                put("sourceSha256", hash)
                requireNotNull(result.structuredContent).forEach { (key, value) -> put(key, value) }
            }
        structured(data)
    }
}

private suspend fun ProjectSession.typeLocation(
    path: String,
    position: TextPosition,
    guard: WorkspacePathGuard,
    small: Boolean,
): ToolResult {
    val target = navigationService.getTypeDefinition(path, position) ?: return ToolResult.Error(UNAVAILABLE)
    if (target.library != null || target.filePath.isBlank() || !guard.isInsideWorkspace(target.filePath)) {
        return ToolResult.Error("The type declaration is outside the project.")
    }
    val root = File(projectPath).canonicalFile
    val relative = File(guard.resolve(target.filePath)).relativeTo(root).invariantSeparatorsPath
    val page = McpPage("type:$path", null, small)
    page.add(target.location(relative)) { buildJsonObject { target.writeLocation(this, relative) } }
    return page.finish("No project location.")
}

internal fun JsonObject.actionRange(content: String): TextRange {
    val start = symbolPosition()
    require(start != null && content.containsPosition(start)) { "Invalid code action position." }
    if ("endLine" !in this && "endColumn" !in this) return TextRange(start, start)
    val line = positiveInt("endLine")
    val column = positiveInt("endColumn")
    require(line != null && column != null) { "Supply both endLine and endColumn." }
    val end = TextPosition(line - 1, column - 1)
    require(end >= start && content.containsPosition(end)) { "Invalid code action range." }
    return TextRange(start, end)
}

private fun String.containsPosition(position: TextPosition): Boolean {
    val line = lineSequence().elementAtOrNull(position.line) ?: return false
    val column = position.column
    return column <= line.length &&
        !(
            line.getOrNull(column)?.isLowSurrogate() == true &&
                line.getOrNull(column - 1)?.isHighSurrogate() == true
        )
}

private fun McpPage.outline(
    items: List<StructureItem>,
    file: File,
    root: String,
): ToolResult {
    val relative = file.relativeTo(File(root).canonicalFile).invariantSeparatorsPath
    val stack = ArrayDeque<Pair<StructureItem, Int>>()
    items.asReversed().forEach { stack.addLast(it to 0) }
    while (stack.isNotEmpty()) {
        val (item, depth) = stack.removeLast()
        val target = item.target
        if (target.library != null || (target.filePath != file.path && File(target.filePath).canonicalFile != file)) {
            return ToolResult.Error("Outline contains an unexpected document.")
        }
        add("$depth ${target.kind.name} ${target.location(relative)}") {
            buildJsonObject {
                target.writeLocation(this, relative)
                put("depth", depth)
            }
        }
        item.children.asReversed().forEach { stack.addLast(it to depth + 1) }
    }
    return finish("No document symbols.")
}

// Documentation can contain editor commands, HTML and absolute paths. Return inert text only.
private val links =
    Regex("""(?i)(?:\b[a-z][\w+.-]{0,31}://|command:|file:|[a-z]:[\\/]|(?<![\w/])/)[^\s`]+""")
private val markup = Regex("""(?i)\]\([^\n)]*\)|</?(?:a|img|script|iframe|object|style)\b[^>\n]*>""")

internal fun String.displayText(): String =
    links.replace(markup.replace(this, " "), " ").filter { it == '\n' || it == '\t' || !it.isISOControl() }.trim()

private fun Hover.result(limit: Int): ToolResult {
    val raw =
        buildString {
            for (part in contents) {
                if (isNotEmpty()) append('\n')
                val value =
                    when (part) {
                        is MarkedString.Code -> part.value
                        is MarkedString.Markdown -> part.value
                    }
                append(value.take(limit + 1 - length))
                if (length > limit) break
            }
        }
    val text = raw.bytePreview(limit).displayText()
    if (text.isBlank()) return ToolResult.Error(UNAVAILABLE)
    return structured(
        buildJsonObject {
            put("text", text)
            put("clipped", raw.encodeToByteArray().size > limit)
            range?.let {
                putJsonObject("range") {
                    put("line", it.start.line + 1)
                    put("column", it.start.column + 1)
                    put("endLine", it.end.line + 1)
                    put("endColumn", it.end.column + 1)
                }
            }
        },
    )
}

private fun SignatureHelp.result(
    limit: Int,
    rows: Int,
): ToolResult {
    if (signatures.isEmpty()) return ToolResult.Error(UNAVAILABLE)
    val labels = mutableListOf<String>()
    var remaining = limit
    var clipped = false
    for (signature in signatures.take(rows)) {
        if (remaining < 4) break
        val preview = signature.label.bytePreview(remaining)
        if (preview != signature.label) clipped = true
        labels.add(preview.displayText())
        remaining -= preview.encodeToByteArray().size
    }
    return structured(
        buildJsonObject {
            putJsonArray("signatures") { labels.forEach { add(it) } }
            if (activeSignature in labels.indices) {
                put("activeSignature", activeSignature)
                if (activeParameter in signatures[activeSignature].parameters.indices) {
                    put("activeParameter", activeParameter)
                }
            }
            put("clipped", clipped || labels.size < signatures.size)
        },
    )
}
