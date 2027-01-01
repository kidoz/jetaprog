package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.app.mcpClientConfigJson
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.mcp.server.tools.Tool
import java.io.PipedReader
import java.io.PipedWriter
import java.io.PrintWriter
import java.net.http.HttpClient
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class McpStdioBridgeTest {
    @Test
    fun rereadsPrivateEndpointAndTokenAndMultiplexesSubscriptions() =
        runBlocking {
            val root = Files.createTempDirectory("bridge-test").toFile()
            val config = root.resolve("mcp.json")
            val first = newProjectMcpServer(0)
            val second = newProjectMcpServer(0)
            val requests = PipedWriter()
            val input = PipedReader(requests).buffered()
            val replies = PipedReader()
            val output = PrintWriter(PipedWriter(replies), true)
            val reader = replies.buffered()
            val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
            val bridge = launch(Dispatchers.IO) { McpStdioBridge(config, client).serve(input, output) }

            suspend fun exchange(request: String): String {
                requests.write(request + "\n")
                requests.flush()
                return withTimeout(5_000) { runInterruptible(Dispatchers.IO) { reader.readLine() } }
            }

            try {
                first.start()
                val started = CompletableDeferred<Unit>()
                val stopped = CompletableDeferred<Unit>()
                second.tools.register(
                    Tool("wait_for_server", "Slow provider", buildJsonObject {}) {
                        try {
                            started.complete(Unit)
                            awaitCancellation()
                        } finally {
                            stopped.complete(Unit)
                        }
                    },
                )
                second.start()
                assertNotEquals(first.endpoint, second.endpoint)
                assertNotEquals(first.authToken, second.authToken)
                val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""
                val ping = """{"jsonrpc":"2.0","id":2,"method":"ping"}"""
                assertTrue("error" in exchange(init))
                config.writeText(mcpClientConfigJson(requireNotNull(first.endpoint), first.authToken))
                assertTrue("2025-06-18" in exchange(init))
                first.stop()
                config.writeText(mcpClientConfigJson(requireNotNull(second.endpoint), second.authToken))
                assertTrue("result" in exchange(ping))

                val meta =
                    """"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28",""" +
                        """"io.modelcontextprotocol/clientCapabilities":{}}"""
                val listen =
                    """{"jsonrpc":"2.0","id":3,"method":"subscriptions/listen","params":{""" +
                        """$meta,"notifications":{"toolsListChanged":true}}}"""
                assertTrue("notifications/subscriptions/acknowledged" in exchange(listen))
                val discover = """{"jsonrpc":"2.0","id":4,"method":"server/discover","params":{$meta}}"""
                assertTrue("supportedVersions" in exchange(discover))
                val cancel = """{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":3}}"""
                val response = Json.parseToJsonElement(exchange("$cancel\n$ping")).jsonObject
                assertEquals("2", response.getValue("id").jsonPrimitive.content)

                val slow = """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"wait_for_server"}}"""
                requests.write("$slow\n")
                requests.flush()
                withTimeout(5000) { started.await() }
                val interrupt = """{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":5}}"""
                assertTrue("result" in exchange("$interrupt\n$ping"))
                withTimeout(5000) { stopped.await() }

                config.writeText(mcpClientConfigJson("http://example.invalid:1234/mcp", second.authToken))
                val refused = exchange(ping)
                assertTrue("error" in refused)
                assertFalse(requireNotNull(second.authToken) in refused)
            } finally {
                requests.close()
                withTimeout(5_000) { bridge.join() }
                client.shutdownNow()
                first.stop()
                second.stop()
                root.deleteRecursively()
            }
        }
}
