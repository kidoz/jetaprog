package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.app.ui.database.foreignLinks
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import java.nio.file.Files
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class DatabaseAdminTest {
    @Test
    fun profilerGroupsRepeatedRunsByScopeAndHonorsLimit() {
        val profile = DatabaseConnectionProfile.create()
        val context = QueryContext(profile.id, profile.name, 50, false)
        val run = SqlRun(1, context, SqlChoice("SELECT :arg"), "test")
        val result = DatabaseQueryResult(emptyList(), listOf(listOf("private")), null, 1, false, emptyList())
        var data = emptyList<QueryMeasurement>()
        for (i in 1L..101L) {
            data = data.including(run.copy(id = i).measure(profile, result.copy(elapsedMillis = i)))
        }
        assertEquals(100, data.size)
        val group = data.series(profile.id).single()
        assertEquals(101L, group.peak)
        assertEquals(96L, group.p95)
        assertEquals(51.5, group.average)
        assertTrue(data.series("different").isEmpty())
        assertNull(run.copy(context = context.copy(explain = true)).measure(profile, result))
        assertNull(run.copy(gridUpdate = true).measure(profile, result))
        val other = run.copy(schema = "other").measure(profile, result)
        assertEquals(2, data.including(other).series(profile.id).size)
    }

    @Test
    fun savedLayoutIsIsolatedAndResettable() {
        val id = UUID.randomUUID().toString()
        val layout = DatabaseLayout(roomy = true, types = false, actions = true, grouped = true)
        try {
            DatabaseLayouts.write(id, layout)
            assertEquals(layout, DatabaseLayouts.read(id))
            assertEquals(DatabaseLayout(), DatabaseLayouts.read("$id-other"))
        } finally {
            DatabaseLayouts.write(id, DatabaseLayout())
        }
        assertEquals(DatabaseLayout(), DatabaseLayouts.read(id))
    }

    @Test
    fun draftsQuoteNamesAndExcludeBodyText() {
        val pg = DatabaseConnectionProfile.create()
        val row = listOf("FUNCTION", "a\"b", "integer", "sql", "sensitive")
        val request = AdminRequest(pg, AdminPage.ROUTINES, "sales")
        val sql = assertNotNull(request.draft(row, "next\"name"))
        assertEquals("ALTER FUNCTION \"sales\".\"a\"\"b\"(integer) RENAME TO \"next\"\"name\";", sql)
        assertNull(request.draft(row, ""))
        assertNull(request.draft(row, "a\"b"))
        assertNull(AdminRequest(pg.copy(readOnly = true), AdminPage.ROUTINES, "sales").draft(row, "next"))
        assertNull(request.draft(row.toMutableList().apply { set(2, "int); SELECT 1;") }, "next"))
        assertEquals(listOf(AdminPage.PROFILE), DatabaseDialect.STARROCKS.adminPages)
        assertTrue(AdminPage.SESSIONS !in DatabaseDialect.SQLITE.adminPages)
    }

    @Test
    fun postgresCatalog() = server(DatabaseDialect.POSTGRESQL, "PG")

    @Test
    fun mysqlCatalog() = server(DatabaseDialect.MYSQL, "MYSQL")

    @Test
    fun mariaCatalog() = server(DatabaseDialect.MARIADB, "MARIADB")

    @Test
    fun sqliteCatalog() =
        runBlocking {
            val file = Files.createTempFile("jp5-admin", ".sqlite")
            try {
                exercise(
                    DatabaseConnectionProfile
                        .create(DatabaseDialect.SQLITE)
                        .copy(database = file.toString(), readOnly = false),
                    DatabaseCredential.Empty,
                )
            } finally {
                Files.deleteIfExists(file)
            }
        }

    @Test
    fun adminStateIsIsolated() =
        runBlocking {
            val file = Files.createTempFile("jp5-state", ".sqlite")
            val profile = DatabaseConnectionProfile.create(DatabaseDialect.SQLITE).copy(database = file.toString())
            val store =
                object : DatabaseProfileStore {
                    override suspend fun load(): Result<List<DatabaseConnectionProfile>> =
                        Result.success(listOf(profile))

                    override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> =
                        error("No persistence")
                }
            val credentials = SessionDatabaseCredentialStore()
            val vm = DatabaseViewModel(store, credentials, JvmDatabaseExecutionService())

            suspend fun perform(intent: DatabaseIntent): DatabaseState {
                vm.perform(intent)
                return withTimeout(10_000) {
                    while (vm.state.value.isBusy) delay(10)
                    vm.state.value
                }
            }
            try {
                perform(DatabaseIntent.ExecuteSql("SELECT 1", profile.id))
                val loaded = perform(DatabaseIntent.RefreshSchema)
                val scope = loaded.schemas.single()
                assertTrue(loaded.measurements.isNotEmpty())
                val request = AdminRequest(profile, AdminPage.TRIGGERS, scope.name)
                val catalog = perform(SqlIntent.ReadAdmin(request))
                assertNotNull(catalog.admin?.result, catalog.error)
                assertEquals(loaded.query, catalog.query)
                assertEquals(loaded.history, catalog.history)
                assertEquals(loaded.measurements, catalog.measurements)
                assertEquals(loaded.result, catalog.result)
                assertNull(perform(SqlIntent.ClearAdmin).admin)
                assertTrue(perform(SqlIntent.ClearMeasurements(profile.id)).measurements.isEmpty())
            } finally {
                vm.dispose()
                credentials.dispose()
                Files.deleteIfExists(file)
            }
        }

    private fun server(
        dialect: DatabaseDialect,
        code: String,
    ) = runBlocking {
        val port = System.getenv("JETAPROG_TEST_${code}_PORT")?.toIntOrNull()
        assumeTrue(port != null)
        val profile =
            DatabaseConnectionProfile.create(dialect).copy(
                host = "127.0.0.1",
                port = checkNotNull(port),
                database = "jetaprog_test",
                username = "jetaprog_test",
                sslMode = if (dialect == DatabaseDialect.MYSQL) DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE,
                includedSchemas = setOf(if (code == "PG") "public" else "jetaprog_test"),
            )
        exercise(
            profile,
            DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_${code}_PASSWORD"))),
        )
    }

    private suspend fun exercise(
        profile: DatabaseConnectionProfile,
        secret: DatabaseCredential,
    ) {
        val service = JvmDatabaseExecutionService()
        val observer = JvmDatabaseExecutionService()
        val dialect = profile.dialect
        val pg = dialect == DatabaseDialect.POSTGRESQL
        val sqlite = dialect == DatabaseDialect.SQLITE
        val owner =
            when {
                pg -> "public"
                sqlite -> "main"
                else -> profile.database
            }
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val parent = "p$suffix"
        val child = "c$suffix"
        val trigger = "t$suffix"
        val routine = "f$suffix"

        suspend fun execute(sql: String) = service.execute(profile, secret, sql)

        suspend fun read(query: AdminRequest) = service.executeCommand(profile, secret, query.command(), ADMIN_LIMIT)
        try {
            execute("CREATE TABLE $parent (id INTEGER PRIMARY KEY)")
            execute(
                "CREATE TABLE $child (id INTEGER, parent_id INTEGER, FOREIGN KEY (parent_id) REFERENCES $parent(id))",
            )
            when {
                sqlite -> {
                    DriverManager.getConnection("jdbc:sqlite:${profile.database}").use { connection ->
                        connection.createStatement().use { statement ->
                            statement.execute("CREATE TRIGGER $trigger AFTER INSERT ON $child BEGIN SELECT 1; END")
                        }
                    }
                }

                pg -> {
                    execute("CREATE FUNCTION $routine() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NEW; END'")
                    execute("CREATE TRIGGER $trigger BEFORE INSERT ON $child FOR EACH ROW EXECUTE FUNCTION $routine()")
                }

                else -> {
                    execute("CREATE PROCEDURE $routine() SELECT 1")
                    execute("CREATE TRIGGER $trigger BEFORE INSERT ON $child FOR EACH ROW SET NEW.id=1")
                }
            }
            val schema = service.introspect(profile, secret).single { it.name == owner }
            verifyMigration(profile, schema, child, service, secret)
            exerciseAdvanced(profile, service, secret, owner, child, parent)
            val root = TableStructure(profile, schema, schema.tables.single { it.name == child })
            val diagram = service.executeCommand(profile, secret, root.diagramCommand(), 500)
            val edge = foreignLinks(diagram).single { it.from.name == child }
            assertEquals(parent, edge.to.name)
            assertTrue("parent_id" in edge.definition)
            val triggers = AdminRequest(profile, AdminPage.TRIGGERS, owner)
            val row = read(triggers).rows.single { it[1] == trigger }
            assertEquals(child, row[2])
            assertTrue(!row[4].isNullOrEmpty())
            val draft = assertNotNull(triggers.draft(row, ""))
            assertTrue(trigger in draft && row[4]!! !in draft)
            if (!sqlite) {
                val routines = AdminRequest(profile, AdminPage.ROUTINES, owner)
                val entry = read(routines).rows.single { it[1] == routine }
                val change = assertNotNull(routines.draft(entry, "new_$routine"))
                execute(change)
                val refreshed = read(routines).rows
                assertTrue(refreshed.none { it[1] == routine })
                assertEquals(pg, refreshed.any { it[1] == "new_$routine" })
                observer.begin(profile, secret, "monitor")
                try {
                    val sessions = read(AdminRequest(profile, AdminPage.SESSIONS, null))
                    assertTrue(sessions.rows.any { it[1] == profile.username })
                    assertEquals(5, sessions.columns.size)
                } finally {
                    observer.finish("monitor", false)
                }
            }
            execute(draft)
            if (pg) {
                assertEquals("Disabled", read(triggers).rows.single { it[1] == trigger }[3])
            } else {
                assertTrue(read(triggers).rows.none { it[1] == trigger })
            }
        } finally {
            try {
                execute("DROP TABLE IF EXISTS $child")
                execute("DROP TABLE IF EXISTS $parent")
                if (pg) {
                    execute("DROP FUNCTION IF EXISTS $routine()")
                    execute("DROP FUNCTION IF EXISTS new_$routine()")
                }
                if (!sqlite && !pg) execute("DROP PROCEDURE IF EXISTS $routine")
            } finally {
                observer.dispose()
                service.dispose()
            }
        }
    }

    private suspend fun verifyMigration(
        profile: DatabaseConnectionProfile,
        schema: DatabaseSchema,
        child: String,
        service: JvmDatabaseExecutionService,
        secret: DatabaseCredential,
    ) {
        val load = SchemaLoad("09:00", false)
        val table = schema.tables.single { it.name == child }
        val extra = DatabaseColumn("label", "TEXT", true, 3)
        val model =
            table.copy(
                columns =
                    table.columns +
                        extra.copy(typeName = if (profile.dialect == DatabaseDialect.POSTGRESQL) "text" else "TEXT"),
            )
        val source = SchemaSnapshot(profile, schema.copy(name = "model", tables = listOf(model)), load)
        val target = SchemaSnapshot(profile, schema.copy(tables = listOf(table)), load)
        val migration = assertNotNull(compareSchemas(source, target).single().draft)
        service.execute(profile, secret, migration)
        val after = service.introspect(profile, secret).single { it.name == schema.name }
        assertEquals(
            "label",
            after.tables
                .single { it.name == child }
                .columns
                .last()
                .name,
        )
    }
}
