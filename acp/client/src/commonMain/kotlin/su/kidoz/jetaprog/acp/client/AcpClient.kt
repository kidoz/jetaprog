package su.kidoz.jetaprog.acp.client

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpDiagnostic
import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpMethod
import su.kidoz.jetaprog.acp.protocol.AcpNotificationHandler
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpRequestHandler
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.AuthenticateRequest
import su.kidoz.jetaprog.acp.protocol.CancelNotification
import su.kidoz.jetaprog.acp.protocol.ClientCapabilities
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.CreateElicitationRequest
import su.kidoz.jetaprog.acp.protocol.CreateElicitationResponse
import su.kidoz.jetaprog.acp.protocol.CreateTerminalRequest
import su.kidoz.jetaprog.acp.protocol.DeleteSessionRequest
import su.kidoz.jetaprog.acp.protocol.Implementation
import su.kidoz.jetaprog.acp.protocol.InitializeRequest
import su.kidoz.jetaprog.acp.protocol.InitializeResponse
import su.kidoz.jetaprog.acp.protocol.KillTerminalRequest
import su.kidoz.jetaprog.acp.protocol.ListSessionsRequest
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.LoadSessionRequest
import su.kidoz.jetaprog.acp.protocol.LoadSessionResponse
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.NewSessionRequest
import su.kidoz.jetaprog.acp.protocol.NewSessionResponse
import su.kidoz.jetaprog.acp.protocol.PromptRequest
import su.kidoz.jetaprog.acp.protocol.PromptResponse
import su.kidoz.jetaprog.acp.protocol.ReadTextFileRequest
import su.kidoz.jetaprog.acp.protocol.ReleaseTerminalRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SetSessionBooleanConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigResponse
import su.kidoz.jetaprog.acp.protocol.SetSessionModeRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionModelRequest
import su.kidoz.jetaprog.acp.protocol.TerminalOutputRequest
import su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitRequest
import su.kidoz.jetaprog.acp.protocol.WriteTextFileRequest

/**
 * The editor (Client) side of the Agent Client Protocol.
 *
 * Drives an external coding agent over [transport]: negotiates capabilities,
 * manages sessions, sends prompts, and exposes streamed [sessionUpdates]. Agent
 * callbacks (file system, permissions, terminals) are delegated to [handler].
 */
public class AcpClient(
    transport: AcpTransport,
    scope: CoroutineScope,
    private val capabilities: ClientCapabilities = ClientCapabilities(),
    private val clientInfo: Implementation? = null,
    private val handler: AcpClientHandler = object : AcpClientHandler {},
) {
    private val json: Json = AcpConnection.defaultJson

    private val _sessionUpdates = MutableSharedFlow<SessionNotification>(extraBufferCapacity = 64)

    /**
     * Best-effort stream of `session/update` notifications for optional observers.
     *
     * Up to 64 updates are buffered per slow collector; once that buffer is full,
     * new updates are dropped for every collector so observation never stalls the
     * connection. Updates are not replayed to new collectors. Use
     * [AcpClientHandler.sessionUpdate] for reliable, wire-ordered handling that must
     * finish before [prompt] or [loadSession] completes.
     */
    public val sessionUpdates: SharedFlow<SessionNotification> = _sessionUpdates.asSharedFlow()

    private var agentCapabilities: InitializeResponse? = null

    /** The agent's `initialize` response, available after [initialize]. */
    public val initializeResponse: InitializeResponse?
        get() = agentCapabilities

    /**
     * Whether the connection is still able to carry requests.
     *
     * Becomes `false` when the agent process exits or [close] is called.
     */
    public val isOpen: Boolean
        get() = connection.isOpen

    private val connection =
        AcpConnection(
            transport = transport,
            scope = scope,
            json = json,
            requestHandler = AcpRequestHandler { method, params -> handleAgentRequest(method, params) },
            notificationHandler = AcpNotificationHandler { method, params -> handleAgentNotification(method, params) },
            diagnosticHandler = handler::protocolDiagnostic,
        )

    /** Snapshot of payload-free traffic and backlog counters. */
    public val metrics: su.kidoz.jetaprog.acp.protocol.AcpConnectionMetrics
        get() = connection.metrics.value

    /**
     * Starts listening and performs the `initialize` handshake.
     */
    public suspend fun initialize(): InitializeResponse {
        connection.start()
        try {
            val request = InitializeRequest(clientCapabilities = capabilities, clientInfo = clientInfo)
            val result = connection.sendRequest(AcpMethod.INITIALIZE, encode(InitializeRequest.serializer(), request))
            val response = decode(InitializeResponse.serializer(), result)
            if (response.protocolVersion != AcpMethod.PROTOCOL_VERSION) {
                throw AcpRequestException(
                    AcpError.INVALID_REQUEST,
                    "Unsupported ACP protocol version ${response.protocolVersion}; supported version is ${AcpMethod.PROTOCOL_VERSION}",
                )
            }
            agentCapabilities = response
            return response
        } catch (e: Exception) {
            agentCapabilities = null
            withContext(NonCancellable) { runCatching { connection.close() } }
            throw e
        }
    }

    /**
     * Authenticates with the agent using an advertised authentication [methodId].
     */
    public suspend fun authenticate(methodId: String) {
        connection.sendRequest(
            AcpMethod.AUTHENTICATE,
            encode(AuthenticateRequest.serializer(), AuthenticateRequest(methodId)),
        )
    }

    /**
     * Creates a new session rooted at [cwd].
     */
    public suspend fun newSession(
        cwd: String,
        mcpServers: List<McpServer> = emptyList(),
    ): NewSessionResponse {
        val result =
            connection.sendRequest(
                AcpMethod.SESSION_NEW,
                encode(NewSessionRequest.serializer(), NewSessionRequest(cwd, mcpServers)),
            )
        return decode(NewSessionResponse.serializer(), result)
    }

    /** Returns one page of sessions for an absolute working directory. */
    public suspend fun listSessions(
        cwd: String,
        cursor: String? = null,
    ): ListSessionsResponse {
        check(initializeResponse?.agentCapabilities?.sessionCapabilities?.list != null)
        val result =
            connection.sendRequest(
                AcpMethod.SESSION_LIST,
                encode(ListSessionsRequest.serializer(), ListSessionsRequest(cwd, cursor)),
            )
        return decode(ListSessionsResponse.serializer(), result)
    }

    /** Removes a session from the agent listing. A missing session is already removed. */
    public suspend fun deleteSession(sessionId: String) {
        check(initializeResponse?.agentCapabilities?.sessionCapabilities?.delete != null)
        try {
            connection.sendRequest(
                AcpMethod.SESSION_DELETE,
                encode(DeleteSessionRequest.serializer(), DeleteSessionRequest(sessionId)),
            )
        } catch (e: AcpRequestException) {
            if (e.code != AcpError.RESOURCE_NOT_FOUND) throw e
        }
    }

    /**
     * Loads a previously created session and replays its history as
     * `session/update` notifications.
     *
     * Only call this when the agent advertises `loadSession` in its capabilities.
     */
    public suspend fun loadSession(
        sessionId: String,
        cwd: String,
        mcpServers: List<McpServer> = emptyList(),
    ): LoadSessionResponse {
        val result =
            connection.sendRequest(
                AcpMethod.SESSION_LOAD,
                encode(LoadSessionRequest.serializer(), LoadSessionRequest(sessionId, cwd, mcpServers)),
                awaitNotifications = true,
            )
        return decode(LoadSessionResponse.serializer(), result)
    }

    /**
     * Sends a prompt and suspends until the turn ends.
     */
    public suspend fun prompt(
        sessionId: String,
        blocks: List<ContentBlock>,
    ): PromptResponse {
        val result =
            connection.sendRequest(
                AcpMethod.SESSION_PROMPT,
                encode(PromptRequest.serializer(), PromptRequest(sessionId, blocks)),
                awaitNotifications = true,
            )
        return decode(PromptResponse.serializer(), result)
    }

    /**
     * Sends a plain-text prompt, a convenience over [prompt].
     */
    public suspend fun promptText(
        sessionId: String,
        text: String,
    ): PromptResponse = prompt(sessionId, listOf(ContentBlock.Text(text)))

    /**
     * Switches the active mode of [sessionId].
     */
    public suspend fun setMode(
        sessionId: String,
        modeId: String,
    ) {
        connection.sendRequest(
            AcpMethod.SESSION_SET_MODE,
            encode(SetSessionModeRequest.serializer(), SetSessionModeRequest(sessionId, modeId)),
        )
    }

    /**
     * Selects the model for [sessionId].
     *
     * `session/set_model` is marked unstable in ACP, so agents may reject it.
     */
    public suspend fun setModel(
        sessionId: String,
        modelId: String,
    ) {
        connection.sendRequest(
            AcpMethod.SESSION_SET_MODEL,
            encode(SetSessionModelRequest.serializer(), SetSessionModelRequest(sessionId, modelId)),
        )
    }

    /** Changes one select setting and returns the complete authoritative configuration. */
    public suspend fun setConfigOption(
        sessionId: String,
        configId: String,
        value: String,
    ): SetSessionConfigResponse {
        val result =
            connection.sendRequest(
                AcpMethod.SESSION_SET_CONFIG_OPTION,
                encode(SetSessionConfigRequest.serializer(), SetSessionConfigRequest(sessionId, configId, value)),
            )
        return decode(SetSessionConfigResponse.serializer(), result)
    }

    /** Changes a boolean setting; requires the client boolean configuration capability. */
    public suspend fun setConfigOption(
        sessionId: String,
        configId: String,
        value: Boolean,
    ): SetSessionConfigResponse {
        check(
            capabilities.session?.configOptions?.boolean != null,
        ) { "Boolean configuration support was not advertised" }
        val result =
            connection.sendRequest(
                AcpMethod.SESSION_SET_CONFIG_OPTION,
                encode(
                    SetSessionBooleanConfigRequest.serializer(),
                    SetSessionBooleanConfigRequest(sessionId, configId, value),
                ),
            )
        return decode(SetSessionConfigResponse.serializer(), result)
    }

    /**
     * Requests cancellation of the in-flight turn for [sessionId].
     */
    public suspend fun cancel(sessionId: String) {
        connection.sendNotification(
            AcpMethod.SESSION_CANCEL,
            encode(CancelNotification.serializer(), CancelNotification(sessionId)),
        )
    }

    /**
     * Closes the connection to the agent.
     */
    public suspend fun close() {
        connection.close()
    }

    private suspend fun handleAgentRequest(
        method: String,
        params: JsonElement?,
    ): JsonElement =
        when (method) {
            AcpMethod.ELICITATION_CREATE -> {
                val request = decode(CreateElicitationRequest.serializer(), params)
                if (request.mode != "form" || capabilities.elicitation?.form == null) {
                    throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "Elicitation mode not supported")
                }
                encodeResult(CreateElicitationResponse.serializer(), handler.createElicitation(request))
            }

            AcpMethod.FS_READ_TEXT_FILE -> {
                encodeResult(
                    su.kidoz.jetaprog.acp.protocol.ReadTextFileResponse
                        .serializer(),
                    handler.readTextFile(decode(ReadTextFileRequest.serializer(), params)),
                )
            }

            AcpMethod.FS_WRITE_TEXT_FILE -> {
                handler.writeTextFile(decode(WriteTextFileRequest.serializer(), params))
                emptyResult()
            }

            AcpMethod.SESSION_REQUEST_PERMISSION -> {
                encodeResult(
                    su.kidoz.jetaprog.acp.protocol.RequestPermissionResponse
                        .serializer(),
                    handler.requestPermission(decode(RequestPermissionRequest.serializer(), params)),
                )
            }

            AcpMethod.TERMINAL_CREATE -> {
                encodeResult(
                    su.kidoz.jetaprog.acp.protocol.CreateTerminalResponse
                        .serializer(),
                    handler.createTerminal(decode(CreateTerminalRequest.serializer(), params)),
                )
            }

            AcpMethod.TERMINAL_OUTPUT -> {
                encodeResult(
                    su.kidoz.jetaprog.acp.protocol.TerminalOutputResponse
                        .serializer(),
                    handler.terminalOutput(decode(TerminalOutputRequest.serializer(), params)),
                )
            }

            AcpMethod.TERMINAL_WAIT_FOR_EXIT -> {
                encodeResult(
                    su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitResponse
                        .serializer(),
                    handler.waitForTerminalExit(decode(WaitForTerminalExitRequest.serializer(), params)),
                )
            }

            AcpMethod.TERMINAL_KILL -> {
                handler.killTerminal(decode(KillTerminalRequest.serializer(), params))
                emptyResult()
            }

            AcpMethod.TERMINAL_RELEASE -> {
                handler.releaseTerminal(decode(ReleaseTerminalRequest.serializer(), params))
                emptyResult()
            }

            else -> {
                throw AcpRequestException(AcpError.METHOD_NOT_FOUND, "Method not found: $method")
            }
        }

    private suspend fun handleAgentNotification(
        method: String,
        params: JsonElement?,
    ) {
        if (method == AcpMethod.SESSION_UPDATE && params != null) {
            val notification =
                try {
                    decode(SessionNotification.serializer(), params)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    handler.protocolDiagnostic(AcpDiagnostic.UNSUPPORTED_OR_MALFORMED_UPDATE)
                    return
                }
            handler.sessionUpdate(notification)
            _sessionUpdates.tryEmit(notification)
        }
    }

    private fun <T> encode(
        serializer: kotlinx.serialization.KSerializer<T>,
        value: T,
    ): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun <T> encodeResult(
        serializer: kotlinx.serialization.KSerializer<T>,
        value: T,
    ): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun <T> decode(
        serializer: kotlinx.serialization.KSerializer<T>,
        element: JsonElement?,
    ): T {
        val payload = element ?: throw AcpRequestException(AcpError.INVALID_PARAMS, "Missing params")
        return json.decodeFromJsonElement(serializer, payload)
    }

    private fun emptyResult(): JsonElement = JsonObject(emptyMap())
}
