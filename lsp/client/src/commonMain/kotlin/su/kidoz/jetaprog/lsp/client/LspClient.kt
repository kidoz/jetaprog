package su.kidoz.jetaprog.lsp.client

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.lsp.client.transport.LspTransport
import su.kidoz.jetaprog.lsp.protocol.ApplyWorkspaceEditParams
import su.kidoz.jetaprog.lsp.protocol.ApplyWorkspaceEditResult
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyIncomingCallsParams
import su.kidoz.jetaprog.lsp.protocol.CallHierarchyOutgoingCallsParams
import su.kidoz.jetaprog.lsp.protocol.CancelParams
import su.kidoz.jetaprog.lsp.protocol.ClangdFileStatusParams
import su.kidoz.jetaprog.lsp.protocol.ClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.CodeActionClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.CodeActionKindSupport
import su.kidoz.jetaprog.lsp.protocol.CodeActionLiteralSupport
import su.kidoz.jetaprog.lsp.protocol.CodeActionParams
import su.kidoz.jetaprog.lsp.protocol.CodeActionResolveSupport
import su.kidoz.jetaprog.lsp.protocol.CompletionClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.CompletionItemCapabilities
import su.kidoz.jetaprog.lsp.protocol.CompletionItemResolveSupport
import su.kidoz.jetaprog.lsp.protocol.CompletionParams
import su.kidoz.jetaprog.lsp.protocol.DefinitionClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.DiagnosticClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.DidChangeTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidCloseTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DidSaveTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DocumentFormattingClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.DocumentFormattingParams
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.HierarchyClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.HierarchyProvider
import su.kidoz.jetaprog.lsp.protocol.HoverClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.InactiveRegionsClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.InactiveRegionsParams
import su.kidoz.jetaprog.lsp.protocol.InitializeParams
import su.kidoz.jetaprog.lsp.protocol.InitializeResult
import su.kidoz.jetaprog.lsp.protocol.InlayHintClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.InlayHintParams
import su.kidoz.jetaprog.lsp.protocol.JsonRpcError
import su.kidoz.jetaprog.lsp.protocol.JsonRpcMessage
import su.kidoz.jetaprog.lsp.protocol.JsonRpcNotification
import su.kidoz.jetaprog.lsp.protocol.JsonRpcRequest
import su.kidoz.jetaprog.lsp.protocol.JsonRpcResponse
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyIncomingCall
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyOutgoingCall
import su.kidoz.jetaprog.lsp.protocol.LspCodeAction
import su.kidoz.jetaprog.lsp.protocol.LspCodeActionKind
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItem
import su.kidoz.jetaprog.lsp.protocol.LspCompletionList
import su.kidoz.jetaprog.lsp.protocol.LspCompletionResultSerializer
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbol
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbolResultSerializer
import su.kidoz.jetaprog.lsp.protocol.LspHover
import su.kidoz.jetaprog.lsp.protocol.LspInlayHint
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspLocationsResultSerializer
import su.kidoz.jetaprog.lsp.protocol.LspMethod
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSignatureHelp
import su.kidoz.jetaprog.lsp.protocol.LspSymbolInformation
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.LspTypeHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceEdit
import su.kidoz.jetaprog.lsp.protocol.LspWorkspaceSymbolResultSerializer
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.PublishDiagnosticsParams
import su.kidoz.jetaprog.lsp.protocol.ReferenceClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.ReferenceParams
import su.kidoz.jetaprog.lsp.protocol.RenameClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.RenameParams
import su.kidoz.jetaprog.lsp.protocol.SemanticTokenModifiers
import su.kidoz.jetaprog.lsp.protocol.SemanticTokenTypes
import su.kidoz.jetaprog.lsp.protocol.SemanticTokens
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensFullRequests
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensParams
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensRangeParams
import su.kidoz.jetaprog.lsp.protocol.SemanticTokensRequests
import su.kidoz.jetaprog.lsp.protocol.ServerCapabilities
import su.kidoz.jetaprog.lsp.protocol.SignatureHelpClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.SignatureHelpParams
import su.kidoz.jetaprog.lsp.protocol.SignatureInformationCapabilities
import su.kidoz.jetaprog.lsp.protocol.TextDocumentClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.TextDocumentContentClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.TextDocumentContentResult
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import su.kidoz.jetaprog.lsp.protocol.TextDocumentSyncClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchySubtypesParams
import su.kidoz.jetaprog.lsp.protocol.TypeHierarchySupertypesParams
import su.kidoz.jetaprog.lsp.protocol.WorkspaceClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.WorkspaceDiagnosticsCapabilities
import su.kidoz.jetaprog.lsp.protocol.WorkspaceEditClientCapabilities
import su.kidoz.jetaprog.lsp.protocol.WorkspaceFolder
import su.kidoz.jetaprog.lsp.protocol.WorkspaceSymbolParams
import kotlin.coroutines.CoroutineContext

/**
 * LSP client configuration.
 */
public data class LspClientConfig(
    val serverName: String,
    val rootUri: String,
    val workspaceFolders: List<WorkspaceFolder> = emptyList(),
    val initializationOptions: JsonElement? = null,
    /**
     * How long a request may wait for its response before it is abandoned and reported
     * as having no result. A wedged server otherwise held the caller forever.
     */
    val requestTimeoutMillis: Long = DEFAULT_REQUEST_TIMEOUT_MILLIS,
    /** Workspace configuration exposed to this language server. */
    val settings: JsonObject? = null,
    /** Request document diagnostics for servers that do not push them. */
    val pullDiagnostics: Boolean = false,
    /** Local process hosting this client, when known. */
    val processId: Int? = null,
    /** Some JSON-RPC implementations reject shutdown and exit without a params object. */
    val requiresShutdownParams: Boolean = false,
    /** Advertise clangd extension capabilities such as inactive regions and reference containers. */
    val clangdExtensions: Boolean = false,
) {
    public companion object {
        /** Default request timeout; generous enough for a cold index on a large workspace. */
        public const val DEFAULT_REQUEST_TIMEOUT_MILLIS: Long = 30_000L
    }
}

/**
 * Callback for diagnostics published by the language server.
 */
public typealias DiagnosticsCallback = (PublishDiagnosticsParams) -> Unit

/**
 * Callback for workspace edit requests from the language server.
 * Returns true if the edit was applied successfully, false otherwise.
 */
public typealias WorkspaceEditCallback = suspend (label: String?, edit: LspWorkspaceEdit) -> Boolean

/**
 * LSP client implementation.
 */
public class LspClient(
    private val transport: LspTransport,
    private val config: LspClientConfig,
    context: CoroutineContext = Dispatchers.Default,
) : HierarchyProvider {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
            // Unknown enum values (a newer CompletionItemKind) and explicit nulls fall back
            // to the field default instead of failing the whole response.
            coerceInputValues = true
        }

    private val scope = CoroutineScope(context + SupervisorJob())
    private val mutex = Mutex()

    // Accessed by both the editor and the transport reader under mutex.
    private val openVersions = mutableMapOf<String, Int>()
    private val diagnosticReports = mutableMapOf<String, MutableStateFlow<PublishDiagnosticsParams?>>()
    private val reportsByDocument = mutableMapOf<String, IncrementalReports>()
    private var workspaceRevision = Any()
    private var tokenDeltas = false
    private val pendingDiagnostics = mutableMapOf<String, Job>()

    /** Number of requests that reached the client timeout for this process. */
    public val requestTimeouts: Int get() = timeoutCount.value
    private val timeoutCount = MutableStateFlow(0)
    private var requestId = 0
    private val logger = KotlinLogging.logger {}
    private val pendingRequests = mutableMapOf<Int, CompletableDeferred<JsonElement?>>()

    private var _serverCapabilities: ServerCapabilities? = null
    public val serverCapabilities: ServerCapabilities?
        get() = _serverCapabilities

    @Volatile
    private var _isInitialized: Boolean = false

    /** Whether the server completed its handshake and is still connected. */
    public val isInitialized: Boolean
        get() = _isInitialized

    /** Why the connection to the server ended, or null while it is up. */
    @Volatile
    private var transportFailure: Throwable? = null

    private val disconnected = CompletableDeferred<Unit>()

    /** Observe permanent transport failure, including failure just before registration. */
    public fun onDisconnect(callback: () -> Unit) {
        disconnected.invokeOnCompletion { callback() }
    }

    private var projectReadyCallback: (() -> Unit)? = null

    public fun onProjectReady(callback: () -> Unit) {
        projectReadyCallback = callback
    }

    private var diagnosticsCallback: DiagnosticsCallback? = null
    private var workspaceEditCallback: WorkspaceEditCallback? = null
    private var inactiveRegionsCallback: ((InactiveRegionsParams) -> Unit)? = null
    private var fileStatusCallback: ((ClangdFileStatusParams) -> Unit)? = null

    public fun onInactiveRegions(callback: (InactiveRegionsParams) -> Unit) {
        inactiveRegionsCallback = callback
    }

    public fun onFileStatus(callback: (ClangdFileStatusParams) -> Unit) {
        fileStatusCallback = callback
    }

    /** clangd extension: resolve the corresponding header for a source (or vice versa). */
    public suspend fun switchSourceHeader(uri: String): String? =
        sendRequest(
            LspMethod.SWITCH_SOURCE_HEADER,
            TextDocumentIdentifier(uri),
            TextDocumentIdentifier.serializer(),
            String.serializer(),
        )?.takeIf { it.isNotBlank() }

    /**
     * Set callback for diagnostics notifications.
     */
    public fun onDiagnostics(callback: DiagnosticsCallback) {
        diagnosticsCallback = callback
    }

    /**
     * Set callback for workspace edit requests.
     *
     * The language server may request the client to apply edits to documents
     * (e.g., for code actions that require modifying multiple files).
     */
    public fun onWorkspaceEdit(callback: WorkspaceEditCallback) {
        workspaceEditCallback = callback
    }

    /**
     * Start the client and initialize the server.
     */
    public suspend fun start() {
        // Start listening to messages. The flow fails once the server's output ends for
        // good, which releases the requests waiting on answers instead of letting each
        // one run into its timeout.
        transport.incoming
            .catch { cause -> onTransportFailed(cause) }
            .onEach { message ->
                try {
                    handleMessage(message)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    logger.warn { "Ignoring invalid LSP payload (${failure::class.simpleName})" }
                }
            }.launchIn(scope)

        // Send initialize request
        val result = initialize()
        _serverCapabilities = result.capabilities
        _isInitialized = true

        // Send initialized notification
        send(JsonRpcNotification(LspMethod.INITIALIZED, JsonObject(emptyMap())))
    }

    private suspend fun initialize(): InitializeResult {
        val params =
            InitializeParams(
                processId = config.processId,
                rootUri = config.rootUri,
                capabilities = createClientCapabilities(),
                workspaceFolders = config.workspaceFolders.ifEmpty { null },
                initializationOptions = config.initializationOptions,
            )

        val result =
            sendRequest(
                LspMethod.INITIALIZE,
                params,
                InitializeParams.serializer(),
                JsonObject.serializer(),
            ) ?: throw IllegalStateException("Initialize request returned null")
        // The public capabilities API flattens boolean | options to a Boolean.
        val capabilities = result["capabilities"] as? JsonObject
        val provider = capabilities?.get("semanticTokensProvider") as? JsonObject
        tokenDeltas = (provider?.get("full") as? JsonObject)?.get("delta") == JsonPrimitive(true)
        return json.decodeFromJsonElement(InitializeResult.serializer(), result)
    }

    /**
     * Ends the session once [cause] stopped the server's output for good. Requests in
     * flight come back unanswered at once rather than after their timeout, and nothing
     * more is sent to a server that cannot answer.
     */
    private suspend fun onTransportFailed(cause: Throwable) {
        if (transportFailure != null) return
        transportFailure = cause
        _isInitialized = false

        val abandoned =
            mutex.withLock {
                pendingRequests.values.toList().also { pendingRequests.clear() }
            }
        abandoned.forEach { it.complete(null) }
        disconnected.complete(Unit)
    }

    private fun createClientCapabilities(): ClientCapabilities =
        ClientCapabilities(
            textDocument =
                TextDocumentClientCapabilities(
                    synchronization =
                        TextDocumentSyncClientCapabilities(
                            didSave = true,
                        ),
                    completion =
                        CompletionClientCapabilities(
                            completionItem =
                                CompletionItemCapabilities(
                                    snippetSupport = true,
                                    documentationFormat = listOf("markdown", "plaintext"),
                                    deprecatedSupport = true,
                                    preselectSupport = true,
                                    labelDetailsSupport = true,
                                    resolveSupport =
                                        CompletionItemResolveSupport(
                                            listOf("documentation", "detail", "additionalTextEdits"),
                                        ),
                                ),
                        ),
                    hover =
                        HoverClientCapabilities(
                            contentFormat = listOf("markdown", "plaintext"),
                        ),
                    definition =
                        DefinitionClientCapabilities(
                            linkSupport = true,
                        ),
                    typeDefinition = DefinitionClientCapabilities(linkSupport = true),
                    signatureHelp =
                        SignatureHelpClientCapabilities(
                            contextSupport = true,
                            signatureInformation = SignatureInformationCapabilities(activeParameterSupport = true),
                        ),
                    implementation = DefinitionClientCapabilities(linkSupport = true),
                    inlayHint = InlayHintClientCapabilities(),
                    callHierarchy = HierarchyClientCapabilities(),
                    typeHierarchy = HierarchyClientCapabilities(),
                    references = ReferenceClientCapabilities(container = config.clangdExtensions.takeIf { it }),
                    inactiveRegionsCapabilities =
                        if (config.clangdExtensions) {
                            InactiveRegionsClientCapabilities(
                                inactiveRegions = true,
                            )
                        } else {
                            null
                        },
                    rename = RenameClientCapabilities(prepareSupport = true),
                    documentSymbol =
                        DocumentSymbolClientCapabilities(
                            hierarchicalDocumentSymbolSupport = true,
                        ),
                    codeAction =
                        CodeActionClientCapabilities(
                            dataSupport = true,
                            resolveSupport = CodeActionResolveSupport(listOf("edit")),
                            codeActionLiteralSupport =
                                CodeActionLiteralSupport(
                                    codeActionKind =
                                        CodeActionKindSupport(
                                            valueSet =
                                                listOf(
                                                    LspCodeActionKind.QUICK_FIX,
                                                    LspCodeActionKind.REFACTOR,
                                                    LspCodeActionKind.REFACTOR_EXTRACT,
                                                    LspCodeActionKind.REFACTOR_INLINE,
                                                    LspCodeActionKind.REFACTOR_REWRITE,
                                                    LspCodeActionKind.SOURCE,
                                                ),
                                        ),
                                ),
                        ),
                    diagnostic = if (config.pullDiagnostics) DiagnosticClientCapabilities() else null,
                    formatting = DocumentFormattingClientCapabilities(),
                    publishDiagnostics =
                        PublishDiagnosticsClientCapabilities(
                            relatedInformation = true,
                            versionSupport = true,
                            dataSupport = true,
                        ),
                    semanticTokens =
                        SemanticTokensClientCapabilities(
                            requests =
                                SemanticTokensRequests(
                                    range = true,
                                    full = SemanticTokensFullRequests(delta = true),
                                ),
                            tokenTypes = SemanticTokenTypes.ALL,
                            tokenModifiers = SemanticTokenModifiers.ALL,
                            formats = listOf("relative"),
                            overlappingTokenSupport = false,
                            multilineTokenSupport = true,
                        ),
                ),
            workspace =
                WorkspaceClientCapabilities(
                    configuration = true.takeIf { config.settings != null },
                    applyEdit = true,
                    workspaceEdit =
                        WorkspaceEditClientCapabilities(
                            documentChanges = true,
                        ),
                    workspaceFolders = true,
                    textDocumentContent = TextDocumentContentClientCapabilities(dynamicRegistration = false),
                    diagnostics = if (config.pullDiagnostics) WorkspaceDiagnosticsCapabilities(true) else null,
                ),
        )

    private suspend fun handleMessage(message: JsonRpcMessage) {
        when (message) {
            is JsonRpcResponse -> handleResponse(message)
            is JsonRpcRequest -> handleRequest(message)
            is JsonRpcNotification -> handleNotification(message)
        }
    }

    private suspend fun handleResponse(response: JsonRpcResponse) {
        // This client issues numeric IDs only. A server string such as "1" is a different ID.
        if (response.id.isString) return
        val id = response.id.intOrNull ?: return
        val deferred = mutex.withLock { pendingRequests.remove(id) }
        if (deferred != null) {
            val error = response.error
            if (error != null) {
                deferred.completeExceptionally(
                    LspException(error.code, error.message),
                )
            } else {
                deferred.complete(response.result?.takeUnless { it is JsonNull })
            }
        }
    }

    @Volatile
    private var workspaceSettings = config.settings

    /** Refresh analysis after an interpreter or project setting changes. */
    public suspend fun updateSettings(settings: JsonObject) {
        mutex.withLock { workspaceRevision = Any() }
        workspaceSettings = settings
        send(JsonRpcNotification("workspace/didChangeConfiguration", JsonObject(mapOf("settings" to settings))))
    }

    private fun handleRequest(request: JsonRpcRequest) {
        // Handle server-to-client requests
        scope.launch {
            when (request.method) {
                "workspace/configuration" -> {
                    val items = (request.params as? JsonObject)?.get("items") as? JsonArray
                    send(JsonRpcResponse(request.id, configurationSections(workspaceSettings, items.orEmpty())))
                }

                "workspace/diagnostic/refresh" -> {
                    send(JsonRpcResponse(request.id, JsonNull))
                    refreshDiagnostics()
                }

                "workspace/applyEdit" -> {
                    handleWorkspaceApplyEdit(request)
                }

                "window/workDoneProgress/create",
                "client/registerCapability",
                "client/unregisterCapability",
                "window/showMessageRequest",
                "window/showDocument",
                -> {
                    send(JsonRpcResponse(request.id, JsonNull))
                }

                else -> {
                    // Unknown request, send error
                    val response =
                        JsonRpcResponse(
                            request.id,
                            null,
                            su.kidoz.jetaprog.lsp.protocol.JsonRpcError(
                                su.kidoz.jetaprog.lsp.protocol.JsonRpcError.METHOD_NOT_FOUND,
                                "Method not found: ${request.method}",
                            ),
                        )
                    send(response)
                }
            }
        }
    }

    private suspend fun handleWorkspaceApplyEdit(request: JsonRpcRequest) {
        val callback = workspaceEditCallback
        val params = request.params

        if (params == null) {
            val response =
                JsonRpcResponse(
                    request.id,
                    json.encodeToJsonElement(
                        ApplyWorkspaceEditResult.serializer(),
                        ApplyWorkspaceEditResult(applied = false, failureReason = "Missing params"),
                    ),
                    null,
                )
            send(response)
            return
        }

        try {
            val applyParams = json.decodeFromJsonElement(ApplyWorkspaceEditParams.serializer(), params)

            val applied =
                if (callback != null) {
                    callback(applyParams.label, applyParams.edit)
                } else {
                    // No callback registered, reject the edit
                    false
                }

            val result = ApplyWorkspaceEditResult(applied = applied)
            val response =
                JsonRpcResponse(
                    request.id,
                    json.encodeToJsonElement(ApplyWorkspaceEditResult.serializer(), result),
                    null,
                )
            send(response)
        } catch (e: Exception) {
            val result = ApplyWorkspaceEditResult(applied = false, failureReason = e.message)
            val response =
                JsonRpcResponse(
                    request.id,
                    json.encodeToJsonElement(ApplyWorkspaceEditResult.serializer(), result),
                    null,
                )
            send(response)
        }
    }

    private suspend fun handleNotification(notification: JsonRpcNotification) {
        when (notification.method) {
            "workspace/projectInitializationComplete" -> {
                projectReadyCallback?.invoke()
                refreshDiagnostics()
            }

            LspMethod.INACTIVE_REGIONS -> {
                notification.params?.let { params ->
                    runCatching { json.decodeFromJsonElement(InactiveRegionsParams.serializer(), params) }
                        .getOrNull()
                        ?.let { inactiveRegionsCallback?.invoke(it) }
                }
            }

            LspMethod.CLANGD_FILE_STATUS -> {
                notification.params?.let { params ->
                    runCatching { json.decodeFromJsonElement(ClangdFileStatusParams.serializer(), params) }
                        .getOrNull()
                        ?.let { fileStatusCallback?.invoke(it) }
                }
            }

            LspMethod.PUBLISH_DIAGNOSTICS -> {
                notification.params?.let { params ->
                    val diagnostics =
                        json.decodeFromJsonElement(
                            PublishDiagnosticsParams.serializer(),
                            params,
                        )
                    // Unversioned reports and workspace diagnostics for unopened files are valid.
                    // An older version must never erase the current squiggles or code action context.
                    val version = diagnostics.version
                    mutex.withLock {
                        val current = openVersions[diagnostics.uri]
                        if (version != null && current != null && version != current) return
                        diagnosticReports[diagnostics.uri]?.value = diagnostics.takeIf { version != null }
                    }
                    diagnosticsCallback?.invoke(diagnostics)
                }
            }
        }
    }

    private suspend fun refreshDiagnostics() {
        mutex.withLock { workspaceRevision = Any() }
        if (config.pullDiagnostics) {
            mutex.withLock { openVersions.keys.toList() }.forEach { scheduleDiagnostics(it) }
        }
    }

    /** True when a full diagnostic report can be requested directly. */
    public val supportsDiagnosticPull: Boolean
        get() =
            config.pullDiagnostics ||
                serverCapabilities?.diagnosticProvider.let {
                    it is JsonObject || it == JsonPrimitive(true)
                }

    /** Pull a full report or await a versioned publication for this exact open revision. */
    public suspend fun currentDiagnostics(
        uri: String,
        version: Int,
    ): PublishDiagnosticsParams? {
        val reports = mutex.withLock { diagnosticReports[uri]?.takeIf { openVersions[uri] == version } } ?: return null
        if (supportsDiagnosticPull) {
            val state = mutex.withLock { reportsByDocument[uri] } ?: return null
            return state.diagnostics.withLock {
                val revision = mutex.withLock { workspaceRevision }
                val last = state.lastPull
                val result =
                    last?.takeIf { it.current(revision) && it.report.version == version }
                        ?: pullReport(uri, version, revision, last)
                mutex.withLock {
                    if (!isInitialized || reports !== diagnosticReports[uri] || revision !== workspaceRevision) {
                        return null
                    }
                    state.lastPull = result
                    reports.value = result?.report
                    reports.value
                }
            }
        } else {
            withTimeoutOrNull(2000) { reports.filterNotNull().first() } ?: return null
        }
        // Each revision owns a different flow, even after reopening at the same version.
        return mutex.withLock { reports.value.takeIf { isInitialized && diagnosticReports[uri] === reports } }
    }

    /** Return the last versioned report for code action context without making a server request. */
    public suspend fun cachedDiagnostics(
        uri: String,
        version: Int,
    ): PublishDiagnosticsParams? = mutex.withLock { diagnosticReports[uri]?.value?.takeIf { it.version == version } }

    private suspend fun pullReport(
        uri: String,
        version: Int,
        revision: Any,
        last: Pull?,
    ): Pull? {
        val params =
            buildJsonObject {
                putJsonObject("textDocument") { put("uri", uri) }
                val id = (serverCapabilities?.diagnosticProvider as? JsonObject)?.get("identifier") as? JsonPrimitive
                if (id?.isString == true) put("identifier", id)
                last?.id?.let { put("previousResultId", it) }
            }
        return try {
            val report =
                sendRequest("textDocument/diagnostic", params, JsonObject.serializer(), JsonObject.serializer())
            if (report == null) return null
            val id = (report["resultId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (report["kind"] == JsonPrimitive("unchanged")) {
                if (last?.id == null || id == null || "items" in report) return null
                return Pull(last.report.copy(version = version), id, revision)
            }
            if ("kind" in report && report["kind"] != JsonPrimitive("full")) return null
            val items = report["items"] as? JsonArray ?: return null
            val result = JsonObject(mapOf("uri" to JsonPrimitive(uri), "diagnostics" to items))
            val diagnostics = json.decodeFromJsonElement(PublishDiagnosticsParams.serializer(), result)
            Pull(diagnostics.copy(version = version), id, revision)
        } catch (_: LspException) {
            // A loading project can reject a pull. Never treat a missing report as a clean file.
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun scheduleDiagnostics(uri: String) {
        if (!config.pullDiagnostics) return
        mutex.withLock {
            val version = openVersions[uri] ?: return
            pendingDiagnostics.remove(uri)?.cancel()
            pendingDiagnostics[uri] =
                scope.launch {
                    delay(DIAGNOSTIC_DELAY_MS)
                    val diagnostics = currentDiagnostics(uri, version) ?: return@launch
                    if (mutex.withLock { openVersions[uri] == version }) diagnosticsCallback?.invoke(diagnostics)
                }
        }
    }

    private suspend fun <P, R> sendRequest(
        method: String,
        params: P?,
        paramsSerializer: kotlinx.serialization.KSerializer<P>?,
        resultSerializer: kotlinx.serialization.KSerializer<R>,
    ): R? {
        val id = mutex.withLock { ++requestId }
        val deferred = CompletableDeferred<JsonElement?>()

        val paramsJson =
            if (params != null && paramsSerializer != null) {
                json.encodeToJsonElement(paramsSerializer, params)
            } else {
                null
            }
        val request = JsonRpcRequest(id, method, paramsJson)

        mutex.withLock {
            if (transportFailure != null) return null
            pendingRequests[id] = deferred
        }
        try {
            val result =
                withTimeoutOrNull(config.requestTimeoutMillis) {
                    send(request)
                    deferred.await()
                }
            if (result == null && !deferred.isCompleted) mutex.withLock { timeoutCount.value++ }
            return result?.let { json.decodeFromJsonElement(resultSerializer, it) }
        } finally {
            // Responses and transport failures already remove their entries. Cover failed
            // writes and cancellation during send as well as while waiting for a reply.
            if (!deferred.isCompleted) withContext(NonCancellable) { abandonRequest(id) }
        }
    }

    private suspend fun abandonRequest(id: Int) {
        mutex.withLock { pendingRequests.remove(id) } ?: return
        runCatching {
            withTimeoutOrNull(500) {
                sendNotification(LspMethod.CANCEL_REQUEST, CancelParams(id), CancelParams.serializer())
            }
        }.onFailure {
            // Cancellation is best effort once the request is abandoned.
        }
    }

    /** Send an initialized server an extension notification with a structured payload. */
    public suspend fun notifyExtension(
        method: String,
        params: JsonObject,
    ) {
        check(isInitialized)
        send(JsonRpcNotification(method, params))
    }

    private suspend fun <P> sendNotification(
        method: String,
        params: P?,
        paramsSerializer: kotlinx.serialization.KSerializer<P>?,
    ) {
        val paramsJson =
            if (params != null && paramsSerializer != null) {
                json.encodeToJsonElement(paramsSerializer, params)
            } else {
                null
            }
        val notification = JsonRpcNotification(method, paramsJson)
        send(notification)
    }

    /** Hands [message] to the transport; nothing is written once the server stopped answering. */
    private suspend fun send(message: JsonRpcMessage) {
        if (transportFailure != null) return
        transport.send(message)
    }

    // ========================================================================
    // Text Document Sync
    // ========================================================================

    /**
     * Notify the server that a document was opened.
     */
    public suspend fun didOpen(params: DidOpenTextDocumentParams) {
        mutex.withLock {
            reportsByDocument[params.textDocument.uri] = IncrementalReports()
            workspaceRevision = Any()
            openVersions[params.textDocument.uri] = params.textDocument.version
            diagnosticReports[params.textDocument.uri] = MutableStateFlow(null)
        }
        sendNotification(LspMethod.DID_OPEN, params, DidOpenTextDocumentParams.serializer())
        scheduleDiagnostics(params.textDocument.uri)
    }

    /**
     * Notify the server that a document was changed.
     */
    public suspend fun didChange(params: DidChangeTextDocumentParams) {
        mutex.withLock {
            workspaceRevision = Any()
            openVersions[params.textDocument.uri] = params.textDocument.version
            diagnosticReports[params.textDocument.uri] = MutableStateFlow(null)
        }
        sendNotification(LspMethod.DID_CHANGE, params, DidChangeTextDocumentParams.serializer())
        scheduleDiagnostics(params.textDocument.uri)
    }

    /**
     * Notify the server that a document was saved.
     */
    public suspend fun didSave(params: DidSaveTextDocumentParams) {
        mutex.withLock { workspaceRevision = Any() }
        sendNotification(LspMethod.DID_SAVE, params, DidSaveTextDocumentParams.serializer())
        scheduleDiagnostics(params.textDocument.uri)
    }

    /**
     * Notify the server that a document was closed.
     */
    public suspend fun didClose(params: DidCloseTextDocumentParams) {
        mutex.withLock {
            workspaceRevision = Any()
            reportsByDocument.remove(params.textDocument.uri)
            openVersions.remove(params.textDocument.uri)
            diagnosticReports.remove(params.textDocument.uri)
            pendingDiagnostics.remove(params.textDocument.uri)?.cancel()
        }
        sendNotification(LspMethod.DID_CLOSE, params, DidCloseTextDocumentParams.serializer())
    }

    // ========================================================================
    // Language Features
    // ========================================================================

    /**
     * Request completions at a position.
     */
    public suspend fun completion(params: CompletionParams): LspCompletionList? =
        sendRequest(
            LspMethod.COMPLETION,
            params,
            CompletionParams.serializer(),
            LspCompletionResultSerializer,
        )

    /**
     * Ask the server to fill in the lazily provided parts of a completion item
     * (documentation, detail, additional edits). Returns null when the server has nothing.
     */
    public suspend fun resolveCompletionItem(item: LspCompletionItem): LspCompletionItem? =
        sendRequest(
            LspMethod.COMPLETION_RESOLVE,
            item,
            LspCompletionItem.serializer(),
            LspCompletionItem.serializer(),
        )

    /**
     * Request hover information at a position.
     */
    public suspend fun hover(params: TextDocumentPositionParams): LspHover? =
        sendRequest(
            LspMethod.HOVER,
            params,
            TextDocumentPositionParams.serializer(),
            LspHover.serializer(),
        )

    /**
     * Request signature help at a position.
     */
    public suspend fun signatureHelp(params: SignatureHelpParams): LspSignatureHelp? =
        sendRequest(
            LspMethod.SIGNATURE_HELP,
            params,
            SignatureHelpParams.serializer(),
            LspSignatureHelp.serializer(),
        )

    /** Fetch a JDT document from this server, preserving its complete opaque identifier. */
    public suspend fun javaLibraryContent(uri: String): String? {
        require(uri.startsWith("jdt://contents/"))
        val document = TextDocumentIdentifier(uri)
        if (serverCapabilities
                ?.workspace
                ?.textDocumentContent
                ?.schemes
                ?.contains("jdt") == true
        ) {
            try {
                return sendRequest(
                    "workspace/textDocumentContent",
                    document,
                    TextDocumentIdentifier.serializer(),
                    TextDocumentContentResult.serializer(),
                )?.text
            } catch (error: LspException) {
                if (error.code != JsonRpcError.METHOD_NOT_FOUND) throw error
            }
        }
        return sendRequest("java/classFileContents", document, TextDocumentIdentifier.serializer(), String.serializer())
    }

    /**
     * Request definition locations for a symbol.
     */
    public suspend fun definition(params: TextDocumentPositionParams): List<LspLocation>? =
        sendRequest(
            LspMethod.DEFINITION,
            params,
            TextDocumentPositionParams.serializer(),
            LspLocationsResultSerializer,
        )

    /**
     * Request type definition locations for a symbol.
     */
    public suspend fun typeDefinition(params: TextDocumentPositionParams): List<LspLocation>? =
        sendRequest(
            LspMethod.TYPE_DEFINITION,
            params,
            TextDocumentPositionParams.serializer(),
            LspLocationsResultSerializer,
        )

    override suspend fun prepareCallHierarchy(params: TextDocumentPositionParams): List<LspCallHierarchyItem> =
        sendRequest(
            LspMethod.CALL_HIERARCHY_PREPARE,
            params,
            TextDocumentPositionParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspCallHierarchyItem.serializer()),
        ).orEmpty()

    override suspend fun callHierarchyIncomingCalls(
        params: CallHierarchyIncomingCallsParams,
    ): List<LspCallHierarchyIncomingCall> =
        sendRequest(
            LspMethod.CALL_HIERARCHY_INCOMING,
            params,
            CallHierarchyIncomingCallsParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspCallHierarchyIncomingCall.serializer()),
        ).orEmpty()

    override suspend fun callHierarchyOutgoingCalls(
        params: CallHierarchyOutgoingCallsParams,
    ): List<LspCallHierarchyOutgoingCall> =
        sendRequest(
            LspMethod.CALL_HIERARCHY_OUTGOING,
            params,
            CallHierarchyOutgoingCallsParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspCallHierarchyOutgoingCall.serializer()),
        ).orEmpty()

    override suspend fun prepareTypeHierarchy(params: TextDocumentPositionParams): List<LspTypeHierarchyItem> =
        sendRequest(
            LspMethod.TYPE_HIERARCHY_PREPARE,
            params,
            TextDocumentPositionParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspTypeHierarchyItem.serializer()),
        ).orEmpty()

    override suspend fun typeHierarchySupertypes(params: TypeHierarchySupertypesParams): List<LspTypeHierarchyItem> =
        sendRequest(
            LspMethod.TYPE_HIERARCHY_SUPERTYPES,
            params,
            TypeHierarchySupertypesParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspTypeHierarchyItem.serializer()),
        ).orEmpty()

    override suspend fun typeHierarchySubtypes(params: TypeHierarchySubtypesParams): List<LspTypeHierarchyItem> =
        sendRequest(
            LspMethod.TYPE_HIERARCHY_SUBTYPES,
            params,
            TypeHierarchySubtypesParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspTypeHierarchyItem.serializer()),
        ).orEmpty()

    /**
     * Request implementation locations for an interface/abstract method.
     */
    public suspend fun implementation(params: TextDocumentPositionParams): List<LspLocation>? =
        sendRequest(
            LspMethod.IMPLEMENTATION,
            params,
            TextDocumentPositionParams.serializer(),
            LspLocationsResultSerializer,
        )

    /**
     * Request reference locations for a symbol.
     */
    public suspend fun references(params: ReferenceParams): List<LspLocation>? =
        sendRequest(
            LspMethod.REFERENCES,
            params,
            ReferenceParams.serializer(),
            LspLocationsResultSerializer,
        )

    /**
     * Request document symbols.
     */
    public suspend fun documentSymbols(params: DocumentSymbolParams): List<LspDocumentSymbol>? =
        sendRequest(
            LspMethod.DOCUMENT_SYMBOL,
            params,
            DocumentSymbolParams.serializer(),
            LspDocumentSymbolResultSerializer,
        )

    /**
     * Search the workspace for symbols matching a query.
     */
    public suspend fun workspaceSymbols(params: WorkspaceSymbolParams): List<LspSymbolInformation>? =
        sendRequest(
            LspMethod.WORKSPACE_SYMBOL,
            params,
            WorkspaceSymbolParams.serializer(),
            LspWorkspaceSymbolResultSerializer,
        )

    /**
     * Request document highlights for a symbol (same symbol occurrences in file).
     */
    public suspend fun documentHighlight(params: TextDocumentPositionParams): List<LspDocumentHighlight>? =
        sendRequest(
            LspMethod.DOCUMENT_HIGHLIGHT,
            params,
            TextDocumentPositionParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspDocumentHighlight.serializer()),
        )

    /** Resolve the selected action without asking the server to execute commands. */
    public suspend fun resolveCodeAction(action: LspCodeAction): LspCodeAction? =
        sendRequest("codeAction/resolve", action, LspCodeAction.serializer(), LspCodeAction.serializer())

    /** Read a rename range, including the range-with-placeholder form. */
    public suspend fun prepareRename(params: TextDocumentPositionParams): LspRange? {
        val result =
            sendRequest(
                "textDocument/prepareRename",
                params,
                TextDocumentPositionParams.serializer(),
                JsonObject.serializer(),
            ) ?: return null
        val range = result["range"] as? JsonObject ?: result
        if ("start" !in range || "end" !in range) return null
        return json.decodeFromJsonElement(LspRange.serializer(), range)
    }

    /** Request the complete set of edits for a symbol rename. */
    public suspend fun rename(params: RenameParams): LspWorkspaceEdit? =
        sendRequest("textDocument/rename", params, RenameParams.serializer(), LspWorkspaceEdit.serializer())

    /**
     * Request code actions.
     */
    public suspend fun codeActions(params: CodeActionParams): List<LspCodeAction>? =
        sendRequest(
            LspMethod.CODE_ACTION,
            params,
            CodeActionParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspCodeAction.serializer()),
        )

    /**
     * Request document formatting.
     */
    public suspend fun formatting(params: DocumentFormattingParams): List<LspTextEdit>? =
        sendRequest(
            LspMethod.FORMATTING,
            params,
            DocumentFormattingParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspTextEdit.serializer()),
        )

    // ========================================================================
    // Semantic Tokens
    // ========================================================================

    /**
     * Request full semantic tokens for a document.
     *
     * Returns semantic tokens for the entire document, which can be used
     * to provide more accurate syntax highlighting based on semantic analysis.
     */
    public suspend fun semanticTokensFull(params: SemanticTokensParams): SemanticTokens? {
        if (!tokenDeltas) return fullTokens(params)
        val uri = params.textDocument.uri
        val state = mutex.withLock { reportsByDocument[uri] } ?: return fullTokens(params)
        return state.tokens.withLock {
            val previous = state.lastTokens
            val delta = previous?.let { tokenUpdate(uri, it) }
            val result = delta ?: fullTokens(params)
            state.lastTokens =
                result?.takeIf { it.resultId != null && it.data.size <= 100_000 && it.data.size % 5 == 0 }
            result
        }
    }

    private suspend fun tokenUpdate(
        uri: String,
        previous: SemanticTokens,
    ): SemanticTokens? {
        val input =
            buildJsonObject {
                putJsonObject("textDocument") { put("uri", uri) }
                put("previousResultId", requireNotNull(previous.resultId))
            }
        return try {
            sendRequest(LspMethod.SEMANTIC_TOKENS_DELTA, input, JsonObject.serializer(), TokenReply.serializer())
                ?.applyTo(previous)
        } catch (_: LspException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun fullTokens(params: SemanticTokensParams): SemanticTokens? =
        sendRequest(
            LspMethod.SEMANTIC_TOKENS_FULL,
            params,
            SemanticTokensParams.serializer(),
            SemanticTokens.serializer(),
        )

    /**
     * Request semantic tokens for a range within a document.
     *
     * More efficient than full tokens when only a portion of the document
     * is visible or needs updating.
     */
    public suspend fun semanticTokensRange(params: SemanticTokensRangeParams): SemanticTokens? =
        sendRequest(
            LspMethod.SEMANTIC_TOKENS_RANGE,
            params,
            SemanticTokensRangeParams.serializer(),
            SemanticTokens.serializer(),
        )

    /**
     * Request inline type and parameter hints for a document range.
     *
     * @return Inlay hints reported by the server, or null when the server does not support them.
     */
    public suspend fun inlayHint(params: InlayHintParams): List<LspInlayHint>? =
        sendRequest(
            LspMethod.INLAY_HINT,
            params,
            InlayHintParams.serializer(),
            kotlinx.serialization.builtins.ListSerializer(LspInlayHint.serializer()),
        )

    // ========================================================================
    // Lifecycle
    // ========================================================================

    private val shutdownParams: JsonObject? = if (config.requiresShutdownParams) JsonObject(emptyMap()) else null

    /** Give a server a bounded grace period before closing its transport. */
    public suspend fun shutdown() {
        // Some servers cancel their own reply during shutdown. Do not hold the project
        // server manager for the full indexing timeout while other roots wait to stop.
        withTimeoutOrNull(SHUTDOWN_TIMEOUT_MS) {
            sendRequest(
                LspMethod.SHUTDOWN,
                shutdownParams,
                JsonObject.serializer(),
                JsonElement.serializer(),
            )
        }
    }

    /**
     * Exit the server.
     */
    public suspend fun exit() {
        send(JsonRpcNotification(LspMethod.EXIT, shutdownParams))
    }

    /**
     * Stop the client.
     */
    public suspend fun stop() {
        try {
            if (_isInitialized) {
                shutdown()
                exit()
            }
        } finally {
            // A server that is already gone makes shutdown() throw; the transport must
            // still be torn down.
            transport.close()
            scope.cancel()
        }
    }
}

/**
 * LSP exception.
 */
public class LspException(
    public val code: Int,
    override val message: String,
) : Exception(message)

internal fun configurationSections(
    settings: JsonObject?,
    items: List<JsonElement>,
): JsonArray =
    JsonArray(
        items.map { item ->
            val section = ((item as? JsonObject)?.get("section") as? JsonPrimitive)?.content
            resolveSection(settings, section) ?: JsonNull
        },
    )

private fun resolveSection(
    settings: JsonObject?,
    section: String?,
): JsonElement? {
    if (settings == null || section.isNullOrEmpty()) return settings
    val pipe = section.indexOf('|')
    val language = if (pipe >= 0) section.substring(0, pipe) else null
    val path = if (pipe >= 0) section.substring(pipe + 1) else section
    val keys = path.split('.').filter { it.isNotEmpty() }

    fun walk(root: JsonElement?): JsonElement? {
        var current: JsonElement? = root
        for (key in keys) current = (current as? JsonObject)?.get(key)
        return current
    }

    val candidates =
        buildList {
            if (language != null) add(walk(settings[language]))
            add(walk(settings))
            add(settings[path])
            if (language != null) add(settings["$language.$path"])
        }
    return candidates.firstOrNull { it != null && it !is JsonNull }
}

private const val SHUTDOWN_TIMEOUT_MS = 2_000L
private const val DIAGNOSTIC_DELAY_MS = 350L
