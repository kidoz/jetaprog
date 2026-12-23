package su.kidoz.jetaprog.acp.adapters.claude

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.client.AcpClient
import su.kidoz.jetaprog.acp.client.AcpClientHandler
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.HttpHeader
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionResponse
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import su.kidoz.jetaprog.acp.protocol.ToolKind
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClaudeNativeTest {
    @Test
    fun sendsSettingsOverStdinAndRoutesToolDecisions() =
        exercise { client, root, handler ->
            val server = McpServer.Http("ide", "http://localhost/mcp", listOf(HttpHeader("X-Test", "fixture-value")))
            val session = client.newSession(root.path, listOf(server))
            val id = session.sessionId
            assertEquals("manual", session.modes?.currentModeId)
            assertFailsWith<AcpRequestException> { client.setMode(id, "bypassPermissions") }
            client.setConfigOption(id, "model", "sonnet")
            client.setMode(id, "plan")
            for (decision in listOf("decline", "accept")) {
                handler.choice = decision
                val result = client.promptText(id, decision)
                assertEquals(StopReason.END_TURN, result.stopReason)
            }
            assertEquals(2, handler.updates.filterIsInstance<SessionUpdate.ToolCallStart>().size)
            assertEquals(2, handler.updates.filterIsInstance<SessionUpdate.ToolCallProgress>().size)
            assertEquals(listOf("deny", "allow"), handler.text())
            val rejected = client.newSession(root.path, listOf(McpServer.Stdio("reject", "unavailable")))
            assertFailsWith<AcpRequestException> { client.promptText(rejected.sessionId, "fail closed") }
        }

    @Test
    fun cancellationSettlesPromptWhileClientIsStillDeciding() =
        exercise { client, root, handler ->
            val id = client.newSession(root.path).sessionId
            handler.pause = true
            val prompt = async { client.promptText(id, "pause") }
            handler.requested.await()
            client.cancel(id)
            try {
                assertEquals(StopReason.CANCELLED, prompt.await().stopReason)
            } finally {
                handler.release.complete(Unit)
            }
        }

    @Test
    fun replaysOnlyTheRequestedCheckoutAndResumes() =
        exercise { client, root, handler ->
            val project = root.resolve("projects").resolve(root.path.replace(Regex("[^a-zA-Z0-9]"), "-"))
            project.mkdirs()

            fun record(workspace: File): String {
                val id = UUID.randomUUID().toString()
                val fields = """"sessionId":"$id","cwd":${JsonPrimitive(workspace.path)}"""
                project.resolve("$id.jsonl").writeText(
                    """
                    {"type":"user",$fields,"isMeta":true,"message":{"content":"internal"}}
                    {"type":"user",$fields,"message":{"content":"previous question"}}
                    {"type":"assistant",$fields,"message":{"content":[{"type":"text","text":"previous answer"}]}}
                    """.trimIndent(),
                )
                return id
            }
            val id = record(root)
            val other = record(root.resolve("other"))
            assertEquals(
                id,
                client
                    .listSessions(root.path)
                    .sessions
                    .single()
                    .sessionId,
            )
            assertFailsWith<AcpRequestException> { client.loadSession(other, root.path) }
            assertFailsWith<AcpRequestException> { client.loadSession("../$id", root.path) }
            assertTrue(handler.updates.isEmpty())
            client.loadSession(id, root.path)
            assertEquals(2, handler.updates.size)
            assertEquals(listOf("previous answer"), handler.text())
            assertEquals(StopReason.END_TURN, client.promptText(id, "resume").stopReason)
            assertEquals("resumed", handler.text().last())
        }

    private fun exercise(block: suspend CoroutineScope.(AcpClient, File, Decisions) -> Unit) =
        runBlocking {
            withTimeout(30_000) {
                val root = createTempDirectory("Claude fixture ").toFile().canonicalFile
                val java = File(System.getProperty("java.home"), "bin/java").path
                val command =
                    listOf(
                        java,
                        "-cp",
                        System.getProperty("jetaprog.acp.test.classpath"),
                        ClaudeFixture::class.java.name,
                    )
                val config = StdioAgentConfig(command, root.path, mapOf("CLAUDE_CONFIG_DIR" to root.path))
                val handler = Decisions()
                val client = AcpClient(openClaudeAdapter(config), this, handler = handler)
                try {
                    assertTrue(client.initialize().agentCapabilities.loadSession)
                    block(client, root, handler)
                } finally {
                    client.close()
                    root.deleteRecursively()
                }
            }
        }
}

private class Decisions : AcpClientHandler {
    val updates = mutableListOf<SessionUpdate>()
    var choice = "decline"
    var pause = false
    val requested = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    fun text() =
        updates.filterIsInstance<SessionUpdate.AgentMessageChunk>().map { (it.content as ContentBlock.Text).text }

    override suspend fun sessionUpdate(notification: SessionNotification) {
        updates.add(notification.update)
    }

    override suspend fun requestPermission(request: RequestPermissionRequest): RequestPermissionResponse {
        check(request.toolCall.kind == ToolKind.EDIT)
        requested.complete(Unit)
        if (pause) release.await()
        return RequestPermissionResponse(PermissionOutcome.Selected(choice))
    }
}

/** Real pipes and process boundaries without credentials or network access. */
object ClaudeFixture {
    @JvmStatic
    fun main(args: Array<String>) {
        check("--await-initialize" in args && "--strict-mcp-config" in args)
        check(args.none { "fixture-value" in it })
        val init = readln()
        val accepted = !init.contains("reject")
        val payload = """"models":[{"value":"sonnet"}],"mcp_servers_applied":$accepted"""
        println(
            """{"type":"control_response","response":{"request_id":"init","subtype":"success","response":{$payload}}}""",
        )
        if ("--no-session-persistence" in args) return
        val prompt = readlnOrNull() ?: return
        if ("resume" in prompt) {
            check("--resume" in args)
            println("""{"type":"result","subtype":"success","result":"resumed"}""")
            return
        }
        if ("pause" !in prompt) {
            check("fixture-value" in init && "sonnet" in args && "plan" in args)
            check(if ("accept" in prompt) "--resume" in args else "--session-id" in args)
        }
        val input = """{"file_path":"test.txt","content":"safe"}"""
        val request = """"subtype":"can_use_tool","tool_name":"Write","tool_use_id":"w","input":$input"""
        println("""{"type":"control_request","request_id":"permission","request":{$request}}""")
        val response =
            Json
                .parseToJsonElement(
                    readln(),
                ).jsonObject
                .getValue("response")
                .jsonObject
                .getValue("response")
                .jsonObject
        val behavior = response.string("behavior")
        if (behavior == "allow") check(response["updatedInput"].toString() == input)
        println("""{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"w","content":"done"}]}}""")
        println("""{"type":"result","subtype":"success","result":"$behavior"}""")
    }
}
