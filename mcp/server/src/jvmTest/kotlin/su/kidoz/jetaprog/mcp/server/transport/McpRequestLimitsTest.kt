package su.kidoz.jetaprog.mcp.server.transport

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.RequestLimits
import su.kidoz.jetaprog.mcp.server.SecurityConfig
import su.kidoz.jetaprog.mcp.server.tools.Tool
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val BLOCK = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"block"}}"""
private const val PING = """{"jsonrpc":"2.0","id":2,"method":"ping"}"""

class McpRequestLimitsTest {
    @Test
    fun rejectsSizedAndStreamedOversizeBodiesBeforeDispatch() =
        runBlocking {
            val count = AtomicInteger()
            val limit = BLOCK.length
            val transport = HttpMcpTransport("127.0.0.1", 0, limits = RequestLimits(maxBodyBytes = limit))
            transport.start {
                count.incrementAndGet()
                buildJsonObject {}
            }
            try {
                HttpClient.newHttpClient().use { client ->
                    val url = transport.endpointDescription
                    val oversized = BLOCK + " "
                    assertEquals(413, client.post(url, oversized))
                    assertEquals(413, client.post(url, oversized, chunked = true))
                    assertEquals(0, count.get())
                    assertEquals(200, client.post(url, BLOCK, chunked = true))
                    assertEquals(1, count.get())
                }
            } finally {
                transport.stop()
            }
        }

    @Test
    fun admissionAndExecutionDeadlineReleaseTheOnlySlot() =
        runBlocking {
            val limits = RequestLimits(maxConcurrent = 1, executionMillis = 800)
            val server = EmbeddedMcpServer(McpServerConfig(security = SecurityConfig(limits = limits)))
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            server.blockingTool(started, cancelled)
            server.start(true)
            try {
                HttpClient.newHttpClient().use { client ->
                    val url = requireNotNull(server.endpoint)
                    val first = async(Dispatchers.IO) { client.post(url, BLOCK) }
                    withTimeout(5000) { started.await() }
                    assertEquals(503, client.post(url, PING))
                    assertEquals(504, first.await())
                    assertTrue(cancelled.isCompleted)
                    val timeout =
                        server.diagnostics.history.value
                            .first()
                    assertEquals("block", timeout.operation)
                    assertEquals(504, timeout.status)
                    assertEquals(200, client.post(url, PING))
                }
            } finally {
                server.stop()
            }
        }

    @Test
    fun stoppingCancelsSuspendedHandlersAndConcurrentRestartsShareOneBinding() =
        runBlocking {
            val server = EmbeddedMcpServer(McpServerConfig())
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            server.blockingTool(started, cancelled)
            server.start(true)
            try {
                HttpClient.newHttpClient().use { client ->
                    val pending =
                        client.sendAsync(
                            request(requireNotNull(server.endpoint), BLOCK),
                            HttpResponse.BodyHandlers.discarding(),
                        )
                    withTimeout(5000) { started.await() }
                    server.stop()
                    withTimeout(5000) { cancelled.await() }
                    pending.handle { _, _ -> Unit }.get(5, TimeUnit.SECONDS)
                    val endpoints =
                        List(4) {
                            async(Dispatchers.IO) {
                                server.start(true)
                                requireNotNull(server.endpoint)
                            }
                        }
                    val url = endpoints.awaitAll().distinct().single()
                    assertEquals(200, client.post(url, PING))
                }
            } finally {
                server.stop()
            }
        }

    @Test
    fun interruptedClientCancelsOnlyItsOwnRequestAndTheEndpointRecovers() =
        runBlocking {
            val server = EmbeddedMcpServer(McpServerConfig())
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            server.blockingTool(started, cancelled)
            server.start(true)
            try {
                val url = requireNotNull(server.endpoint)
                Socket("127.0.0.1", URI(url).port).use { socket ->
                    socket.getOutputStream().write(payload(BLOCK))
                    withTimeout(5000) { started.await() }
                    HttpClient.newHttpClient().use { assertEquals(200, it.post(url, PING)) }
                }
                withTimeout(5000) { cancelled.await() }
                HttpClient.newHttpClient().use { assertEquals(200, it.post(url, PING)) }
            } finally {
                server.stop()
            }
        }

    @Test
    fun incompleteBodyExpiresBeforeDispatch() =
        runBlocking {
            val transport = HttpMcpTransport("127.0.0.1", 0, limits = RequestLimits(readMillis = 300))
            transport.start { error("No partial body may reach the handler") }
            try {
                Socket("127.0.0.1", URI(transport.endpointDescription).port).use { socket ->
                    socket.soTimeout = 5000
                    val bytes = payload(PING)
                    socket.getOutputStream().write(bytes, 0, bytes.size - 1)
                    val status = socket.getInputStream().bufferedReader().readLine()
                    assertTrue(status.contains("408"), status)
                }
            } finally {
                transport.stop()
            }
        }

    private fun payload(body: String): ByteArray =
        (
            "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n" +
                "Content-Length: ${body.length}\r\n\r\n$body"
        ).encodeToByteArray()

    private fun EmbeddedMcpServer.blockingTool(
        started: CompletableDeferred<Unit>,
        cancelled: CompletableDeferred<Unit>,
    ) {
        tools.register(
            Tool("block", "wait for cancellation", buildJsonObject {}) {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            },
        )
    }

    private fun HttpClient.post(
        url: String,
        body: String,
        chunked: Boolean = false,
    ): Int = send(request(url, body, chunked), HttpResponse.BodyHandlers.discarding()).statusCode()

    private fun request(
        url: String,
        body: String,
        chunked: Boolean = false,
    ): HttpRequest {
        val publisher =
            if (chunked) {
                HttpRequest.BodyPublishers.ofInputStream { body.byteInputStream() }
            } else {
                HttpRequest.BodyPublishers.ofString(body)
            }
        return HttpRequest
            .newBuilder(
                URI(url),
            ).timeout(Duration.ofSeconds(6))
            .header("Content-Type", "application/json")
            .POST(publisher)
            .build()
    }
}
