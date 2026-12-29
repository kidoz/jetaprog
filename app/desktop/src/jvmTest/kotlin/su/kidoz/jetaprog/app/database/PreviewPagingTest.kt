package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.database.SqlCommand
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class PreviewPagingTest {
    @Test
    fun sqliteCompositeKeys() = sqlite { driver, profile -> exercise(driver, profile, DatabaseCredential.Empty) }

    @Test
    fun postgresCompositeKeys() = server(DatabaseDialect.POSTGRESQL, "PG")

    @Test
    fun mysqlCompositeKeys() = server(DatabaseDialect.MYSQL, "MYSQL")

    @Test
    fun mariadbCompositeKeys() = server(DatabaseDialect.MARIADB, "MARIADB")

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
                includedSchemas = setOf(if (code == "PG") "public" else "jetaprog_test"),
                sslMode = if (dialect == DatabaseDialect.MYSQL) DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE,
            )
        val password = checkNotNull(System.getenv("JETAPROG_TEST_${code}_PASSWORD"))
        val driver = JvmDatabaseExecutionService()
        try {
            exercise(driver, profile, DatabaseCredential.fromPassword(password))
        } finally {
            driver.dispose()
        }
    }

    private fun sqlite(block: suspend (JvmDatabaseExecutionService, DatabaseConnectionProfile) -> Unit) =
        runBlocking {
            val path = Files.createTempFile("paging", ".sqlite")
            val driver = JvmDatabaseExecutionService()
            try {
                val profile =
                    DatabaseConnectionProfile
                        .create(DatabaseDialect.SQLITE)
                        .copy(database = path.toString(), readOnly = false)
                block(driver, profile)
            } finally {
                driver.dispose()
                Files.deleteIfExists(path)
            }
        }

    private fun store(profile: DatabaseConnectionProfile) =
        object : DatabaseProfileStore {
            override suspend fun load(): Result<List<DatabaseConnectionProfile>> = Result.success(listOf(profile))

            override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> =
                error("Unexpected save")
        }

    private suspend fun DatabaseViewModel.send(intent: DatabaseIntent): DatabaseState {
        perform(intent)
        return withTimeout(15_000) {
            while (state.value.isBusy) delay(10)
            state.value
        }
    }

    private suspend fun DatabaseViewModel.page(index: Int): DatabaseState {
        val id = assertNotNull(state.value.run).id
        return send(SqlIntent.FetchPage(id, index))
    }

    private suspend fun exercise(
        driver: JvmDatabaseExecutionService,
        profile: DatabaseConnectionProfile,
        password: DatabaseCredential,
    ) {
        val name = "window_" + UUID.randomUUID().toString().replace("-", "")
        val credentials = SessionDatabaseCredentialStore().apply { put(profile.id, password) }
        val vm = DatabaseViewModel(store(profile), credentials, driver)

        suspend fun execute(sql: String) = driver.execute(profile, password, sql)
        try {
            execute("CREATE TABLE $name (a INTEGER NOT NULL, b INTEGER NOT NULL, label VARCHAR(32), PRIMARY KEY(a,b))")
            execute("INSERT INTO $name VALUES (2,1,'West'),(1,2,'West'),(1,1,'West'),(2,2,'West'),(3,1,'East')")
            vm.send(DatabaseIntent.UpdateRowLimit(2))
            val loaded = vm.send(DatabaseIntent.RefreshSchema)
            val schema = loaded.schemas.single { it.tables.any { table -> table.name == name } }
            val table = schema.tables.single { it.name == name }
            val target = TableStructure(profile, schema, table)
            val filter = SourceFilter(listOf(FilterTerm("label", value = "West")), sort = "label", descending = true)
            val preview = vm.send(SqlIntent.FilterTable(target, filter, 2))
            assertNull(preview.error)
            assertNull(preview.pageTarget(SqlIntent.FetchPage(assertNotNull(preview.run).id, 1)))
            val one = vm.page(0)
            assertNull(one.error)
            val first = assertNotNull(one.run)
            assertEquals(listOf("a", "b"), first.serverPage?.keys)
            assertTrue(assertNotNull(one.result).truncated)
            assertEquals(listOf("11", "12"), one.result.rows.map { it[0] + it[1] })
            assertTrue("West" !in first.choice.sql)
            assertNull(one.copy(rowLimit = 1).pageTarget(SqlIntent.FetchPage(first.id, 1)))
            val stale = one.copy(loads = mapOf(profile.id to SchemaLoad("12:00", false, stale = true)))
            assertNull(stale.pageTarget(SqlIntent.FetchPage(first.id, 1)))
            vm.send(SqlIntent.Pin)
            assertEquals(first, vm.page(1).run)
            vm.send(SqlIntent.ShowPinned(false))
            val two = vm.page(1)
            assertNull(two.error)
            assertEquals(listOf("21", "22"), assertNotNull(two.result).rows.map { it[0] + it[1] })
            assertFalse(two.result.truncated)
            assertEquals(one.result, two.pinned?.result)
            assertEquals(preview.history, two.history)
            assertEquals(filter, two.activeFilter)
            assertEquals(two.run, vm.page(2).run)
            assertEquals(two.run, vm.send(SqlIntent.FetchPage(first.id, 0)).run)
            assertEquals(one.result.rows, vm.page(0).result?.rows)
            vm.send(DatabaseIntent.PreviewTable(schema, table))
            val unfiltered = vm.page(0)
            assertNull(unfiltered.activeFilter)
            assertEquals(0, unfiltered.run?.serverPage?.index)
            vm.page(1)
            val last = vm.page(2)
            assertEquals(
                "East",
                last.result
                    ?.rows
                    ?.single()
                    ?.last(),
            )
            assertEquals(
                1,
                vm
                    .page(1)
                    .run
                    ?.serverPage
                    ?.index,
            )
        } finally {
            try {
                execute("DROP TABLE IF EXISTS $name")
            } finally {
                vm.dispose()
                credentials.dispose()
            }
        }
    }

    @Test
    fun fullSizePreviewPagesCoverEveryRowAndNeverBecomeSyncSources() =
        sqlite { driver, profile ->
            val credentials = SessionDatabaseCredentialStore()
            val vm = DatabaseViewModel(store(profile), credentials, driver)

            suspend fun exec(sql: String) = driver.execute(profile, DatabaseCredential.Empty, sql)
            try {
                exec("CREATE TABLE orders(id INTEGER PRIMARY KEY, category TEXT)")
                val values = (205 downTo 1).joinToString { "($it,'tie')" }
                exec("INSERT INTO orders VALUES $values")
                val schema = vm.send(DatabaseIntent.RefreshSchema).schemas.single()
                val original = vm.send(DatabaseIntent.PreviewTable(schema, schema.tables.single()))
                assertEquals(100, assertNotNull(original.result).rows.size)
                val all = mutableListOf<Int>()
                for (index in 0..2) {
                    val data = vm.page(index)
                    assertNull(data.error)
                    val page = assertNotNull(data.result)
                    assertEquals(index < 2, page.truncated)
                    all += page.rows.map { requireNotNull(it.first()).toInt() }
                }
                assertEquals((1..205).toList(), all)
                val final = vm.state.value
                val run = assertNotNull(final.run)
                val source = PinnedResult(run, assertNotNull(final.result))
                val other = run.copy(id = 1000, table = "orders", transaction = "tx", serverPage = null)
                val comparison = compareRows(source, PinnedResult(other, source.result), "id")
                assertTrue("server page" in comparison.issue.orEmpty())
                assertNull(
                    final
                        .copy(transaction = SqlTransaction("tx", "doc", profile.id))
                        .pageTarget(SqlIntent.FetchPage(run.id, 0)),
                )
                assertNull(
                    final
                        .copy(profiles = listOf(profile.copy(name = "Changed")))
                        .pageTarget(SqlIntent.FetchPage(run.id, 0)),
                )
            } finally {
                vm.dispose()
                credentials.dispose()
            }
        }

    @Test
    fun cancellationAndChangedKeysPreserveTheLastSuccessfulPage() =
        sqlite { driver, profile ->
            val credentials = SessionDatabaseCredentialStore()
            val entered = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val slow =
                object : DatabaseSessionService by driver {
                    override suspend fun executeCommand(
                        profile: DatabaseConnectionProfile,
                        credential: DatabaseCredential,
                        command: SqlCommand,
                        rowLimit: Int,
                    ): DatabaseQueryResult {
                        if (" OFFSET " in command.sql) {
                            entered.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                stopped.complete(Unit)
                            }
                        }
                        return driver.executeCommand(profile, credential, command, rowLimit)
                    }
                }
            val vm = DatabaseViewModel(store(profile), credentials, slow)

            suspend fun exec(sql: String) = driver.execute(profile, DatabaseCredential.Empty, sql)
            try {
                exec("CREATE TABLE sample(a INTEGER PRIMARY KEY, b INTEGER)")
                exec("INSERT INTO sample VALUES (1,10),(2,20)")
                vm.send(DatabaseIntent.UpdateRowLimit(1))
                val schema = vm.send(DatabaseIntent.RefreshSchema).schemas.single()
                vm.send(DatabaseIntent.PreviewTable(schema, schema.tables.single()))
                val saved = vm.page(0)
                val original = assertNotNull(saved.run)
                vm.perform(SqlIntent.FetchPage(original.id, 1))
                withTimeout(5000) { entered.await() }
                val cancelled = vm.send(DatabaseIntent.CancelOperation)
                withTimeout(5000) { stopped.await() }
                assertEquals(original, cancelled.run)
                assertEquals(saved.result, cancelled.result)
                assertFalse(cancelled.queryStopped)
                exec("DROP TABLE sample")
                exec("CREATE TABLE sample(a INTEGER, b INTEGER PRIMARY KEY)")
                val changed = vm.page(0)
                assertTrue("primary key changed" in changed.error.orEmpty())
                assertEquals(original, changed.run)
                assertEquals(saved.result, changed.result)
            } finally {
                vm.dispose()
                credentials.dispose()
            }
        }

    @Test
    fun missingOrNullableKeysKeepThePreviewAndIntegerAliasesWork() =
        sqlite { driver, profile ->
            val credentials = SessionDatabaseCredentialStore()
            val vm = DatabaseViewModel(store(profile), credentials, driver)

            suspend fun exec(sql: String) = driver.execute(profile, DatabaseCredential.Empty, sql)
            try {
                exec("CREATE TABLE missing(id INTEGER)")
                exec("CREATE TABLE nullable(id TEXT PRIMARY KEY)")
                exec("CREATE TABLE valid(id INTEGER PRIMARY KEY)")
                val schema = vm.send(DatabaseIntent.RefreshSchema).schemas.single()
                for (table in schema.tables) {
                    val before = vm.send(DatabaseIntent.PreviewTable(schema, table))
                    val after = vm.page(0)
                    if (table.name == "valid") {
                        assertNull(after.error)
                        assertEquals(0, after.run?.serverPage?.index)
                        assertTrue(assertNotNull(after.result).rows.isEmpty())
                        exec("DROP TABLE valid")
                        assertEquals(after.run, vm.page(0).run)
                    } else {
                        assertTrue("primary key" in after.error.orEmpty())
                        assertEquals(before.run, after.run)
                        assertEquals(before.result, after.result)
                    }
                }
            } finally {
                vm.dispose()
                credentials.dispose()
            }
        }
}
