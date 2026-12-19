package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import su.kidoz.jetaprog.settings.SettingsCategory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpEndpointTest {
    @Test
    fun generatedConfigReachesRealProjectAndSettingsTracksOnlySafeMetadata() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-endpoint").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
            try {
                val text = "Private 🌿"
                root.resolve("secret.txt").writeText(text)
                app.openProject(root.path)
                val file = projectUserData(root.path).resolve("mcp.json")
                val config =
                    Json
                        .parseToJsonElement(file.readText())
                        .jsonObject
                        .getValue("mcpServers")
                        .jsonObject
                        .getValue("jetaprog")
                        .jsonObject
                val url = URI(config.getValue("url").jsonPrimitive.content)
                val auth =
                    config
                        .getValue("headers")
                        .jsonObject
                        .getValue("Authorization")
                        .jsonPrimitive.content
                val vm = app.settingsViewModel
                vm.perform(SettingsIntent.Show)
                val history =
                    assertNotNull(vm.perform(SettingsIntent.SelectCategory(SettingsCategory.TOOLS)).mcpHistory)

                fun call(
                    method: String,
                    params: String = "{}",
                ): String {
                    val request =
                        HttpRequest
                            .newBuilder(url)
                            .timeout(java.time.Duration.ofSeconds(5))
                            .header("Content-Type", "application/json")
                            .header("Authorization", auth)
                    if (method != "initialize") request.header("MCP-Protocol-Version", MCP_PROTOCOL_VERSION)
                    val body = """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
                    val response =
                        client.send(
                            request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                            HttpResponse.BodyHandlers.ofString(),
                        )
                    assertEquals(200, response.statusCode())
                    assertEquals(response.body().encodeToByteArray().size, history.value.first().responseBytes)
                    return response.body()
                }
                val init = """{"protocolVersion":"$MCP_PROTOCOL_VERSION","capabilities":{},
                     "clientInfo":{"name":"test","version":"1"}}"""
                assertTrue(call("initialize", init).contains(MCP_PROTOCOL_VERSION))
                val templates = call("resources/templates/list")
                assertTrue(templates.contains("\"resourceTemplates\":[]"))
                assertFalse(history.value.first().failed)
                val tools =
                    Json
                        .parseToJsonElement(call("tools/list"))
                        .jsonObject
                        .getValue("result")
                        .jsonObject
                        .getValue("tools")
                        .jsonArray
                assertTrue(tools.any { it.jsonObject["name"]?.jsonPrimitive?.content == "read_file" })
                assertTrue(
                    call("tools/call", """{"name":"read_file","arguments":{"path":"secret.txt"}}""").contains(text),
                )
                assertEquals("read_file", history.value.first().operation)
                call("tools/call", """{"name":"read_file","arguments":{"path":"missing"}}""")
                assertTrue(history.value.first().toolError)
                assertFalse(history.value.toString().contains("secret.txt"))
                assertFalse(history.value.toString().contains(text))
                assertFalse(history.value.toString().contains(auth.removePrefix("Bearer ")))
                vm.perform(SettingsIntent.TestMcp)
                val state = withTimeout(10_000) { vm.state.first { !it.testingMcp } }
                assertEquals("Authenticated ping succeeded.", state.mcpCheck)
                assertEquals("ping", history.value.first().operation)
                vm.perform(SettingsIntent.ClearMcpHistory)
                assertTrue(history.value.isEmpty())
                call("ping")
                vm.perform(SettingsIntent.Hide)
                app.closeProject()
                assertTrue(history.value.isEmpty())
                assertFalse(file.exists())
            } finally {
                client.close()
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
