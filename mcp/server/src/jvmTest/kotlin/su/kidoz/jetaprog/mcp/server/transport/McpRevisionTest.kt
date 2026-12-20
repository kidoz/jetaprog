package su.kidoz.jetaprog.mcp.server.transport

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.mcp.server.CapabilitiesConfig
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.SseConfig
import su.kidoz.jetaprog.mcp.server.TransportsConfig
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class McpRevisionTest {
    @Test
    fun disabledBindingDoesNotReportRunning() =
        runBlocking {
            val server = EmbeddedMcpServer(McpServerConfig(transports = TransportsConfig(sse = SseConfig(false))))
            server.start()
            assertFalse(server.running)
            assertNull(server.endpoint)
        }

    @Test
    fun bothRevisionsShareTheEndpointAndInvalidRequestsNeverInvokeTools() =
        runBlocking {
            val config =
                McpServerConfig(
                    transports = TransportsConfig(sse = SseConfig(port = 0)),
                    capabilities = CapabilitiesConfig(resources = false, prompts = false),
                )
            val server = EmbeddedMcpServer(config)
            val count = AtomicInteger()
            server.tools.register(
                Tool("test", "test", buildJsonObject { put("type", "object") }) {
                    count.incrementAndGet()
                    ToolResult.Error("denied")
                },
            )
            server.start()
            val url = URI(requireNotNull(server.endpoint))
            val client = HttpClient.newHttpClient()

            fun request(
                method: String,
                version: String = MCP_REQUEST_VERSION,
                header: String = method,
                name: String? = null,
                arguments: String = "{}",
                status: Int = 200,
            ): String {
                val builder =
                    HttpRequest
                        .newBuilder(url)
                        .header("Content-Type", "application/json")
                        .header("Accept", "application/json, text/event-stream")
                builder.header(VERSION_HEADER, version)
                val meta =
                    if (version == MCP_REQUEST_VERSION) {
                        builder.header("Mcp-Method", header)
                        name?.let { builder.header("Mcp-Name", it) }
                        """{"io.modelcontextprotocol/protocolVersion":"$version",
                            "io.modelcontextprotocol/clientCapabilities":{}}"""
                    } else {
                        "{}"
                    }
                val params = """{"_meta":$meta,"name":"test","arguments":$arguments}"""
                val body = """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
                val response =
                    client.send(
                        builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                        HttpResponse.BodyHandlers.ofString(),
                    )
                assertEquals(status, response.statusCode(), response.body())
                assertFalse(response.headers().firstValue("Mcp-Session-Id").isPresent)
                return response.body()
            }
            try {
                assertContains(request("ping", status = 404), "-32601")
                assertContains(request("ping", MCP_PROTOCOL_VERSION), "result")
                val discovery = request("server/discover")
                assertContains(discovery, "supportedVersions")
                assertContains(discovery, "\"resultType\":\"complete\"")
                assertContains(request("tools/list"), "io.modelcontextprotocol/serverInfo")
                assertFalse(discovery.contains("resources"))
                assertContains(request("resources/list", status = 404), "-32601")
                assertContains(request("resources/templates/list", status = 404), "-32601")
                assertContains(request("initialize", MCP_PROTOCOL_VERSION), MCP_PROTOCOL_VERSION)
                assertContains(request("tools/call", "unknown", status = 400), "-32022")
                assertContains(request("tools/call", header = "ping", name = "test", status = 400), "-32020")
                assertContains(request("tools/call", name = "other", status = 400), "-32020")
                assertContains(request("tools/call", MCP_PROTOCOL_VERSION, arguments = "[]"), "-32602")
                assertEquals(0, count.get())
                assertContains(request("tools/call", name = "=?base64?dGVzdA==?="), "\"isError\":true")
                assertEquals(1, count.get())
            } finally {
                client.close()
                server.stop()
            }
        }
}
