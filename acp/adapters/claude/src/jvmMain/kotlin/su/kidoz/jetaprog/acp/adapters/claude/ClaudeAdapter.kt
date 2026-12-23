package su.kidoz.jetaprog.acp.adapters.claude

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.acp.adapters.common.ProviderAdapter
import su.kidoz.jetaprog.acp.adapters.common.asPromptText
import su.kidoz.jetaprog.acp.adapters.common.inProcessAdapter
import su.kidoz.jetaprog.acp.adapters.common.launchProvider
import su.kidoz.jetaprog.acp.adapters.common.runStandaloneAdapter
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.agent.AcpAgentSession
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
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
import su.kidoz.jetaprog.acp.protocol.SessionModelState
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionConfigResponse
import su.kidoz.jetaprog.acp.protocol.SetSessionModeRequest
import su.kidoz.jetaprog.acp.protocol.SetSessionModelRequest
import su.kidoz.jetaprog.acp.protocol.StopReason
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** The optional text profile never starts tools or loads interactive credentials. */
public suspend fun openClaudeAdapter(
    config: StdioAgentConfig,
    textOnly: Boolean = false,
): AcpTransport = inProcessAdapter { _, _ -> ClaudeAdapter(config, textOnly) }

public fun main(args: Array<String>) {
    val executable = args.filterNot { it == "--text" }
    require(executable.size <= 1)
    val config = StdioAgentConfig(listOf(executable.firstOrNull() ?: "claude"), File(".").canonicalPath)
    runStandaloneAdapter { _, _ -> ClaudeAdapter(config, textOnly = "--text" in args) }
}

internal class ClaudeAdapter(
    private val config: StdioAgentConfig,
    private val textOnly: Boolean,
    private val launch: suspend (StdioAgentConfig) -> AcpTransport = ::launchProvider,
) : ProviderAdapter {
    private val sessions = ConcurrentHashMap<String, ClaudeSession>()
    private val history = ClaudeHistory(config)
    private var catalog: SessionModelState? = null

    override suspend fun initialize(request: InitializeRequest): InitializeResponse {
        if (textOnly) return InitializeResponse(agentInfo = Implementation("jetaprog-claude-text"))
        return InitializeResponse(
            agentInfo = Implementation("jetaprog-claude"),
            agentCapabilities =
                AgentCapabilities(
                    loadSession = true,
                    promptCapabilities = PromptCapabilities(image = true),
                    mcpCapabilities = McpCapabilities(http = true),
                    sessionCapabilities = AgentSessionCapabilities(list = SessionFeatureCapability),
                ),
        )
    }

    private suspend fun settings(): ClaudeSettings {
        catalog?.let { return ClaudeSettings(it) }
        val probe = launch(config.copy(command = config.command + interactiveFlags + "--no-session-persistence"))
        try {
            val models = probe.initializeClaude(emptyList()).modelChoices()
            catalog = models
            return ClaudeSettings(models)
        } finally {
            withContext(NonCancellable) { probe.close() }
        }
    }

    override suspend fun newSession(request: NewSessionRequest): NewSessionResponse {
        require(!textOnly || request.mcpServers.isEmpty()) { "Claude text mode does not support MCP" }
        history.checkWorkspace(request.cwd)
        val id = UUID.randomUUID().toString()
        val settings = if (textOnly) null else settings()
        sessions[id] = ClaudeSession(id, request.mcpServers, settings)
        return NewSessionResponse(id, settings?.models, settings?.permissions, settings?.options)
    }

    override suspend fun listSessions(request: ListSessionsRequest): ListSessionsResponse =
        if (textOnly) super.listSessions(request) else history.list(request)

    override suspend fun loadSession(
        request: LoadSessionRequest,
        session: AcpAgentSession,
    ): LoadSessionResponse {
        if (textOnly) return super.loadSession(request, session)
        history.checkWorkspace(request.cwd)
        val id = request.sessionId
        check(sessions[id]?.active?.get() == null) { "Finish the current turn first" }
        val settings = settings()
        history.replay(id, session)
        sessions[id] = ClaudeSession(id, request.mcpServers, settings, started = true)
        return LoadSessionResponse(settings.models, settings.permissions, settings.options)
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
    ): ClaudeSettings {
        val state = requireNotNull(sessions[id]) { "Unknown Claude session" }
        return synchronized(state) {
            check(state.active.get() == null) { "Finish the current turn first" }
            requireNotNull(state.settings).changed(key, value).also { state.settings = it }
        }
    }

    override suspend fun prompt(
        request: PromptRequest,
        session: AcpAgentSession,
    ): PromptResponse {
        val state = requireNotNull(sessions[request.sessionId]) { "Unknown Claude session" }
        val message =
            if (!textOnly) {
                request.claudeMessage()
            } else {
                buildJsonObject {
                    put("type", "user")
                    putJsonObject("message") {
                        put("role", "user")
                        put("content", request.prompt.joinToString("\n") { it.asPromptText() })
                    }
                }
            }
        val turn = ClaudeTurn()
        check(state.active.compareAndSet(null, turn)) { "Claude turn already active" }
        try {
            val selector = if (state.started) "--resume" else "--session-id"
            val command = config.command + (state.settings?.flags() ?: FLAGS) + listOf(selector, state.cliId)
            val process = launch(config.copy(command = command))
            turn.process = process
            if (turn.cancelled) return PromptResponse(StopReason.CANCELLED)
            if (!textOnly) process.initializeClaude(state.servers)
            if (turn.cancelled) return PromptResponse(StopReason.CANCELLED)
            process.send(message.toString())
            val stream = ClaudeStream(session, process, textOnly)
            coroutineScope {
                turn.reader = currentCoroutineContext().job
                if (!turn.cancelled) {
                    process.incoming.firstOrNull { line ->
                        turn.cancelled || stream.consume(Json.parseToJsonElement(line).jsonObject)
                    }
                }
            }
            if (turn.cancelled) return PromptResponse(StopReason.CANCELLED)
            check(stream.done) { "Claude exited before completion. Check CLI version and API credentials." }
            state.started = true
            return PromptResponse(StopReason.END_TURN)
        } catch (failure: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (!turn.cancelled) throw failure
            return PromptResponse(StopReason.CANCELLED)
        } catch (failure: Exception) {
            if (!turn.cancelled) throw failure
            return PromptResponse(StopReason.CANCELLED)
        } finally {
            withContext(NonCancellable) {
                turn.process?.close()
                // An interrupted first turn can already have reserved --session-id on disk.
                // Resume only when the CLI has recorded this session.
                if (!state.started) {
                    if (textOnly) {
                        state.cliId = UUID.randomUUID().toString()
                    } else {
                        state.started = history.exists(state.cliId)
                    }
                }
                state.active.compareAndSet(turn, null)
            }
        }
    }

    override suspend fun cancel(notification: CancelNotification) {
        sessions[notification.sessionId]?.active?.get()?.stop()
    }

    override suspend fun close() {
        sessions.values.forEach { it.active.get()?.stop() }
        sessions.clear()
    }
}

private val FLAGS =
    listOf(
        "-p",
        "--bare",
        "--tools",
        "",
        "--strict-mcp-config",
        "--disable-slash-commands",
        "--permission-mode",
        "dontAsk",
        "--verbose",
        "--include-partial-messages",
        "--input-format",
        "stream-json",
        "--output-format",
        "stream-json",
    )

private class ClaudeSession(
    var cliId: String,
    val servers: List<McpServer>,
    @Volatile var settings: ClaudeSettings?,
    var started: Boolean = false,
) {
    val active = AtomicReference<ClaudeTurn?>()
}

private class ClaudeTurn {
    @Volatile
    var process: AcpTransport? = null

    @Volatile
    var cancelled = false

    @Volatile
    var reader: Job? = null

    suspend fun stop() {
        cancelled = true
        // The reader can be suspended in a client permission request after the CLI has exited.
        reader?.cancel()
        process?.close()
    }
}

/** Consolidated messages can arrive after partial events, or in place of them. */
private class ClaudeStream(
    private val session: AcpAgentSession,
    private val process: AcpTransport,
    private val textOnly: Boolean,
) {
    private val tools = ClaudeTools(session)
    private val sent = StringBuilder()
    var done = false
        private set

    suspend fun consume(message: JsonObject): Boolean {
        when (message.string("type")) {
            "control_request" -> {
                check(!textOnly) { "Unexpected tool request in text mode" }
                process.send(tools.respond(message))
            }

            "user" -> {
                val blocks = message["message"]?.jsonObject?.get("content") as? JsonArray
                for (entry in blocks.orEmpty()) {
                    if (entry.jsonObject.string("type") == "tool_result") tools.finish(entry.jsonObject)
                }
            }

            "stream_event" -> {
                val event = message.getValue("event").jsonObject
                if (event.string("type") == "message_start") sent.clear()
                val delta = event["delta"] as? JsonObject
                if (delta?.string("type") == "text_delta") emit(delta.string("text").orEmpty())
            }

            "assistant" -> {
                val blocks =
                    message
                        .getValue("message")
                        .jsonObject
                        .getValue("content")
                        .jsonArray
                for (block in blocks) {
                    if (block.jsonObject.string("type") == "tool_use") tools.startBlock(block.jsonObject)
                }
                remainder(blocks.joinToString("") { it.jsonObject.string("text").orEmpty() })
            }

            "result" -> {
                check(message.string("subtype") == "success" && message.string("is_error") != "true") {
                    "Claude request failed. Check CLI version, API credentials and model access."
                }
                remainder(message.string("result").orEmpty())
                done = true
            }
        }
        return done
    }

    private suspend fun remainder(text: String) {
        if (text.startsWith(sent)) emit(text.drop(sent.length))
    }

    private suspend fun emit(text: String) {
        if (text.isEmpty()) return
        sent.append(text)
        session.sendMessageChunk(text)
    }
}
