package su.kidoz.jetaprog.mcp.server.transport

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.RequestLimits
import su.kidoz.jetaprog.mcp.server.SecurityConfig
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.resources.Resource
import su.kidoz.jetaprog.mcp.server.resources.ResourceContent
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class McpSubscriptionTest {
    @Test
    fun streamAcknowledgesFirstAndReleasesRequestCapacity() =
        runBlocking {
            val allowed = AtomicBoolean(true)
            val version = AtomicInteger()
            val security = SecurityConfig(limits = RequestLimits(maxConcurrent = 1))
            val server = EmbeddedMcpServer(McpServerConfig(security = security), allowTool = { allowed.get() })
            server.tools.register(Tool("fixture", "Fixture", buildJsonObject {}) { ToolResult.Error("unused") })
            server.resources.register(
                Resource("test://one", "One", "Fixture", "text/plain") { ResourceContent.Text("private") },
            )
            server.resources.observe("test://one") { version.get() }
            server.start(true)
            val client = HttpClient.newHttpClient()

            fun request(method: String): HttpRequest {
                val filter = """{"toolsListChanged":true,"resourceSubscriptions":["test://one"]}"""
                val fields = if (method == "subscriptions/listen") ""","notifications":$filter""" else ""
                val body = """{"id":"sub","jsonrpc":"2.0","method":"$method","params":{"_meta":{
                "io.modelcontextprotocol/protocolVersion":"$MCP_REQUEST_VERSION",
                "io.modelcontextprotocol/clientCapabilities":{}}$fields}}"""
                return HttpRequest
                    .newBuilder(URI(requireNotNull(server.endpoint)))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .header("Mcp-Method", method)
                    .header(VERSION_HEADER, MCP_REQUEST_VERSION)
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build()
            }
            try {
                val response = client.send(request("subscriptions/listen"), HttpResponse.BodyHandlers.ofInputStream())
                assertEquals(200, response.statusCode())
                assertContains(response.headers().firstValue("Content-Type").orElse(""), "text/event-stream")
                response.body().bufferedReader().use { reader ->
                    fun event(): String =
                        CompletableFuture
                            .supplyAsync {
                                generateSequence { reader.readLine() }.first { it.startsWith("data: ") }
                            }.get(5, TimeUnit.SECONDS)
                    val ack = event()
                    assertContains(ack, "notifications/subscriptions/acknowledged")
                    assertContains(ack, """"io.modelcontextprotocol/subscriptionId":"sub"""")
                    assertEquals(
                        200,
                        client.send(request("tools/list"), HttpResponse.BodyHandlers.ofString()).statusCode(),
                    )
                    allowed.set(false)
                    version.incrementAndGet()
                    val changes = event() + event()
                    assertContains(changes, "notifications/tools/list_changed")
                    assertContains(changes, "notifications/resources/updated")
                    assertContains(changes, "test://one")
                    assertFalse("private" in changes)
                }
            } finally {
                server.stop()
                client.close()
            }
        }
}
