package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseEnvironment
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseProfileStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class ConnectionSetupTest {
    private val source = DatabaseConnectionProfile.create().copy(username = "old", production = true, readOnly = true)

    @Test
    fun parseEngineAddressesWithoutExecutingOrMovingLogins() {
        val samples =
            listOf(
                "postgresql://db:6543/sales?sslmode=verify-full&currentSchema=store",
                "jdbc:starrocks://warehouse:9030/catalog.orders",
                "jdbc:mysql://db/sales",
                "jdbc:mariadb://db/sales",
                "jdbc:sqlserver://db:1433;databaseName=orders",
                "jdbc:oracle:thin:@tcps://db:1521/FREEPDB1",
                "jdbc:ch:https://db:8443/default",
                "jdbc:sqlite:/tmp/orders.db",
                "mongodb://doc/shop?authSource=login",
                "rediss://cache/4",
            )
        val profiles = samples.map { assertNotNull(source.importAddress(it), it) }
        assertEquals(DatabaseDialect.entries.toSet(), profiles.map { it.dialect }.toSet())
        assertTrue(profiles.all { it.id == source.id && it.production && it.readOnly && it.username.isEmpty() })
        assertEquals(6543, profiles.first().port)
        assertEquals("store", profiles.first().defaultSchema)
        assertEquals("catalog", profiles[1].catalog)
        assertEquals("orders", profiles[1].database)
        assertEquals("login", profiles[8].authSource)
        assertEquals(DatabaseSslMode.VERIFY_FULL, profiles.first().sslMode)
        assertEquals(DatabaseSslMode.VERIFY_FULL, profiles.last().sslMode)
        assertEquals(6379, profiles.last().port)
    }

    @Test
    fun invalidOrCredentialBearingInputsAreRejected() {
        for (url in listOf(
            "postgres://name:secret@db/orders",
            "postgresql://db:0/x",
            "postgresql://db:65536/x",
            "mysql://db/orders?password=secret",
            "mysql://db/orders?allowLocalInfile=true",
            "postgres://db/abc%2Fdef",
            "redis://cache/-1",
            "postgresql://db/x#fragment",
            "sqlite:relative.db",
            "sqlite://server/share.db",
            "postgresql://db/a?sslmode=foo",
            "postgresql://db/a?sslmode=require&sslmode=disable",
            "unknown://db/x",
            "postgresql://db:/x",
            "postgresql:bad",
            "mysql://db/foo;user=one",
        )) {
            assertNull(source.importAddress(url), url)
        }
    }

    @Test
    fun optionalManagementMetadataIsBackwardCompatible() =
        runBlocking {
            val root = Files.createTempDirectory("connection-manager").toFile()
            try {
                val file = root.resolve("profiles.json")
                val store = JvmDatabaseProfileStore(file)
                store.save(listOf(source)).getOrThrow()
                assertFalse("environment" in file.readText())
                assertFalse("favorite" in file.readText())
                assertEquals(source, store.load().getOrThrow().single())
                val saved =
                    source.copy(
                        group = "Finance",
                        production = false,
                        environment = DatabaseEnvironment.STAGING,
                        favorite = true,
                    )
                store.save(listOf(saved)).getOrThrow()
                assertEquals(saved, store.load().getOrThrow().single())
                assertTrue(saved.matchesConnection("STAG"))
                assertTrue(saved.matchesConnection("fin"))
                assertEquals("Finance", saved.folder)
            } finally {
                root.deleteRecursively()
            }
        }
}
