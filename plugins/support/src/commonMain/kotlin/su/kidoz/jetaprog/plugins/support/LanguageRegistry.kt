package su.kidoz.jetaprog.plugins.support

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.document.LibraryDocument
import su.kidoz.jetaprog.lsp.client.LspClientConfig
import su.kidoz.jetaprog.lsp.protocol.HierarchyProvider
import su.kidoz.jetaprog.lsp.protocol.LspDiagnostic
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbol
import su.kidoz.jetaprog.lsp.protocol.LspInlayHint
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspSymbolInformation
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensLegend
import su.kidoz.jetaprog.lsp.protocol.ServerCapabilities
import su.kidoz.jetaprog.lsp.protocol.WorkspaceFolder
import su.kidoz.jetaprog.plugins.api.language.CompletionItem
import su.kidoz.jetaprog.plugins.api.language.CompletionList
import su.kidoz.jetaprog.plugins.api.language.DocumentSelector
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.CodeActionProvider
import su.kidoz.jetaprog.plugins.api.services.CompletionContext
import su.kidoz.jetaprog.plugins.api.services.CompletionProvider
import su.kidoz.jetaprog.plugins.api.services.DefinitionProvider
import su.kidoz.jetaprog.plugins.api.services.FormattingOptions
import su.kidoz.jetaprog.plugins.api.services.FormattingProvider
import su.kidoz.jetaprog.plugins.api.services.HoverProvider
import su.kidoz.jetaprog.plugins.api.services.InlayHintProvider
import su.kidoz.jetaprog.plugins.api.services.LanguageDiagnostic
import su.kidoz.jetaprog.plugins.api.services.ReferencesProvider
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpContext
import su.kidoz.jetaprog.plugins.api.services.SignatureHelpProvider
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.api.services.TextEdit
import su.kidoz.jetaprog.plugins.support.formatters.FormatterRegistry
import su.kidoz.jetaprog.settings.SettingsService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Central registry for language features.
 */

private val logger = KotlinLogging.logger {}

/** Passive snapshot of one registered server. No launch settings or process arguments. */
public data class LanguageServerStatus(
    val name: String,
    val languages: List<String>,
    val running: Boolean,
    val capabilities: ServerCapabilities?,
    val synchronizedWithEditor: Boolean?,
)

/** A missing report means the server could not establish diagnostics for [version]. */
public data class DocumentDiagnosticReport(
    val server: String,
    val version: Int,
    val pulled: Boolean,
    val diagnostics: List<LspDiagnostic>?,
)

public class LanguageRegistry(
    private val serverManager: LanguageServerManager,
    private val settingsService: SettingsService,
    private val recoveryScope: CoroutineScope? = null,
    private val trusted: () -> Boolean = { false },
) {
    /** Formatters are scoped to this editor session. */
    public val formatters: FormatterRegistry = FormatterRegistry()

    private val registrations = ServerRegistrations(serverManager)
    private val sync = Mutex()
    private var cache = DocumentAnswers()
    private val contents = mutableMapOf<String, String>()
    private val languages = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Open file URIs and their detected language IDs. Edits do not change this flow. */
    public val openDocuments: StateFlow<Map<String, String>> = languages.asStateFlow()

    private val providers = ConcurrentHashMap<String, HybridLanguageProvider>()
    private val lspServers = ConcurrentHashMap<String, LspLanguageServer>()
    private val owners = ConcurrentHashMap<String, Map<String, String>>()

    private fun LspServerConfig.accepts(uri: String): Boolean =
        documentScope == null || languageIds.any { owners[it]?.get(uri) == documentScope }

    /** Transfer open buffers between project servers, preserving the latest unsaved text. */
    public suspend fun routeDocuments(
        languageId: String,
        assignments: Map<String, String>,
    ) {
        sync.withLock {
            cache = DocumentAnswers()
            val previous = owners.put(languageId, assignments.toMap()).orEmpty()
            for ((uri, language) in languages.value) {
                if (uri !in contents) continue
                if (language != languageId || previous[uri] == assignments[uri]) continue
                for (server in lspServers.values) {
                    val scope = server.config.documentScope ?: continue
                    if (languageId !in server.config.languageIds) continue
                    if (scope == previous[uri]) {
                        server.closeDocument(uri)
                        diagnosticsListeners.forEach { it(server.config.name, uri, emptyList()) }
                    }
                    if (scope == assignments[uri]) server.openDocument(uri, languageId, contents.getValue(uri))
                }
            }
        }
    }

    private fun libraryOwner(document: LibraryDocument): LspLanguageServer? =
        lspServers.values.firstOrNull {
            it.instanceId == document.owner && it.config.languageId == document.languageId && it.isRunning
        }

    /** Fetch a library snapshot only from the server that resolved its definition. */
    public suspend fun libraryContent(document: LibraryDocument): String? {
        if (document.owner == "ilspy") {
            if (document.languageId != "csharp") return null
            return readCSharpLibrary(document)
        }
        val owner = libraryOwner(document) ?: return null
        val text = if (document.languageId == "csharp") readCSharpLibrary(document) else owner.libraryContent(document)
        return text?.takeIf { libraryOwner(document) === owner }
    }

    // Virtual tabs keep their originating plugin alive. They are never project documents.
    private val libraries = ConcurrentHashMap<String, LibraryDocument>()

    public fun ownsLibrary(
        tabUri: String,
        scope: String?,
    ): Boolean {
        val document = libraries[tabUri] ?: return false
        return scope != null && libraryOwner(document)?.config?.documentScope == scope
    }

    public suspend fun openLibrary(
        document: LibraryDocument,
        text: String,
    ) {
        if (document.languageId != "csharp" || !isRoslynLibrary(document.uri)) return
        sync.withLock {
            val owner = libraryOwner(document) ?: return
            val key = document.tabUri.value
            if (key in libraries.keys) return
            owner.openDocument(document.uri, document.languageId, text)
            libraries[key] = document
            languages.value = languages.value + (key to document.languageId)
        }
    }

    public suspend fun closeLibrary(document: LibraryDocument) {
        sync.withLock {
            val key = document.tabUri.value
            if (libraries.remove(key) == null) return
            languages.value = languages.value - key
            libraryOwner(document)?.closeDocument(document.uri)
        }
    }

    /** Resolve inside a library without routing the virtual URI as a workspace file. */
    public suspend fun libraryDefinitions(
        document: LibraryDocument,
        position: TextPosition,
    ): List<Location> {
        val owner = libraryOwner(document) ?: return emptyList()
        return owner.definitions(document.uri, position).takeIf { libraryOwner(document) === owner }.orEmpty()
    }

    private val serverSettings = ConcurrentHashMap<String, JsonObject>()

    /** Advertise settings support even when interpreter discovery is still in progress. */
    public fun expectSettings(name: String) {
        serverSettings.putIfAbsent(name, JsonObject(emptyMap()))
    }

    /** Retain settings across lazy activation and notify an already running server. */
    public suspend fun configureServer(
        name: String,
        settings: Map<String, Any?>,
    ) {
        val json = settings.toJsonObject()
        sync.withLock {
            if (serverSettings.put(name, json) != json) {
                cache = DocumentAnswers()
                lspServers[name]?.updateSettings(json)
            }
        }
    }

    private val _inactiveRegions =
        MutableStateFlow<Map<String, List<su.kidoz.jetaprog.lsp.protocol.LspRange>>>(emptyMap())

    /** Preprocessor-inactive ranges reported by running language servers, keyed by file URI. */
    public val inactiveRegions: StateFlow<Map<String, List<su.kidoz.jetaprog.lsp.protocol.LspRange>>> =
        _inactiveRegions.asStateFlow()

    private val _fileStatuses = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Non-idle per-file language-server activity reported by clangd, keyed by file URI. */
    public val fileStatuses: StateFlow<Map<String, String>> = _fileStatuses.asStateFlow()

    private val diagnosticsListeners = CopyOnWriteArrayList<SourcedDiagnosticsListener>()
    private val projectReadyListeners = CopyOnWriteArrayList<(String) -> Unit>()

    public fun onProjectReady(listener: (String) -> Unit): Disposable {
        projectReadyListeners.add(listener)
        return Disposable { projectReadyListeners.remove(listener) }
    }

    private val workspaceEditListeners = CopyOnWriteArrayList<WorkspaceEditListener>()
    private val documentSyncListeners = CopyOnWriteArrayList<DocumentSyncListener>()

    /**
     * Subscribes [listener] to the document lifecycle the editor reports. Embedded
     * servers use this to answer from the live buffer instead of the file on disk.
     */
    public fun addDocumentSyncListener(listener: DocumentSyncListener): Disposable {
        documentSyncListeners.add(listener)
        return Disposable { documentSyncListeners.remove(listener) }
    }

    /** Subscribe a newly activated server and deliver the latest text of its open documents. */
    public suspend fun attachDocumentSyncListener(
        languageId: String,
        listener: DocumentSyncListener,
    ): Disposable =
        sync.withLock {
            for ((uri, language) in languages.value) {
                if (uri !in contents) continue
                if (language == languageId) listener.documentOpened(uri, language, contents.getValue(uri))
            }
            addDocumentSyncListener(listener)
        }

    private suspend fun List<DocumentSyncListener>.forEachSyncListener(action: suspend (DocumentSyncListener) -> Unit) {
        forEach { listener ->
            try {
                action(listener)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.warn(e) { "Document sync listener failed: ${e.message}" }
            }
        }
    }

    /**
     * Get or create a hybrid provider for a language.
     */
    private fun getOrCreateProvider(languageId: String): HybridLanguageProvider =
        providers.computeIfAbsent(languageId) {
            HybridLanguageProvider(
                HybridProviderConfig(
                    languageId = languageId,
                    priority = ProviderPriority.InProcessFirst,
                ),
                settingsService,
            )
        }

    // ========================================================================
    // In-Process Provider Registration
    // ========================================================================

    /**
     * Register an in-process completion provider.
     */
    public fun registerCompletionProvider(
        languageId: String,
        provider: CompletionProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
        triggerCharacters: Set<Char> = emptySet(),
    ): Disposable =
        getOrCreateProvider(languageId).registerCompletionProvider(provider, priority, selector, triggerCharacters)

    /**
     * Register an in-process hover provider.
     */
    public fun registerHoverProvider(
        languageId: String,
        provider: HoverProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable = getOrCreateProvider(languageId).registerHoverProvider(provider, priority, selector)

    /**
     * Register an in-process signature help provider.
     */
    public fun registerSignatureHelpProvider(
        languageId: String,
        provider: SignatureHelpProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
        triggerCharacters: Set<Char> = emptySet(),
    ): Disposable =
        getOrCreateProvider(languageId).registerSignatureHelpProvider(provider, priority, selector, triggerCharacters)

    /**
     * Typed characters that should start completion for [languageId]: what the plugins
     * registered plus what the running language servers advertise.
     */
    public fun completionTriggerCharacters(languageId: String): Set<Char> =
        providers[languageId]?.completionTriggerCharacters().orEmpty() +
            lspServers.values.filter { languageId in it.config.languageIds }.flatMap { it.completionTriggerCharacters }

    /** Typed characters that should request or refresh signature help for [languageId]. */
    public fun signatureHelpTriggerCharacters(languageId: String): Set<Char> =
        providers[languageId]?.signatureHelpTriggerCharacters().orEmpty() +
            lspServers.values
                .filter {
                    languageId in it.config.languageIds
                }.flatMap { it.signatureHelpTriggerCharacters }

    /**
     * Register an in-process definition provider.
     */
    public fun registerDefinitionProvider(
        languageId: String,
        provider: DefinitionProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable = getOrCreateProvider(languageId).registerDefinitionProvider(provider, priority, selector)

    /**
     * Register an in-process references provider.
     */
    public fun registerReferencesProvider(
        languageId: String,
        provider: ReferencesProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable = getOrCreateProvider(languageId).registerReferencesProvider(provider, priority, selector)

    /**
     * Register an in-process formatting provider.
     */
    public fun registerFormattingProvider(
        languageId: String,
        provider: FormattingProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable = getOrCreateProvider(languageId).registerFormattingProvider(provider, priority, selector)

    /**
     * Register an in-process code action provider.
     */
    public fun registerCodeActionProvider(
        languageId: String,
        provider: CodeActionProvider,
        priority: Int = 0,
        selector: DocumentSelector? = null,
    ): Disposable = getOrCreateProvider(languageId).registerCodeActionProvider(provider, priority, selector)

    // ========================================================================
    // LSP Server Registration
    // ========================================================================

    /**
     * Register and start an LSP language server.
     *
     * The server's features are automatically registered as LSP-backed providers.
     */
    public suspend fun registerLspServer(
        config: LspServerConfig,
        rootUri: String,
        workspaceFolders: List<String> = emptyList(),
    ): Disposable = registrations.register(config) { attachServer(config, rootUri, workspaceFolders) }

    /** Inspect process state and initialization failures without activating providers. */
    public fun serverHealth(
        language: String? = null,
        uri: String? = null,
    ): List<LanguageServerHealth> =
        registrations.health(lspServers) {
            (language == null || language in it.languageIds) && (uri == null || it.accepts(uri))
        }

    /** Reattach the same configured server and replay the latest open documents. */
    public suspend fun restartServer(
        id: String,
        allowed: () -> Boolean,
    ): String = registrations.restart(id, allowed)

    private suspend fun attachServer(
        config: LspServerConfig,
        rootUri: String,
        workspaceFolders: List<String>,
    ): Disposable {
        val clientConfig =
            LspClientConfig(
                serverName = config.name,
                pullDiagnostics = config.pullDiagnostics,
                settings = serverSettings[config.name] ?: config.settings?.toJsonObject(),
                rootUri = rootUri,
                workspaceFolders =
                    workspaceFolders.map { path ->
                        WorkspaceFolder(
                            uri = fileUri(path),
                            name = path.substringAfterLast('/'),
                        )
                    },
                initializationOptions = config.initializationOptions?.takeIf { it.isNotEmpty() }?.toJsonObject(),
                clangdExtensions = config.clangdExtensions,
            )

        val server = serverManager.startServer(config, clientConfig)

        val disposables = mutableListOf<Disposable>()

        val accepts: ((String) -> Boolean)? = config.documentScope?.let { { uri -> config.accepts(uri) } }
        // Register LSP-backed providers for every language the server covers.
        for (languageId in config.languageIds) {
            val hybridProvider = getOrCreateProvider(languageId)

            // Register providers with negative priority (fallback to in-process)
            disposables.add(
                hybridProvider.registerLspCompletionProvider(
                    server.createCompletionProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
            disposables.add(
                hybridProvider.registerLspHoverProvider(
                    server.createHoverProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
            disposables.add(
                hybridProvider.registerLspSignatureHelpProvider(
                    server.createSignatureHelpProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
            disposables.add(
                hybridProvider.registerLspDefinitionProvider(
                    server.createDefinitionProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
            disposables.add(
                hybridProvider.registerLspReferencesProvider(
                    server.createReferencesProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
            disposables.add(
                hybridProvider.registerLspFormattingProvider(
                    server.createFormattingProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
            disposables.add(
                hybridProvider.registerLspCodeActionProvider(
                    server.createCodeActionProvider(),
                    priority = -10,
                    accepts = accepts,
                ),
            )
        }

        // Forward diagnostics, tagged with the server name so diagnostics from multiple
        // servers covering the same language never overwrite each other.
        val reported = ConcurrentHashMap.newKeySet<String>()
        server.onDiagnostics { uri, diagnostics ->
            if (lspServers[config.name] === server && config.accepts(uri) &&
                (config.documentScope == null || uri in languages.value)
            ) {
                if (diagnostics.isEmpty()) reported.remove(uri) else reported.add(uri)
                diagnosticsListeners.forEach { it.invoke(config.name, uri, diagnostics) }
            }
        }
        val extensionUris = ConcurrentHashMap.newKeySet<String>()
        server.onInactiveRegions { uri, ranges ->
            if (lspServers[config.name] === server && config.accepts(uri)) {
                extensionUris.add(uri)
                _inactiveRegions.update { current ->
                    if (ranges.isEmpty()) current - uri else current + (uri to ranges)
                }
            }
        }
        server.onFileStatus { uri, state ->
            if (lspServers[config.name] === server && config.accepts(uri)) {
                extensionUris.add(uri)
                val idle = state.isBlank() || state.equals("idle", ignoreCase = true)
                _fileStatuses.update { current -> if (idle) current - uri else current + (uri to state) }
            }
        }
        server.onProjectReady {
            if (lspServers[config.name] === server) projectReadyListeners.forEach { it(config.languageId) }
        }
        server.onWorkspaceEdit { label, edit ->
            workspaceEditListeners.anyApplied { listener -> listener(label, edit) }
        }

        val registration =
            Disposable {
                lspServers.remove(config.name, server)
                disposables.forEach { it.dispose() }
                reported.forEach { uri -> diagnosticsListeners.forEach { it(config.name, uri, emptyList()) } }
                _inactiveRegions.update { current -> current - extensionUris }
                _fileStatuses.update { current -> current - extensionUris }
            }
        try {
            // Serialize attachment with open/change/close. Edits made while the server
            // was starting are included in didOpen, not sent ahead of it.
            sync.withLock {
                lspServers[config.name] = server
                serverSettings[config.name]?.takeIf { it != clientConfig.settings }?.let { server.updateSettings(it) }
                for ((uri, language) in languages.value) {
                    if (uri !in contents) continue
                    if (language in config.languageIds &&
                        config.accepts(uri)
                    ) {
                        server.openDocument(uri, language, contents.getValue(uri))
                    }
                }
            }
        } catch (failure: Exception) {
            registration.dispose()
            withContext(NonCancellable) { serverManager.stopServer(config.name) }
            throw failure
        }
        recoveryScope?.let { scope ->
            server.onDisconnect {
                scope.launch {
                    delay(500)
                    try {
                        registrations.recover(server) {
                            isActive && trusted() &&
                                languages.value.any { (uri, language) ->
                                    language in config.languageIds && config.accepts(uri)
                                }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        logger.warn { "Language server recovery stopped (${failure.javaClass.simpleName})" }
                    }
                }
            }
        }
        return registration
    }

    /** Forward an extension notification only to the named server in this workspace. */
    public suspend fun notifyExtension(
        name: String,
        method: String,
        params: JsonObject,
    ) {
        checkNotNull(lspServers[name]).notifyExtension(method, params)
    }

    /**
     * Stop an LSP server.
     */
    public suspend fun stopLspServer(name: String) {
        registrations.release(name)
        serverManager.stopServer(name)
        lspServers.remove(name)
    }

    /**
     * Whether a running LSP server is registered for the given language.
     */
    public fun hasLspServer(languageId: String): Boolean = lspServers.values.any { languageId in it.config.languageIds }

    /** Inspect registered servers without activating providers or sending requests. */
    public suspend fun serverStatus(
        language: String? = null,
        uri: String? = null,
        editorText: String? = null,
    ): List<LanguageServerStatus> =
        sync.withLock {
            lspServers.values.sortedBy { it.config.name }.mapNotNull { server ->
                val config = server.config
                if (language != null && language !in config.languageIds) return@mapNotNull null
                if (uri != null && !config.accepts(uri)) return@mapNotNull null
                val running = server.isRunning
                LanguageServerStatus(
                    config.name,
                    config.languageIds,
                    running,
                    if (running) server.capabilities else null,
                    uri?.let {
                        running && editorText != null && contents[it] == editorText &&
                            server.sentDocument(it)?.content == editorText
                    },
                )
            }
        }

    /** Whether a running server advertises implementation lookup for this document. */
    public fun supportsImplementation(
        languageId: String,
        uri: String,
    ): Boolean =
        lspServers.values.any {
            it.isRunning && it.supportsImplementation && languageId in it.config.languageIds && it.config.accepts(uri)
        }

    private val inlayProviders = java.util.concurrent.CopyOnWriteArrayList<Pair<String, InlayHintProvider>>()

    /** Register an in-process inlay hint provider for [languageId]. */
    public fun registerInlayHintProvider(
        languageId: String,
        provider: InlayHintProvider,
    ): Disposable {
        val entry = languageId to provider
        inlayProviders.add(entry)
        return Disposable { inlayProviders.remove(entry) }
    }

    /** Inline type and parameter hints from in-process providers and running LSP servers. */
    public suspend fun provideInlayHints(
        document: TextDocument,
        range: TextRange,
    ): List<LspInlayHint> {
        val languageId = document.languageId.value
        val uri = document.uri.value
        val lspHints =
            firstNonEmptyFromServers(languageId, uri, "inlayHint") {
                inlayHints(uri, range.toLspRange())
            }
        val localHints = mutableListOf<LspInlayHint>()
        for ((registeredLanguage, provider) in inlayProviders) {
            if (registeredLanguage != languageId) continue
            try {
                for (hint in provider.provideInlayHints(document, range)) {
                    localHints.add(
                        LspInlayHint(
                            label = hint.label,
                            position = hint.position.toLspPosition(),
                            kind = hint.kind,
                            paddingLeft = hint.paddingLeft,
                            paddingRight = hint.paddingRight,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logger.warn { "$languageId in-process inlayHint failed: ${error.message}" }
            }
        }
        return (lspHints + localHints)
            .distinctBy { Triple(it.position.line, it.position.character, it.label) }
            .sortedWith(compareBy({ it.position.line }, { it.position.character }, { it.label }))
    }

    /** Hierarchy providers that own this document and advertised the requested capability. */
    public fun hierarchyProviders(
        languageId: String,
        uri: String,
        calls: Boolean,
    ): List<HierarchyProvider> =
        lspServers.values
            .filter { languageId in it.config.languageIds && it.config.accepts(uri) }
            .mapNotNull { it.hierarchyProvider(calls) }

    /**
     * Run a language query against one immutable source.
     * Restrict external providers to the servers already synchronized with that
     * source. Native and index providers can also serve closed documents.
     * Returns null if the document or server routing changes during the lookup.
     */
    public suspend fun <T : Any> querySnapshot(
        document: TextDocument,
        query: suspend () -> T,
    ): T? {
        val uri = document.uri.value
        val language = document.languageId.value
        val text = document.getText()

        fun snapshot(): Map<LspLanguageServer, LspLanguageServer.SentDocument>? {
            if (uri !in contents) return emptyMap()
            if (contents[uri] != text || languages.value[uri] != language) return null
            return buildMap {
                for (server in lspServers.values) {
                    if (!server.isRunning || language !in server.config.languageIds) continue
                    if (!server.config.accepts(uri)) continue
                    val sent = server.sentDocument(uri) ?: return null
                    if (sent.content != text) return null
                    put(server, sent)
                }
            }
        }

        val context = sync.withLock { DocumentQuery(uri, snapshot() ?: return null, cache) }
        // Never hold the synchronization lock while waiting for a provider.
        val result = withContext(context) { query() }
        return result.takeIf { sync.withLock { snapshot() == context.servers } }
    }

    /** Check an edit against the single synchronized owner of the source document. */
    public suspend fun snapshotVersionMatches(
        uri: String,
        version: Int,
    ): Boolean {
        val query = coroutineContext[DocumentQuery] ?: return false
        return query.uri == uri && query.servers.values
            .singleOrNull()
            ?.version == version
    }

    /** Distinguish an empty result from a failed or unavailable highlight request. */
    public suspend fun snapshotHighlights(position: TextPosition): List<LspDocumentHighlight>? {
        val query = requireNotNull(coroutineContext[DocumentQuery])
        var empty: List<LspDocumentHighlight>? = null
        for (server in query.servers.keys.sortedBy { it.config.name }) {
            if (server.capabilities?.documentHighlightProvider != true) continue
            try {
                val result =
                    query.cache.highlights
                        .get(server.instanceId, query.uri, position) {
                            server.documentHighlights(query.uri, position).takeIf { it.isNotEmpty() }
                        }.orEmpty()
                if (result.isNotEmpty()) return result
                empty = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger.warn { "Document highlight request failed (${failure.javaClass.simpleName})" }
            }
        }
        return empty
    }

    /** Return the full token stream with the producing server's legend for this snapshot. */
    public suspend fun snapshotTokens(): Pair<List<Int>, SemanticTokensLegend>? {
        val query = requireNotNull(coroutineContext[DocumentQuery])
        for (server in query.servers.keys.sortedBy { it.config.name }) {
            val provider = server.capabilities?.semanticTokensProvider ?: continue
            if (provider.full != true) continue
            val result =
                query.cache.tokens.get(server.instanceId, query.uri, null) {
                    server.semanticTokensFull(query.uri)?.first
                } ?: continue
            return result to provider.legend
        }
        return null
    }

    /** Require the originating server to resolve a lazy item before reviewing any insertion. */
    public suspend fun resolveSnapshotCompletion(item: CompletionItem): CompletionItem {
        val query = requireNotNull(coroutineContext[DocumentQuery])
        val name = item.providerId ?: return item
        val server = query.servers.keys.singleOrNull { it.config.name == name }
        return server?.resolveCompletion(item) ?: error("Completion is unavailable. Query again.")
    }

    /** Collect reports from the exact servers captured by [querySnapshot] without holding the registry lock. */
    public suspend fun snapshotDiagnostics(): List<DocumentDiagnosticReport> {
        val query = requireNotNull(coroutineContext[DocumentQuery])
        return query.servers.entries.sortedBy { it.key.config.name }.map { (server, sent) ->
            server.diagnosticsFor(query.uri, sent.version)
        }
    }

    /** Check a versioned workspace edit against the version sent to this server. */
    public suspend fun matchesVersion(
        server: LspLanguageServer,
        uri: String,
        version: Int,
    ): Boolean = sync.withLock { server.isRunning && server.versionOf(uri) == version }

    /** Choose a single rename provider synchronized to the exact open file. */
    public suspend fun renameProvider(
        languageId: String,
        uri: String,
        content: String,
    ): LspLanguageServer? =
        sync.withLock {
            if (contents[uri] != content) return@withLock null
            lspServers.values.singleOrNull {
                it.isRunning && it.supportsRename && languageId in it.config.languageIds && it.config.accepts(uri)
            }
        }

    /** Return the server only after the open document has caught up with the editor. */
    public suspend fun synchronizedServer(
        name: String,
        uri: String,
        content: String,
    ): LspLanguageServer? =
        sync.withLock {
            lspServers[name]?.takeIf { it.isRunning && it.config.accepts(uri) && contents[uri] == content }
        }

    /**
     * Structure of the document at [uri] from the external server covering [languageId].
     * Empty when no server covers the language or it has nothing to report.
     */
    public suspend fun provideDocumentSymbols(
        languageId: String,
        uri: String,
    ): List<LspDocumentSymbol> = firstNonEmptyFromServers(languageId, uri, "documentSymbol") { documentSymbols(uri) }

    /** Where the type of the symbol at [position] in [uri] is declared, from external servers. */
    public suspend fun provideTypeDefinitionLocations(
        languageId: String,
        uri: String,
        position: TextPosition,
    ): List<LspLocation> =
        firstNonEmptyFromServers(languageId, uri, "typeDefinition") { typeDefinitionLocations(uri, position) }

    /** Implementations of the symbol at [position] in [uri], from external servers. */
    public suspend fun provideImplementationLocations(
        languageId: String,
        uri: String,
        position: TextPosition,
    ): List<LspLocation> =
        firstNonEmptyFromServers(languageId, uri, "implementation") { implementationLocations(uri, position) }

    /** Usages of the symbol at [position] within the document at [uri], from external servers. */
    public suspend fun provideDocumentHighlights(
        languageId: String,
        uri: String,
        position: TextPosition,
    ): List<LspDocumentHighlight> =
        firstNonEmptyFromServers(languageId, uri, "documentHighlight") { documentHighlights(uri, position) }

    private suspend fun <T> firstNonEmptyFromServers(
        languageId: String,
        uri: String,
        feature: String,
        query: suspend LspLanguageServer.() -> List<T>,
    ): List<T> {
        for (server in lspServers.values.filter { languageId in it.config.languageIds && it.config.accepts(uri) }) {
            val result = server.querySafely(feature, query)
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    /** Symbols matching [query] from every running external server. */
    public suspend fun searchWorkspaceSymbols(query: String): List<LspSymbolInformation> =
        lspServers.values.flatMap { server -> server.querySafely("workspaceSymbol") { workspaceSymbols(query) } }

    private suspend fun <T> LspLanguageServer.querySafely(
        feature: String,
        query: suspend LspLanguageServer.() -> List<T>,
    ): List<T> =
        try {
            query()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "${config.name} $feature failed: ${e.message}" }
            emptyList()
        }

    /**
     * Add a diagnostics listener. The listener receives the name of the language server
     * that produced the diagnostics, so consumers can keep per-source collections.
     */
    public fun onDiagnostics(listener: SourcedDiagnosticsListener): Disposable {
        diagnosticsListeners.add(listener)
        return Disposable { diagnosticsListeners.remove(listener) }
    }

    /** Publish build or external-tool diagnostics through the same per-source channels as LSP servers. */
    public fun publishExternalDiagnostics(
        source: String,
        uri: String,
        diagnostics: List<LanguageDiagnostic>,
    ) {
        diagnosticsListeners.forEach { it(source, uri, diagnostics) }
    }

    /** Ask a running clangd server for the matching source or header URI. */
    public suspend fun switchSourceHeader(uri: String): String? {
        val servers = lspServers.values.filter { it.isRunning && it.config.clangdExtensions }
        val ordered =
            servers.filter { it.config.accepts(uri) } + servers.filterNot { it.config.accepts(uri) }
        for (server in ordered) {
            val result = server.switchSourceHeader(uri)
            if (!result.isNullOrBlank()) return result
        }
        return null
    }

    /** Adds a listener that can apply multi-document edits requested by LSP servers. */
    public fun onWorkspaceEdit(listener: WorkspaceEditListener): Disposable {
        workspaceEditListeners.add(listener)
        return Disposable { workspaceEditListeners.remove(listener) }
    }

    // ========================================================================
    // Document Synchronization
    // ========================================================================

    /**
     * Notify all relevant LSP servers that a document was opened.
     */
    public suspend fun notifyDocumentOpened(
        uri: String,
        languageId: String,
        content: String,
    ) {
        val listeners =
            sync.withLock {
                if (uri in contents) return
                cache = DocumentAnswers()
                contents[uri] = content
                languages.value = languages.value + (uri to languageId)
                lspServers.values
                    .filter { languageId in it.config.languageIds && it.config.accepts(uri) }
                    .forEach { it.openDocument(uri, languageId, content) }
                documentSyncListeners.toList()
            }
        listeners.forEachSyncListener { it.documentOpened(uri, languageId, content) }
    }

    /**
     * Notify all relevant LSP servers that a document was changed.
     */
    public suspend fun notifyDocumentChanged(
        uri: String,
        languageId: String,
        content: String,
    ) {
        val listeners =
            sync.withLock {
                if (uri !in contents) return
                cache = DocumentAnswers()
                contents[uri] = content
                lspServers.values
                    .filter { languageId in it.config.languageIds && it.config.accepts(uri) }
                    .forEach { it.changeDocument(uri, content) }
                documentSyncListeners.toList()
            }
        listeners.forEachSyncListener { it.documentChanged(uri, languageId, content) }
    }

    /**
     * Notify all relevant LSP servers that a document was saved.
     */
    public suspend fun notifyDocumentSaved(
        uri: String,
        languageId: String,
        content: String? = null,
    ) {
        val listeners =
            sync.withLock {
                cache = DocumentAnswers()
                lspServers.values
                    .filter { languageId in it.config.languageIds && it.config.accepts(uri) }
                    .forEach { it.saveDocument(uri, content) }
                documentSyncListeners.toList()
            }
        listeners.forEachSyncListener { it.documentSaved(uri, languageId, content) }
    }

    /**
     * Notify all relevant LSP servers that a document was closed.
     */
    public suspend fun notifyDocumentClosed(
        uri: String,
        languageId: String,
    ) {
        val listeners =
            sync.withLock {
                cache = DocumentAnswers()
                contents.remove(uri)
                languages.value = languages.value - uri
                lspServers.values
                    .filter { languageId in it.config.languageIds && it.config.accepts(uri) }
                    .forEach { server ->
                        server.closeDocument(uri)
                        if (server.config.documentScope != null) {
                            diagnosticsListeners.forEach { it(server.config.name, uri, emptyList()) }
                        }
                    }
                documentSyncListeners.toList()
            }
        listeners.forEachSyncListener { it.documentClosed(uri, languageId) }
    }

    // ========================================================================
    // Feature Queries
    // ========================================================================

    /**
     * Resolves the lazily supplied parts of [item] (documentation, detail, extra edits)
     * through the server that produced it. Returns [item] itself when nothing applies.
     */
    public suspend fun resolveCompletion(item: CompletionItem): CompletionItem {
        val server = item.providerId?.let { lspServers[it] } ?: return item
        return try {
            server.resolveCompletion(item) ?: item
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "${server.config.name} completionItem/resolve failed: ${e.message}" }
            item
        }
    }

    /**
     * Get completions for a document position.
     *
     * @param accept Optional document-specific filter applied before duplicate labels are merged.
     */
    public suspend fun provideCompletions(
        document: TextDocument,
        position: TextPosition,
        context: CompletionContext,
        accept: ((CompletionItem) -> Boolean)? = null,
    ): CompletionList {
        val provider =
            providers[document.languageId.value]
                ?: return CompletionList(emptyList(), false)

        return provider.provideCompletions(document, position, context, accept)
    }

    /**
     * Get hover information for a document position.
     */
    public suspend fun provideHover(
        document: TextDocument,
        position: TextPosition,
    ): Hover? {
        val provider = providers[document.languageId.value] ?: return null
        return provider.provideHover(document, position)
    }

    /**
     * Get signature help for a document position.
     */
    public suspend fun provideSignatureHelp(
        document: TextDocument,
        position: TextPosition,
        context: SignatureHelpContext,
    ): SignatureHelp? {
        val provider = providers[document.languageId.value] ?: return null
        return provider.provideSignatureHelp(document, position, context)
    }

    /**
     * Get definition locations for a symbol.
     */
    public suspend fun provideDefinition(
        document: TextDocument,
        position: TextPosition,
    ): List<Location> {
        val provider = providers[document.languageId.value] ?: return emptyList()
        return provider.provideDefinition(document, position)
    }

    /**
     * Get reference locations for a symbol.
     */
    public suspend fun provideReferences(
        document: TextDocument,
        position: TextPosition,
        includeDeclaration: Boolean = true,
    ): List<Location> {
        val provider = providers[document.languageId.value] ?: return emptyList()
        return provider.provideReferences(document, position, includeDeclaration)
    }

    /**
     * Get formatting edits for a document.
     */
    public suspend fun provideFormatting(
        document: TextDocument,
        options: FormattingOptions,
    ): List<TextEdit> {
        val provider = providers[document.languageId.value] ?: return emptyList()
        return provider.provideFormatting(document, options)
    }

    /**
     * Get code actions for a range.
     */
    public suspend fun provideCodeActions(
        document: TextDocument,
        range: TextRange,
        context: CodeActionContext,
    ): List<CodeAction> {
        val provider = providers[document.languageId.value] ?: return emptyList()
        return provider.provideCodeActions(document, range, context)
    }

    /** Code actions supplied only by running LSP servers (skips in-process providers). */
    public suspend fun provideLspCodeActions(
        document: TextDocument,
        range: TextRange,
        context: CodeActionContext,
    ): List<CodeAction> {
        val uri = document.uri.value
        val languageId = document.languageId.value
        val result = mutableListOf<CodeAction>()
        val seen = mutableSetOf<String>()
        for (server in lspServers.values.toList()) {
            if (!server.isRunning || languageId !in server.config.languageIds || !server.config.accepts(uri)) continue
            val actions =
                try {
                    server.createCodeActionProvider().provideCodeActions(document, range, context)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            for (action in actions) {
                if (seen.add(action.title)) result += action
            }
        }
        return result
    }

    /** Full semantic token data and server legend for a document handled by a running LSP server. */
    public suspend fun semanticTokens(
        uri: String,
        languageId: String,
    ): Pair<List<Int>, List<String>>? {
        for (server in lspServers.values.toList()) {
            if (!server.isRunning || !server.supportsSemanticTokens) continue
            if (languageId !in server.config.languageIds || !server.config.accepts(uri)) continue
            try {
                val result = server.semanticTokensFull(uri)
                if (result != null) return result
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logger.warn(error) { "${server.config.name} semanticTokens failed: ${error.message}" }
            }
        }
        return null
    }

    /** Apply an LSP workspace edit through the registered editor listeners. */
    public suspend fun applyWorkspaceEdit(
        label: String?,
        edit: su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit,
    ): Boolean = workspaceEditListeners.anyApplied { listener -> listener(label, edit) }

    // ========================================================================
    // Lifecycle
    // ========================================================================

    /**
     * Stop all LSP servers and clean up.
     */
    public suspend fun shutdown() {
        sync.withLock {
            libraries.clear()
            contents.clear()
            owners.clear()
            languages.value = emptyMap()
        }
        registrations.clear()
        serverManager.stopAll()
        lspServers.clear()
        providers.clear()
        diagnosticsListeners.clear()
        projectReadyListeners.clear()
        workspaceEditListeners.clear()
    }
}

/** Receives diagnostics tagged with the language-server name that produced them. */
public typealias SourcedDiagnosticsListener = (
    source: String,
    uri: String,
    diagnostics: List<LanguageDiagnostic>,
) -> Unit

/** Applies an LSP workspace edit and reports whether it succeeded. */
public typealias WorkspaceEditListener = suspend (label: String?, edit: LspWorkspaceEdit) -> Boolean

private suspend fun List<WorkspaceEditListener>.anyApplied(
    apply: suspend (WorkspaceEditListener) -> Boolean,
): Boolean {
    for (listener in this) {
        if (apply(listener)) return true
    }
    return false
}

/**
 * Converts plugin-supplied initialization options into the JSON payload sent with
 * the LSP `initialize` request.
 */
private fun Map<String, Any?>.toJsonObject(): JsonObject = JsonObject(mapValues { (_, value) -> value.toJsonElement() })

private fun Any?.toJsonElement(): JsonElement =
    when (this) {
        null -> JsonNull
        is JsonElement -> this
        is Boolean -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is String -> JsonPrimitive(this)
        is Iterable<*> -> JsonArray(map { it.toJsonElement() })
        is Map<*, *> -> JsonObject(entries.associate { (key, value) -> key.toString() to value.toJsonElement() })
        else -> JsonPrimitive(toString())
    }

/** Keep the snapshot constraint through navigation and hybrid provider dispatch. */
internal class DocumentQuery(
    val uri: String,
    val servers: Map<LspLanguageServer, LspLanguageServer.SentDocument>,
    val cache: DocumentAnswers,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DocumentQuery>

    fun allows(
        server: LspLanguageServer,
        requested: String,
    ): Boolean = requested == uri && server in servers
}
