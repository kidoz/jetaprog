package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class McpDatabaseAuditTest {
    @Test
    fun redactedHistorySurvivesReopeningJustThisProjectAndTarget() =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("audit-test").toFile()
            try {
                val profile =
                    DatabaseConnectionProfile.create().copy(username = "sensitive_user", host = "private.example")
                val audit = DatabaseAudit(root, profile)
                repeat(101) { audit.record("db_test", if (it == 0) "denied" else "success", System.nanoTime()) }
                val reopened = DatabaseAudit(root, profile).history()
                assertEquals(100, reopened.size)
                assertTrue(reopened.all { it.keys == setOf("time", "tool", "outcome", "elapsedMillis") })
                val log =
                    root
                        .listFiles()
                        .orEmpty()
                        .single()
                        .readText()
                assertFalse("denied" in log || profile.username in log || profile.host in log || profile.id in log)
                assertTrue(DatabaseAudit(root, profile.copy(database = "another")).history().isEmpty())
                assertTrue(DatabaseAudit(root.resolve("another"), profile).history().isEmpty())
                audit.record("db_apply_migration", "applied", System.nanoTime(), "revision", "shape")
                val restored = DatabaseAudit(root, profile)
                assertTrue(restored.matchesMigration("revision", "shape"))
                assertFalse(restored.matchesMigration("revision", "changed"))
                assertFalse("shape" in restored.history().toString())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun objectScopeDoesNotAllowCustomSqlOrCrossSchemaMatches() {
        val profile = DatabaseConnectionProfile.create()
        val scope = DatabaseScope("sales.orders, reporting.*")
        assertTrue(scope.valid(profile, DatabaseAccess.READ))
        assertFalse(scope.valid(profile, DatabaseAccess.SQL_READ))
        assertFalse(scope.copy(maxRows = 201).valid(profile, DatabaseAccess.READ))
        assertFalse(scope.copy(maxKiB = 1).valid(profile, DatabaseAccess.READ))
        assertFalse(scope.copy(timeoutSeconds = 0).valid(profile, DatabaseAccess.READ))
        assertFalse(scope.includes(profile.dialect, "reporting_extra", "orders"))
        assertTrue(scope.includes(profile.dialect, "reporting", "totals"))
        assertFalse(scope.includes(profile.dialect, "sales", "payments"))
        assertFalse(DatabaseScope("sales,").valid(profile, DatabaseAccess.READ))
        assertFalse(DatabaseScope(migrations = true).valid(profile, DatabaseAccess.READ))
        assertFalse(DatabaseScope("item:1").includes(DatabaseDialect.REDIS, "0", "item:10"))
    }
}
