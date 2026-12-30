package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.mcp.server.protocol.MCP_PROTOCOL_VERSION
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.settings.SettingsCategory
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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

                assertFalse(
                    tools.any {
                        it.jsonObject
                            .getValue("name")
                            .jsonPrimitive.content in mcpDatabaseTools
                    },
                )
                assertFalse(DATABASE_SCHEMA in call("resources/list"))
                assertFalse(DATABASE_QUERY in call("prompts/list"))
                verifyDatabaseSharing(app, ::call)
                verifyReviewedWrite(app, ::call)

                fun diagnostics(since: String) =
                    Json
                        .parseToJsonElement(
                            call("tools/call", """{"name":"get_diagnostics","arguments":{"since":"$since"}}"""),
                        ).jsonObject
                        .getValue("result")
                        .jsonObject
                        .getValue("structuredContent")
                        .jsonObject
                val revision = diagnostics("start").getValue("revision").jsonPrimitive.content
                val changes = diagnostics(revision)
                assertEquals(revision, changes.getValue("revision").jsonPrimitive.content)
                assertTrue(changes.getValue("added").jsonArray.isEmpty())
                assertTrue(changes.getValue("removed").jsonArray.isEmpty())
                assertFalse(history.value.toString().contains(revision))
                assertTrue(
                    call("tools/call", """{"name":"read_file","arguments":{"path":"secret.txt"}}""").contains(text),
                )
                assertEquals("read_file", history.value.first().operation)

                fun readSince(since: String): String =
                    call("tools/call", """{"name":"read_file","arguments":{"path":"secret.txt","since":"$since"}}""")

                fun String.fields() =
                    Json
                        .parseToJsonElement(this)
                        .jsonObject
                        .getValue("result")
                        .jsonObject
                        .getValue("structuredContent")
                        .jsonObject
                val lines = (1..400).map { "line $it\n" }
                val original = lines.joinToString("")
                val source = root.resolve("secret.txt")
                source.writeText(original)
                val snapshot = readSince("start")
                assertEquals(
                    original,
                    snapshot
                        .fields()
                        .getValue("text")
                        .jsonPrimitive.content,
                )
                val base =
                    snapshot
                        .fields()
                        .getValue("revision")
                        .jsonPrimitive.content
                val unchanged = readSince(base)
                assertTrue(
                    unchanged
                        .fields()
                        .getValue("edits")
                        .jsonArray
                        .isEmpty(),
                )
                source.writeText(lines.toMutableList().apply { set(249, "$text\n") }.joinToString(""))
                val delta = readSince(base)
                val edit =
                    delta
                        .fields()
                        .getValue("edits")
                        .jsonArray
                        .single()
                        .jsonObject
                assertEquals("250", edit.getValue("startLine").jsonPrimitive.content)
                assertEquals("1", edit.getValue("deleteCount").jsonPrimitive.content)
                assertEquals("$text\n", edit.getValue("text").jsonPrimitive.content)
                assertFalse(delta.contains("line 249"))
                assertFalse(history.value.toString().contains(base))
                val sizes = listOf(snapshot, unchanged, delta).map { it.encodeToByteArray().size }
                println("File sync response bytes $sizes")
                assertTrue(sizes.last() * 5 < sizes.first())
                verifyBatch(app, root, ::call)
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
                val restarted = vm.perform(SettingsIntent.RestartMcp)
                assertFalse(restarted.retryMcpAvailable)
                assertTrue(history.value.isEmpty())
                assertTrue(file.readText().contains(assertNotNull(app.mcpServer.endpoint)))
                assertEquals("Authenticated ping succeeded.", app.mcpServer.testConnection())
                assertEquals("ping", history.value.single().operation)
                val edits = assertNotNull(restarted.mcpEdits)
                assertTrue(edits.value.single().undone)
                vm.perform(SettingsIntent.Hide)
                app.closeProject()
                assertTrue(edits.value.isEmpty())
                assertTrue(history.value.isEmpty())
                assertFalse(file.exists())
            } finally {
                client.close()
                app.shutdown()
                root.deleteRecursively()
            }
        }

    private suspend fun verifyReviewedWrite(
        app: JetaProgApplication,
        call: (String, String) -> String,
    ) = coroutineScope {
        val port = System.getenv("JETAPROG_TEST_PG_PORT")?.toIntOrNull() ?: return@coroutineScope
        val credentials = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD")))
        val schema = "http_" + databaseId().replace("-", "")
        val profile =
            DatabaseConnectionProfile.create().copy(
                host = "127.0.0.1",
                database = "jetaprog_test",
                username = "jetaprog_test",
                port = port,
                includedSchemas = setOf(schema),
            )
        val database = assertNotNull(app.session.value).databaseViewModel
        val driver = JvmDatabaseExecutionService()

        suspend fun sql(text: String) = driver.execute(profile, credentials, text)

        fun invoke(
            tool: String,
            fields: String,
        ) = Json
            .parseToJsonElement(
                call("tools/call", """{"name":"$tool","arguments":{$fields}}"""),
            ).jsonObject
            .getValue("result")
            .jsonObject

        fun data(
            tool: String,
            fields: String,
        ) = invoke(tool, fields).getValue("structuredContent").jsonObject

        fun handle() =
            data("db_connections", "")
                .getValue("connections")
                .jsonArray
                .single()
                .jsonObject
                .text("connection")
        sql("CREATE SCHEMA $schema")
        try {
            sql("CREATE TABLE $schema.orders (id int PRIMARY KEY, label text)")
            sql("CREATE TABLE $schema.hidden (id int PRIMARY KEY)")
            database.perform(DatabaseIntent.SaveProfile(profile, credentials))
            val scope = DatabaseScope("$schema.orders")
            database.perform(DatabaseIntent.ShareWithMcp(profile, DatabaseAccess.REVIEW, scope))
            val connection = """"connection":"${handle()}""""
            val table = """$connection,"schema":"$schema","table":"orders""""
            assertFalse("hidden" in data("db_describe", connection).toString())
            assertTrue(DATABASE_SCHEMA in call("resources/list", "{}"))
            val schemaRequest = """{"uri":"$DATABASE_SCHEMA"}"""
            val context = call("resources/read", schemaRequest)
            assertTrue("orders" in context && "column" in context && "hidden" !in context)
            val prompts = call("prompts/list", "{}")
            assertTrue(DATABASE_QUERY in prompts && DATABASE_CHANGE in prompts)
            val task = """{"name":"$DATABASE_CHANGE","arguments":{"goal":"Prepare one update"}}"""
            assertTrue("db_preview_change" in call("prompts/get", task))
            assertTrue(
                "structuredContent" !in invoke("db_read", table.replace("orders", "hidden") + ""","columns":["id"]"""),
            )
            val change = """$table,"operation":"insert","set":{"id":42}"""
            val id = data("db_preview_change", change).text("previewId")
            val result =
                async(Dispatchers.IO) {
                    data("db_apply_change", """"previewId":"$id","operationId":"http-write"""")
                }
            val decision =
                withTimeout(5000) {
                    app.mcpApprovals.requests
                        .filterNotNull()
                        .first()
                }
            assertTrue("orders" in decision.message && "42" in decision.message)
            decision.allow()
            assertEquals("committed", result.await().text("status"))
            val rows = data("db_read", """$table,"columns":["id"]""").getValue("rows").jsonArray
            assertEquals(
                "42",
                rows
                    .single()
                    .jsonArray
                    .single()
                    .jsonPrimitive.content,
            )
            verifyExternalClients(app, schema, handle())
            database.perform(DatabaseIntent.InspectMcpActivity(profile))
            assertTrue(
                database.state.value.mcpActivity
                    ?.second
                    .orEmpty()
                    .any { "committed" in it },
            )
            database.perform(DatabaseIntent.ShareWithMcp(profile, null))
            assertFalse("db_read" in call("tools/list", "{}"))
            assertFalse(DATABASE_SCHEMA in call("resources/list", "{}"))
            assertTrue("error" in call("resources/read", schemaRequest))
            assertTrue("error" in call("prompts/get", task))
            database.perform(DatabaseIntent.ShareWithMcp(profile, DatabaseAccess.METADATA, scope))
            val audit = data("db_audit", """"connection":"${handle()}"""")
            assertEquals("true", audit["persistent"].toString())
            assertTrue("committed" in audit.toString())
            assertFalse("orders" in audit.toString() || "http-write" in audit.toString())
        } finally {
            database.perform(DatabaseIntent.DeleteProfile(profile.id))
            sql("DROP SCHEMA $schema CASCADE")
            driver.dispose()
        }
    }

    private suspend fun verifyDatabaseSharing(
        app: JetaProgApplication,
        call: (String, String) -> String,
    ) {
        val database = assertNotNull(app.session.value).databaseViewModel
        val target = DatabaseConnectionProfile.create().copy(name = "Example warehouse", username = "reader")
        val password = DatabaseCredential.fromPassword("fixture-password")
        database.perform(DatabaseIntent.SaveProfile(target, password))
        try {
            database.perform(DatabaseIntent.ShareWithMcp(target, DatabaseAccess.METADATA))
            val catalog = call("tools/list", "{}")
            assertTrue("db_describe" in catalog)
            assertFalse("db_read" in catalog)
            val request = """{"name":"db_connections","arguments":{}}"""
            val response = call("tools/call", request)
            assertTrue(target.name in response)
            assertFalse(target.id in response || "fixture-password" in response || "localhost" in response)
            database.perform(DatabaseIntent.SaveProfile(target.copy(name = "Updated"), null))
            assertFalse("db_connections" in call("tools/list", "{}"))
            assertFalse(target.name in call("tools/call", request))
        } finally {
            database.perform(DatabaseIntent.DeleteProfile(target.id))
        }
    }

    private suspend fun verifyBatch(
        app: JetaProgApplication,
        root: File,
        call: (String, String) -> String,
    ) = coroutineScope {
        val files = listOf("first.txt", "second.txt").map { root.resolve(it).apply { writeText("old") } }
        val editor = assertNotNull(app.session.value).editorViewModel
        editor.perform(EditorIntent.OpenFile(files.first().path))

        fun request(id: String? = null): String =
            buildJsonObject {
                put("name", "edit_files")
                putJsonObject("arguments") {
                    if (id == null) {
                        putJsonArray("files") {
                            for (file in files) {
                                add(
                                    buildJsonObject {
                                        put("path", file.name)
                                        put("expectedSha256", sourceSha256("old"))
                                        putJsonArray("edits") { add(FileEdit(1, 1, "new").json()) }
                                    },
                                )
                            }
                        }
                    } else {
                        put("action", "apply")
                        put("previewId", id)
                    }
                }
            }.toString()

        fun invoke(id: String? = null) =
            Json
                .parseToJsonElement(call("tools/call", request(id)))
                .jsonObject
                .getValue("result")
                .jsonObject
                .getValue("structuredContent")
                .jsonObject

        val preview = invoke()
        val id = assertNotNull(preview.sourceString("previewId"))
        val result = async(Dispatchers.IO) { invoke(id) }
        val decision =
            withTimeout(5000) {
                app.mcpApprovals.requests
                    .filterNotNull()
                    .first()
            }
        assertEquals(preview.sourceString("diff"), decision.message)
        assertEquals(listOf("old", "old"), files.map { it.readText() })
        decision.allow()
        assertEquals("applied", result.await().sourceString("status"))
        assertEquals(listOf("new", "new"), files.map { it.readText() })
        assertEquals("new", editor.state.value.content)
        val vm = app.settingsViewModel
        val history = assertNotNull(vm.state.value.mcpEdits)
        val edit = history.value.single()
        assertEquals("edit_files", edit.tool)
        assertEquals(decision.message, edit.diff)
        assertFalse(history.value.toString().contains("first.txt"))
        val undo = SettingsIntent.UndoMcpEdit(edit.id)
        files.last().writeText("changed outside")
        assertNotNull(vm.perform(undo).mcpUndoError)
        assertEquals(listOf("new", "changed outside"), files.map { it.readText() })
        assertFalse(history.value.single().undone)
        val firstOnly = SettingsIntent.UndoMcpEdit(edit.id, setOf(0))
        val comparisons = assertNotNull(vm.state.value.mcpMerge)
        val conflict = assertNotNull(comparisons.value)
        val keepSecond = SettingsIntent.ApplyMcpMerge(conflict.id, mapOf(conflict.conflicts.single() to false))
        assertEquals(null, vm.perform(keepSecond).mcpUndoError)
        assertEquals(null, comparisons.value)
        assertEquals(listOf("old", "changed outside"), files.map { it.readText() })
        assertEquals("old", editor.state.value.content)
        assertEquals(setOf(0), history.value.single().restored)
        assertNotNull(vm.perform(firstOnly).mcpUndoError)
        assertNotNull(vm.perform(undo).mcpUndoError)
        files.last().writeText("new")
        assertEquals(null, vm.perform(undo).mcpUndoError)
        assertEquals(listOf("old", "old"), files.map { it.readText() })
        assertEquals("old", editor.state.value.content)
        assertTrue(history.value.single().undone)
        assertNotNull(vm.perform(undo).mcpUndoError)
        val redo = SettingsIntent.RedoMcpEdit(edit.id)
        files.last().writeText("changed after undo")
        assertNotNull(vm.perform(redo).mcpRedoError)
        assertEquals("old", editor.state.value.content)
        val redoReview = assertNotNull(comparisons.value)
        vm.perform(SettingsIntent.CancelMcpMerge(redoReview.id))
        assertEquals(null, comparisons.value)
        assertEquals(null, vm.perform(SettingsIntent.RedoMcpEdit(edit.id, setOf(0))).mcpRedoError)
        assertEquals(listOf("new", "changed after undo"), files.map { it.readText() })
        assertEquals("new", editor.state.value.content)
        assertNotNull(vm.perform(redo).mcpRedoError)
        val merge = assertNotNull(comparisons.value)
        val text = "new + changed after undo"
        val custom = SettingsIntent.ApplyMcpMerge(merge.id, emptyMap(), mapOf(merge.conflicts.single() to text))
        assertFalse(custom.toString().contains(text))
        assertEquals(null, vm.perform(custom).mcpRedoError)
        assertEquals(listOf("new", text), files.map { it.readText() })
        assertEquals(null, comparisons.value)
        assertTrue(history.value.single().undoable)
        assertNotNull(vm.perform(undo).mcpUndoError)
        val revert = assertNotNull(comparisons.value)
        val restore = SettingsIntent.ApplyMcpMerge(revert.id, mapOf(revert.conflicts.single() to true))
        assertEquals(null, vm.perform(restore).mcpUndoError)
        assertEquals(listOf("old", "old"), files.map { it.readText() })
        assertFalse(
            app.mcpServer.diagnostics.history.value
                .toString()
                .contains(id),
        )
    }
}

internal suspend fun verifyExternalClients(
    app: JetaProgApplication,
    schema: String,
    handle: String,
) {
    if (System.getenv("JETAPROG_TEST_MCP_PYTHON") == null) return
    val tools = app.mcpServer.tools
    val read = """"schema":"$schema","table":"orders","columns":["id"],"limit":1"""
    val args = Json.parseToJsonElement("""{"connection":"$handle",$read}""").jsonObject
    withTimeout(90000) {
        coroutineScope {
            val client =
                launch {
                    runInterruptible(Dispatchers.IO) { runDatabaseClients(app, schema) }
                }
            var count = 0
            app.mcpApprovals.requests.filterNotNull().take(5).collect { request ->
                assertTrue("orders" in request.message && schema in request.message && "43" in request.message)
                // A second client can poll the pending operation but must not start another query.
                val op = Json.parseToJsonElement("""{"operationId":"fixture-$count"}""").jsonObject
                val status = assertIs<ToolResult.Success>(tools.execute("db_change_status", op))
                assertEquals("pending", assertNotNull(status.structuredContent).text("status"))
                assertIs<ToolResult.Error>(tools.execute("db_read", args))
                if (count++ == 0) request.deny() else request.allow()
            }
            client.join()
        }
    }
    assertIs<ToolResult.Success>(tools.execute("db_read", args))
}

private fun runDatabaseClients(
    app: JetaProgApplication,
    schema: String,
) {
    val python = System.getenv("JETAPROG_TEST_MCP_PYTHON") ?: return
    val file = projectUserData(assertNotNull(app.session.value).projectPath).resolve("mcp.json")
    val script =
        checkNotNull(McpEndpointTest::class.java.getResourceAsStream("/mcp_database_clients.py"))
            .bufferedReader()
            .use { it.readText() }
    val command = listOf(python, "-c", script, file.absolutePath, schema, "--fixture-crud")
    val process = ProcessBuilder(command).inheritIO().start()
    try {
        assertTrue(process.waitFor(90, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
    } finally {
        process.destroyForcibly()
    }
}
