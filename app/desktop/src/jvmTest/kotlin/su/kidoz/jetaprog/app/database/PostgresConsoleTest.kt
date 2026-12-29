package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.database.SqlCommand
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Opt in with an isolated, loopback-only jetaprog_test database. */
internal class PostgresConsoleTest {
    @Test
    fun `review, scoped preview, optimistic editing, commit, rollback and lost owner`() =
        runBlocking {
            val port = System.getenv("JETAPROG_TEST_PG_PORT")?.toIntOrNull()
            assumeTrue(port != null)
            val schema = "jp_" + UUID.randomUUID().toString().replace("-", "")
            val profile =
                DatabaseConnectionProfile.create().copy(
                    host = "127.0.0.1",
                    port = checkNotNull(port),
                    database = "jetaprog_test",
                    username = "jetaprog_test",
                    includedSchemas = setOf(schema),
                )
            val password = DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_PG_PASSWORD")))
            val credentials = SessionDatabaseCredentialStore().apply { put(profile.id, password) }
            val store =
                object : DatabaseProfileStore {
                    override suspend fun load(): Result<List<DatabaseConnectionProfile>> =
                        Result.success(listOf(profile))

                    override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> =
                        error("No persistence")
                }
            val driver = JvmDatabaseExecutionService()
            var interruptWrite = false
            var loseResponse = false
            val session =
                object : DatabaseSessionService by driver {
                    override suspend fun executeCommand(
                        profile: DatabaseConnectionProfile,
                        credential: DatabaseCredential,
                        command: SqlCommand,
                        rowLimit: Int,
                    ): DatabaseQueryResult {
                        val outcome = driver.executeCommand(profile, credential, command, rowLimit)
                        if (interruptWrite && command.singleUpdate) {
                            driver.abort()
                            throw SQLException("Connection lost after write")
                        }
                        return outcome
                    }

                    override suspend fun finish(
                        token: String,
                        commit: Boolean,
                    ) {
                        driver.finish(token, commit)
                        if (loseResponse) throw SQLException("Connection lost")
                    }
                }
            val vm = DatabaseViewModel(store, credentials, session)
            val uri = "sql-console://test/1"

            suspend fun execute(sql: String) = driver.execute(profile, password, sql)

            suspend fun value() = execute("SELECT label FROM $schema.items").rows.single().single()

            suspend fun perform(intent: DatabaseIntent): DatabaseState {
                vm.perform(intent)
                return withTimeout(10_000) {
                    while (vm.state.value.isBusy) delay(10)
                    vm.state.value
                }
            }
            execute("CREATE SCHEMA $schema")
            try {
                execute("CREATE TABLE $schema.items (label text)")
                execute("INSERT INTO $schema.items VALUES ('original')")
                val opened = perform(DatabaseIntent.OpenSqlConsole(profile.id, schema = schema))
                val scopedUri = opened.documentSchemas.keys.single()
                val scoped = assertNotNull(opened.profileForDocument(scopedUri))
                val choice = SqlChoice("SELECT label FROM items", SqlSource(scopedUri, 1, 0, 1, "demo"))
                val reviewScope = SqlReview(scoped, listOf(choice), false, null)
                val resolved = perform(SqlIntent.Request(reviewScope, false))
                assertEquals(
                    "original",
                    resolved.result
                        ?.rows
                        ?.single()
                        ?.single(),
                    resolved.error,
                )
                assertEquals(schema, resolved.panelSchema)
                assertEquals(
                    "original",
                    perform(DatabaseIntent.ExecuteQuery)
                        .result
                        ?.rows
                        ?.single()
                        ?.single(),
                )
                perform(SqlIntent.BindPanel(profile.id))
                perform(DatabaseIntent.BindDocumentProfile(uri, profile.id))
                perform(DatabaseIntent.ExplainSql("DELETE FROM $schema.items", profile.id))
                assertEquals("original", value())
                val review = assertNotNull(perform(DatabaseIntent.ExecuteSql("SELECT :arg::text", profile.id)).review)
                val literal = "D'Angelo; 42"
                val bound = perform(SqlIntent.Confirm(review, review.choices.single(), mapOf("arg" to literal)))
                assertEquals(
                    literal,
                    bound.result
                        ?.rows
                        ?.single()
                        ?.single(),
                    bound.error,
                )
                assertTrue(bound.queryHistory.none { literal in it })
                val loaded = perform(DatabaseIntent.RefreshSchema)
                val scope = loaded.schemas.single()
                assertEquals(schema, scope.name)
                val target = TableStructure(profile, scope, scope.tables.single())
                val form = SourceFilter(listOf(FilterTerm("label", value = "original")))
                val filter = SqlIntent.FilterTable(target, form, minOf(loaded.rowLimit, 100))
                val filtered = perform(filter)
                assertEquals(
                    "original",
                    filtered.result
                        ?.rows
                        ?.single()
                        ?.single(),
                    filtered.error,
                )
                assertTrue(filtered.run?.sourceFiltered == true)
                assertEquals(form, filtered.activeFilter)
                assertTrue(filtered.history.none { "original" in it.choice.sql })
                val changed = target.copy(table = target.table.copy(columns = emptyList()))
                assertEquals(filtered.run, perform(SqlIntent.FilterTable(changed, form, filter.limit)).run)
                assertNull(perform(DatabaseIntent.ClearResult).activeFilter)
                val preview = DatabaseIntent.PreviewTable(scope, scope.tables.single())

                suspend fun edit(text: String): SqlTransaction {
                    val started = perform(SqlIntent.Begin(uri, profile.id))
                    val tx = assertNotNull(started.transaction, started.error)
                    assertEquals(started.run, perform(filter).run)
                    val run = assertNotNull(perform(preview).run)
                    val changes = GridChanges(run.id, updates = mapOf(0 to mapOf(0 to text)))
                    perform(SqlIntent.Stage(changes))
                    val updated = perform(SqlIntent.Apply(changes))
                    assertEquals(1L, updated.result?.affectedRows, updated.error)
                    val pending = assertNotNull(updated.transaction)
                    assertEquals(1, pending.gridUpdates)
                    assertTrue("Grid update" in pending.activity.last())
                    assertTrue(text !in pending.activity.last())
                    assertEquals(
                        text,
                        perform(SqlIntent.ReopenPreview)
                            .result
                            ?.rows
                            ?.single()
                            ?.first(),
                    )
                    assertEquals(
                        1,
                        vm.state.value.transaction
                            ?.gridUpdates,
                    )
                    return tx
                }
                val first = edit("staged")
                assertEquals("original", value())
                assertTrue(vm.beforeClose(setOf("other")) { error("Unrelated close") })
                assertTrue(!vm.beforeClose(setOf(uri)) { false })
                assertEquals(
                    first.token,
                    vm.state.value.transaction
                        ?.token,
                )
                assertTrue(vm.beforeClose(null) { "1 grid change" in it })
                assertNull(vm.state.value.transaction)
                val rolledBack = vm.state.value.run
                assertEquals("Rolled back", rolledBack?.sessionOutcome)
                assertEquals("original", value())
                val second = edit(literal)
                perform(SqlIntent.Pin)
                val committed = perform(SqlIntent.Finish(second.token, true))
                assertEquals("Committed", committed.run?.sessionOutcome)
                assertEquals("Committed", committed.pinned?.run?.sessionOutcome)
                perform(SqlIntent.Unpin)
                assertEquals(literal, value())
                val stopping = edit("stopping")
                val wait = SqlChoice("SELECT pg_sleep(30)", SqlSource(uri, 1, 0, 1, "orders.sql"))
                val reviewWait = SqlReview(profile, listOf(wait), false, stopping.token)
                val slow = vm.perform(SqlIntent.Request(reviewWait, false))
                val id = assertNotNull(slow.run).id
                assertEquals(id, vm.perform(DatabaseIntent.CancelOperation).stopRequestedFor)
                assertNotNull(vm.perform(SqlIntent.ResolveStop(id, false)).transaction)
                assertNull(vm.state.value.stopRequestedFor)
                vm.perform(DatabaseIntent.CancelOperation)
                assertNotNull(vm.perform(SqlIntent.ResolveStop(id - 1, true)).transaction)
                assertNull(vm.perform(SqlIntent.ResolveStop(id, true)).transaction)
                assertEquals(literal, value())
                val third = edit("closed")
                perform(SqlIntent.CloseOwner(third.token))
                assertEquals(literal, value())
                perform(SqlIntent.Begin(uri, profile.id))
                val old = assertNotNull(perform(preview).run)
                execute("UPDATE $schema.items SET label = 'concurrent'")
                val overwrite = GridChanges(old.id, updates = mapOf(0 to mapOf(0 to "overwrite")))
                perform(SqlIntent.Stage(overwrite))
                val conflict = perform(SqlIntent.Apply(overwrite))
                assertNotNull(conflict.error)
                assertNull(conflict.transaction)
                assertEquals("concurrent", value())

                execute("ALTER TABLE $schema.items ADD COLUMN n int DEFAULT 7")
                execute("INSERT INTO $schema.items(label) VALUES ('delete me')")
                val multi = assertNotNull(perform(SqlIntent.Begin(uri, profile.id)).transaction)
                val snapshot = perform(preview)
                val original = assertNotNull(snapshot.result)
                val keep = original.rows.indexOfFirst { it[0] == "concurrent" }
                val remove = 1 - keep
                val draft =
                    GridChanges(assertNotNull(snapshot.run).id)
                        .change(keep, 0, "concurrent", literal)
                        .change(keep, 1, "7", null)
                        .remove(remove)
                        .copy(inserts = listOf(mapOf(0 to "inserted")))
                perform(SqlIntent.Stage(draft))
                assertNull(perform(SqlIntent.MoveEdit(draft.runId, false)).transaction?.changes)
                assertEquals(draft, perform(SqlIntent.MoveEdit(draft.runId, true)).transaction?.changes)
                assertEquals(draft, perform(SqlIntent.Finish(multi.token, true)).transaction?.changes)
                assertEquals(draft, perform(SqlIntent.Apply(draft.copy())).transaction?.changes)
                val applied = perform(SqlIntent.Apply(draft))
                assertEquals(3L, applied.result?.affectedRows, applied.error)
                assertEquals(3, applied.transaction?.gridUpdates)
                assertTrue(assertNotNull(applied.transaction).undo.isEmpty())
                assertTrue(literal !in assertNotNull(applied.run).choice.sql)
                val actual = assertNotNull(perform(SqlIntent.ReopenPreview).result).rows.map { it.take(2) }.toSet()
                assertEquals(setOf(listOf(literal, null), listOf("inserted", "7")), actual)
                perform(SqlIntent.Finish(multi.token, false))
                perform(SqlIntent.Begin(uri, profile.id))
                val refreshed = perform(preview)
                val row = assertNotNull(refreshed.result).rows.indexOfFirst { it[0] == "concurrent" }
                val stale =
                    GridChanges(assertNotNull(refreshed.run).id)
                        .remove(1 - row)
                        .change(row, 0, "concurrent", "stale")
                perform(SqlIntent.Stage(stale))
                execute("UPDATE $schema.items SET label='new' WHERE label='concurrent'")
                val aborted = perform(SqlIntent.Apply(stale))
                assertNotNull(aborted.error)
                assertNull(aborted.transaction)
                val report = assertNotNull(aborted.failedBatch)
                assertEquals("Change 2 of 2 failed", report.summary)
                assertTrue("concurrent" in report.details && "stale" in report.details)
                assertTrue("ctid" !in report.details && "xmin" !in report.details)
                assertTrue("stale" !in report.toString())
                assertEquals(
                    report,
                    perform(SqlIntent.ForgetFailedBatch(assertNotNull(conflict.failedBatch))).failedBatch,
                )
                assertNull(perform(SqlIntent.ForgetFailedBatch(report)).failedBatch)
                assertEquals(2, execute("SELECT label FROM $schema.items").rows.size)
                execute("DELETE FROM $schema.items WHERE label='delete me'")
                execute("CREATE TABLE $schema.parent(id INT PRIMARY KEY)")
                execute("ALTER TABLE $schema.items ADD COLUMN ref INT REFERENCES $schema.parent(id)")
                execute("CREATE INDEX item_name_idx ON $schema.items(label)")
                val structure = TableStructure(profile, scope, scope.tables.single())
                perform(SqlIntent.Browse(listOf(structure)))
                val described = perform(SqlIntent.Describe(structure))
                val details = assertNotNull(described.browser.single().details, described.error)
                assertTrue(details.rows.any { it[0] == "Index" && it[2].orEmpty().contains("item_name_idx") })
                assertTrue(details.rows.any { it[0] == "References" && it[4] == "parent" })
                val linked = perform(SqlIntent.Describe(described.browser.single(), diagram = true))
                val diagram = assertNotNull(linked.browser.single().diagram, linked.error)
                assertEquals(listOf(schema, "items", schema, "parent"), diagram.rows.single().take(4))
                assertEquals(details, linked.browser.single().details)
                perform(SqlIntent.Browse(emptyList()))
                perform(SqlIntent.Begin(uri, profile.id))
                val interrupted = assertNotNull(perform(preview).run)
                val attempt = GridChanges(interrupted.id).change(0, 0, "new", "interrupted")
                perform(SqlIntent.Stage(attempt))
                interruptWrite = true
                val failure = perform(SqlIntent.Apply(attempt))
                interruptWrite = false
                assertNull(failure.transaction)
                assertTrue("interrupted" in assertNotNull(failure.failedBatch).details)
                assertEquals("new", value())
                perform(SqlIntent.ForgetFailedBatch(assertNotNull(failure.failedBatch)))
                val uncertain = edit("accepted")
                loseResponse = true
                val lost = perform(SqlIntent.Finish(uncertain.token, true))
                assertTrue(lost.error.orEmpty().contains("Commit outcome unknown"), lost.error)
                assertNull(lost.transaction)
                assertNull(lost.run?.sessionOutcome)
                assertNull(lost.failedBatch)
                assertEquals("accepted", value())
            } finally {
                try {
                    execute("DROP SCHEMA $schema CASCADE")
                } finally {
                    vm.dispose()
                    credentials.dispose()
                }
            }
        }
}
