package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.FilterTerm
import su.kidoz.jetaprog.app.database.Predicate
import su.kidoz.jetaprog.app.database.SourceFilter
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Live cases use only the opt-in disposable test servers on loopback. */
internal class McpDatabaseOperationsTest {
    private val credentials = SessionDatabaseCredentialStore()
    private var profile = DatabaseConnectionProfile.create().copy(username = "reader")
    private var secondary: DatabaseConnectionProfile? = null
    private val profiles =
        object : DatabaseProfileStore {
            override suspend fun load() = Result.success(listOfNotNull(profile, secondary))

            override suspend fun save(profiles: List<DatabaseConnectionProfile>) = error("No persistence")
        }
    private var db = McpDatabase(profiles, credentials)
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { db.visible(it) && it !in disabled }
    private var setup = JvmDatabaseExecutionService()
    private var handle = ""
    private var allow = true
    private val prompts = mutableListOf<String>()
    private val name = "fixture_" + databaseId().replace("-", "")

    init {
        registerDatabaseTools(server, { db }, { false }) { action, message ->
            assertEquals(McpSensitiveAction.REVIEW_RUN, action)
            prompts.add(message)
            allow
        }
    }

    private fun port(engine: String): Int {
        val port = System.getenv("JETAPROG_TEST_${engine}_PORT")?.toIntOrNull()
        assumeTrue(port != null)
        return checkNotNull(port)
    }

    private suspend fun call(
        tool: String,
        fields: String = "",
    ): ToolResult {
        val prefix =
            if (tool in setOf("db_connections", "db_apply_change", "db_change_status", "db_apply_migration")) {
                ""
            } else {
                """"connection":"$handle""""
            }
        val body = listOf(prefix, fields).filter { it.isNotEmpty() }.joinToString(",")
        return server.tools.execute(tool, Json.parseToJsonElement("{$body}").jsonObject)
    }

    private suspend fun data(
        tool: String,
        fields: String = "",
    ): JsonObject {
        val result = call(tool, fields)
        return checkNotNull(assertIs<ToolResult.Success>(result, "$tool failed: $result").structuredContent)
    }

    private suspend fun share(
        level: DatabaseAccess = DatabaseAccess.REVIEW,
        scope: DatabaseScope = DatabaseScope(),
    ) {
        db.share(profile, level, scope)
        handle =
            data("db_connections")
                .getValue("connections")
                .jsonArray
                .single()
                .jsonObject
                .text("connection")
    }

    private suspend fun execute(sql: String) =
        setup.execute(profile, credentials.get(profile.id) ?: DatabaseCredential.Empty, sql)

    private suspend fun preview(spec: String) = data("db_preview_change", spec).text("previewId")

    private suspend fun apply(id: String): String =
        data("db_apply_change", """"previewId":"$id","operationId":"${databaseId()}"""").text("status")

    private suspend fun change(spec: String) = apply(preview(spec))

    private fun close() {
        db.close()
        setup.dispose()
        credentials.dispose()
    }

    @Test
    fun contextFollowsGrantsAndToolSettings() =
        runBlocking {
            share(DatabaseAccess.METADATA)
            assertTrue(server.resources.get(DATABASE_SCHEMA) != null)
            assertNull(server.prompts.get(DATABASE_QUERY))
            share(DatabaseAccess.READ)
            assertTrue(server.prompts.get(DATABASE_QUERY) != null)
            assertNull(server.prompts.get(DATABASE_CHANGE))
            disabled = setOf("db_describe")
            assertNull(server.resources.get(DATABASE_SCHEMA))
            assertTrue(server.resources.read(DATABASE_SCHEMA).isFailure)
            assertTrue(server.prompts.generate(DATABASE_QUERY, JsonObject(emptyMap())).isFailure)
            disabled = setOf(DATABASE_SCHEMA)
            assertNull(server.prompts.get(DATABASE_QUERY))
            close()
        }

    @Test
    fun customSqlNeedsSeparateAccessAndReview() =
        runBlocking<Unit> {
            share()
            assertNull(server.tools.get("db_sql"))
            share(DatabaseAccess.SQL_READ)
            assertNull(server.tools.get("db_preview_change"))
            assertNull(server.tools.get("db_migration"))
            val select = """"sql":"SELECT :value::text","parameters":{"value":"hidden"}"""
            allow = false
            assertIs<ToolResult.Error>(call("db_sql", select))
            assertTrue("hidden" in prompts.single())
            for (invalid in listOf("SELECT 1; SELECT 2", "DELETE FROM items", "SELECT 1 INTO items")) {
                assertIs<ToolResult.Error>(call("db_sql", """"sql":"$invalid""""))
            }
            assertEquals(1, prompts.size)
            val audit = data("db_audit")
            assertTrue("denied" in audit.toString())
            assertFalse("hidden" in audit.toString() || "SELECT" in audit.toString())
            db.revoke(profile.id)
            share()
            assertTrue(data("db_audit").getValue("rows").jsonArray.isEmpty())
            close()
        }

    @Test
    fun postgresSchemaTransactionsPlansAndMigrations() =
        runBlocking<Unit> {
            profile =
                profile.copy(
                    host = "127.0.0.1",
                    port = port("PG"),
                    database = "jetaprog_test",
                    username = "jetaprog_test",
                    includedSchemas = setOf(name),
                )
            credentials
                .put(
                    profile.id,
                    DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD"))),
                )
            val table = """"schema":"$name","table":"items""""
            execute("CREATE SCHEMA $name")
            try {
                execute("CREATE TABLE $name.parent(id integer PRIMARY KEY)")
                execute("CREATE TABLE $name.items(id integer PRIMARY KEY, ref integer REFERENCES $name.parent(id))")
                share(DatabaseAccess.SQL_REVIEW)
                val details = data("db_schema", table).toString()
                assertTrue("foreign_key" in details && "CREATE UNIQUE INDEX" in details)
                val plan = data("db_analyze", """$table,"columns":["id"]""").getValue("analysis").jsonObject
                assertEquals(JsonPrimitive(false), plan["executed"])
                assertTrue("estimatedCost" in plan)
                val filtered = """$table,"columns":["id"],"where":{"ref":1}"""
                val suggestion = data("db_analyze", filtered).getValue("analysis").jsonObject
                assertEquals("ref", suggestion.text("candidateColumn"))
                val proposal = """$table,"action":"add_column","column":"label","dataType":"text""""
                allow = false
                assertIs<ToolResult.Error>(call("db_migration", proposal))
                allow = true
                val script = data("db_migration", proposal)
                assertTrue("ADD COLUMN" in script.text("up") && "DROP COLUMN" in script.text("down"))
                assertFalse("label" in data("db_schema", table).toString())
                val index = """$table,"action":"create_index","column":"ref","index":"jp_manual_lookup_idx""""
                val ix = data("db_migration", index)
                execute(script.text("up"))
                execute(ix.text("up"))
                val indexed = data("db_analyze", filtered).getValue("analysis").jsonObject
                assertTrue("ref" in indexed.getValue("leadingKeyMatches").toString())
                assertFalse("candidateColumn" in indexed)
                val after = data("db_schema", table).toString()
                assertTrue("label" in after && "jp_manual_lookup_idx" in after)
                execute(ix.text("down"))
                execute(script.text("down"))
                val reverted = data("db_schema", table).toString()
                assertFalse("label" in reverted || "jp_manual_lookup_idx" in reverted)
                val page = """"sql":"SELECT generate_series(1,30) AS n","pageSize":"preview""""
                val firstPage = data("db_sql", page)
                val asked = prompts.size
                val nextPage = data("db_sql", """$page,"cursor":"${firstPage.text("nextCursor")}"""")
                assertEquals(10, nextPage.getValue("rows").jsonArray.size)
                assertEquals(asked, prompts.size)
                assertIs<ToolResult.Error>(call("db_sql", """$page,"cursor":"${firstPage.text("nextCursor")}""""))

                suspend fun count(): String {
                    val query = """"sql":"SELECT count(*) FROM $name.items WHERE id > :low","parameters":{"low":0}"""
                    return data("db_sql", query)
                        .getValue("rows")
                        .jsonArray
                        .single()
                        .jsonArray
                        .single()
                        .jsonPrimitive.content
                }

                suspend fun transaction(
                    mode: String,
                    a: Int,
                    b: Int,
                ): ToolResult {
                    val ids = listOf(a, b).map { preview("""$table,"operation":"insert","set":{"id":$it}""") }
                    val previews = JsonArray(ids.map(::JsonPrimitive))
                    return call(
                        "db_transaction",
                        """"previewIds":$previews,"action":"$mode","operationId":"${databaseId()}"""",
                    )
                }
                val before = prompts.size
                disabled = setOf("db_apply_change")
                assertIs<ToolResult.Error>(transaction("commit", 1, 2))
                disabled = emptySet()
                assertEquals(before, prompts.size)
                assertEquals("0", count())
                val rolled = assertIs<ToolResult.Success>(transaction("rollback", 1, 2))
                assertEquals("rolled_back", rolled.structuredContent?.text("status"))
                assertEquals("0", count())
                val done = assertIs<ToolResult.Success>(transaction("commit", 1, 2))
                assertEquals(JsonPrimitive(2), done.structuredContent?.get("affectedRows"))
                assertEquals("2", count())
                assertIs<ToolResult.Error>(transaction("commit", 3, 1))
                assertEquals("2", count())
                assertTrue("aborted" in data("db_audit").toString())
                verifyAdvanced(table, proposal)
            } finally {
                execute("DROP SCHEMA $name CASCADE")
                close()
            }
        }

    private suspend fun verifyAdvanced(
        table: String,
        proposal: String,
    ) {
        val scope = DatabaseScope("$name.items", migrations = true)
        share(DatabaseAccess.REVIEW, scope)
        val join = """$table,"joinTable":"parent","joinKey":"ref","foreignKey":"id""""
        val query = """$join,"columns":["joined.id"],"aggregate":"count","gt":{"id":0}"""
        assertIs<ToolResult.Error>(call("db_read", query))
        assertIs<ToolResult.Error>(call("db_compare", """$table,"otherSchema":"$name","otherTable":"parent""""))
        share(DatabaseAccess.REVIEW, DatabaseScope("$name.*", migrations = true))
        execute("INSERT INTO $name.parent VALUES(1)")
        val changes =
            """[{"operation":"update","where":{"id":1},"set":{"ref":1}},""" +
                """{"operation":"delete","where":{"id":2}},{"operation":"insert","set":{"id":3,"ref":1}}]"""

        suspend fun commit(batch: JsonObject) {
            val payload = """"previewIds":${batch["previewIds"]},"action":"commit","operationId":"${databaseId()}""""
            assertEquals("committed", data("db_transaction", payload).text("status"))
        }
        commit(data("db_batch", """$table,"changes":$changes"""))
        val result = data("db_read", query)
        assertEquals(
            "2",
            result
                .getValue("rows")
                .jsonArray
                .single()
                .jsonArray[1]
                .jsonPrimitive.content,
        )
        val comparison = data("db_compare", """$table,"otherSchema":"$name","otherTable":"parent"""")
        assertTrue("ref" in comparison.toString())

        suspend fun migrate(id: String): String {
            val fields = """"previewId":"$id","operationId":"${databaseId()}""""
            return data("db_apply_migration", fields).text("status")
        }
        val denied = data("db_migration", proposal).text("previewId")
        allow = false
        assertEquals("denied", migrate(denied))
        allow = true
        val stale = data("db_migration", proposal).text("previewId")
        execute("ALTER TABLE $name.items ADD COLUMN other text")
        val request = """"previewId":"$stale","operationId":"${databaseId()}""""
        assertIs<ToolResult.Error>(call("db_apply_migration", request))
        assertFalse("label" in data("db_schema", table).toString())
        val reviewed = data("db_migration", proposal)
        val version = reviewed.text("version")
        val id = reviewed.text("previewId")
        assertIs<ToolResult.Error>(call("db_apply_change", """"previewId":"$id","operationId":"bad""""))
        assertEquals("applied", migrate(id))
        assertTrue("label" in data("db_schema", table).toString())
        assertTrue(version in data("db_audit").toString())
        val reverse = data("db_rollback_preview", """$proposal,"version":"$version"""")
        assertTrue("DROP COLUMN" in reverse.text("down") && "previewId" !in reverse)
        assertIs<ToolResult.Error>(call("db_rollback_preview", """$proposal,"version":"wrong""""))
        execute("ALTER TABLE $name.items ADD COLUMN later text")
        assertIs<ToolResult.Error>(call("db_rollback_preview", """$proposal,"version":"$version""""))
        execute("UPDATE $name.items SET label='A,B''C' WHERE id=1")
        for (format in listOf("csv", "json")) {
            val target = """$table,"format":"$format""""
            val read = """$target,"columns":["id","label"],"sort":{"id":1}"""
            val exported = data("db_export", read)
            assertTrue("A,B'C" in exported.text("data"))
            execute("DELETE FROM $name.items")
            commit(data("db_import", """$target,"data":${exported["data"]}"""))
            assertEquals(exported, data("db_export", read))
        }
    }

    @Test
    fun mongoDocumentSnapshotAndId() =
        runBlocking<Unit> {
            profile =
                DatabaseConnectionProfile
                    .create(DatabaseDialect.MONGODB)
                    .copy(host = "127.0.0.1", port = port("MONGODB"), readOnly = false)
            try {
                share()
                val target = """"table":"$name""""
                val id = """"where":{"_id":5}"""
                val insert = """$target,"operation":"insert","set":{"_id":5,"label":"old"}"""
                allow = false
                assertEquals("denied", change(insert))
                allow = true
                assertEquals("committed", change(insert))
                val update = """$target,"operation":"update",$id,"set":{"label":"new"}"""
                val stale = preview(update)
                execute("""{"updateOne":"$name","filter":{"_id":5},"update":{"${'$'}set":{"other":true}}}""")
                assertEquals("conflict", apply(stale))
                assertEquals("committed", change(update))
                assertTrue("new" in data("db_read", """$target,"columns":["label"]""").toString())
                assertEquals("committed", change("""$target,"operation":"delete",$id"""))
                assertFalse("new" in data("db_read", """$target,"columns":["label"]""").toString())
                val oid = databaseId().replace("-", "").take(24)
                val objectTable = """$target,"idType":"objectId""""
                val put = """$objectTable,"operation":"insert","set":{"_id":"$oid","label":"A"}"""
                assertEquals("committed", change(put))
                assertEquals("committed", change("""$objectTable,"operation":"delete","where":{"_id":"$oid"}"""))
            } finally {
                close()
            }
        }

    @Test
    fun redisConditionalStringsAndFields() =
        runBlocking<Unit> {
            profile =
                DatabaseConnectionProfile
                    .create(DatabaseDialect.REDIS)
                    .copy(host = "127.0.0.1", port = port("REDIS"), readOnly = false)
            try {
                share()
                val key = """"table":"$name""""
                val create = """$key,"operation":"SET","set":{"value":"one"}"""
                assertEquals("committed", change(create))
                assertIs<ToolResult.Error>(call("db_preview_change", create))
                val update = """$key,"operation":"SET","set":{"value":"two"},"expected":{"value":"one"}"""
                val stale = preview(update)
                execute("SET $name other")
                assertEquals("conflict", apply(stale))
                assertEquals("committed", change(update.replace("one", "other")))
                assertEquals("committed", change("""$key,"operation":"DEL","expected":{"value":"two"}"""))
                val hash = """$key,"operation":"HSET","where":{"field":"a"},"set":{"value":"east"}"""
                assertEquals("committed", change(hash))
                assertTrue("east" in data("db_read", key).toString())
                execute("DEL $name")
            } finally {
                close()
            }
        }

    @Test
    fun mysqlReviewedCrud() = runBlocking<Unit> { serverCrud(DatabaseDialect.MYSQL) }

    @Test
    fun mariaDbReviewedCrud() = runBlocking<Unit> { serverCrud(DatabaseDialect.MARIADB) }

    private suspend fun serverCrud(dialect: DatabaseDialect) {
        val tls = if (dialect == DatabaseDialect.MYSQL) DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE
        profile =
            DatabaseConnectionProfile.create(dialect).copy(
                host = "127.0.0.1",
                port = port(dialect.name),
                username = "jetaprog_test",
                database = "jetaprog_test",
                sslMode = tls,
            )
        credentials.put(profile.id, DatabaseCredential.fromPassword("fixture"))
        jdbcCrud(profile.database)
    }

    @Test
    fun sqliteReviewedCrud() =
        runBlocking<Unit> {
            val file = Files.createTempFile("db fixture ", ".sqlite")
            try {
                profile =
                    DatabaseConnectionProfile.create(DatabaseDialect.SQLITE).copy(
                        database = file.toString(),
                        readOnly = false,
                    )
                jdbcCrud("main")
            } finally {
                Files.deleteIfExists(file)
            }
        }

    @Test
    fun compareScopedFilesAndCheckLimits() =
        runBlocking<Unit> {
            val left = Files.createTempFile("jp-left", ".sqlite")
            val right = Files.createTempFile("jp-right", ".sqlite")
            try {
                profile =
                    DatabaseConnectionProfile.create(DatabaseDialect.SQLITE).copy(
                        database = left.toString(),
                        readOnly = false,
                    )
                val other =
                    DatabaseConnectionProfile
                        .create(DatabaseDialect.SQLITE)
                        .copy(database = right.toString(), readOnly = false)
                secondary = other
                execute("CREATE TABLE items(id INTEGER PRIMARY KEY, label TEXT)")
                execute("INSERT INTO items VALUES (1,'first'),(2,'second'),(3,'last')")
                setup.execute(other, DatabaseCredential.Empty, "CREATE TABLE copy(id INTEGER PRIMARY KEY, code TEXT)")
                val limits = DatabaseScope(maxRows = 1, maxKiB = 2, timeoutSeconds = 3)
                share(DatabaseAccess.SQL_READ, limits)
                assertEquals(
                    JsonPrimitive(1),
                    data("db_connections")["connections"]!!.jsonArray.single().jsonObject["maxRows"],
                )
                val table = """"schema":"main","table":"items""""
                val read = """$table,"columns":["id"]"""
                assertEquals(1, data("db_read", read)["rows"]!!.jsonArray.size)
                assertIs<ToolResult.Error>(call("db_read", """$read,"limit":2"""))
                assertIs<ToolResult.Error>(call("db_read", """$read,"offset":1"""))
                assertIs<ToolResult.Error>(call("db_sql", """ "sql":"SELECT hex(zeroblob(1500))" """))

                suspend fun compare(scope: String): String {
                    db.share(other, DatabaseAccess.METADATA, DatabaseScope(scope))
                    val entry =
                        data("db_connections")["connections"]!!.jsonArray.single {
                            it.jsonObject.text("connection") != handle
                        }
                    val otherHandle = entry.jsonObject["connection"]
                    return """$table,"otherSchema":"main","otherTable":"copy","otherConnection":$otherHandle"""
                }
                assertIs<ToolResult.Error>(call("db_compare", compare("main.hidden")))
                val both = compare("main.copy")
                val result = data("db_compare", both)
                assertTrue("code" in result.toString())
                assertTrue("label" in data("db_compare", """$both,"cursor":${result["nextCursor"]}""").toString())
                val next = data("db_compare", both).text("nextCursor")
                db.revoke(other.id)
                assertIs<ToolResult.Error>(call("db_compare", """$both,"cursor":"$next""""))
            } finally {
                close()
                Files.deleteIfExists(left)
                Files.deleteIfExists(right)
            }
        }

    private suspend fun jdbcCrud(schema: String) {
        val target = """"schema":"$schema","table":"$name""""
        val where = """"where":{"id":1}"""
        execute("CREATE TABLE $name (id INTEGER PRIMARY KEY, label VARCHAR(50))")
        try {
            share(DatabaseAccess.SQL_REVIEW)
            assertTrue("connected" in data("db_test").toString())
            assertTrue("label" in data("db_schema", target).toString())
            val insert = """$target,"operation":"insert","set":{"id":1,"label":"start"}"""
            assertEquals("committed", change(insert))
            val update = """$target,"operation":"update",$where,"set":{"label":"next"},"expected":{"label":"start"}"""
            val stale = preview(update)
            execute("UPDATE $name SET label='changed' WHERE id=1")
            assertIs<ToolResult.Error>(call("db_apply_change", """"previewId":"$stale","operationId":"stale""""))
            assertEquals("committed", change(update.replace("start", "changed")))
            checkFilteredPreview(schema, "next")
            val read = """$target,"columns":["label"],$where"""
            assertTrue("next" in data("db_read", read).toString())
            val advice = data("db_analyze", read).getValue("analysis").jsonObject
            assertTrue("id" in advice.getValue("leadingKeyMatches").toString())
            assertFalse("candidateColumn" in advice)
            val filter = """$target,"columns":["id"],"where":{"label":"next"}"""
            val compare = data("db_analyze", filter).getValue("analysis").jsonObject
            assertEquals("label", compare.text("candidateColumn"))
            val slow = data("db_slow_queries", """"minimumMillis":0""")
            assertTrue("p95Millis" in slow && "medianMillis" in slow)
            assertTrue(slow.getValue("rows").jsonArray.all { "queryId" in it.jsonObject })
            assertFalse("next" in slow.toString())
            disabled = setOf("db_audit")
            assertIs<ToolResult.Error>(call("db_slow_queries"))
            disabled = emptySet()
            assertTrue("next" in data("db_sql", """"sql":"SELECT label FROM $name"""").toString())
            val delete = """$target,"operation":"delete",$where,"expected":{"label":"next"}"""
            assertEquals("committed", change(delete))
            assertTrue(data("db_read", read).getValue("rows").jsonArray.isEmpty())
            verifyTransfers(target)
        } finally {
            execute("DROP TABLE $name")
            close()
        }
    }

    private suspend fun verifyTransfers(target: String) {
        val content = "id,label\n" + (1..12).joinToString("\n") { "$it,entry$it" }
        val payload = """$target,"format":"csv","data":${JsonPrimitive(content)}"""
        val transfer = """"transferId":"demo""""
        val prepared = data("db_import", "$payload,$transfer")
        val first = data("db_transfer", """$transfer,"action":"status"""")
        assertEquals("prepared", first.text("status"))
        assertEquals(JsonPrimitive(12), first["processed"])
        assertEquals("cancelled", data("db_transfer", """$transfer,"action":"cancel"""").text("status"))

        fun action(
            batch: JsonObject,
            mode: String,
        ) = """"previewIds":${batch["previewIds"]},"action":"$mode","operationId":"${databaseId()}""""
        assertIs<ToolResult.Error>(call("db_transaction", action(prepared, "commit")))
        val rollback = data("db_import", payload)
        assertEquals("rolled_back", data("db_transaction", action(rollback, "rollback")).text("status"))
        val page = """$target,"columns":["id"],"sort":{"id":1},"limit":5"""
        assertTrue(data("db_read", page).getValue("rows").jsonArray.isEmpty())
        val commit = data("db_import", payload)
        assertEquals("committed", data("db_transaction", action(commit, "commit")).text("status"))
        val export = """$page,"format":"json""""
        assertEquals(JsonPrimitive(5), data("db_export", export)["nextOffset"])
        assertEquals(JsonPrimitive(2), data("db_export", """$export,"offset":10""")["rows"])
        val key = """{"table":"$name","joinKey":"id","foreignKey":"id"}"""
        val second = """{"table":"$name","joinKey":"j1.id","foreignKey":"id"}"""
        val query = """$target,"columns":["j2.label"],"sort":{"id":1},"offset":1,"joins":[$key,$second],"exists":$key"""
        val rows = data("db_read", query).getValue("rows").jsonArray
        assertEquals(
            "entry2",
            rows
                .first()
                .jsonArray
                .single()
                .jsonPrimitive.content,
        )
        assertEquals(11, rows.size)
        val duplicate = "id,label\n20,new\n1,duplicate"
        val conflict = data("db_import", """$target,"format":"csv","data":${JsonPrimitive(duplicate)}""")
        assertIs<ToolResult.Error>(call("db_transaction", action(conflict, "commit")))
        assertTrue(data("db_read", """$page,"where":{"id":20}""").getValue("rows").jsonArray.isEmpty())
    }

    private fun configureEngine(
        engine: DatabaseDialect,
        dbName: String,
        user: String,
    ) {
        profile =
            DatabaseConnectionProfile.create(engine).copy(
                host = "127.0.0.1",
                port = port(engine.name),
                username = user,
                database = dbName,
                sslMode = if (engine == DatabaseDialect.SQLSERVER) DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE,
                readOnly = false,
            )
        val password = checkNotNull(System.getenv("JETAPROG_TEST_${engine.name}_PASSWORD"))
        credentials.put(profile.id, DatabaseCredential.fromPassword(password))
    }

    @Test
    fun oracleReviewedCrud() =
        runBlocking<Unit> {
            configureEngine(DatabaseDialect.ORACLE, "FREEPDB1", "JETAPROG_TEST")
            enterpriseCrud("JETAPROG_TEST")
        }

    @Test
    fun sqlServerReviewedCrud() =
        runBlocking<Unit> {
            configureEngine(DatabaseDialect.SQLSERVER, "jetaprog_test", "jetaprog_test")
            enterpriseCrud("dbo")
        }

    @Test
    fun sqlServerCompatibilityMode() =
        runBlocking<Unit> {
            val url = "jdbc:h2:mem:$name;MODE=MSSQLServer;DATABASE_TO_LOWER=TRUE"
            profile =
                DatabaseConnectionProfile.create(DatabaseDialect.SQLSERVER).copy(
                    database = "jetaprog_test",
                    username = "jetaprog_test",
                    readOnly = false,
                    includedSchemas = setOf("dbo"),
                )
            assertTrue(
                java.sql.DriverManager
                    .getDriver(profile.jdbcUrl())
                    .javaClass.name
                    .contains("SQLServerDriver"),
            )

            fun service() = JvmDatabaseExecutionService { _, _ -> java.sql.DriverManager.getConnection(url) }
            db.close()
            setup.dispose()
            db = McpDatabase(profiles, credentials) { service() }
            setup = service()
            java.sql.DriverManager.getConnection(url).use { keeper ->
                keeper.createStatement().use { it.execute("CREATE SCHEMA IF NOT EXISTS dbo") }
                enterpriseCrud("dbo")
            }
        }

    private suspend fun checkFilteredPreview(
        schema: String,
        value: String,
    ) {
        val credential = credentials.get(profile.id) ?: DatabaseCredential.Empty
        val owner = setup.introspect(profile, credential).single { it.name == schema }
        val table = owner.tables.single { it.name == name }
        val target = TableStructure(profile, owner, table)
        val filter = SourceFilter(listOf(FilterTerm("label", Predicate.PREFIX, value)), sort = "id")
        val query = filter.command(target, 1)
        val page = setup.executeCommand(profile, credential, query, 1)
        assertEquals(value, page.rows.single()[1])
    }

    private suspend fun enterpriseCrud(schema: String) {
        val dialect = profile.dialect
        val target = """"schema":"$schema","table":"$name""""
        val table = dialect.quoteIdentifier(schema) + "." + dialect.quoteIdentifier(name)
        val id = dialect.quoteIdentifier("id")
        val label = dialect.quoteIdentifier("label")
        execute("CREATE TABLE $table ($id INTEGER PRIMARY KEY, $label VARCHAR(50))")
        try {
            share()
            assertTrue("connected" in data("db_test").toString())
            assertNull(server.tools.get("db_sql"))
            assertNull(server.tools.get("db_explain"))
            assertTrue("label" in data("db_schema", target).toString())
            val insert = """$target,"operation":"insert","set":{"id":1,"label":"start"}"""
            val analysis =
                data("db_analyze", """$target,"columns":["id"],"where":{"id":1}""").getValue("analysis").jsonObject
            assertEquals(JsonPrimitive(false), analysis["planAvailable"])
            assertEquals(JsonPrimitive(false), analysis["executed"])
            if (dialect == DatabaseDialect.ORACLE) assertTrue("id" in analysis["leadingKeyMatches"].toString())
            assertEquals("committed", change(insert))
            val where = """"where":{"id":1}"""
            val update = """$target,"operation":"update",$where,"set":{"label":"next"},"expected":{"label":"start"}"""
            assertEquals("committed", change(update))
            checkFilteredPreview(schema, "next")
            val read = """$target,"columns":["label"],$where"""
            assertTrue("next" in data("db_read", read).toString())
            assertEquals("committed", change("""$target,"operation":"delete",$where,"expected":{"label":"next"}"""))
            assertTrue(data("db_read", read).getValue("rows").jsonArray.isEmpty())
            verifyTransfers(target)
        } finally {
            execute("DROP TABLE $table")
            close()
        }
    }

    @Test
    fun clickHouseAnalyticalReads() =
        runBlocking<Unit> {
            configureEngine(DatabaseDialect.CLICKHOUSE, "jetaprog_test", "jetaprog_test")
            val target = """"schema":"jetaprog_test","table":"$name""""
            execute("CREATE TABLE $name (id UInt32, label String) ENGINE=MergeTree ORDER BY id")
            try {
                execute("INSERT INTO $name VALUES (1,'one'), (2,'two')")
                checkFilteredPreview("jetaprog_test", "two")
                val readOnly =
                    setup.execute(
                        profile.copy(readOnly = true),
                        checkNotNull(credentials.get(profile.id)),
                        "SELECT getSetting('readonly')",
                    )
                assertEquals("1", readOnly.rows.single().single())
                db.share(profile, DatabaseAccess.REVIEW)
                assertFalse(db.visible("db_preview_change"))
                share(DatabaseAccess.READ)
                assertTrue("connected" in data("db_test").toString())
                assertTrue("label" in data("db_schema", target).toString())
                val query = """$target,"columns":["label"],"where":{"label":"two"}"""
                assertTrue("two" in data("db_read", query).toString())
                assertTrue("two" in data("db_export", """$query,"format":"csv"""").toString())
                val analysis = data("db_analyze", query).getValue("analysis").jsonObject
                assertEquals("label", analysis.text("candidateColumn"))
                assertTrue("sortingKeyMatches" in analysis)
                assertTrue("id" in data("db_analyze", """$target,"columns":["id"],"sort":{"id":1}""").toString())
                assertNull(server.tools.get("db_sql"))
                assertNull(server.tools.get("db_transaction"))
            } finally {
                execute("DROP TABLE $name")
                close()
            }
        }

    @Test
    fun starRocksChangesRequirePrimaryKeys() =
        runBlocking<Unit> {
            profile =
                DatabaseConnectionProfile
                    .create(DatabaseDialect.STARROCKS)
                    .copy(host = "127.0.0.1", port = port("SR"), username = "root", database = "jetaprog_test")
            val target = """"schema":"jetaprog_test","table":"$name""""
            val ddl =
                "(id INT, label VARCHAR(50)) PRIMARY KEY(id) DISTRIBUTED BY HASH(id) BUCKETS 1 " +
                    "PROPERTIES (\"replication_num\"=\"1\")"
            execute("CREATE TABLE $name $ddl")
            try {
                share(DatabaseAccess.SQL_REVIEW)
                assertTrue("PRIMARY KEY" in data("db_schema", target).toString())
                val put = """$target,"operation":"upsert","set":{"id":1,"label":"old"}"""
                assertEquals("committed", change(put))
                val where = """"where":{"id":1}"""
                val update = """$target,"operation":"update",$where,"set":{"label":"new"},"expected":{"label":"old"}"""
                assertEquals("committed", change(update))
                val query = """$target,"columns":["label"],$where"""
                assertTrue("new" in data("db_read", query).toString())
                assertTrue("analysis" in data("db_analyze", query))
                assertTrue("new" in data("db_sql", """"sql":"SELECT label FROM $name"""").toString())
                assertEquals("committed", change("""$target,"operation":"delete",$where,"expected":{"label":"new"}"""))
                assertTrue(data("db_read", query).getValue("rows").jsonArray.isEmpty())
                execute("DROP TABLE $name")
                execute("CREATE TABLE $name " + ddl.replace("PRIMARY KEY", "DUPLICATE KEY"))
                assertIs<ToolResult.Error>(call("db_preview_change", put))
            } finally {
                execute("DROP TABLE IF EXISTS $name")
                close()
            }
        }
}
