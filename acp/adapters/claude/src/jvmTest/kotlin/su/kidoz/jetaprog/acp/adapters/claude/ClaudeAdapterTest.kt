package su.kidoz.jetaprog.acp.adapters.claude

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.acp.adapters.common.inProcessAdapter
import su.kidoz.jetaprog.acp.adapters.common.string
import su.kidoz.jetaprog.acp.client.AcpClient
import su.kidoz.jetaprog.acp.client.AcpClientHandler
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClaudeAdapterTest {
    @Test
    fun streamsDeltasOnceAndContinuesWithResume() =
        exercise { client, id, fixture ->
            repeat(2) { index ->
                val prompt = async { client.promptText(id, "a\nb") }
                val cli = fixture.calls.receive()
                assertTrue("--bare" in cli.command)
                assertEquals("", cli.command[cli.command.indexOf("--tools") + 1])
                assertEquals(if (index == 0) "--session-id" else "--resume", cli.command[cli.command.lastIndex - 1])
                assertEquals(id, cli.command.last())
                assertEquals(
                    "a\nb",
                    cli.request
                        .await()
                        .getValue("message")
                        .jsonObject
                        .string("content"),
                )
                cli.frames.send("""{"type":"stream_event","event":{"delta":{"type":"text_delta","text":"Hello"}}}""")
                cli.frames.send("""{"type":"assistant","message":{"content":[{"type":"text","text":"Hello!"}]}}""")
                cli.frames.send("""{"type":"result","subtype":"success","result":"Hello!"}""")
                assertEquals(StopReason.END_TURN, prompt.await().stopReason)
                assertTrue(cli.closed)
            }
            assertEquals("Hello!Hello!", fixture.text.toString())
        }

    @Test
    fun stopClosesTheCliAndSettlesThePrompt() =
        exercise { client, id, fixture ->
            val prompt = async { client.promptText(id, "hello") }
            val cli = fixture.calls.receive()
            cli.request.await()
            client.cancel(id)
            assertEquals(StopReason.CANCELLED, prompt.await().stopReason)
            assertTrue(cli.closed)

            val continued = async { client.promptText(id, "continue") }
            val fresh = fixture.calls.receive()
            assertTrue("--session-id" in fresh.command)
            assertFalse(fresh.command.last() == cli.command.last())
            fresh.frames.send("""{"type":"result","subtype":"success","result":"ok"}""")
            assertEquals(StopReason.END_TURN, continued.await().stopReason)
        }

    @Test
    fun missingResultAndUnsupportedMcpFailExplicitly() =
        exercise { client, id, fixture ->
            assertFailsWith<AcpRequestException> {
                client.newSession(fixture.cwd, listOf(McpServer.Stdio("unsupported", "fixture")))
            }
            val failed = async { assertFailsWith<AcpRequestException> { client.promptText(id, "hello") } }
            fixture.calls
                .receive()
                .frames
                .close()
            failed.await()
        }

    private fun exercise(block: suspend CoroutineScope.(AcpClient, String, Fixture) -> Unit) =
        runBlocking {
            withTimeout(10_000) {
                val fixture = Fixture()
                val config = StdioAgentConfig(listOf("fixture"), fixture.cwd)
                val host =
                    inProcessAdapter { _, _ ->
                        ClaudeAdapter(config, textOnly = true) { options ->
                            FakeCli(options.command).also { fixture.calls.send(it) }
                        }
                    }
                val client = AcpClient(host, this, handler = fixture)
                try {
                    assertFalse(client.initialize().agentCapabilities.loadSession)
                    block(client, client.newSession(fixture.cwd).sessionId, fixture)
                } finally {
                    client.close()
                }
            }
        }
}

private class Fixture : AcpClientHandler {
    val cwd = File(".").canonicalPath
    val calls = Channel<FakeCli>(1)
    val text = StringBuilder()

    override suspend fun sessionUpdate(notification: SessionNotification) {
        val chunk = notification.update as SessionUpdate.AgentMessageChunk
        text.append((chunk.content as ContentBlock.Text).text)
    }
}

private class FakeCli(
    val command: List<String>,
) : AcpTransport {
    val frames = Channel<String>(8)
    val request = CompletableDeferred<JsonObject>()
    override val incoming = frames.receiveAsFlow()
    var closed = false

    override suspend fun send(line: String) {
        request.complete(Json.parseToJsonElement(line).jsonObject)
    }

    override suspend fun close() {
        closed = true
        frames.close()
    }
}
