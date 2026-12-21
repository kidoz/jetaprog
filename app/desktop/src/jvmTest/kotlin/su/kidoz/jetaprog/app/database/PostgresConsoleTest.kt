package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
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
            val vm = DatabaseViewModel(store, credentials, driver)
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
                val preview = DatabaseIntent.PreviewTable(scope, scope.tables.single())

                suspend fun edit(text: String): SqlTransaction {
                    val started = perform(SqlIntent.Begin(uri, profile.id))
                    val tx = assertNotNull(started.transaction, started.error)
                    val run = assertNotNull(perform(preview).run)
                    val updated = perform(SqlIntent.EditCell(run.id, 0, 0, text))
                    assertEquals(1L, updated.result?.affectedRows, updated.error)
                    return tx
                }
                val first = edit("staged")
                assertEquals("original", value())
                perform(SqlIntent.Finish(first.token, false))
                assertEquals("original", value())
                val second = edit(literal)
                perform(SqlIntent.Finish(second.token, true))
                assertEquals(literal, value())
                val third = edit("closed")
                perform(SqlIntent.CloseOwner(third.token))
                assertEquals(literal, value())
                perform(SqlIntent.Begin(uri, profile.id))
                val old = assertNotNull(perform(preview).run)
                execute("UPDATE $schema.items SET label = 'concurrent'")
                val conflict = perform(SqlIntent.EditCell(old.id, 0, 0, "overwrite"))
                assertNotNull(conflict.error)
                assertNull(conflict.transaction)
                assertEquals("concurrent", value())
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
