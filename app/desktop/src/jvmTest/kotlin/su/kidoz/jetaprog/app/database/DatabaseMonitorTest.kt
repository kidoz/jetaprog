package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.database.SqlCommand
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class DatabaseMonitorTest {
    private val counters = ServerCounters(100, 10, 200, 1, 1500, 3, "epoch")
    private val start = ActivityPoint("12:31:00", 0, counters, 1, 0)
    private val result = DatabaseQueryResult(emptyList(), emptyList(), null, 1, false, emptyList())

    @Test
    fun monotonicIntervalAndResetDetection() {
        val totals = ServerCounters(125, 12, 240, 2, 1700, 5, "epoch")
        val end = start.copy(nanos = 2_500_000_000L, counters = totals)
        val interval = end.comparedWith(start)
        assertEquals(10.0, interval.rate)
        assertEquals(95.0, interval.hitPercent)
        assertEquals(1L, interval.deadlocks)
        assertEquals(200L, interval.temporary)
        assertEquals(2L, interval.rollbacks)
        assertNull(start.comparedWith(null).rate)
        assertNull(end.copy(counters = counters).comparedWith(start).hitPercent)
        assertTrue(end.copy(counters = totals.copy(reset = "other")).comparedWith(start).reset)
        assertTrue(end.copy(counters = totals.copy(work = 0)).comparedWith(start).reset)
        assertTrue(start.comparedWith(start).reset)
        assertTrue(totals.copy(uptime = 4).restarted(counters.copy(uptime = 20)))
        assertNull(end.copy(counters = totals.copy(requests = null)).comparedWith(start).hitPercent)
    }

    @Test
    fun sessionTypesAndSlowActivityDoNotConfuseIdleWithExecution() {
        val lock = activitySession(listOf("7", "active", "Lock", "relation", "30", "36", "2,3,2"), true)
        assertEquals(listOf("2", "3"), lock.blockers)
        assertTrue(lock.waiting && lock.slow(30))
        assertFalse(lock.slow(31))
        val idle = activitySession(listOf("2", "idle in transaction", null, null, "68", "130", null), true)
        assertTrue(idle.idleTransaction)
        assertFalse(idle.slow(5))
        assertFalse(activitySession(listOf("3", "Sleep", null, "600"), false).slow(5))
        assertEquals("Restricted", activitySession(listOf("1", null, null, null, null), true).state)
        val partial = result.copy(rows = listOf(listOf("QUESTIONS", "12"))).serverCounters(false)
        assertEquals(12L, partial.work)
        assertNull(partial.reads)
    }

    @Test
    fun chainsStopAtBranchesCyclesAndMissingOwners() {
        val session = activitySession(listOf("1", "active", "Lock", "relation", "6", "7", "2"), true)
        val owner = session.copy(id = "2", blockers = listOf("1"))
        assertTrue("cycle" in session.blockingChain(mapOf("1" to session, "2" to owner)))
        assertTrue("outside sample" in session.blockingChain(emptyMap()))
        assertTrue("prepared transaction" in session.copy(blockers = listOf("0")).blockingChain(emptyMap()))
        assertEquals("#1 → #2, #3", session.copy(blockers = listOf("2", "3")).blockingChain(emptyMap()))
        assertFalse(activitySession(listOf("4", "Query", "unlocking tables", "2"), false).waiting)
        assertTrue(activitySession(listOf("5", "Query", "Waiting for table metadata lock", "2"), false).waiting)
    }

    @Test
    fun regressionUsesTwoWindowsAndIgnoresSingleSpikes() {
        val profile = DatabaseConnectionProfile.create()
        val context = QueryContext(profile.id, profile.name, 50, false)
        val run = SqlRun(1, context, SqlChoice("SELECT 1"), "test")

        fun series(vararg values: Long) =
            QuerySeries(
                values.map {
                    checkNotNull(run.measure(profile, result.copy(elapsedMillis = it)))
                },
            )
        assertEquals(0L, series(1000, 100, 100, 100, 100, 100).slowdown)
        assertEquals(0L, series(105, 105, 105, 10, 10, 10).slowdown)
        assertEquals(0L, series(300, 300, 300, 200, 200, 200).slowdown)
        assertEquals(0L, series(300, 300, 300, 20, 20).slowdown)
        assertEquals(100L, series(205, 200, 199, 100, 50, 105).slowdown)
    }

    @Test
    fun remotePasswordsRequireManualApproval() {
        val remote = DatabaseConnectionProfile.create().copy(host = "db.example")
        assertTrue(remote.needsCredentialReview(true))
        assertFalse(remote.copy(sslMode = DatabaseSslMode.VERIFY_FULL).needsCredentialReview(true))
        assertFalse(remote.copy(host = "127.0.0.1").needsCredentialReview(true))
        assertFalse(remote.needsCredentialReview(false))
    }

    @Test
    fun mysqlActivity() = live(DatabaseDialect.MYSQL, "MYSQL")

    @Test
    fun mariaActivity() = live(DatabaseDialect.MARIADB, "MARIADB")

    @Test
    fun postgresActivity() = live(DatabaseDialect.POSTGRESQL, "PG")

    private fun fixture(
        dialect: DatabaseDialect,
        code: String,
    ): Pair<DatabaseConnectionProfile, DatabaseCredential> {
        val port = System.getenv("JETAPROG_TEST_${code}_PORT")?.toIntOrNull()
        assumeTrue(port != null)
        val profile =
            DatabaseConnectionProfile.create(dialect).copy(
                host = "127.0.0.1",
                port = checkNotNull(port),
                database = "jetaprog_test",
                username = "jetaprog_test",
                sslMode = if (dialect == DatabaseDialect.MYSQL) DatabaseSslMode.REQUIRE else DatabaseSslMode.DISABLE,
            )
        return profile to DatabaseCredential.fromPassword(checkNotNull(System.getenv("JETAPROG_TEST_${code}_PASSWORD")))
    }

    private fun live(
        dialect: DatabaseDialect,
        code: String,
    ) = runBlocking {
        val (profile, credential) = fixture(dialect, code)
        val store =
            object : DatabaseProfileStore {
                override suspend fun load(): Result<List<DatabaseConnectionProfile>> = Result.success(listOf(profile))

                override suspend fun save(profiles: List<DatabaseConnectionProfile>): Result<Unit> =
                    error("No persistence")
            }
        val credentials = SessionDatabaseCredentialStore()
        credentials.put(profile.id, credential)
        val vm = DatabaseViewModel(store, credentials, JvmDatabaseExecutionService())
        val client = JvmDatabaseExecutionService()

        suspend fun perform(intent: DatabaseIntent): DatabaseState {
            vm.perform(intent)
            return withTimeout(15000) {
                while (vm.state.value.isBusy) delay(10)
                vm.state.value
            }
        }
        try {
            client.begin(profile, credential, "client")
            val idSql = if (code == "PG") "pg_backend_pid()" else "CONNECTION_ID()"
            val marker = "private_statement_marker"
            val command = SqlCommand("SELECT $idSql, '$marker'", transaction = "client")
            val id =
                client
                    .executeCommand(profile, credential, command, 1)
                    .rows
                    .single()
                    .first()
            val initial = perform(DatabaseIntent.ExecuteSql("SELECT 1", profile.id))
            assertNotNull(initial.result, initial.error)
            assertNull(perform(MonitorIntent.Sample(profile, null, true)).monitor)
            val first = assertNotNull(perform(MonitorIntent.Sample(profile, null)).monitor)
            assertNull(first.issue, first.issue)
            assertNotNull(
                first.timeline
                    .single()
                    .counters.work,
            )
            assertTrue(first.sessions.any { it.id == id })
            assertFalse(marker in first.sessions.toString())
            val second = perform(MonitorIntent.Sample(profile, first, true))
            val current = assertNotNull(second.monitor)
            assertEquals(2, current.timeline.size)
            assertNotNull(current.timeline.last().rate)
            assertSame(current, perform(MonitorIntent.Sample(profile, first, true)).monitor)
            assertEquals(initial.query, second.query)
            assertSame(initial.result, second.result)
            assertEquals(initial.history, second.history)
            assertEquals(initial.measurements, second.measurements)
            assertNull(perform(MonitorIntent.Clear(profile)).monitor)
            assertNull(perform(MonitorIntent.Sample(profile, current, true)).monitor)
        } finally {
            client.dispose()
            vm.dispose()
            credentials.dispose()
        }
    }

    @Test
    fun postgresIdentifiesTheRealLockOwner() =
        runBlocking {
            val (profile, password) = fixture(DatabaseDialect.POSTGRESQL, "PG")
            val owner = JvmDatabaseExecutionService()
            val waiter = JvmDatabaseExecutionService(timeoutSeconds = 15)
            val reader = JvmDatabaseExecutionService()
            val table = "jp12_" + UUID.randomUUID().toString().replace("-", "")

            suspend fun JvmDatabaseExecutionService.inTransaction(sql: String) =
                executeCommand(profile, password, SqlCommand(sql, transaction = "held"), 1)
            try {
                reader.execute(profile, password, "CREATE TABLE $table (id integer)")
                owner.begin(profile, password, "held")
                waiter.begin(profile, password, "held")
                val first =
                    owner
                        .inTransaction("SELECT pg_backend_pid()")
                        .rows
                        .single()
                        .single()
                val second =
                    waiter
                        .inTransaction("SELECT pg_backend_pid()")
                        .rows
                        .single()
                        .single()
                owner.inTransaction("LOCK TABLE $table IN ACCESS EXCLUSIVE MODE")
                val pending = async { waiter.inTransaction("SELECT * FROM $table") }
                try {
                    withTimeout(10000) {
                        var history = DatabaseMonitor(profile)
                        do {
                            delay(50)
                            history = history.append(reader.readActivity(profile.copy(readOnly = true), password))
                        } while (history.sessions.none { it.id == second && it.waiting })
                        val blocked = history.sessions.single { it.id == second }
                        val chain = blocked.blockingChain(history.sessions.associateBy { it.id })
                        assertTrue("#$second → #$first" in chain)
                        assertEquals(listOf(first), blocked.blockers)
                        assertTrue(history.sessions.single { it.id == first }.idleTransaction)
                    }
                } finally {
                    owner.finish("held", false)
                    pending.await()
                }
                waiter.finish("held", false)
            } finally {
                owner.dispose()
                waiter.dispose()
                try {
                    reader.execute(profile, password, "DROP TABLE IF EXISTS $table")
                } finally {
                    reader.dispose()
                }
            }
        }
}
