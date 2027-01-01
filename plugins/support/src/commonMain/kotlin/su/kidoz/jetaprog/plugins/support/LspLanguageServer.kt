package su.kidoz.jetaprog.plugins.support

import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.completion.resolvedWith
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.client.LspClientConfig
import su.kidoz.jetaprog.lsp.client.WorkspaceEditCallback
import su.kidoz.jetaprog.lsp.protocol.CodeActionContext
import su.kidoz.jetaprog.lsp.protocol.CodeActionParams
import su.kidoz.jetaprog.lsp.protocol.CompletionContext
import su.kidoz.jetaprog.lsp.protocol.CompletionParams
import su.kidoz.jetaprog.lsp.protocol.DidChangeTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidCloseTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidSaveTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DocumentFormattingParams
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.HierarchyProvider
import su.kidoz.jetaprog.lsp.protocol.IncrementalTextChange
import su.kidoz.jetaprog.lsp.protocol.InlayHintParams
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbol
import su.kidoz.jetaprog.lsp.protocol.LspFormattingOptions
import su.kidoz.jetaprog.lsp.protocol.LspInlayHint
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSymbolInformation
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams
import su.kidoz.jetaprog.lsp.protocol.ReferenceContext
import su.kidoz.jetaprog.lsp.protocol.ReferenceParams
import su.kidoz.jetaprog.lsp.protocol.RenameParams
import su.kidoz.jetaprog.lsp.protocol.SignatureHelpParams
import su.kidoz.jetaprog.lsp.protocol.TextDocumentContentChangeEvent
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import su.kidoz.jetaprog.lsp.protocol.VersionedTextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.WorkspaceSymbolParams
import su.kidoz.jetaprog.plugins.api.language.CompletionItem
import su.kidoz.jetaprog.plugins.api.language.CompletionList
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.services.CodeActionKind
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionTriggerKind
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.FormattingProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import su.kidoz.jetaprog.plugins.api.services.ReferencesProvider
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpProvider
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpTriggerKind
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Configuration for an LSP language server.
 *
 * @property languageId The primary language the server handles.
 * @property languageIds Every language the server handles. Defaults to just [languageId];
 *   servers such as clangd that cover several languages list them all here so a single
 *   process serves all of them.
 */
public data class LspServerConfig(
    val name: String,
    val languageId: String,
    val command: List<String>,
    val workingDirectory: String? = null,
    val initializationOptions: Map<String, Any?>? = null,
    val languageIds: List<String> = listOf(languageId),
    /** Request diagnostics after document changes. */
    val pullDiagnostics: Boolean = false,
    /** Environment overrides for the language server process. */
    val environment: Map<String, String> = emptyMap(),
    /** When set, serve only documents assigned to this project by the registry. */
    val documentScope: String? = null,
    /** Workspace configuration available during initialization. */
    val settings: Map<String, Any?>? = null,
    /** File extension to protocol language ID, for dialects sharing an editor language. */
    val languageIdOverrides: Map<String, String> = emptyMap(),
    /** Send an empty object to servers that reject missing shutdown and exit parameters. */
    val requiresShutdownParams: Boolean = false,
    /** Enable clangd-specific capabilities and extension notifications. */
    val clangdExtensions: Boolean = false,
)

/**
 * Callback for diagnostics from LSP server.
 */
public typealias DiagnosticsListener = (uri: String, diagnostics: List<LanguageDiagnostic>) -> Unit

/**
 * Wrapper around an LSP client that provides JetaProg-compatible providers.
 *
 * This class manages the lifecycle of an LSP server and exposes its features
 * as JetaProg language service providers.
 */
public class LspLanguageServer(
    public val config: LspServerConfig,
    private val client: LspClient,
) : Disposable {
    internal val instanceId = UUID.randomUUID().toString()

    internal suspend fun libraryContent(document: LibraryDocument): String? = client.javaLibraryContent(document.uri)

    internal suspend fun notifyExtension(
        method: String,
        params: JsonObject,
    ) {
        client.notifyExtension(method, params)
    }

    internal suspend fun updateSettings(settings: JsonObject) {
        client.updateSettings(settings)
    }

    internal fun hierarchyProvider(calls: Boolean): HierarchyProvider? {
        val features = client.serverCapabilities ?: return null
        val supported = if (calls) features.callHierarchyProvider else features.typeHierarchyProvider
        return client.takeIf { isRunning && supported == true }
    }

    internal val timeouts get() = client.requestTimeouts

    internal val capabilities get() = client.serverCapabilities

    internal val supportsImplementation: Boolean get() = client.serverCapabilities?.implementationProvider == true

    internal val supportsRename: Boolean get() = client.serverCapabilities?.renameProvider == true

    internal val supportsInlayHints: Boolean get() = client.serverCapabilities?.inlayHintProvider == true

    /** Whether the running server advertises full semantic tokens. */
    public val supportsSemanticTokens: Boolean
        get() = client.serverCapabilities?.semanticTokensProvider != null

    /**
     * Full-document semantic tokens plus the server's token type legend.
     * Preserve an empty stream for snapshot queries. The editor uses null to fall back to local highlighting.
     */
    public suspend fun semanticTokensFull(uri: String): Pair<List<Int>, List<String>>? {
        val options = client.serverCapabilities?.semanticTokensProvider ?: return null
        if (!isRunning || !allowedForQuery(uri)) return null
        val tokens =
            try {
                client.semanticTokensFull(
                    su.kidoz.jetaprog.lsp.protocol.SemanticTokensParams(
                        su.kidoz.jetaprog.lsp.protocol
                            .TextDocumentIdentifier(uri),
                    ),
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return null
        if (tokens.data.isEmpty() && coroutineContext[DocumentQuery] == null) return null
        return tokens.data to options.legend.tokenTypes
    }

    /** Inline type and parameter hints for [uri] over [range] when supported and running. */
    public suspend fun inlayHints(
        uri: String,
        range: LspRange,
    ): List<LspInlayHint> {
        if (!isRunning || !supportsInlayHints || !allowedForQuery(uri)) return emptyList()
        return client.inlayHint(InlayHintParams(TextDocumentIdentifier(uri), range)).orEmpty()
    }

    /** clangd `textDocument/switchSourceHeader`, or null when unavailable or no counterpart exists. */
    public suspend fun switchSourceHeader(uri: String): String? {
        if (!isRunning || !config.clangdExtensions) return null
        return try {
            client.switchSourceHeader(uri)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    internal fun onProjectReady(listener: () -> Unit) {
        client.onProjectReady(listener)
    }

    public fun onInactiveRegions(listener: (uri: String, ranges: List<LspRange>) -> Unit) {
        client.onInactiveRegions { params -> listener(params.textDocument.uri, params.regions) }
    }

    public fun onFileStatus(listener: (uri: String, state: String) -> Unit) {
        client.onFileStatus { params -> listener(params.uri, params.state) }
    }

    internal fun onDisconnect(callback: () -> Unit) = client.onDisconnect(callback)

    internal fun versionOf(uri: String): Int? = documents[uri]?.version

    // Identity distinguishes a close/reopen even when the version restarts at one.
    internal class SentDocument(
        val version: Int,
        val content: String,
    )

    private val documents = mutableMapOf<String, SentDocument>()

    internal fun sentDocument(uri: String): SentDocument? = documents[uri]

    private suspend fun allowedForQuery(uri: String): Boolean =
        coroutineContext[DocumentQuery]?.allows(this, uri) ?: true

    internal suspend fun diagnosticsFor(
        uri: String,
        version: Int,
    ): DocumentDiagnosticReport {
        val report = client.currentDiagnostics(uri, version)
        return DocumentDiagnosticReport(config.name, version, client.supportsDiagnosticPull, report?.diagnostics)
    }

    private val documentDiagnostics = ConcurrentHashMap<String, PublishDiagnosticsParams>()
    private var diagnosticsListener: DiagnosticsListener? = null

    /**
     * Whether the server is running and initialized.
     */
    public val isRunning: Boolean
        get() = client.isInitialized

    /**
     * Set callback for diagnostics notifications.
     */
    public fun onDiagnostics(listener: DiagnosticsListener) {
        diagnosticsListener = listener
        client.onDiagnostics { params ->
            // Store raw LSP diagnostics for code action context
            documentDiagnostics[params.uri] = params
            val diagnostics = params.diagnostics.map { it.toLanguageDiagnostic() }
            diagnosticsListener?.invoke(params.uri, diagnostics)
        }
    }

    /** Handles workspace edits requested by the language server. */
    public fun onWorkspaceEdit(callback: WorkspaceEditCallback) {
        client.onWorkspaceEdit(callback)
    }

    /**
     * Get stored diagnostics for a document.
     */
    public fun getDiagnostics(uri: String): List<LanguageDiagnostic> =
        documentDiagnostics[uri]?.diagnostics?.map { it.toLanguageDiagnostic() } ?: emptyList()

    /** Include only the current server revision in snapshot code action requests. */
    private suspend fun getDiagnosticsInRange(
        uri: String,
        range: su.kidoz.jetaprog.common.text.TextRange,
        version: Int?,
    ): List<LspDiagnostic> {
        val report = if (version == null) documentDiagnostics[uri] else client.cachedDiagnostics(uri, version)
        return report?.diagnostics.orEmpty().filter { diag ->
            val diagRange = diag.range.toTextRange()
            // Check if ranges overlap
            diagRange.start.line <= range.end.line &&
                diagRange.end.line >= range.start.line
        }
    }

    // ========================================================================
    // Document Synchronization
    // ========================================================================

    /**
     * Notify server that a document was opened.
     */
    public suspend fun openDocument(
        uri: String,
        languageId: String,
        content: String,
    ) {
        val version = 1

        client.didOpen(
            DidOpenTextDocumentParams(
                textDocument =
                    TextDocumentItem(
                        uri = uri,
                        languageId = config.languageIdOverrides[uri.substringAfterLast('.').lowercase()] ?: languageId,
                        version = version,
                        text = content,
                    ),
            ),
        )
        documents[uri] = SentDocument(version, content)
    }

    /**
     * Notify server that a document was changed.
     */
    public suspend fun changeDocument(
        uri: String,
        content: String,
    ) {
        val sent = documents[uri]
        val version = (sent?.version ?: 0) + 1
        val previous = sent?.content

        // Servers that negotiated incremental sync get the edited span only; the whole
        // document was sent on every keystroke before, which large files made costly.
        val incremental =
            previous != null && client.serverCapabilities?.textDocumentSync?.change == TEXT_DOCUMENT_SYNC_INCREMENTAL
        val change =
            if (incremental) {
                IncrementalTextChange.between(previous, content)
            } else {
                TextDocumentContentChangeEvent(text = content)
            }

        client.didChange(
            DidChangeTextDocumentParams(
                textDocument =
                    VersionedTextDocumentIdentifier(
                        uri = uri,
                        version = version,
                    ),
                contentChanges = listOf(change),
            ),
        )
        documents[uri] = SentDocument(version, content)
    }

    /**
     * Notify server that a document was saved.
     */
    public suspend fun saveDocument(
        uri: String,
        content: String? = null,
    ) {
        client.didSave(
            DidSaveTextDocumentParams(
                textDocument = TextDocumentIdentifier(uri = uri),
                text = content,
            ),
        )
    }

    /**
     * Notify server that a document was closed.
     */
    public suspend fun closeDocument(uri: String) {
        documents.remove(uri)
        documentDiagnostics.remove(uri)
        client.didClose(
            DidCloseTextDocumentParams(
                textDocument = TextDocumentIdentifier(uri = uri),
            ),
        )
    }

    // ========================================================================
    // Provider Factories
    // ========================================================================

    /**
     * Create a completion provider backed by this LSP server.
     */
    public fun createCompletionProvider(): CompletionProvider =
        CompletionProvider { document, position, context ->
            if (!allowedForQuery(document.uri.value)) return@CompletionProvider null
            val params =
                CompletionParams(
                    textDocument = TextDocumentIdentifier(document.uri.value),
                    position = position.toLspPosition(),
                    context =
                        CompletionContext(
                            triggerKind =
                                when (context.triggerKind) {
                                    CompletionTriggerKind.Invoked -> 1
                                    CompletionTriggerKind.TriggerCharacter -> 2
                                    CompletionTriggerKind.TriggerForIncompleteCompletions -> 3
                                },
                            triggerCharacter = context.triggerCharacter?.toString(),
                        ),
                )

            // Items carry a resolve handle only when the server offers to complete them lazily.
            val resolvable = client.serverCapabilities?.completionProvider?.resolveProvider == true
            val result = client.completion(params) ?: return@CompletionProvider CompletionList(emptyList(), false)
            val items =
                if (coroutineContext[DocumentQuery] != null) {
                    result.copy(items = result.items.filter { it.command == null })
                } else {
                    result
                }
            items.toCompletionList(providerId = config.name.takeIf { resolvable })
        }

    /**
     * Fills in the parts of [item] the server left for `completionItem/resolve`, or
     * returns null when the item did not come from this server or it has nothing to add.
     */
    public suspend fun resolveCompletion(item: CompletionItem): CompletionItem? {
        if (!isRunning || item.providerId != config.name) return null
        val lspItem = item.toLspCompletionItem() ?: return null
        val resolved = client.resolveCompletionItem(lspItem) ?: return null
        if (coroutineContext[DocumentQuery] != null && (resolved.command != null || resolved.label != item.label)) {
            return null
        }
        return item.resolvedWith(resolved.toCompletionItem())
    }

    /**
     * Create a hover provider backed by this LSP server.
     */
    public fun createHoverProvider(): HoverProvider =
        HoverProvider { document, position ->
            if (!allowedForQuery(document.uri.value)) return@HoverProvider null
            val params =
                TextDocumentPositionParams(
                    textDocument = TextDocumentIdentifier(document.uri.value),
                    position = position.toLspPosition(),
                )

            client.hover(params)?.toHover()
        }

    /**
     * Create a signature help provider backed by this LSP server.
     */
    public fun createSignatureHelpProvider(): SignatureHelpProvider =
        SignatureHelpProvider { document, position, context ->
            if (!allowedForQuery(document.uri.value)) return@SignatureHelpProvider null
            val params =
                SignatureHelpParams(
                    textDocument = TextDocumentIdentifier(document.uri.value),
                    position = position.toLspPosition(),
                    context =
                        su.kidoz.jetaprog.lsp.protocol.SignatureHelpContext(
                            triggerKind =
                                when (context.triggerKind) {
                                    SignatureHelpTriggerKind.Invoked -> 1
                                    SignatureHelpTriggerKind.TriggerCharacter -> 2
                                    SignatureHelpTriggerKind.ContentChange -> 3
                                },
                            triggerCharacter = context.triggerCharacter?.toString(),
                            isRetrigger = context.isRetrigger,
                        ),
                )

            client.signatureHelp(params)?.toSignatureHelp()
        }

    /**
     * Create a definition provider backed by this LSP server.
     */
    public fun createDefinitionProvider(): DefinitionProvider =
        DefinitionProvider { document, position ->
            definitions(document.uri.value, position)
        }

    internal suspend fun definitions(
        uri: String,
        position: TextPosition,
    ): List<Location> {
        val params = TextDocumentPositionParams(TextDocumentIdentifier(uri), position.toLspPosition())
        return client.definition(params).orEmpty().mapNotNull { location ->
            when {
                config.languageId == "csharp" && isRoslynLibrary(location.uri) -> {
                    val document = LibraryDocument(instanceId, location.uri, config.languageId)
                    location.toLocation().copy(library = document)
                }

                location.uri.startsWith("file://") -> {
                    location.toLocation()
                }

                config.languageId == "java" && location.uri.startsWith("jdt://contents/") -> {
                    location.toLocation().copy(library = LibraryDocument(instanceId, location.uri))
                }

                else -> {
                    null
                }
            }
        }
    }

    /** Characters the server asked to have completion triggered on, from its capabilities. */
    public val completionTriggerCharacters: Set<Char>
        get() =
            client.serverCapabilities
                ?.completionProvider
                ?.triggerCharacters
                .toCharacterSet()

    /** Characters that should request or refresh signature help, from the server's capabilities. */
    public val signatureHelpTriggerCharacters: Set<Char>
        get() {
            val options = client.serverCapabilities?.signatureHelpProvider ?: return emptySet()
            return options.triggerCharacters.toCharacterSet() + options.retriggerCharacters.toCharacterSet()
        }

    // Trigger characters are specified as strings; only single characters can be typed.
    private fun List<String>?.toCharacterSet(): Set<Char> = orEmpty().mapNotNullTo(mutableSetOf()) { it.singleOrNull() }

    /** Check whether the caret is on a symbol the running server can rename. */
    public suspend fun prepareRename(
        uri: String,
        position: TextPosition,
    ): LspRange? = client.prepareRename(positionParams(uri, position))

    /** Gather declarations and references for a rename preview. */
    public suspend fun renameLocations(
        uri: String,
        position: TextPosition,
    ): List<LspLocation> =
        client
            .references(
                ReferenceParams(TextDocumentIdentifier(uri), position.toLspPosition(), ReferenceContext(true)),
            ).orEmpty()

    /** Ask the server for edits using the final name, including any binding corrections. */
    public suspend fun rename(
        uri: String,
        position: TextPosition,
        newName: String,
    ): LspWorkspaceEdit? = client.rename(RenameParams(TextDocumentIdentifier(uri), position.toLspPosition(), newName))

    /** Where the type of the symbol at [position] is declared, per the server; empty when unknown. */
    public suspend fun typeDefinitionLocations(
        uri: String,
        position: TextPosition,
    ): List<LspLocation> {
        if (!isRunning || !allowedForQuery(uri)) return emptyList()
        return client.typeDefinition(positionParams(uri, position)).orEmpty()
    }

    /** Implementations of the symbol at [position], per the server; empty when unknown. */
    public suspend fun implementationLocations(
        uri: String,
        position: TextPosition,
    ): List<LspLocation> {
        if (!isRunning) return emptyList()
        return client.implementation(positionParams(uri, position)).orEmpty()
    }

    /** Usages of the symbol at [position] within the document at [uri], per the server; empty when unknown. */
    public suspend fun documentHighlights(
        uri: String,
        position: TextPosition,
    ): List<LspDocumentHighlight> {
        if (!isRunning || !allowedForQuery(uri)) return emptyList()
        return client.documentHighlight(positionParams(uri, position)).orEmpty()
    }

    private fun positionParams(
        uri: String,
        position: TextPosition,
    ) = TextDocumentPositionParams(textDocument = TextDocumentIdentifier(uri), position = position.toLspPosition())

    /** Structure of the open document at [uri] as the server sees it; empty when it has none. */
    public suspend fun documentSymbols(uri: String): List<LspDocumentSymbol> {
        if (!isRunning || !allowedForQuery(uri)) return emptyList()
        return client.documentSymbols(DocumentSymbolParams(TextDocumentIdentifier(uri))) ?: emptyList()
    }

    /** Workspace-wide symbols matching [query]; empty until the server is initialized. */
    public suspend fun workspaceSymbols(query: String): List<LspSymbolInformation> {
        if (!isRunning) return emptyList()
        return client.workspaceSymbols(WorkspaceSymbolParams(query)) ?: emptyList()
    }

    /**
     * Create a references provider backed by this LSP server.
     */
    public fun createReferencesProvider(): ReferencesProvider =
        ReferencesProvider { document, position, includeDeclaration ->
            val params =
                ReferenceParams(
                    textDocument = TextDocumentIdentifier(document.uri.value),
                    position = position.toLspPosition(),
                    context = ReferenceContext(includeDeclaration = includeDeclaration),
                )

            client.references(params)?.map { it.toLocation() } ?: emptyList()
        }

    /**
     * Create a formatting provider backed by this LSP server.
     */
    public fun createFormattingProvider(): FormattingProvider =
        FormattingProvider { document, options ->
            if (!allowedForQuery(document.uri.value)) return@FormattingProvider emptyList()
            val params =
                DocumentFormattingParams(
                    textDocument = TextDocumentIdentifier(document.uri.value),
                    options =
                        LspFormattingOptions(
                            tabSize = options.tabSize,
                            insertSpaces = options.insertSpaces,
                            trimTrailingWhitespace = options.trimTrailingWhitespace,
                            insertFinalNewline = options.insertFinalNewline,
                        ),
                )

            client.formatting(params)?.map { it.toTextEdit() } ?: emptyList()
        }

    /**
     * Create a code action provider backed by this LSP server.
     */
    public fun createCodeActionProvider(): CodeActionProvider =
        CodeActionProvider { document, range, context ->
            if (!allowedForQuery(document.uri.value)) return@CodeActionProvider emptyList()
            val snapshot = coroutineContext[DocumentQuery]
            val version = snapshot?.servers?.get(this)?.version
            val diagnosticsInRange = getDiagnosticsInRange(document.uri.value, range, version)
            val requestedOnly =
                context.only?.map { kind ->
                    when (kind) {
                        CodeActionKind.ExtractMethod -> {
                            "refactor.extract.function"
                        }

                        CodeActionKind.ExtractVariable -> {
                            "refactor.extract.variable"
                        }

                        CodeActionKind.InlineVariable -> {
                            "refactor.inline.variable"
                        }

                        CodeActionKind.ChangeSignature -> {
                            "refactor.changeSignature"
                        }

                        CodeActionKind.ExtractInterface -> {
                            "refactor.extractInterface"
                        }

                        CodeActionKind.MoveSymbol -> {
                            "refactor.moveSymbol"
                        }

                        CodeActionKind.IntroduceParameter -> {
                            "refactor.introduceParameter"
                        }

                        CodeActionKind.SafeDelete -> {
                            "refactor.safeDelete"
                        }

                        CodeActionKind.QuickFix -> {
                            "quickfix"
                        }

                        CodeActionKind.Refactor -> {
                            "refactor"
                        }

                        CodeActionKind.RefactorExtract -> {
                            "refactor.extract"
                        }

                        CodeActionKind.RefactorInline -> {
                            "refactor.inline"
                        }

                        CodeActionKind.RefactorRewrite -> {
                            "refactor.rewrite"
                        }

                        CodeActionKind.Source -> {
                            "source"
                        }

                        CodeActionKind.SourceOrganizeImports -> {
                            "source.organizeImports"
                        }

                        CodeActionKind.SourceFixAll -> {
                            "source.fixAll"
                        }
                    }
                }

            val params =
                CodeActionParams(
                    textDocument = TextDocumentIdentifier(document.uri.value),
                    range = range.toLspRange(),
                    context =
                        CodeActionContext(
                            diagnostics = diagnosticsInRange,
                            only = requestedOnly,
                        ),
                )

            client
                .codeActions(params)
                .orEmpty()
                .filter { action ->
                    action.disabled == null &&
                        action.command?.command?.startsWith("roslyn.client.") != true
                }.map { action ->
                    val converted = action.toCodeAction()
                    if (snapshot != null && action.command != null) {
                        // A command and edit form one action. Never offer just the edit for review.
                        converted.copy(edit = null)
                    } else if (action.edit == null && action.data != null && action.command == null) {
                        converted.copy(
                            kind =
                                if (action.data.toString().contains("OrganizeImports")) {
                                    CodeActionKind.SourceOrganizeImports
                                } else {
                                    converted.kind
                                },
                            resolveEdit = {
                                val resolved = client.resolveCodeAction(action)
                                resolved
                                    ?.takeIf {
                                        it.disabled == null && (
                                            snapshot == null ||
                                                (
                                                    it.command == null && it.title == action.title &&
                                                        it.kind == action.kind
                                                )
                                        )
                                    }?.edit
                                    ?.toWorkspaceEdit()
                            },
                        )
                    } else {
                        converted
                    }
                }
        }

    override fun dispose() {
        // Client lifecycle is managed by LanguageServerManager
    }
}

/**
 * Manager for LSP language servers.
 *
 * This class handles the lifecycle of multiple LSP servers and provides
 * a centralized interface for starting, stopping, and querying servers.
 */
public expect class LanguageServerManager() {
    /**
     * Start an LSP server with the given configuration.
     */
    public suspend fun startServer(
        config: LspServerConfig,
        clientConfig: LspClientConfig,
    ): LspLanguageServer

    /**
     * Stop and remove a server.
     */
    public suspend fun stopServer(name: String)

    /**
     * Get a running server by name.
     */
    public fun getServer(name: String): LspLanguageServer?

    /**
     * Get all running servers.
     */
    public fun getAllServers(): List<LspLanguageServer>

    /**
     * Stop all servers.
     */
    public suspend fun stopAll()
}

/** `TextDocumentSyncKind.Incremental`: the server accepts range-based change events. */
private const val TEXT_DOCUMENT_SYNC_INCREMENTAL = 2
