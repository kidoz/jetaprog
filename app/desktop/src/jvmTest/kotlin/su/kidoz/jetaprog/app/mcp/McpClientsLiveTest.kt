package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.mcpClientConfigJson
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Opt-in CLI discovery checks with disposable homes, no project and no model calls. */
class McpClientsLiveTest {
    @Test
    fun codexListsIdeToolsAndResources() = checkCodex(false)

    @Test
    fun codexListsCompactCatalog() = checkCodex(true)

    private fun checkCodex(compact: Boolean) =
        checkClient(compact) { server, home ->
            home.resolve("config.toml").writeText(
                """
                [mcp_servers.jeta]
                url = "${server.endpoint}"
                bearer_token_env_var = "JETA_TOKEN"
                """.trimIndent(),
            )
            val builder = isolated(home, "codex", "app-server", "--stdio")
            builder.environment()["JETA_TOKEN"] = requireNotNull(server.authToken)
            val process = builder.start()
            try {
                val writer = process.outputStream.bufferedWriter()
                val reader = process.inputStream.bufferedReader()

                suspend fun rpc(
                    id: Int,
                    method: String,
                    params: String,
                ): JsonObject {
                    val key = if (id == 0) "" else """"id":$id,"""
                    writer.write("""{"jsonrpc":"2.0",$key"method":"$method","params":$params}""")
                    writer.newLine()
                    writer.flush()
                    if (id == 0) return JsonObject(emptyMap())
                    while (true) {
                        if (!reader.ready()) {
                            check(process.isAlive) { "Codex exited during $method" }
                            delay(25)
                            continue
                        }
                        val message = Json.parseToJsonElement(reader.readLine()).jsonObject
                        if (message["id"] == JsonPrimitive(id)) return message.getValue("result").jsonObject
                    }
                }
                withTimeout(30_000) {
                    val info = """{"name":"jetaprog_test","version":"1"}"""
                    rpc(1, "initialize", """{"clientInfo":$info,"capabilities":{"experimentalApi":true}}""")
                    rpc(0, "initialized", "{}")
                    val data = rpc(2, "mcpServerStatus/list", "{}").getValue("data").jsonArray
                    val entry = data.single { it.jsonObject["name"] == JsonPrimitive("jeta") }.jsonObject
                    assertEquals(
                        server.tools
                            .list()
                            .map { it.name }
                            .toSet(),
                        entry.getValue("tools").jsonObject.keys,
                    )
                    assertEquals(server.resources.list().size, entry.getValue("resources").jsonArray.size)
                }
            } finally {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            }
        }

    @Test
    fun claudeCodeChecksServerHealth() =
        checkClient { server, home ->
            val config =
                Json
                    .parseToJsonElement(mcpClientConfigJson(requireNotNull(server.endpoint), server.authToken))
                    .jsonObject
                    .getValue("mcpServers")
                    .jsonObject
                    .getValue("jetaprog")

            fun cli(
                vararg args: String,
                input: String = "",
            ): String {
                val process = isolated(home, "claude", "mcp", *args).start()
                try {
                    process.outputStream.bufferedWriter().use { it.write(input) }
                    assertTrue(process.waitFor(30, TimeUnit.SECONDS))
                    assertEquals(0, process.exitValue())
                    return process.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                }
            }
            cli("add-json", "-s", "user", "jeta", "-", input = config.toString())
            assertTrue(cli("list").lineSequence().any { "jeta:" in it && "Connected" in it })
        }

    @Test
    fun grokListsBothCatalogs() {
        val grok = System.getenv("JETAPROG_TEST_GROK").orEmpty()
        assumeTrue(grok.isNotBlank(), "Set JETAPROG_TEST_GROK to the Grok Build executable")
        for (compact in listOf(false, true)) {
            checkClient(compact) { server, home ->
                home.resolve("config.toml").writeText(
                    """
                    [mcp_servers.jetaprog]
                    url = "${server.endpoint}"
                    headers = { Authorization = "Bearer ${'$'}{JETA_TOKEN}" }
                    """.trimIndent(),
                )
                val builder = isolated(home, grok, "mcp", "list-tools", "jetaprog")
                builder.environment()["GROK_HOME"] = home.path
                builder.environment()["JETA_TOKEN"] = requireNotNull(server.authToken)
                val process = builder.start()
                try {
                    assertTrue(process.waitFor(30, TimeUnit.SECONDS))
                    assertEquals(0, process.exitValue())
                    val names =
                        process.inputStream.bufferedReader().useLines { lines ->
                            lines
                                .map { it.trim() }
                                .filter { it.startsWith("- ") }
                                .map { it.removePrefix("- ").substringBefore(" ") }
                                .toSet()
                        }
                    assertEquals(
                        server.tools
                            .list()
                            .map { it.name }
                            .toSet(),
                        names,
                    )
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                }
            }
        }
    }

    private fun checkClient(
        compact: Boolean = false,
        check: suspend (EmbeddedMcpServer, File) -> Unit,
    ) = runBlocking {
        val server = newProjectMcpServer(0)
        val home = Files.createTempDirectory("mcp-client").toFile()
        try {
            registerIdeTools(server, JvmFileSystem(), { null }, compact = { compact })
            server.start()
            check(server, home)
            val history = server.diagnostics.history.value
            assertTrue(history.any { it.operation == "initialize" || it.operation == "server/discover" })
            assertTrue(history.none { it.failed }, history.toString())
        } finally {
            server.stop()
            home.deleteRecursively()
        }
    }

    private fun isolated(
        home: File,
        vararg args: String,
    ): ProcessBuilder =
        ProcessBuilder(*args).directory(home).redirectError(ProcessBuilder.Redirect.DISCARD).apply {
            environment().apply {
                keys.retainAll(setOf("PATH", "SystemRoot", "TMP", "TEMP", "TMPDIR"))
                put("HOME", home.path)
                put("USERPROFILE", home.path)
                put("CODEX_HOME", home.path)
                put("CLAUDE_CONFIG_DIR", home.path)
                put("CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC", "1")
                put("NO_PROXY", "127.0.0.1")
            }
        }
}
