package su.kidoz.jetaprog.plugins.kotlin.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextLineIndex
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyIncomingCallsParams
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyOutgoingCallsParams
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyPrepareParams
import su.kidoz.jetaprog.lsp.protocol.CodeActionParams
import su.kidoz.jetaprog.lsp.protocol.CompletionParams
import su.kidoz.jetaprog.lsp.protocol.DidChangeTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidCloseTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidSaveTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DocumentFormattingParams
import su.kidoz.jetaprog.lsp.protocol.DocumentHighlightParams
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.InitializeParams
import su.kidoz.jetaprog.lsp.protocol.InitializeResult
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyIncomingCall
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyOutgoingCall
import su.kidoz.jetaprog.lsp.protocol.LspCodeAction
import su.kidoz.jetaprog.lsp.protocol.LspCompletionList
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlightKind
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbol
import su.kidoz.jetaprog.lsp.protocol.LspHover
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSymbolInformation
import su.kidoz.jetaprog.lsp.protocol.LspSymbolKind
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.LspTypeHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.MarkupContent
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams
import su.kidoz.jetaprog.lsp.protocol.ReferenceParams
import su.kidoz.jetaprog.lsp.protocol.SemanticTokens
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensParams
import su.kidoz.jetaprog.lsp.protocol.ServerCapabilities
import su.kidoz.jetaprog.lsp.protocol.ServerInfo
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import su.kidoz.jetaprog.lsp.protocol.TextDocumentSyncOptions
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchyPrepareParams
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchySubtypesParams
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchySupertypesParams
import su.kidoz.jetaprog.lsp.protocol.WorkspaceSymbolParams
import su.kidoz.jetaprog.lsp.server.EmbeddedLspServer
import su.kidoz.jetaprog.plugins.kotlin.KotlinNavigationProvider
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbol
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex
import su.kidoz.jetaprog.plugins.kotlin.SymbolKind
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinCrossFileDefinition
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzerProvider
import su.kidoz.jetaprog.plugins.support.toLspPosition
import su.kidoz.jetaprog.plugins.support.toLspRange
import su.kidoz.jetaprog.plugins.support.toTextPosition
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Host-owned cache for definitions with a verifiable compiler context. */
public fun interface KotlinDefinitionCache {
    public suspend fun definition(
        path: String,
        source: String,
        offset: Int,
        context: List<String>,
        analyze: () -> KotlinCrossFileDefinition?,
    ): KotlinCrossFileDefinition?
}

/**
 * Embedded LSP server for Kotlin backed by the local [KotlinSymbolIndex] and,
 * when available, the classpath-aware [KotlinSemanticAnalyzerProvider].
 *
 * Definitions are resolved semantically first: the current file is analyzed
 * together with index-nominated candidate files, so locals, parameters and
 * same-named symbols across files resolve by actual binding. The name-based
 * index remains the fallback. Document symbols, hover and
 * document highlights are answered from the index. `references` intentionally
 * returns empty so the richer text-search fallback in the application's
 * navigation service is used. Semantic diagnostics are NOT published here —
 * they already reach the editor through the lint pipeline.
 *
 * The index and analyzer are shared with the host application, which owns
 * workspace indexing and analyzer disposal; the server re-indexes individual
 * files on open/save notifications.
 */
public class KotlinEmbeddedServer(
    private val symbolIndex: KotlinSymbolIndex,
    private val semanticAnalyzer: KotlinSemanticAnalyzerProvider? = null,
    private val refresh: suspend (String) -> Unit = { symbolIndex.indexFile(it) },
    private val definitionCache: KotlinDefinitionCache? = null,
) : EmbeddedLspServer {
    override val serverId: String = "kotlin-embedded"
    override val languageId: String = "kotlin"

    override val capabilities: ServerCapabilities =
        ServerCapabilities(
            textDocumentSync = TextDocumentSyncOptions(openClose = true, change = SYNC_FULL),
            hoverProvider = true,
            definitionProvider = true,
            documentSymbolProvider = true,
            workspaceSymbolProvider = true,
        )

    private var initializedFlag = false
    override val isInitialized: Boolean
        get() = initializedFlag

    private val navigationProvider = KotlinNavigationProvider(symbolIndex)

    /**
     * In-memory contents of open documents, keyed by path. Written by document sync
     * on the UI thread and read by navigation queries elsewhere.
     */
    private val openDocuments = ConcurrentHashMap<String, String>()

    // ========================================================================
    // Lifecycle
    // ========================================================================

    override suspend fun initialize(params: InitializeParams): InitializeResult {
        initializedFlag = true
        return InitializeResult(
            capabilities = capabilities,
            serverInfo = ServerInfo(name = "JetaProg Kotlin"),
        )
    }

    override suspend fun initialized() {
        // Nothing to do; workspace indexing is owned by the host application.
    }

    override suspend fun shutdown() {
        initializedFlag = false
        openDocuments.clear()
    }

    override fun dispose() {
        openDocuments.clear()
    }

    // ========================================================================
    // Text Document Sync
    // ========================================================================

    override suspend fun didOpen(params: DidOpenTextDocumentParams) {
        val path = uriToPath(params.textDocument.uri) ?: return
        openDocuments[path] = params.textDocument.text
        refresh(path)
    }

    override suspend fun didChange(params: DidChangeTextDocumentParams) {
        val path = uriToPath(params.textDocument.uri) ?: return
        // Full sync: the last change event carries the complete document text.
        params.contentChanges.lastOrNull()?.let { openDocuments[path] = it.text }
    }

    override suspend fun didSave(params: DidSaveTextDocumentParams) {
        val path = uriToPath(params.textDocument.uri) ?: return
        params.text?.let { openDocuments[path] = it }
        refresh(path)
    }

    override suspend fun didClose(params: DidCloseTextDocumentParams) {
        val path = uriToPath(params.textDocument.uri) ?: return
        openDocuments.remove(path)
    }

    // ========================================================================
    // Language Features
    // ========================================================================

    override suspend fun completion(params: CompletionParams): LspCompletionList? = null

    override suspend fun hover(params: TextDocumentPositionParams): LspHover? {
        val path = uriToPath(params.textDocument.uri) ?: return null
        val position = params.position.toTextPosition()
        val content = documentContent(path) ?: return null
        val location = navigationProvider.goToDefinition(path, position, content) ?: return null
        val symbol = symbolIndex.getSymbolAt(location.filePath, location.position) ?: return null

        val declarationLine =
            documentContent(symbol.filePath)
                ?.lines()
                ?.getOrNull(symbol.range.start.line)
                ?.trim()
        val markdown =
            buildString {
                if (declarationLine != null) {
                    appendLine("```kotlin")
                    appendLine(declarationLine)
                    appendLine("```")
                }
                append(symbol.fqName)
            }
        return LspHover(
            contents = MarkupContent(kind = "markdown", value = markdown),
        )
    }

    override suspend fun definition(params: TextDocumentPositionParams): List<LspLocation> {
        val path = uriToPath(params.textDocument.uri) ?: return emptyList()
        val position = params.position.toTextPosition()
        val content = documentContent(path) ?: return emptyList()

        semanticDefinition(path, content, position)?.let { return listOf(it) }

        val location = navigationProvider.goToDefinition(path, position, content) ?: return emptyList()
        return listOf(
            LspLocation(
                uri = pathToUri(location.filePath),
                range = location.range.toLspRange(),
            ),
        )
    }

    /**
     * Resolves the reference at [position] via compiler analysis.
     *
     * The current file is analyzed together with candidate files nominated by
     * the symbol index (files declaring the identifier under the cursor), so
     * binding resolution picks the correct declaration among same-named
     * symbols across files. Falls back to null when analysis cannot resolve.
     */
    private suspend fun semanticDefinition(
        path: String,
        content: String,
        position: TextPosition,
    ): LspLocation? {
        val analyzer = semanticAnalyzer?.forFile(path) ?: return null

        val index = TextLineIndex(content)
        val offset = index.offsetAt(position)
        val identifier = identifierAt(content, position)
        val candidates =
            if (identifier == null) {
                emptyList()
            } else {
                symbolIndex
                    .findByName(identifier)
                    .map { it.filePath }
                    .distinct()
                    .filter { it != path }
                    .take(MAX_CONTEXT_FILES)
            }

        // The compiler reads siblings from disk. A dirty editor invalidates that context.
        fun dirtySibling(): Boolean =
            candidates.any { file ->
                val live = openDocuments[file]
                live != null && runCatching { File(file).readText() }.getOrNull() != live
            }
        val definition =
            withContext(Dispatchers.Default) {
                if (dirtySibling()) return@withContext null
                val analyze = {
                    runCatching {
                        analyzer.definitionInContext(content, offset, candidates, path)
                    }.getOrNull()
                }
                val result =
                    if (definitionCache == null) {
                        analyze()
                    } else {
                        definitionCache.definition(path, content, offset, candidates, analyze)
                    }
                if (dirtySibling() || openDocuments[path]?.let { it != content } == true) null else result
            } ?: return null

        val targetPath = definition.filePath ?: path
        // Cross-file offsets are relative to what the analyzer read from disk.
        val targetIndex =
            if (definition.filePath == null) {
                index
            } else {
                TextLineIndex(File(targetPath).takeIf { it.isFile }?.readText() ?: return null)
            }
        return LspLocation(
            uri = pathToUri(targetPath),
            range =
                LspRange(
                    start = targetIndex.positionAt(definition.startOffset).toLspPosition(),
                    end = targetIndex.positionAt(definition.endOffset).toLspPosition(),
                ),
        )
    }

    override suspend fun typeDefinition(params: TextDocumentPositionParams): List<LspLocation> = emptyList()

    override suspend fun implementation(params: TextDocumentPositionParams): List<LspLocation> = emptyList()

    override suspend fun references(params: ReferenceParams): List<LspLocation> = emptyList()

    override suspend fun documentSymbol(params: DocumentSymbolParams): List<LspDocumentSymbol> {
        val path = uriToPath(params.textDocument.uri) ?: return emptyList()
        var symbols = symbolIndex.getFileSymbols(path)
        if (symbols.isEmpty()) {
            refresh(path)
            symbols = symbolIndex.getFileSymbols(path)
        }
        if (symbols.isEmpty()) return emptyList()

        val containers = symbols.filter { it.kind in CONTAINER_KINDS }
        val containerNames = containers.map { it.name }.toSet()
        val members = symbols.filterNot { it.kind in CONTAINER_KINDS }

        val topLevel =
            containers.map { container ->
                container.toDocumentSymbol(
                    children =
                        members
                            .filter { it.parent == container.name }
                            .map { it.toDocumentSymbol() },
                )
            } +
                members
                    .filter { it.parent == null || it.parent !in containerNames }
                    .map { it.toDocumentSymbol() }

        return topLevel.sortedBy { it.range.start.line }
    }

    override suspend fun workspaceSymbol(params: WorkspaceSymbolParams): List<LspSymbolInformation> {
        if (params.query.isBlank()) return emptyList()
        return symbolIndex
            .search(params.query, WORKSPACE_SYMBOL_LIMIT)
            .map { symbol ->
                LspSymbolInformation(
                    name = symbol.name,
                    kind = symbol.kind.toLspSymbolKind(),
                    location =
                        LspLocation(
                            uri = pathToUri(symbol.filePath),
                            range = symbol.nameRange.toLspRange(),
                        ),
                    containerName = symbol.parent ?: symbol.fqName.substringBeforeLast('.', ""),
                )
            }
    }

    override suspend fun semanticTokensFull(params: SemanticTokensParams): SemanticTokens? = null

    override suspend fun codeAction(params: CodeActionParams): List<LspCodeAction> = emptyList()

    override suspend fun formatting(params: DocumentFormattingParams): List<LspTextEdit> = emptyList()

    override suspend fun documentHighlight(params: DocumentHighlightParams): List<LspDocumentHighlight> {
        val path = uriToPath(params.textDocument.uri) ?: return emptyList()
        val content = documentContent(path) ?: return emptyList()
        val identifier = identifierAt(content, params.position.toTextPosition()) ?: return emptyList()

        val wordRegex = Regex("\\b${Regex.escape(identifier)}\\b")
        return content
            .lines()
            .flatMapIndexed { lineIndex, line ->
                wordRegex.findAll(line).map { match ->
                    LspDocumentHighlight(
                        range =
                            LspRange(
                                start = LspPosition(lineIndex, match.range.first),
                                end = LspPosition(lineIndex, match.range.last + 1),
                            ),
                        kind = LspDocumentHighlightKind.Text,
                    )
                }
            }
    }

    // ========================================================================
    // Call & Type Hierarchy — not provided by the index-backed server
    // ========================================================================

    override suspend fun prepareCallHierarchy(params: CallHierarchyPrepareParams): List<LspCallHierarchyItem> =
        emptyList()

    override suspend fun callHierarchyIncomingCalls(
        params: CallHierarchyIncomingCallsParams,
    ): List<LspCallHierarchyIncomingCall> = emptyList()

    override suspend fun callHierarchyOutgoingCalls(
        params: CallHierarchyOutgoingCallsParams,
    ): List<LspCallHierarchyOutgoingCall> = emptyList()

    override suspend fun prepareTypeHierarchy(params: TypeHierarchyPrepareParams): List<LspTypeHierarchyItem> =
        emptyList()

    override suspend fun typeHierarchySupertypes(params: TypeHierarchySupertypesParams): List<LspTypeHierarchyItem> =
        emptyList()

    override suspend fun typeHierarchySubtypes(params: TypeHierarchySubtypesParams): List<LspTypeHierarchyItem> =
        emptyList()

    // ========================================================================
    // Diagnostics
    // ========================================================================

    override fun onDiagnostics(callback: (PublishDiagnosticsParams) -> Unit) {
        // Diagnostics are not published by the index-backed server yet.
    }

    // ========================================================================
    // Helpers
    // ========================================================================

    private fun documentContent(path: String): String? =
        openDocuments[path]
            ?: File(path).takeIf { it.isFile }?.readText()

    private fun identifierAt(
        content: String,
        position: TextPosition,
    ): String? {
        val line = content.lines().getOrNull(position.line) ?: return null
        if (position.column > line.length) return null

        var start = position.column.coerceAtMost(line.length)
        var end = start
        while (start > 0 && line[start - 1].isIdentifierChar()) start--
        while (end < line.length && line[end].isIdentifierChar()) end++
        return line.substring(start, end).takeIf { it.isNotEmpty() }
    }

    private fun Char.isIdentifierChar(): Boolean = isLetterOrDigit() || this == '_'

    private fun uriToPath(uri: String): String? = uri.takeIf { it.startsWith("file://") }?.filePath()

    private fun pathToUri(path: String): String = if (path.startsWith("file://")) path else fileUri(path)

    private fun KotlinSymbol.toDocumentSymbol(children: List<LspDocumentSymbol> = emptyList()): LspDocumentSymbol =
        LspDocumentSymbol(
            name = name,
            detail = signature ?: fqName,
            kind = kind.toLspSymbolKind(),
            range = range.toLspRange(),
            selectionRange = nameRange.toLspRange(),
            children = children.ifEmpty { null },
        )

    private fun SymbolKind.toLspSymbolKind(): LspSymbolKind =
        when (this) {
            SymbolKind.CLASS, SymbolKind.ANNOTATION -> LspSymbolKind.Class
            SymbolKind.INTERFACE -> LspSymbolKind.Interface
            SymbolKind.OBJECT, SymbolKind.COMPANION_OBJECT -> LspSymbolKind.Object
            SymbolKind.ENUM -> LspSymbolKind.Enum
            SymbolKind.ENUM_ENTRY -> LspSymbolKind.EnumMember
            SymbolKind.FUNCTION -> LspSymbolKind.Function
            SymbolKind.PROPERTY -> LspSymbolKind.Property
            SymbolKind.PARAMETER -> LspSymbolKind.Variable
            SymbolKind.TYPE_PARAMETER -> LspSymbolKind.TypeParameter
            SymbolKind.CONSTRUCTOR -> LspSymbolKind.Constructor
            SymbolKind.FILE -> LspSymbolKind.File
        }

    private companion object {
        /** LSP text document sync kind: full document on every change. */
        const val SYNC_FULL = 1

        /** Cap on index-nominated context files per semantic definition request. */
        const val MAX_CONTEXT_FILES = 8

        /** Cap on symbols returned per workspace/symbol query. */
        const val WORKSPACE_SYMBOL_LIMIT = 100

        val CONTAINER_KINDS =
            setOf(
                SymbolKind.CLASS,
                SymbolKind.INTERFACE,
                SymbolKind.OBJECT,
                SymbolKind.ENUM,
                SymbolKind.ANNOTATION,
                SymbolKind.COMPANION_OBJECT,
            )
    }
}
