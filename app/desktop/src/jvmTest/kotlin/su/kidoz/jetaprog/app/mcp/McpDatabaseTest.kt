package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.DatabaseViewModel
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.database.SqlCommand
import su.kidoz.jetaprog.mcp.server.protocol.MCP_REQUEST_VERSION
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.ServerInfo
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class McpDatabaseTest {
    private val credentials = SessionDatabaseCredentialStore()
    private var profile = DatabaseConnectionProfile.create().copy(username = "jetaprog_test", name = "Development")
    private val store =
        object : DatabaseProfileStore {
            override suspend fun load() = Result.success(listOf(profile))

            override suspend fun save(profiles: List<DatabaseConnectionProfile>) = Result.success(Unit)
        }
    private val vm = DatabaseViewModel(store, credentials, JvmDatabaseExecutionService())
    private val database = vm.mcpDatabase
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { it !in disabled && database.visible(it) }
    private var approve: suspend (String) -> Boolean = { error("Unexpected review") }
    private var handle = ""

    init {
        registerDatabaseTools(server, { database }, { true }) { action, message ->
            assertEquals(McpSensitiveAction.REVIEW_RUN, action)
            approve(message)
        }
    }

    private suspend fun call(
        name: String,
        fields: String = "",
    ): ToolResult {
        val connection = name !in setOf("db_connections", "db_apply_change", "db_change_status")
        val prefix = if (connection) """"connection":"$handle"""" else ""
        val body = listOf(prefix, fields).filter(String::isNotEmpty).joinToString(",")
        return server.tools.execute(name, Json.parseToJsonElement("{$body}").jsonObject)
    }

    private suspend fun data(
        name: String,
        fields: String = "",
    ): JsonObject = assertNotNull(assertIs<ToolResult.Success>(call(name, fields)).structuredContent)

    private suspend fun share(access: DatabaseAccess) {
        vm.perform(DatabaseIntent.ShareWithMcp(profile, access))
        val entry =
            data("db_connections")
                .getValue("connections")
                .jsonArray
                .single()
                .jsonObject
        assertEquals(setOf("connection", "alias", "engine", "access"), entry.keys)
        assertEquals(access.name, entry.text("access"))
        handle = entry.text("connection")
    }

    @Test
    fun bothProtocolVersionsAdvertiseOnlyGrantedTools() =
        runBlocking {
            val dispatcher = McpDispatcher(ServerInfo("test", "1"), server.tools)
            for (modern in listOf(false, true)) {
                suspend fun rpc(method: String): JsonObject {
                    val request =
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", 1)
                            put("method", method)
                            putJsonObject("params") {
                                if (modern) {
                                    putJsonObject("_meta") {
                                        put("io.modelcontextprotocol/protocolVersion", MCP_REQUEST_VERSION)
                                    }
                                }
                                if (method == "tools/call") {
                                    put("name", "db_connections")
                                    putJsonObject("arguments") {}
                                }
                            }
                        }
                    return checkNotNull(dispatcher.handle(request)).getValue("result").jsonObject
                }
                assertTrue(rpc("tools/list").getValue("tools").jsonArray.isEmpty())
                share(DatabaseAccess.READ)
                assertEquals(11, rpc("tools/list").getValue("tools").jsonArray.size)
                val payload = rpc("tools/call").getValue("structuredContent").jsonObject
                assertEquals(
                    handle,
                    payload
                        .getValue("connections")
                        .jsonArray
                        .single()
                        .jsonObject
                        .text("connection"),
                )
                vm.perform(DatabaseIntent.ShareWithMcp(profile, null))
            }
            vm.dispose()
        }

    @Test
    fun starRocksReadUsesConfiguredCatalogAndBoundParameters() =
        runBlocking {
            profile =
                DatabaseConnectionProfile
                    .create(DatabaseDialect.STARROCKS)
                    .copy(username = "reader", catalog = "warehouse", includedSchemas = setOf("sales"))
            val driver = mockk<DatabaseSessionService>(relaxed = true)
            val command = slot<SqlCommand>()
            val table = DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("title", "text", true, 1)))
            coEvery { driver.introspect(any(), any(), false) } returns
                listOf(DatabaseSchema("warehouse", "sales", listOf(table)))
            coEvery { driver.executeCommand(any(), any(), capture(command), any()) } returns
                DatabaseQueryResult(emptyList(), emptyList(), null, 2, false, emptyList())
            val db = McpDatabase(store, credentials) { driver }
            db.share(profile, DatabaseAccess.READ)

            suspend fun invoke(
                tool: String,
                args: JsonObject,
            ) = db.call(tool, args, false, { true }, { false })
            val connections = assertIs<ToolResult.Success>(invoke("db_connections", JsonObject(emptyMap())))
            val data = checkNotNull(connections.structuredContent)
            val connection =
                data
                    .getValue("connections")
                    .jsonArray
                    .single()
                    .jsonObject
                    .text("connection")
            val params =
                """{"connection":"$connection","schema":"sales","table":"orders","columns":["title"],""" +
                    """"where":{"title":"O'Reilly"},"limit":5}"""
            val args = Json.parseToJsonElement(params).jsonObject
            assertIs<ToolResult.Success>(invoke("db_read", args))
            assertEquals(
                "SELECT `title` FROM `warehouse`.`sales`.`orders` WHERE `title` = :v0 LIMIT 6",
                command.captured.sql,
            )
            assertEquals(mapOf("v0" to "O'Reilly"), command.captured.values)
            assertIs<ToolResult.Success>(invoke("db_explain", args))
            assertTrue(command.captured.sql.startsWith("EXPLAIN"))
            assertIs<ToolResult.Error>(invoke("db_read", JsonObject(args + ("schema" to JsonPrimitive("other")))))
            assertFalse(db.visible("db_preview_change"))
            db.close()
        }

    @Test
    fun revocationCancelsAnInFlightTestAndRejectsTheHandle() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val driver = mockk<DatabaseSessionService>(relaxed = true)
            coEvery { driver.testConnection(any(), any()) } coAnswers {
                started.complete(Unit)
                awaitCancellation()
            }
            val db = McpDatabase(store, credentials) { driver }
            db.share(profile, DatabaseAccess.READ)

            suspend fun invoke(
                tool: String,
                args: JsonObject,
            ) = db.call(tool, args, false, { true }, { false })
            val connections = assertIs<ToolResult.Success>(invoke("db_connections", JsonObject(emptyMap())))
            val data = checkNotNull(connections.structuredContent)
            val connection =
                data
                    .getValue("connections")
                    .jsonArray
                    .single()
                    .jsonObject
                    .text("connection")
            val args = buildJsonObject { put("connection", connection) }
            val active = async { invoke("db_test", args) }
            started.await()
            db.revoke(profile.id)
            active.join()
            assertTrue(active.isCancelled)
            db.share(profile, DatabaseAccess.READ)
            assertIs<ToolResult.Error>(invoke("db_test", args))
            db.close()
        }

    @Test
    fun deadlineAndNamedTransferInterruptActiveWork() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val driver = mockk<DatabaseSessionService>(relaxed = true)
            coEvery { driver.testConnection(any(), any()) } coAnswers { awaitCancellation() }
            coEvery { driver.introspect(any(), any(), false) } coAnswers {
                started.complete(Unit)
                awaitCancellation()
            }
            val db =
                McpDatabase(store, credentials) {
                    assertEquals(1, it)
                    driver
                }
            db.share(profile, DatabaseAccess.READ, DatabaseScope(timeoutSeconds = 1))

            suspend fun invoke(
                tool: String,
                args: JsonObject,
            ) = db.call(tool, args, false, { true }, { false })
            val connections = assertIs<ToolResult.Success>(invoke("db_connections", JsonObject(emptyMap())))
            val items = assertNotNull(connections.structuredContent)["connections"]!!.jsonArray
            val handle = items.single().jsonObject.text("connection")
            val params = buildJsonObject { put("connection", handle) }
            val timed = assertIs<ToolResult.Error>(invoke("db_test", params))
            assertTrue("timed out" in timed.toString())
            val export =
                """{"connection":"$handle","transferId":"t","schema":"public",""" +
                    """"table":"orders","columns":["id"],"format":"csv"}"""
            val active = async { invoke("db_export", Json.parseToJsonElement(export).jsonObject) }
            kotlinx.coroutines.withTimeout(5000) { started.await() }

            suspend fun transfer(action: String): String {
                val result =
                    invoke(
                        "db_transfer",
                        buildJsonObject {
                            put("connection", handle)
                            put("transferId", "t")
                            put("action", action)
                        },
                    )
                return assertIs<ToolResult.Success>(result).structuredContent!!.text("status")
            }
            assertEquals("running", transfer("status"))
            assertEquals("cancelled", transfer("cancel"))
            assertIs<ToolResult.Error>(active.await())
            db.close()
        }

    @Test
    fun projectGrantsAndSettingsRestrictBothDiscoveryAndCalls() =
        runBlocking {
            assertTrue(server.tools.list().isEmpty())
            assertIs<ToolResult.Error>(call("db_connections"))
            share(DatabaseAccess.METADATA)
            assertEquals(
                setOf("db_test", "db_describe", "db_connections", "db_schema", "db_compare", "db_audit"),
                server.tools
                    .list()
                    .map { it.name }
                    .toSet(),
            )
            assertIs<ToolResult.Error>(call("db_read", """"table":"orders""""))
            val other = McpDatabase(store, credentials)
            assertFalse(other.visible("db_test"))
            disabled = setOf("db_test")
            assertNull(server.tools.get("db_test"))
            assertIs<ToolResult.Error>(call("db_test"))
            val old = handle
            share(DatabaseAccess.READ)
            assertNotEquals(old, handle)
            assertNull(server.tools.get("db_apply_change"))
            assertIs<ToolResult.Error>(call("db_read", """"table":"orders","sql":"SELECT 1""""))
            assertIs<ToolResult.Error>(call("db_read", """"table":"orders","limit":201"""))
            vm.perform(DatabaseIntent.ShareWithMcp(profile, null))
            assertTrue(server.tools.list().isEmpty())
            share(DatabaseAccess.REVIEW)
            assertEquals(
                false,
                server.tools
                    .get("db_apply_change")
                    ?.annotations
                    ?.readOnlyHint,
            )
            assertEquals(
                true,
                server.tools
                    .get("db_apply_change")
                    ?.annotations
                    ?.destructiveHint,
            )
            credentials.put(profile.id, DatabaseCredential.fromPassword("fixture"))
            assertTrue(server.tools.list().isEmpty())
            credentials.remove(profile.id)
            assertTrue(server.tools.list().isEmpty())
            vm.dispose()
        }

    @Test
    fun refusesUnsafeTargetsAndChangedProfiles() =
        runBlocking {
            database.share(profile.copy(host = "remote.example"), DatabaseAccess.READ)
            database.share(profile.copy(readOnly = true), DatabaseAccess.REVIEW)
            assertTrue(server.tools.list().isEmpty())
            share(DatabaseAccess.READ)
            profile = profile.copy(database = "changed")
            assertIs<ToolResult.Error>(call("db_test"))
            assertTrue(data("db_connections").getValue("connections").jsonArray.isEmpty())
            vm.dispose()
            assertTrue(server.tools.list().isEmpty())
        }

    @Test
    fun postgresReviewedCrudAndConcurrentChanges() =
        runBlocking {
            val port = System.getenv("JETAPROG_TEST_PG_PORT")?.toIntOrNull()
            assumeTrue(port != null)
            val schema = "jp_" + databaseId().replace("-", "")
            profile =
                profile.copy(
                    host = "127.0.0.1",
                    database = "jetaprog_test",
                    port = checkNotNull(port),
                    includedSchemas = setOf(schema),
                )
            val credential = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD")))
            credentials.put(profile.id, credential)
            val setup = JvmDatabaseExecutionService()

            suspend fun sql(text: String) = setup.execute(profile, credential, text)
            val target = """"schema":"$schema","table":"orders""""
            val read = """$target,"columns":["id","label"],"where":{"id":1}"""

            suspend fun preview(change: String) = data("db_preview_change", "$target,$change").text("previewId")

            fun apply(
                id: String,
                op: String,
            ) = """"previewId":"$id","operationId":"$op""""

            suspend fun status(op: String) = data("db_change_status", """"operationId":"$op"""").text("status")

            suspend fun label() =
                data("db_read", read)
                    .getValue("rows")
                    .jsonArray
                    .single()
                    .jsonArray[1]
            sql("CREATE SCHEMA $schema")
            try {
                sql("CREATE TABLE $schema.orders (id int PRIMARY KEY, label text)")
                share(DatabaseAccess.SQL_REVIEW)
                assertEquals(
                    mcpDatabaseTools - "db_apply_migration",
                    server.tools
                        .list()
                        .map { it.name }
                        .toSet(),
                )
                assertTrue(data("db_test").getValue("connected").jsonPrimitive.boolean)
                val columns = data("db_describe", target).getValue("rows").jsonArray
                assertEquals(2, columns.size)
                assertTrue(
                    columns
                        .first()
                        .jsonObject
                        .getValue("primaryKey")
                        .jsonPrimitive.boolean,
                )
                val readonly = JvmDatabaseExecutionService(DB_TIMEOUT)
                try {
                    val mode = readonly.execute(profile.copy(readOnly = true), credential, "SHOW transaction_read_only")
                    assertEquals("on", mode.rows.single().single())
                } finally {
                    readonly.dispose()
                }
                assertTrue(data("db_explain", read).getValue("rows").jsonArray.isNotEmpty())
                val insert = """"operation":"insert","set":{"id":1,"label":"O'Reilly"}"""
                val denied = preview(insert)
                assertTrue(data("db_read", read).getValue("rows").jsonArray.isEmpty())
                approve = { false }
                assertEquals("denied", data("db_apply_change", apply(denied, "a")).text("status"))
                assertEquals("denied", status("a"))
                assertIs<ToolResult.Error>(call("db_apply_change", apply(denied, "b")))
                approve = { message ->
                    assertTrue("orders" in message && "O'Reilly" in message)
                    assertEquals("pending", status("b"))
                    true
                }
                val approved = preview(insert)
                assertEquals("committed", data("db_apply_change", apply(approved, "b")).text("status"))
                assertEquals("committed", status("b"))
                assertEquals(JsonPrimitive("O'Reilly"), label())
                val update = """"operation":"update","where":{"id":1},"set":{"label":null}"""
                val stale = preview(update)
                assertIs<ToolResult.Error>(call("db_apply_change", apply(stale, "b")))
                approve = {
                    sql("UPDATE $schema.orders SET label = 'new' WHERE id = 1")
                    true
                }
                assertIs<ToolResult.Error>(call("db_apply_change", apply(stale, "c")))
                assertEquals("aborted", status("c"))
                assertEquals(JsonPrimitive("new"), label())
                approve = { true }
                val fresh = preview("""$update,"expected":{"label":"new"}""")
                assertEquals("committed", data("db_apply_change", apply(fresh, "d")).text("status"))
                assertEquals(JsonNull, label())
                val delete = """"operation":"delete","where":{"id":1}"""
                assertIs<ToolResult.Error>(call("db_preview_change", """$target,"operation":"delete""""))
                assertIs<ToolResult.Error>(
                    call("db_preview_change", """$target,"operation":"delete","where":{"label":null}"""),
                )
                approve = {
                    disabled = setOf("db_apply_change")
                    true
                }
                assertIs<ToolResult.Error>(call("db_apply_change", apply(preview(delete), "e")))
                disabled = emptySet()
                assertEquals(JsonNull, label())
                approve = { true }
                assertEquals("committed", data("db_apply_change", apply(preview(delete), "f")).text("status"))
                sql("INSERT INTO $schema.orders SELECT i, 'page' FROM generate_series(1, 25) i")
                val page = """$target,"columns":["id"],"sort":{"id":1}"""
                val first = data("db_read", page)
                assertEquals(20, first.getValue("rows").jsonArray.size)
                sql("DELETE FROM $schema.orders")
                val next = """$page,"cursor":"${first.text("nextCursor")}""""
                assertEquals(5, data("db_read", next).getValue("rows").jsonArray.size)
                assertIs<ToolResult.Error>(call("db_read", next))
                lostCommitResponse(target, insert)
                assertEquals(JsonPrimitive("O'Reilly"), label())
            } finally {
                sql("DROP SCHEMA $schema CASCADE")
                setup.dispose()
                vm.dispose()
            }
        }

    private suspend fun lostCommitResponse(
        target: String,
        insert: String,
    ) {
        val db =
            McpDatabase(store, credentials) {
                val driver = JvmDatabaseExecutionService(DB_TIMEOUT)
                object : DatabaseSessionService by driver {
                    override suspend fun finish(
                        token: String,
                        commit: Boolean,
                    ) {
                        driver.finish(token, commit)
                        error("Lost reply after commit")
                    }
                }
            }
        db.share(profile, DatabaseAccess.REVIEW)

        suspend fun invoke(
            tool: String,
            fields: String = "",
        ) = db.call(tool, Json.parseToJsonElement("{$fields}").jsonObject, false, { true }, { true })
        try {
            val listed = assertIs<ToolResult.Success>(invoke("db_connections"))
            val entry =
                checkNotNull(listed.structuredContent)
                    .getValue("connections")
                    .jsonArray
                    .single()
                    .jsonObject
            val fields = """"connection":"${entry.text("connection")}",$target,$insert"""
            val preview = assertIs<ToolResult.Success>(invoke("db_preview_change", fields))
            val id = checkNotNull(preview.structuredContent).text("previewId")
            val op = """"operationId":"lost""""
            val apply = """"previewId":"$id",$op"""
            val result = assertIs<ToolResult.Error>(invoke("db_apply_change", apply))
            assertFalse("Lost reply" in result.message)
            val status = assertIs<ToolResult.Success>(invoke("db_change_status", op))
            assertEquals("unknown", checkNotNull(status.structuredContent).text("status"))
            assertIs<ToolResult.Error>(invoke("db_apply_change", apply))
        } finally {
            db.close()
        }
    }

    @Test
    fun nativeReadOnlyTools() =
        runBlocking {
            for (engine in listOf(DatabaseDialect.MONGODB, DatabaseDialect.REDIS)) {
                val port = System.getenv("JETAPROG_TEST_${engine.name}_PORT")?.toIntOrNull()
                assumeTrue(port != null)
                profile = DatabaseConnectionProfile.create(engine).copy(host = "127.0.0.1", port = checkNotNull(port))
                vm.perform(DatabaseIntent.LoadProfiles)
                val setup = JvmDatabaseExecutionService()
                val key = "test_" + databaseId().replace("-", "")
                val mongo = engine == DatabaseDialect.MONGODB
                val insert =
                    if (mongo) {
                        """{"insertOne":"$key","document":{"label":"east","other":"hidden"}}"""
                    } else {
                        "SET $key east"
                    }
                setup.execute(profile.copy(readOnly = false), DatabaseCredential.Empty, insert)
                setup.dispose()
                share(DatabaseAccess.METADATA)
                if (!mongo) assertNull(server.tools.get("db_describe"))
                share(DatabaseAccess.READ)
                assertTrue(data("db_test").getValue("connected").jsonPrimitive.boolean)
                assertTrue(key in data("db_describe").toString())
                assertNull(server.tools.get("db_apply_change"))
                assertNull(server.tools.get("db_explain"))
                val fields = if (mongo) ""","columns":["label"],"where":{"label":"east"}""" else ""
                val result = data("db_read", """"table":"$key"$fields""").toString()
                assertTrue("east" in result && "hidden" !in result)
            }
            vm.dispose()
        }
}
