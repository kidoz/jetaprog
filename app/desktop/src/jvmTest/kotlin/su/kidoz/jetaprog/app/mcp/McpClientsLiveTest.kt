package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.WorkspaceTrust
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

/** CLI checks with disposable homes and fixtures. No model calls. */
class McpClientsLiveTest {
    @Test
    fun codexListsIdeToolsAndResources() = checkCodex(false)

    @Test
    fun codexListsCompactCatalog() = checkCodex(true)

    @Test
    fun codexReviewsAndAppliesACompiledChange() =
        runBlocking {
            val root = Files.createTempDirectory("codex-review").toRealPath().toFile()
            val home = Files.createTempDirectory("codex-home").toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val file = root.resolve("Demo.java")
                val before =
                    "class Demo { private static int answer() { return 7 * 6; } " +
                        "public static void main(String[] args) { if (answer() != 42) throw new AssertionError(); } }"
                file.writeText(before)
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(root.path)
                withCodex(app.mcpServer, home) { rpc ->
                    val start =
                        buildJsonObject {
                            put("cwd", root.path)
                            put("ephemeral", true)
                        }
                    val thread = rpc(3, "thread/start", start.toString()).getValue("thread").jsonObject.getValue("id")
                    var sequence = 3

                    suspend fun call(
                        name: String,
                        input: JsonObject,
                    ): JsonObject {
                        val inspect =
                            app.mcpServer.tools
                                .list()
                                .any { it.name == "inspect" } &&
                                app.mcpServer.tools
                                    .list()
                                    .none { it.name == name }
                        val params =
                            buildJsonObject {
                                put("threadId", thread)
                                put("server", "jeta")
                                put("tool", if (inspect) "inspect" else name)
                                if (inspect) {
                                    putJsonObject("arguments") {
                                        put("tool", name)
                                        put("arguments", input)
                                    }
                                } else {
                                    put("arguments", input)
                                }
                            }
                        val result = rpc(++sequence, "mcpServer/tool/call", params.toString())
                        check(result["isError"] != JsonPrimitive(true)) { "$name failed: $result" }
                        return result["structuredContent"]?.jsonObject ?: result
                    }
                    val point =
                        buildJsonObject {
                            put("path", file.name)
                            put("line", 1)
                            put("column", before.indexOf("answer") + 1)
                        }
                    call("project_info", buildJsonObject { put("path", file.name) })
                    val summary = call("symbol_context", point)
                    assertEquals(sourceSha256(before), summary.sourceString("sourceSha256"))
                    val input = JsonObject(point + ("discoverCallers" to JsonPrimitive(true)))
                    val row =
                        call("code_actions", input).getValue("actions").jsonArray.single {
                            it.jsonObject.sourceString("refactoring") == "introduce_parameter"
                        }
                    val tool = "introduce_parameter"
                    val plan = call(tool, JsonObject(input + ("actionId" to row.jsonObject.getValue("actionId"))))
                    val request =
                        buildJsonObject {
                            put("action", "apply")
                            put("previewId", plan.getValue("previewId"))
                        }
                    coroutineScope {
                        val pending = async { call(tool, request) }
                        val approval =
                            withTimeout(15000) {
                                app.mcpApprovals.requests
                                    .filterNotNull()
                                    .first()
                            }
                        assertEquals(before, file.readText())
                        assertEquals(plan.sourceString("diff"), approval.message)
                        approval.allow()
                        assertEquals("applied", pending.await().sourceString("status"))
                    }
                    val after = file.readText()
                    assertTrue("answer(7 * 6)" in after && "answer(int value)" in after)
                    val compiler = javax.tools.ToolProvider.getSystemJavaCompiler()
                    assertEquals(0, compiler.run(null, null, null, "--release", "8", "-proc:none", file.path))
                    val java = File(System.getProperty("java.home"), "bin/java")
                    val test = ProcessBuilder(java.path, "-cp", root.path, "Demo").start()
                    try {
                        assertTrue(test.waitFor(10, TimeUnit.SECONDS))
                        assertEquals(0, test.exitValue())
                    } finally {
                        test.destroyForcibly()
                    }
                    val diagnostics =
                        call(
                            "validate_java",
                            buildJsonObject {
                                put("path", file.name)
                                put("format", "json")
                                put("content", after)
                            },
                        )
                    assertEquals(sourceSha256(after), diagnostics.sourceString("sourceSha256"))
                    assertTrue(diagnostics.getValue("diagnostics").jsonArray.isEmpty())
                }
            } finally {
                app.shutdown()
                home.deleteRecursively()
                root.deleteRecursively()
            }
        }

    private fun checkCodex(compact: Boolean) = checkClient(compact) { server, home -> withCodex(server, home) }

    private suspend fun withCodex(
        server: EmbeddedMcpServer,
        home: File,
        workflow: suspend (suspend (Int, String, String) -> JsonObject) -> Unit = {},
    ) {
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
                    if (message["id"] == JsonPrimitive(id)) {
                        check("error" !in message) { "$method failed: ${message["error"]}" }
                        return message.getValue("result").jsonObject
                    }
                }
            }
            withTimeout(90_000) {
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
                workflow(::rpc)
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
