package su.kidoz.jetaprog.database

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Opt in with ports for disposable MongoDB and Redis servers on localhost. */
internal class NativeDatabaseIntegrationTest {
    @Test
    fun mongoCollectionsAndCommands() =
        runBlocking {
            val profile = fixture(DatabaseDialect.MONGODB)
            val name = "items_${UUID.randomUUID()}"
            val service = JvmDatabaseExecutionService()
            val credential = DatabaseCredential.Empty
            val insert = """{"insertOne":"$name","document":{"label":"east"}}"""
            try {
                assertEquals("MongoDB", service.testConnection(profile, credential).productName)
                assertFailsWith<IllegalArgumentException> { service.execute(profile, credential, insert) }
                val writable = profile.copy(readOnly = false)
                repeat(2) { service.execute(writable, credential, insert) }
                val schema = service.introspect(profile, credential).single()
                service.openExplorer(profile, credential).use { client ->
                    assertEquals(schema.name, client.introspect(false).single().name)
                }
                val table = schema.tables.single { it.name == name }
                val preview = profile.dialect.previewQuery(schema, table)
                val result = service.execute(profile, credential, preview, 1)
                assertTrue(result.truncated)
                assertTrue(
                    result.rows
                        .single()
                        .single()
                        .orEmpty()
                        .contains("east"),
                )
                val count = """{"count":"$name","query":{"label":"east"}}"""
                assertEquals(
                    "2",
                    service
                        .execute(profile, credential, count)
                        .rows
                        .single()
                        .single(),
                )
                val update =
                    """{"updateOne":"$name","filter":{"label":"east"},"update":{"${'$'}set":{"label":"west"}}}"""
                assertEquals(
                    "1",
                    service
                        .execute(writable, credential, update)
                        .rows
                        .single()
                        .single(),
                )
                val find = """{"find":"$name","filter":{"label":"west"},"projection":{"_id":0}}"""
                assertTrue(
                    service
                        .execute(profile, credential, find)
                        .rows
                        .single()
                        .single()
                        .orEmpty()
                        .contains("west"),
                )
                val delete = """{"deleteOne":"$name","filter":{"label":"west"}}"""
                assertEquals(
                    "1",
                    service
                        .execute(writable, credential, delete)
                        .rows
                        .single()
                        .single(),
                )
            } finally {
                service.dispose()
            }
        }

    @Test
    fun redisKeysAndCommands() =
        runBlocking {
            val profile = fixture(DatabaseDialect.REDIS).copy(database = "2")
            val key = "test ${UUID.randomUUID()}"
            val service = JvmDatabaseExecutionService()
            val credential = DatabaseCredential.Empty
            val writable = profile.copy(readOnly = false)
            val set = """SET "$key" "east;west" """
            try {
                assertEquals("Redis", service.testConnection(profile, credential).productName)
                assertFailsWith<IllegalArgumentException> { service.execute(profile, credential, set) }
                service.execute(writable, credential, set)
                val schema = service.introspect(profile, credential).single()
                service.openExplorer(profile, credential).use { client ->
                    assertEquals(schema.name, client.introspect(false).single().name)
                }
                val table = schema.tables.single { it.name == key }
                val preview = profile.dialect.previewQuery(schema, table)
                assertEquals(
                    "east;west",
                    service
                        .execute(profile, credential, preview)
                        .rows
                        .single()
                        .single(),
                )
                assertEquals(
                    null,
                    service
                        .execute(profile.copy(database = "0"), credential, preview)
                        .rows
                        .single()
                        .single(),
                )
                service.execute(writable, credential, """DEL "$key" """)
                repeat(3) { service.execute(writable, credential, """HSET "$key" field$it $it""") }
                val hash = service.execute(profile, credential, preview, 2)
                assertTrue(hash.truncated)
                assertEquals(2, hash.rows.size)
                assertEquals(
                    "1",
                    service
                        .execute(writable, credential, """DEL "$key" """)
                        .rows
                        .single()
                        .single(),
                )
            } finally {
                service.dispose()
            }
        }

    @Test
    fun verifiedTlsRejectsPlaintextFixtures() =
        runBlocking {
            val service = JvmDatabaseExecutionService()
            try {
                for (dialect in listOf(DatabaseDialect.MONGODB, DatabaseDialect.REDIS)) {
                    val profile =
                        fixture(dialect).copy(sslMode = DatabaseSslMode.VERIFY_FULL, connectTimeoutSeconds = 1)
                    assertFailsWith<Exception> { service.testConnection(profile, DatabaseCredential.Empty) }
                }
            } finally {
                service.dispose()
            }
        }

    private fun fixture(dialect: DatabaseDialect): DatabaseConnectionProfile {
        val port = System.getenv("JETAPROG_TEST_${dialect.name}_PORT")?.toIntOrNull()
        assumeTrue(port != null)
        return DatabaseConnectionProfile.create(dialect).copy(host = "127.0.0.1", port = checkNotNull(port))
    }
}
