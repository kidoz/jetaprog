package su.kidoz.jetaprog.mcp.server.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpDiagnostics
import su.kidoz.jetaprog.mcp.server.McpRequest
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.SecurityConfig
import su.kidoz.jetaprog.mcp.server.protocol.McpErrorCodes
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpDiagnosticsTest {
    @Test
    fun concurrentCompletionsAreRetainedOnceAndBounded() =
        runBlocking {
            val records = McpDiagnostics()

            fun entry(index: Int) = McpRequest(index.toLong(), "ping", 1, 35, 200)
            coroutineScope {
                repeat(50) { index -> launch(Dispatchers.Default) { records.record(entry(index)) } }
            }
            assertEquals((0..49).map(::entry).toSet(), records.history.value.toSet())
            val oldest = records.history.value.last()
            records.record(entry(50))
            assertEquals(50, records.history.value.size)
            assertFalse(oldest in records.history.value)
            assertEquals(entry(50), records.history.value.first())
            records.clear()
            assertTrue(records.history.value.isEmpty())
        }

    @Test
    fun unknownNamesClientIdsAndErrorsNeverEnterHistory() =
        runBlocking {
            val token = "private-marker"
            val security = SecurityConfig(authenticationEnabled = true, authToken = token)
            val server = EmbeddedMcpServer(McpServerConfig(security = security))
            server.start(useAvailablePort = true)
            val client = HttpClient.newHttpClient()
            val history = server.diagnostics.history
            try {
                fun post(
                    body: String,
                    credential: String = token,
                ): McpRequest {
                    val request =
                        HttpRequest
                            .newBuilder(URI(server.endpoint))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer $credential")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build()
                    val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
                    val row = history.value.first()
                    assertEquals(response.statusCode(), row.status)
                    assertEquals(response.body().size, row.responseBytes)
                    assertTrue(row.durationMillis >= 0)
                    return row
                }
                val unknown = """{"jsonrpc":"2.0","id":"$token","method":"$token"}"""
                assertEquals(401, post(unknown, "wrong").status)
                assertEquals(400, post("{").status)
                val bad = post(unknown)
                assertEquals(McpErrorCodes.METHOD_NOT_FOUND, bad.errorCode)
                assertTrue(bad.failed)
                val tool = post("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$token"}}""")
                assertEquals("tools/call", tool.operation)
                assertEquals(McpErrorCodes.INVALID_PARAMS, tool.errorCode)
                val notification = post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
                assertEquals(202, notification.status)
                assertFalse(notification.failed)
                assertEquals(5, history.value.size)
                assertFalse(history.value.toString().contains(token))
            } finally {
                client.close()
                server.stop()
            }
            assertTrue(history.value.isEmpty())
        }
}
