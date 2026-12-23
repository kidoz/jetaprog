package su.kidoz.jetaprog.acp.adapters.codex

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.acp.adapters.common.inProcessAdapter
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.client.AcpClient
import su.kidoz.jetaprog.acp.client.AcpClientHandler
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.ClientCapabilities
import su.kidoz.jetaprog.acp.protocol.ClientSessionCapabilities
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.CreateElicitationRequest
import su.kidoz.jetaprog.acp.protocol.CreateElicitationResponse
import su.kidoz.jetaprog.acp.protocol.ElicitationCapabilities
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionResponse
import su.kidoz.jetaprog.acp.protocol.SessionFeatureCapability
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import su.kidoz.jetaprog.acp.protocol.ToolKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CodexAdapterTest {
    @Test
    fun streamsOnceAndRoutesApprovalsAndForms() =
        exercise { client, wire ->
            val id = client.newSession(wire.cwd, listOf(McpServer.Http("ide", "http://localhost/mcp"))).sessionId
            assertEquals(
                "http://localhost/mcp",
                wire.started
                    .getValue("config")
                    .jsonObject
                    .getValue("mcp_servers")
                    .jsonObject
                    .getValue("ide")
                    .jsonObject
                    .string("url"),
            )
            assertFailsWith<AcpRequestException> { client.setModel(id, "absent") }
            client.setModel(id, "second")
            val result = async { client.promptText(id, "hello") }
            wire.turn.await()
            assertEquals("second", wire.turnParams.string("model"))
            wire.event("item/started", """"item":{"type":"commandExecution","id":"c","command":"pwd"}""")
            wire.callback("item/commandExecution/requestApproval", """"itemId":"c","command":"pwd"""")
            assertEquals("accept", wire.replies.receive().string("decision"))
            wire.callback("item/fileChange/requestApproval", """"itemId":"f"""")
            assertEquals("decline", wire.replies.receive().string("decision"))
            wire.callback("mcpServer/elicitation/request", """"mode":"form","message":"Choose","requestedSchema":{}""")
            assertEquals("accept", wire.replies.receive().string("action"))
            wire.callback("mcpServer/elicitation/request", """"mode":"url","message":"URL"""")
            assertEquals("cancel", wire.replies.receive().string("action"))
            wire.event("item/completed", """"item":{"type":"commandExecution","id":"c","status":"completed"}""")
            wire.event("item/agentMessage/delta", """"itemId":"m","delta":"Hi"""")
            wire.event("item/completed", """"item":{"type":"agentMessage","id":"m","text":"Hi!"}""")
            wire.finish("completed")
            assertEquals(StopReason.END_TURN, result.await().stopReason)
            assertIs<SessionUpdate.ToolCallStart>(wire.updates.first())
            assertIs<SessionUpdate.ToolCallProgress>(wire.updates[1])
            assertEquals(
                "Hi!",
                wire.updates
                    .filterIsInstance<SessionUpdate.AgentMessageChunk>()
                    .joinToString("") { (it.content as ContentBlock.Text).text },
            )
            assertEquals(1, wire.forms)
        }

    @Test
    fun forwardsPlanSummaryCompactionAndCurrentContextUsage() =
        exercise { client, wire ->
            val id = client.newSession(wire.cwd).sessionId
            val result = async { client.promptText(id, "plan") }
            wire.turn.await()
            wire.event("turn/plan/updated", """"plan":[{"step":"Test","status":"inProgress"}]""")
            wire.event("item/reasoning/summaryTextDelta", """"delta":"Checking tests"""")
            wire.event("item/completed", """"item":{"type":"contextCompaction","id":"c"}""")
            wire.event("thread/tokenUsage/updated", """"tokenUsage":{"modelContextWindow":null}""")
            val usage = """{"modelContextWindow":1000,"last":{"totalTokens":43},"total":{"totalTokens":2345}}"""
            wire.event("thread/tokenUsage/updated", """"tokenUsage":$usage""")
            wire.finish("completed")
            assertEquals(StopReason.END_TURN, result.await().stopReason)
            val plan = wire.updates.filterIsInstance<SessionUpdate.Plan>().single()
            assertEquals("in_progress", plan.entries.single().status)
            assertEquals(SessionUpdate.AgentThoughtChunk(ContentBlock.Text("Checking tests")), wire.updates[1])
            assertEquals(SessionUpdate.CompactionUpdate("c", "completed"), wire.updates[2])
            assertEquals(SessionUpdate.UsageUpdate(1000, 43), wire.updates.last())
            assertEquals(4, wire.updates.size)
        }

    @Test
    fun scopesAdditionalPermissionsAndResetsElevatedModes() =
        exercise { client, wire ->
            val id = client.newSession(wire.cwd).sessionId
            assertFailsWith<AcpRequestException> { client.setConfigOption(id, "effort", "low") }
            val options = client.setConfigOption(id, "model", "second").configOptions
            assertEquals(JsonPrimitive("high"), options.first { it.id == "effort" }.currentValue)
            assertFailsWith<AcpRequestException> { client.setConfigOption(id, "effort", "unknown") }
            client.setConfigOption(id, "effort", "low")
            for ((mode, sandbox) in listOf(
                "agent-full-access" to "dangerFullAccess",
                "agent" to "workspaceWrite",
                "read-only" to "readOnly",
            )) {
                if (mode != "agent") client.setMode(id, mode)
                wire.turn = CompletableDeferred()
                val pending = async { client.promptText(id, "test") }
                wire.turn.await()
                assertEquals(
                    sandbox,
                    wire.turnParams
                        .getValue("sandboxPolicy")
                        .jsonObject
                        .string("type"),
                )
                assertEquals(
                    if (mode ==
                        "agent-full-access"
                    ) {
                        "never"
                    } else {
                        "on-request"
                    },
                    wire.turnParams.string("approvalPolicy"),
                )
                assertEquals("low", wire.turnParams.string("effort"))
                if (mode == "agent-full-access") client.setMode(id, "agent")
                if (mode == "read-only") {
                    for (approved in listOf(false, true)) {
                        wire.grant = approved
                        wire.callback(
                            "item/permissions/requestApproval",
                            """"itemId":"p","permissions":{"network":{"enabled":true}}""",
                        )
                        val reply = wire.replies.receive()
                        assertEquals("turn", reply.string("scope"))
                        assertEquals(
                            if (approved) """{"network":{"enabled":true}}""" else "{}",
                            reply["permissions"].toString(),
                        )
                    }
                }
                wire.finish("completed")
                assertEquals(StopReason.END_TURN, pending.await().stopReason)
            }
            assertTrue(client.setConfigOption(id, "model", "default").configOptions.none { it.id == "effort" })
        }

    @Test
    fun cancelsOnlyTheActiveTurnAndWaitsForInterrupted() =
        exercise { client, wire ->
            val id = client.newSession(wire.cwd).sessionId
            val pending = async { client.promptText(id, "stop") }
            wire.turn.await()
            wire.event("turn/completed", """"turn":{"id":"stale","status":"completed"}""")
            client.cancel(id)
            assertEquals(StopReason.CANCELLED, pending.await().stopReason)
            assertEquals("t", wire.interrupted.string("turnId"))
        }

    @Test
    fun historyReplayFinishesBeforeLoadAndUsesOpaqueCursors() =
        exercise { client, wire ->
            val page = client.listSessions(wire.cwd)
            assertEquals("s", page.sessions.single().sessionId)
            assertEquals("older", page.nextCursor)
            client.loadSession("s", wire.cwd)
            assertEquals(2, wire.updates.size)
            assertIs<SessionUpdate.UserMessageChunk>(wire.updates.first())
            assertIs<SessionUpdate.AgentMessageChunk>(wire.updates.last())
            client.deleteSession("s")
            assertTrue(wire.deleted)
            assertFailsWith<AcpRequestException> { client.promptText("s", "removed") }
            assertFailsWith<AcpRequestException> { client.loadSession("s", File(wire.cwd, "other").path) }
        }

    @Test
    fun failedTurnDoesNotLookLikeSuccess() =
        exercise { client, wire ->
            val id = client.newSession(wire.cwd).sessionId
            val pending = async { assertFailsWith<AcpRequestException> { client.promptText(id, "fail") } }
            wire.turn.await()
            wire.finish("failed")
            pending.await()
        }

    private fun exercise(block: suspend CoroutineScope.(AcpClient, AppServer) -> Unit) =
        runBlocking {
            withTimeout(10_000) {
                val wire = AppServer()
                val local = inProcessAdapter { scope, _ -> CodexAdapter(wire, scope, wire.cwd) }
                val client =
                    AcpClient(
                        local,
                        this,
                        ClientCapabilities(
                            elicitation = ElicitationCapabilities(form = SessionFeatureCapability),
                            session = ClientSessionCapabilities(compaction = SessionFeatureCapability),
                        ),
                        handler = wire,
                    )
                try {
                    assertTrue(client.initialize().agentCapabilities.loadSession)
                    block(client, wire)
                } finally {
                    client.close()
                }
                assertTrue(wire.closed)
            }
        }
}

private class AppServer :
    AcpTransport,
    AcpClientHandler {
    val cwd = File(".").canonicalPath
    private val frames = Channel<String>(32)
    override val incoming = frames.receiveAsFlow()
    val replies = Channel<JsonObject>(8)
    var turn = CompletableDeferred<Unit>()
    var grant = false
    val updates = mutableListOf<SessionUpdate>()
    var forms = 0
    var closed = false
    var deleted = false
    lateinit var started: JsonObject
    lateinit var turnParams: JsonObject
    lateinit var interrupted: JsonObject

    override suspend fun sessionUpdate(notification: SessionNotification) {
        updates.add(notification.update)
    }

    override suspend fun requestPermission(request: RequestPermissionRequest): RequestPermissionResponse {
        val decision = if (grant || request.toolCall.kind == ToolKind.EXECUTE) "accept" else "decline"
        return RequestPermissionResponse(PermissionOutcome.Selected(decision))
    }

    override suspend fun createElicitation(request: CreateElicitationRequest): CreateElicitationResponse {
        check(request.sessionId == "s")
        forms++
        return CreateElicitationResponse("accept", JsonObject(emptyMap()))
    }

    override suspend fun send(line: String) {
        val message = Json.parseToJsonElement(line).jsonObject
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        val result =
            when (message.string("method")) {
                "initialize" -> {
                    "{}"
                }

                "initialized" -> {
                    return
                }

                "model/list" -> {
                    val efforts = """[{"reasoningEffort":"high"},{"reasoningEffort":"low"}]"""
                    """{"data":[{"model":"second","defaultReasoningEffort":"high","supportedReasoningEfforts":$efforts}]}"""
                }

                "thread/start" -> {
                    started = params
                    """{"model":"default","thread":{"id":"s"}}"""
                }

                "thread/read", "thread/resume" -> {
                    """{"model":"default","thread":{"id":"s","cwd":${JsonPrimitive(cwd)},"historyMode":"paginated"}}"""
                }

                "thread/list" -> {
                    """{"data":[{"id":"s","cwd":${JsonPrimitive(cwd)}}],"nextCursor":"older"}"""
                }

                "thread/items/list" -> {
                    if (params.string("cursor") == "next") {
                        """{"data":[{"item":{"id":"m","type":"agentMessage","text":"answer"}}]}"""
                    } else {
                        """{"data":[{"item":{"id":"u","type":"userMessage","content":[{"text":"question"}]}}],"nextCursor":"next"}"""
                    }
                }

                "thread/delete" -> {
                    deleted = true
                    "{}"
                }

                "turn/start" -> {
                    turnParams = params
                    turn.complete(Unit)
                    """{"turn":{"id":"t"}}"""
                }

                "turn/interrupt" -> {
                    interrupted = params
                    finish("interrupted")
                    "{}"
                }

                null -> {
                    return replies.send(message.getValue("result").jsonObject)
                }

                else -> {
                    error("Unexpected call $line")
                }
            }
        frames.send("""{"id":${message["id"]},"result":$result}""")
    }

    suspend fun event(
        method: String,
        data: String,
    ) {
        frames.send("""{"method":"$method","params":{"threadId":"s","turnId":"t",$data}}""")
    }

    suspend fun callback(
        method: String,
        data: String,
    ) {
        frames.send("""{"id":45,"method":"$method","params":{"threadId":"s","turnId":"t",$data}}""")
    }

    suspend fun finish(status: String) {
        frames.send("""{"method":"turn/completed","params":{"threadId":"s","turn":{"id":"t","status":"$status"}}}""")
    }

    override suspend fun close() {
        closed = true
        frames.close()
    }
}
