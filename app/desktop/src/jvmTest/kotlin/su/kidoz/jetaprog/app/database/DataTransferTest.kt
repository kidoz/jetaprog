package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import su.kidoz.jetaprog.app.ui.database.importRows
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.DatabaseTable
import su.kidoz.jetaprog.database.DatabaseTransferService
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class DataTransferTest {
    private fun store(profile: DatabaseConnectionProfile) =
        object : DatabaseProfileStore {
            override suspend fun load(): Result<List<DatabaseConnectionProfile>> = Result.success(listOf(profile))

            override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> =
                error("Unexpected save")
        }

    private suspend fun DatabaseViewModel.send(intent: DatabaseIntent): DatabaseState {
        perform(intent)
        return withTimeout(60_000) {
            while (state.value.isBusy) delay(5)
            state.value
        }
    }

    @Test
    fun largeExport(
        @TempDir dir: File,
    ) = runBlocking {
        val db = dir.resolve("stream.sqlite").apply { createNewFile() }
        val profile =
            DatabaseConnectionProfile
                .create(DatabaseDialect.SQLITE)
                .copy(readOnly = false, database = db.path, production = true)
        val credentials = SessionDatabaseCredentialStore()
        val driver = JvmDatabaseExecutionService()
        val vm = DatabaseViewModel(store(profile), credentials, driver)
        try {
            driver.execute(
                profile,
                DatabaseCredential.Empty,
                """CREATE VIEW sales AS WITH RECURSIVE seq(id) AS (
                    SELECT 1 UNION ALL SELECT id+1 FROM seq WHERE id < 100005
                ) SELECT id,printf('%01536d',id) AS payload,
                    CASE WHEN id < 100004 THEN 'North' ELSE 'South' END AS region FROM seq""",
            )
            vm.send(DatabaseIntent.UpdateRowLimit(5))
            val schema = vm.send(DatabaseIntent.RefreshSchema).schemas.single()
            val target = TableStructure(profile, schema, schema.tables.single())
            val filter = SourceFilter(listOf(FilterTerm("region", value = "North")))
            val before = vm.send(SqlIntent.FilterTable(target, filter, 5))
            val visible = assertNotNull(before.result, before.error)
            assertEquals(5, visible.rows.size)
            val altered = before.copy(result = visible.copy(columns = visible.columns.dropLast(1)))
            assertNull(altered.transferSource(assertNotNull(before.run)))
            val file = dir.resolve("all.csv")
            val run = assertNotNull(before.run)

            fun request(approved: Boolean) =
                ExportRequest(run.id, file, TransferOptions("csv"), true, visible, approved)
            vm.send(request(false))
            assertFalse(file.exists())
            val millis = measureTimeMillis { vm.send(request(true)) }
            val after = vm.state.value
            val record = after.transfers.single()
            assertEquals("Saved", record.outcome, after.error)
            assertEquals(100003L, record.count)
            assertEquals(before.run, after.run)
            assertEquals(before.history, after.history)
            assertTrue(file.length() > 150_000_000L)
            file.bufferedReader().use { reader ->
                assertEquals("id,payload,region", reader.readLine())
                for (i in 1..100003) {
                    val line = reader.readLine()
                    assertEquals("$i," + i.toString().padStart(1536, '0') + ",North", line)
                }
                assertNull(reader.readLine())
            }
            val heap = Runtime.getRuntime().maxMemory()
            println("TRANSFER rows=${record.count} bytes=${file.length()} ms=$millis heap=$heap")
            vm.send(ClearTransfers)
            assertTrue(
                vm.state.value.transfers
                    .isEmpty(),
            )
        } finally {
            vm.dispose()
            credentials.dispose()
        }
    }

    @Test
    fun retainedDestinationAndCancelledWritesLeaveNoPartials(
        @TempDir dir: File,
    ) = runBlocking {
        for (format in listOf("csv", "json", "xlsx")) {
            val file = dir.resolve("cancel.$format")
            val ready = CompletableDeferred<Unit>()
            val job =
                launch {
                    writeTransfer(file, TransferOptions(format), listOf("id"), {}) { emit ->
                        repeat(2000) { emit(listOf(it.toString())) }
                        ready.complete(Unit)
                        awaitCancellation()
                    }
                }
            withTimeout(5000) { ready.await() }
            assertFalse(file.exists())
            job.cancelAndJoin()
            assertTrue(dir.listFiles().orEmpty().isEmpty())
            assertFails {
                writeTransfer(file, TransferOptions(format), listOf("id"), {}) { emit ->
                    emit(listOf("new"))
                    file.writeText("existing")
                }
            }
            assertEquals("existing", file.readText())
            assertTrue(file.delete())
        }
    }

    @Test
    fun csvRoundTripAndSavedSettings(
        @TempDir dir: File,
    ) = runBlocking {
        val key = transferKey(UUID.randomUUID().toString())
        val mappingKey = transferKey(key, "a", "b")
        val rows = listOf(listOf(null, "NULL", "a;b", "x\"y\nz", "", "ü"))
        try {
            for (encoding in listOf("UTF-8", "UTF-16LE", "windows-1252")) {
                val options = TransferOptions("csv", ';', encoding, true, "NULL")
                TransferPreferences.write(key, options)
                TransferPreferences.saveMapping(mappingKey, listOf(null, 1))
                assertEquals(options, TransferPreferences.read(key))
                assertEquals(listOf(null, 1), TransferPreferences.mapping(mappingKey, 2, 2))
                assertNull(TransferPreferences.mapping(mappingKey, 2, 1))
                val file = dir.resolve("$encoding.csv")
                writeTransfer(file, options, List(6) { "col$it" }, {}) { emit -> rows.forEach(emit) }
                assertEquals(rows, importRows(file, options).rows)
            }
            val incompatible = dir.resolve("unrepresentable.csv")
            assertFails {
                writeTransfer(incompatible, TransferOptions("csv", encoding = "windows-1252"), listOf("a"), {}) {
                    it(listOf("日"))
                }
            }
            assertFalse(incompatible.exists())
        } finally {
            TransferPreferences.write(key, null)
            TransferPreferences.write(mappingKey, null)
        }
    }

    @Test
    fun validationNamesFirstInvalidRecordWithoutShowingValues() {
        val columns = listOf(DatabaseResultColumn("id", "int4"))
        val table = DatabaseTable("a", "TABLE", listOf(DatabaseColumn("id", "int4", false, 1)))

        fun issue(value: String?) = importIssue(columns, table, listOf(0), listOf(listOf("1"), listOf(value)))
        assertNull(issue("42"))
        assertEquals("Row 2 · id · expected an integer.", issue("private"))
        assertEquals("Row 2 · id · NULL is not allowed.", issue(null))
        assertNotNull(importIssue(columns, table, listOf(0, 0), emptyList()))
    }

    @Test
    fun postgresExportAndRollback(
        @TempDir dir: File,
    ) = server(DatabaseDialect.POSTGRESQL, "PG", dir)

    @Test
    fun mysqlExport(
        @TempDir dir: File,
    ) = server(DatabaseDialect.MYSQL, "MYSQL", dir)

    @Test
    fun mariaExport(
        @TempDir dir: File,
    ) = server(DatabaseDialect.MARIADB, "MARIADB", dir)

    private fun server(
        dialect: DatabaseDialect,
        code: String,
        dir: File,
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
                sslMode = if (code == "MYSQL") DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE,
                readOnly = false,
                production = true,
            )
        val password = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_${code}_PASSWORD")))
        val credentials = SessionDatabaseCredentialStore().apply { put(profile.id, password) }
        val driver = JvmDatabaseExecutionService()
        var pause = false
        val waiting = CompletableDeferred<Unit>()
        val service =
            object : DatabaseSessionService by driver, DatabaseTransferService by driver {
                override suspend fun insertRows(
                    profile: DatabaseConnectionProfile,
                    token: String,
                    schema: String,
                    table: String,
                    columns: List<String>,
                    rows: List<List<String?>>,
                    progress: (Int) -> Unit,
                ) {
                    val records = if (pause) rows.take(256) else rows
                    driver.insertRows(profile, token, schema, table, columns, records, progress)
                    if (pause) {
                        waiting.complete(Unit)
                        awaitCancellation()
                    }
                }
            }
        val vm = DatabaseViewModel(store(profile), credentials, service)
        val name = "upload_" + UUID.randomUUID().toString().replace("-", "")

        suspend fun execute(sql: String) = driver.execute(profile, password, sql)
        try {
            execute("CREATE TABLE $name (id INTEGER PRIMARY KEY, label VARCHAR(100))")
            val values = (1..700).joinToString { "($it,'item')" }
            execute("INSERT INTO $name VALUES $values")
            val schema = vm.send(DatabaseIntent.RefreshSchema).schemas.single { s -> s.tables.any { it.name == name } }
            val table = schema.tables.single { it.name == name }
            val preview = DatabaseIntent.PreviewTable(schema, table)
            val before = vm.send(preview)
            val run = assertNotNull(before.run)
            val file = dir.resolve("$code.json")
            val job = ExportRequest(run.id, file, TransferOptions("json"), true, assertNotNull(before.result), true)
            val saved = vm.send(job)
            assertEquals("Saved", saved.transfers.first().outcome, saved.error)
            assertEquals(700, importRows(file).rows.size)
            if (code == "PG") {
                val uri = "sql-console://test"
                vm.send(DatabaseIntent.BindDocumentProfile(uri, profile.id))

                suspend fun start(): SqlRun {
                    val started = vm.send(SqlIntent.Begin(uri, profile.id))
                    assertNotNull(started.transaction, started.error)
                    return assertNotNull(vm.send(preview).run)
                }
                val rows = List(701) { listOf((1001 + it).toString(), "added") }

                fun request(
                    entry: SqlRun,
                    records: List<List<String?>>,
                    approved: Boolean = true,
                ) = ImportRequest(entry.id, TransferOptions("csv"), listOf(0, 1), records, true, approved)
                val small = start()
                val staged =
                    vm.send(
                        ImportRequest(small.id, TransferOptions("csv"), listOf(0, 1), rows.take(2), false, true),
                    )
                assertEquals(
                    2,
                    staged.transaction
                        ?.changes
                        ?.inserts
                        ?.size,
                )
                assertEquals("Staged", staged.transfers.first().outcome)
                vm.send(SqlIntent.Finish(assertNotNull(small.transaction), false))
                val entry = start()
                val token = assertNotNull(entry.transaction)
                assertEquals(0, vm.send(request(entry, rows, false)).transaction?.gridUpdates)
                val uploaded = vm.send(request(entry, rows))
                assertEquals(701, uploaded.transaction?.gridUpdates, uploaded.error)
                assertEquals("Awaiting commit", uploaded.transfers.first().outcome)
                vm.send(SqlIntent.Finish(token, false))

                suspend fun count() = execute("SELECT COUNT(*) FROM $name").rows.single().single()
                assertEquals("700", count())
                val pending = start()
                pause = true
                vm.perform(request(pending, rows))
                withTimeout(10000) { waiting.await() }
                vm.perform(DatabaseIntent.CancelOperation)
                assertEquals(pending.id, vm.state.value.stopRequestedFor)
                assertEquals(
                    256L,
                    vm.state.value.transfers
                        .first()
                        .count,
                )
                val stopped = vm.send(SqlIntent.ResolveStop(pending.id, true))
                assertEquals("Cancelled", stopped.transfers.first().outcome)
                assertNull(stopped.transaction)
                assertEquals("700", count())
                pause = false
                val failed = vm.send(request(start(), rows + listOf(listOf("1", "duplicate"))))
                assertNull(failed.transaction)
                assertTrue("513–702" in failed.error.orEmpty(), failed.error)
                assertEquals("700", count())
                val last = start()
                vm.send(request(last, rows))
                val done = vm.send(SqlIntent.Finish(assertNotNull(last.transaction), true))
                assertEquals("Committed", done.transfers.first().outcome)
                assertEquals("1401", count())
            }
        } finally {
            try {
                execute("DROP TABLE IF EXISTS $name")
            } finally {
                vm.dispose()
                credentials.dispose()
            }
        }
    }
}
