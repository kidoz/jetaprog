package su.kidoz.jetaprog.acp.adapters.codex

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.ProviderAdapter
import su.kidoz.jetaprog.acp.adapters.common.inProcessAdapter
import su.kidoz.jetaprog.acp.adapters.common.launchProvider
import su.kidoz.jetaprog.acp.adapters.common.runStandaloneAdapter
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpConnection
import su.kidoz.jetaprog.acp.protocol.AcpNotificationHandler
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpRequestHandler
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.AgentCapabilities
import su.kidoz.jetaprog.acp.protocol.AgentSessionCapabilities
import su.kidoz.jetaprog.acp.protocol.CancelNotification
import su.kidoz.jetaprog.acp.protocol.DeleteSessionRequest
import su.kidoz.jetaprog.acp.protocol.Implementation
import su.kidoz.jetaprog.acp.protocol.InitializeRequest
import su.kidoz.jetaprog.acp.protocol.InitializeResponse
import su.kidoz.jetaprog.acp.protocol.ListSessionsRequest
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.LoadSessionRequest
import su.kidoz.jetaprog.acp.protocol.LoadSessionResponse
import su.kidoz.jetaprog.acp.protocol.McpCapabilities
import su.kidoz.jetaprog.acp.protocol.ModelInfo
import su.kidoz.jetaprog.acp.protocol.NewSessionRequest
import su.kidoz.jetaprog.acp.protocol.NewSessionResponse
import su.kidoz.jetaprog.acp.protocol.PromptCapabilities
import su.kidoz.jetaprog.acp.protocol.PromptRequest
import su.kidoz.jetaprog.acp.protocol.PromptResponse
import su.kidoz.jetaprog.acp.protocol.SessionFeatureCapability
import su.kidoz.jetaprog.acp.protocol.SessionInfo
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigResponse
import su.kidoz.jetaprog.acp.protocol.SetSessionModeRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionModelRequest
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** Launch Codex directly. The configured command points at the user's CLI. */
public suspend fun openCodexAdapter(config: StdioAgentConfig): AcpTransport =
    inProcessAdapter { scope, disconnect -> startCodex(config, scope, disconnect) }

private suspend fun startCodex(
    config: StdioAgentConfig,
    scope: CoroutineScope,
    disconnect: () -> Unit,
): CodexAdapter {
    val process = launchProvider(config.copy(command = config.command + "app-server"))
    val observed =
        object : AcpTransport by process {
            override val incoming = process.incoming.onCompletion { disconnect() }
        }
    return CodexAdapter(observed, scope, config.workingDirectory ?: File(".").canonicalPath)
}

/** A standalone ACP v1 agent. Optional argument is the Codex executable. */
public fun main(args: Array<String>) {
    require(args.size <= 1)
    val config = StdioAgentConfig(listOf(args.firstOrNull() ?: "codex"), File(".").canonicalPath)
    runStandaloneAdapter { scope, disconnect -> startCodex(config, scope, disconnect) }
}

internal class CodexAdapter(
    transport: AcpTransport,
    scope: CoroutineScope,
    private val workspace: String,
) : ProviderAdapter {
    private val sessions = ConcurrentHashMap<String, CodexSettings>()
    private val active = ConcurrentHashMap<String, CodexTurn>()
    private val rpc =
        AcpConnection(
            transport,
            scope,
            requestHandler =
                AcpRequestHandler { method, params ->
                    val fields = requireNotNull(params).jsonObject
                    val turn = active[fields.string("threadId") ?: ""]
                    handleCallback(method, fields, turn)
                },
            notificationHandler =
                AcpNotificationHandler { method, params ->
                    val fields = params as? JsonObject
                    fields?.string("threadId")?.let { active[it]?.receive(method, fields) }
                },
        )

    init {
        // Observe an early CLI exit even if the editor has not sent initialize yet.
        rpc.start()
    }

    override suspend fun initialize(request: InitializeRequest): InitializeResponse {
        call(
            "initialize",
            buildJsonObject {
                putJsonObject("clientInfo") {
                    put("name", "jetaprog")
                    put("version", "1")
                }
            },
        )
        rpc.sendNotification("initialized", JsonObject(emptyMap()))
        return InitializeResponse(
            agentInfo = Implementation("jetaprog-codex"),
            agentCapabilities =
                AgentCapabilities(
                    loadSession = true,
                    mcpCapabilities = McpCapabilities(http = true),
                    promptCapabilities = PromptCapabilities(image = true, embeddedContext = true),
                    sessionCapabilities =
                        AgentSessionCapabilities(
                            list = SessionFeatureCapability,
                            delete = SessionFeatureCapability,
                        ),
                ),
        )
    }

    private suspend fun call(
        method: String,
        params: JsonObject,
    ): JsonObject = requireNotNull(rpc.sendRequest(method, params)) { "Empty response to $method" }.jsonObject

    private fun directory(cwd: String): String {
        val path = File(cwd)
        require(path.isAbsolute && path.canonicalFile == File(workspace).canonicalFile) {
            "The session must belong to this checkout"
        }
        return path.canonicalPath
    }

    override suspend fun newSession(request: NewSessionRequest): NewSessionResponse {
        val options = threadOptions(directory(request.cwd), request.mcpServers)
        val response = call("thread/start", options)
        val thread = response.getValue("thread").jsonObject
        val id = requireNotNull(thread.string("id"))
        val settings = rememberModels(id, response)
        return NewSessionResponse(id, settings.models, settings.permissions, settings.options)
    }

    private suspend fun rememberModels(
        id: String,
        response: JsonObject,
    ): CodexSettings {
        val current = requireNotNull(response.string("model"))
        val choices = mutableMapOf<String, CodexModel>()
        try {
            var cursor: String? = null
            val seen = mutableSetOf<String>()
            do {
                val page =
                    call(
                        "model/list",
                        buildJsonObject {
                            cursor?.let { put("cursor", it) }
                            response.string("modelProvider")?.let { put("modelProvider", it) }
                        },
                    )
                for (entry in page.getValue("data").jsonArray) {
                    val model = entry.jsonObject
                    val key = model.string("model") ?: continue
                    choices[key] =
                        CodexModel(
                            ModelInfo(key, model.string("displayName") ?: key, model.string("description")),
                            model,
                        )
                }
                cursor = page.string("nextCursor")
            } while (cursor != null && seen.add(cursor))
        } catch (_: AcpRequestException) {
            // Some custom providers do not implement model enumeration.
        }
        choices.putIfAbsent(current, CodexModel(ModelInfo(current, current)))
        return CodexSettings(choices, current, effort = response.string("reasoningEffort")).also { sessions[id] = it }
    }

    override suspend fun setModel(request: SetSessionModelRequest) {
        change(request.sessionId, "model", request.modelId)
    }

    override suspend fun setMode(request: SetSessionModeRequest) {
        change(request.sessionId, "mode", request.modeId)
    }

    override suspend fun setConfigOption(request: SetSessionConfigRequest): SetSessionConfigResponse =
        SetSessionConfigResponse(change(request.sessionId, request.configId, request.value).options)

    private fun change(
        id: String,
        key: String,
        value: String,
    ): CodexSettings =
        requireNotNull(
            sessions.computeIfPresent(id) { _, settings ->
                // A user can turn off Full Access during a turn. Apply that choice to the next turn.
                check(key == "mode" || !active.containsKey(id)) { "Finish the current turn before changing settings" }
                settings.changed(key, value)
            },
        ) { "Unknown Codex session" }

    override suspend fun listSessions(request: ListSessionsRequest): ListSessionsResponse {
        val cwd = directory(request.cwd)
        val page =
            call(
                "thread/list",
                buildJsonObject {
                    put("cwd", cwd)
                    request.cursor?.let { put("cursor", it) }
                },
            )
        val rows =
            page.getValue("data").jsonArray.mapNotNull { item ->
                val thread = item.jsonObject
                if (thread.string("cwd") != cwd) return@mapNotNull null
                val timestamp = thread.string("updatedAt")?.toLongOrNull()
                SessionInfo(
                    sessionId = requireNotNull(thread.string("id")),
                    cwd = request.cwd,
                    title = thread.string("name") ?: thread.string("preview"),
                    updatedAt = timestamp?.let { Instant.ofEpochSecond(it).toString() },
                )
            }
        return ListSessionsResponse(rows, page.string("nextCursor"))
    }

    private suspend fun checkThread(
        id: String,
        cwd: String,
    ) {
        check(!active.containsKey(id)) { "Codex turn still in progress" }
        val thread = call("thread/read", buildJsonObject { put("threadId", id) }).getValue("thread").jsonObject
        require(thread.string("id") == id && thread.string("cwd") == cwd) { "Codex thread belongs to another checkout" }
    }

    override suspend fun deleteSession(request: DeleteSessionRequest) {
        val id = request.sessionId
        checkThread(id, directory(workspace))
        call("thread/delete", buildJsonObject { put("threadId", id) })
        sessions.remove(id)
    }

    override suspend fun loadSession(
        request: LoadSessionRequest,
        session: AcpAgentSession,
    ): LoadSessionResponse {
        val id = request.sessionId
        val cwd = directory(request.cwd)
        checkThread(id, cwd)
        val result = call("thread/resume", threadOptions(cwd, request.mcpServers, id))
        val thread = result.getValue("thread").jsonObject
        require(thread.string("id") == id)
        val events = CodexEvents(session)
        if (thread.string("historyMode") == "paginated") {
            replayPages(id, events)
        } else {
            for (turn in thread.getValue("turns").jsonArray) {
                for (item in turn.jsonObject.getValue("items").jsonArray) events.replay(item.jsonObject)
            }
        }
        val settings = rememberModels(id, result)
        return LoadSessionResponse(settings.models, settings.permissions, settings.options)
    }

    private suspend fun replayPages(
        id: String,
        events: CodexEvents,
    ) {
        var cursor: String? = null
        val seen = mutableSetOf<String>()
        do {
            val page =
                call(
                    "thread/items/list",
                    buildJsonObject {
                        put("threadId", id)
                        cursor?.let { put("cursor", it) }
                    },
                )
            for (entry in page.getValue("data").jsonArray) {
                events.replay(entry.jsonObject.getValue("item").jsonObject)
            }
            cursor = page.string("nextCursor")
            check(cursor == null || seen.add(cursor)) { "Codex repeated a replay cursor" }
        } while (cursor != null)
    }

    override suspend fun prompt(
        request: PromptRequest,
        session: AcpAgentSession,
    ): PromptResponse {
        val id = request.sessionId
        val settings = requireNotNull(sessions[id]) { "Unknown Codex session" }
        val turn = CodexTurn(session)
        check(active.putIfAbsent(id, turn) == null) { "Codex turn already active" }
        try {
            val started =
                call(
                    "turn/start",
                    buildJsonObject {
                        put("threadId", id)
                        settings.applyTo(this)
                        put("input", JsonArray(request.prompt.map { it.codexInput() }))
                    },
                )
            turn.id.complete(requireNotNull(started.getValue("turn").jsonObject.string("id")))
            return PromptResponse(turn.result.await())
        } finally {
            active.remove(id, turn)
            turn.id.complete("")
        }
    }

    override suspend fun cancel(notification: CancelNotification) {
        val turn = active[notification.sessionId] ?: return
        turn.cancelling = true
        val stopped =
            try {
                withTimeoutOrNull(10_000) {
                    val id = turn.id.await()
                    if (id.isNotEmpty() && !turn.result.isCompleted) {
                        call(
                            "turn/interrupt",
                            buildJsonObject {
                                put("threadId", notification.sessionId)
                                put("turnId", id)
                            },
                        )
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
