package su.kidoz.jetaprog.acp.adapters.zcode

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.acp.adapters.common.ProviderAdapter
import su.kidoz.jetaprog.acp.adapters.common.inProcessAdapter
import su.kidoz.jetaprog.acp.adapters.common.launchProvider
import su.kidoz.jetaprog.acp.adapters.common.runStandaloneAdapter
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpNotificationHandler
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpRequestHandler
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.AgentCapabilities
import su.kidoz.jetaprog.acp.protocol.AgentSessionCapabilities
import su.kidoz.jetaprog.acp.protocol.CancelNotification
import su.kidoz.jetaprog.acp.protocol.Implementation
import su.kidoz.jetaprog.acp.protocol.InitializeRequest
import su.kidoz.jetaprog.acp.protocol.InitializeResponse
import su.kidoz.jetaprog.acp.protocol.ListSessionsRequest
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.LoadSessionRequest
import su.kidoz.jetaprog.acp.protocol.LoadSessionResponse
import su.kidoz.jetaprog.acp.protocol.McpCapabilities
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.NewSessionRequest
import su.kidoz.jetaprog.acp.protocol.NewSessionResponse
import su.kidoz.jetaprog.acp.protocol.PromptCapabilities
import su.kidoz.jetaprog.acp.protocol.PromptRequest
import su.kidoz.jetaprog.acp.protocol.PromptResponse
import su.kidoz.jetaprog.acp.protocol.SessionFeatureCapability
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigResponse
import su.kidoz.jetaprog.acp.protocol.SetSessionModeRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionModelRequest
import su.kidoz.jetaprog.acp.protocol.StopReason
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Connects an in-memory ACP server to the installed ZCode CLI for one checkout. */
public suspend fun openZCodeAdapter(config: StdioAgentConfig): AcpTransport =
    inProcessAdapter { scope, disconnect -> startZCode(config, scope, disconnect) }

/** Runs an ACP v1 server. Arguments are the CLI executable or Node and the bundle path. */
public fun main(args: Array<String>) {
    val command = args.toList().ifEmpty { listOf("zcode") }
    val config = StdioAgentConfig(command, File(".").canonicalPath)
    runStandaloneAdapter { scope, disconnect -> startZCode(config, scope, disconnect) }
}

private suspend fun startZCode(
    config: StdioAgentConfig,
    scope: CoroutineScope,
    disconnect: () -> Unit,
): ZCodeAdapter {
    val workspace = File(config.workingDirectory ?: ".").canonicalFile
    val process = launchProvider(config.copy(command = config.command + listOf("app-server", "--stdio")))
    return ZCodeAdapter(process, scope, workspace, disconnect)
}

/** ZCode uses JSON lines but rejects the JSON-RPC version member, including in callback replies. */
private class ZCodeWire(
    private val process: AcpTransport,
    disconnect: () -> Unit,
) : AcpTransport by process {
    override val incoming = process.incoming.onCompletion { disconnect() }

    override suspend fun send(line: String) {
        val message = Json.parseToJsonElement(line).jsonObject
        process.send(JsonObject(message - "jsonrpc").toString())
    }
}

internal class ZCodeAdapter(
    transport: AcpTransport,
    scope: CoroutineScope,
    private val workspace: File,
    disconnect: () -> Unit,
) : ProviderAdapter {
    private val sessions = ConcurrentHashMap<String, ZCodeSettings>()
    private val controls = Mutex()
    private val active = ConcurrentHashMap<String, ZCodeTurn>()
    private val rpc =
        AcpConnection(
            ZCodeWire(transport) {
                active.values.forEach { it.fail("ZCode disconnected") }
                disconnect()
            },
            scope,
            requestHandler =
                AcpRequestHandler { method, params ->
                    val fields = params as? JsonObject ?: JsonObject(emptyMap())
                    zcodeCallback(method, fields, active[fields.string("sessionId").orEmpty()])
                },
            notificationHandler =
                AcpNotificationHandler { method, params ->
                    val fields = params as? JsonObject
                    if (method == "session/event" && fields != null) {
                        active[fields.string("sessionId").orEmpty()]?.receive(fields)
                    }
                },
            diagnosticHandler = { active.values.forEach { it.fail("Invalid ZCode event stream") } },
        )

    init {
        rpc.start()
    }

    override suspend fun initialize(request: InitializeRequest): InitializeResponse =
        InitializeResponse(
            agentInfo = Implementation("jetaprog-zcode"),
            agentCapabilities =
                AgentCapabilities(
                    loadSession = true,
                    promptCapabilities = PromptCapabilities(image = true, embeddedContext = true),
                    mcpCapabilities = McpCapabilities(http = true),
                    sessionCapabilities = AgentSessionCapabilities(list = SessionFeatureCapability),
                ),
        )

    private suspend fun call(
        method: String,
        params: JsonObject,
    ): JsonObject {
        val result =
            withTimeoutOrNull(15_000) {
                requireNotNull(rpc.sendRequest(method, params, awaitNotifications = true) as? JsonObject) {
                    "Invalid ZCode response to $method"
                }
            }
        if (result == null) {
            close()
            error("ZCode timed out during $method")
        }
        return result
    }

    private fun checkout(cwd: String): JsonObject {
        require(File(cwd).isAbsolute && File(cwd).canonicalFile == workspace) { "Expected the active checkout" }
        return buildJsonObject {
            put("workspacePath", workspace.path)
            put("workspaceKey", workspace.path)
        }
    }

    override suspend fun listSessions(request: ListSessionsRequest): ListSessionsResponse {
        require(request.cursor == null) { "Unexpected ZCode history cursor" }
        val page = call("session/list", buildJsonObject { put("workspace", checkout(request.cwd)) })
        return page.history(workspace)
    }

    // A long-lived app-server can outlive changes to ZCode's personal providers.
    private suspend fun refreshProviders() {
        try {
            val result = call("provider/refreshRegistry", buildJsonObject { put("reason", "session-open") })
            check(result.string("refreshed") == "true") { "ZCode did not refresh its providers." }
        } catch (failure: AcpRequestException) {
            // Older protocol servers only supply the catalog in the session snapshot.
            if (failure.code != AcpError.METHOD_NOT_FOUND) {
                throw AcpRequestException(failure.code, "Cannot refresh ZCode providers. Check ZCode model settings.")
            }
        }
    }

    private suspend fun open(
        cwd: String,
        servers: List<McpServer>,
        id: String? = null,
    ): JsonObject {
        val params =
            buildJsonObject {
                put("workspace", checkout(cwd))
                if (id == null) put("mode", "build") else put("sessionId", id)
                if (servers.isNotEmpty()) put("mcpServers", Json.encodeToJsonElement(servers))
            }
        refreshProviders()
        val response = call(if (id == null) "session/create" else "session/resume", params)
        val sessionId = response.verifySession(workspace, id)
        val subscription =
            call(
                "session/subscribe",
                buildJsonObject {
                    put("sessionId", sessionId)
                    put("deliveryKind", "desktop-continuous")
                },
            )
        check(subscription.string("sessionId") == sessionId) { "Unexpected ZCode subscription" }
        sessions[sessionId] = ZCodeSettings(response)
        return response
    }

    override suspend fun newSession(request: NewSessionRequest): NewSessionResponse {
        val response = open(request.cwd, request.mcpServers)
        val id = requireNotNull(response.obj("session")?.string("sessionId"))
        val settings = sessions.getValue(id)
        return NewSessionResponse(id, settings.models, buildMode, settings.options)
    }

    override suspend fun sessionCreated(session: AcpAgentSession) {
        sessions.getValue(session.sessionId).publish(session)
    }

    override suspend fun loadSession(
        request: LoadSessionRequest,
        session: AcpAgentSession,
    ): LoadSessionResponse {
        val id = request.sessionId
        check(!active.containsKey(id)) { "Finish the current ZCode turn first" }
        val list = listSessions(ListSessionsRequest(request.cwd))
        require(list.sessions.any { it.sessionId == id }) { "ZCode session unavailable in this checkout" }
        val response = open(request.cwd, request.mcpServers, id)
        response.replay(session)
        val settings = sessions.getValue(id)
        settings.publish(session)
        return LoadSessionResponse(settings.models, buildMode, settings.options)
    }

    override suspend fun setMode(request: SetSessionModeRequest) {
        require(sessions.containsKey(request.sessionId) && request.modeId == "build") { "ZCode requires Build mode" }
    }

    override suspend fun setModel(request: SetSessionModelRequest) {
        change(request.sessionId, "model", request.modelId)
    }

    override suspend fun setConfigOption(request: SetSessionConfigRequest): SetSessionConfigResponse =
        SetSessionConfigResponse(change(request.sessionId, request.configId, request.value).options.orEmpty())

    private suspend fun change(
        id: String,
        key: String,
        value: String,
    ): ZCodeSettings =
        controls.withLock {
            check(!active.containsKey(id)) { "Wait for ZCode to finish before changing settings" }
            val previous = requireNotNull(sessions[id]) { "Unknown ZCode session" }
            if (key == "mode" && value == "build") return@withLock previous
            val state = call("session/read", sessionParams(id))
            state.verifySession(workspace, id)
            val settings = ZCodeSettings(state, previous)
            val method = if (key == "model") "session/setModel" else "session/setThoughtLevel"
            val result = call(method, settings.mutation(key, value, state.revision()))
            result.verifySession(workspace, id)
            val updated = ZCodeSettings(result, settings)
            updated.verifySelection(key, value)
            sessions[id] = updated
            updated
        }

    // A read only returns the current model. Resume the subscribed session to get all newly enabled
    // choices, without replaying its transcript or creating another conversation.
    private suspend fun promptState(settings: ZCodeSettings): JsonObject {
        if (!settings.emptyCatalog) return call("session/read", sessionParams(settings.id))
        refreshProviders()
        return call(
            "session/resume",
            buildJsonObject {
                put("workspace", checkout(workspace.path))
                put("sessionId", settings.id)
            },
        )
    }

    override suspend fun prompt(
        request: PromptRequest,
        session: AcpAgentSession,
    ): PromptResponse {
        val id = request.sessionId
        val turn = ZCodeTurn(session)
        controls.withLock {
            require(sessions.containsKey(id)) { "Unknown ZCode session" }
            check(active.putIfAbsent(id, turn) == null) { "ZCode turn already active" }
        }
        try {
            val previous = sessions.getValue(id)
            val state = promptState(previous)
            state.verifySession(workspace, id)
            turn.prepare(state)
            if (turn.cancelling) return PromptResponse(StopReason.CANCELLED)
            val settings = ZCodeSettings(state, previous)
            sessions[id] = settings
            if (previous.emptyCatalog && settings.options != null) {
                session.update(SessionUpdate.ConfigOptionUpdate(settings.options))
                settings.publish(session)
                if (turn.cancelling) return PromptResponse(StopReason.CANCELLED)
            }
            settings.requireModel()
            val params = request.sendParams(settings, state.revision())
            val compact = params.compactParams()
            if (compact != null) {
                val result = call("session/compact", compact)
                requireNotNull(result.obj("snapshot")).verifySession(workspace, id)
                if (result.obj("compact")?.string("state") != "accepted" && !turn.started.isCompleted) {
                    session.sendMessageChunk(
                        result.string("response").orEmpty().ifBlank { "Compaction already running" },
                    )
                    return PromptResponse(StopReason.END_TURN)
                }
            } else {
                val sent = call("session/send", params)
                check(
                    sent.string("accepted") == "true" && sent.string("sessionId") == id,
                ) { "ZCode rejected the prompt" }
            }
            turn.accepted.complete(true)
            if (withTimeoutOrNull(30_000) { turn.started.await() } == null) {
                close()
                error("ZCode accepted the prompt without starting a turn")
            }
            return PromptResponse(turn.result.await())
        } finally {
            turn.accepted.complete(false)
            active.remove(id, turn)
        }
    }

    override suspend fun cancel(notification: CancelNotification) {
        val turn = active[notification.sessionId] ?: return
        turn.cancelling = true
        val stopped =
            try {
                withTimeoutOrNull(5_000) {
                    if (turn.accepted.await() && !turn.result.isCompleted) {
                        rpc.sendRequest("session/stop", sessionParams(notification.sessionId))
                        turn.result.await()
                    }
                    true
                }
            } catch (_: AcpRequestException) {
                false
            }
        if (stopped != true && !turn.result.isCompleted) close()
    }

    override suspend fun close() {
        rpc.close()
    }
}

private fun sessionParams(id: String): JsonObject = buildJsonObject { put("sessionId", id) }
