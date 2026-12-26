package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SqlCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Runs against a disposable loopback StarRocks fixture with jetaprog_test.items(id, label). */
internal class StarRocksConsoleTest {
    @Test
    fun `load a scoped catalog, bind parameters and explain a bounded preview`() =
        runBlocking {
            val port = System.getenv("JETAPROG_TEST_SR_PORT")?.toIntOrNull()
            assumeTrue(port != null)
            val profile =
                DatabaseConnectionProfile.create(DatabaseDialect.STARROCKS).copy(
                    host = "127.0.0.1",
                    port = checkNotNull(port),
                    username = "root",
                    includedSchemas = setOf("jetaprog_test"),
                )
            val service = JvmDatabaseExecutionService()
            val credential = DatabaseCredential.Empty
            try {
                assertTrue(service.testConnection(profile, credential).driverName.isNotBlank())
                val schema = service.introspect(profile, credential).single()
                assertEquals("jetaprog_test", schema.name)
                val table = schema.tables.single { it.name == "items" }
                val scoped = profile.inSchema(schema.name)
                val preview = scoped.dialect.previewQuery(schema, table, 1)
                assertEquals(1, service.execute(scoped, credential, preview).rows.size)
                val explain = scoped.dialect.explainQuery(preview)
                assertTrue(service.execute(scoped, credential, explain).rows.isNotEmpty())
                val command = SqlCommand("SELECT label FROM items WHERE id = :id", mapOf("id" to "2"))
                assertEquals(
                    "East",
                    service
                        .executeCommand(scoped, credential, command, 5)
                        .rows
                        .single()
                        .single(),
                )
                assertFailsWith<IllegalArgumentException> { service.begin(scoped, credential, "test") }
                Unit
            } finally {
                service.dispose()
            }
        }
}
