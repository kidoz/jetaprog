package su.kidoz.jetaprog.app.ui.database

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.ActivityPoint
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseMonitor
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.MonitorIntent
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.ServerCounters
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.database.activitySession
import su.kidoz.jetaprog.app.database.measure
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DatabaseMonitorUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Orders staging", database = "billing")
    private val points =
        listOf(2, 4, 3, 5, 6, 2, 3, 8, 6, 4, 3, 1).mapIndexed { index, count ->
            val counters = ServerCounters(1000, 40, 1000, 0, 0)
            ActivityPoint(
                "11:${20 + index}:00",
                index * 60_000_000_000L,
                counters,
                count,
                if (index >= 9) 1 else 0,
                rate = count * 18.5,
                hitPercent = 99.3,
                deadlocks = 0,
                temporary = 8192,
                rollbacks = 1,
                elapsed = 60.0,
            )
        }
    private val sessions =
        listOf(
            activitySession(listOf("1402", "active", "Lock", "relation", "48", "51", "1401"), true),
            activitySession(listOf("1401", "idle in transaction", "Client", "ClientRead", "95", "105", null), true),
        )
    private val monitor = DatabaseMonitor(profile, points, sessions)
    private val initial =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            monitor = monitor,
        )
    private val title = "Database tools · Orders staging"

    @Test
    fun metricSelectionSlowFilterAndHistoryAreLocal() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = true) { DatabaseAdminDialog(initial, { actions.add(it) }, {}) } }
            onNodeWithText("Monitor").performClick()
            onNodeWithText("Blocked by 1401", substring = true).assertIsDisplayed()
            onNodeWithText("Transactions/s").performClick()
            onNodeWithContentDescription("Transactions/s · 12 samples · latest 18.5").assertIsDisplayed()
            onNodeWithText(title).onParent().saveUiArtifacts("database-monitor")
            onNodeWithText("All sessions").performClick()
            onNodeWithText("Slow activity").performClick()
            onNodeWithText("#1402").assertIsDisplayed()
            onNodeWithText("#1401").assertDoesNotExist()
            onNodeWithContentDescription("Slow threshold,", substring = true).performClick()
            onNodeWithText("≥ 60 s").performClick()
            onNodeWithText("No matching sessions in this sample.").assertIsDisplayed()
            onNodeWithText("Slow activity").performClick()
            onNodeWithText("Sample history").performClick()
            onNodeWithText("11:31:00   Active", substring = true).assertIsDisplayed()
            assertTrue(actions.none { it is MonitorIntent.Sample })
        }

    @Test
    fun traceWaitsAcrossMultipleSessions() =
        runComposeUiTest {
            val waiter = activitySession(listOf("1403", "active", "Lock", "relation", "8", "11", "1402"), true)
            val data = points.dropLast(1) + points.last().copy(active = 2, waiting = 2)
            val model = initial.copy(monitor = DatabaseMonitor(profile, data, listOf(waiter) + sessions))
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(model, {}, {}) } }
            onNodeWithText("Monitor").performClick()
            onNodeWithText("Lock waits").performClick()
            onNodeWithText("All sessions").performClick()
            onNodeWithText("Blocking chains").performClick()
            onNodeWithText("#1403 → #1402 → #1401", substring = true).assertIsDisplayed()
            onNodeWithText(title).onParent().saveUiArtifacts("database-blockers")
        }

    @Test
    fun livePollingOnlyWhileVisibleAndRequested() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(initial, { actions.add(it) }, {}) } }
            onNodeWithText("Monitor").performClick()
            mainClock.advanceTimeBy(16_000)
            assertTrue(actions.none { it is MonitorIntent.Sample })
            onNodeWithText("Start live").performClick()
            mainClock.advanceTimeBy(16_000)
            assertEquals(listOf(false, true), actions.filterIsInstance<MonitorIntent.Sample>().map { it.automatic })
            onNodeWithText("Pause").performClick()
            mainClock.advanceTimeBy(31_000)
            assertEquals(2, actions.filterIsInstance<MonitorIntent.Sample>().size)
            onNodeWithText("Start live").performClick()
            onNodeWithText("Query profile").performClick()
            mainClock.advanceTimeBy(31_000)
            assertEquals(3, actions.filterIsInstance<MonitorIntent.Sample>().size)
            assertTrue(actions.any { it is MonitorIntent.Clear })
        }

    @Test
    fun failureKeepsTheLastSnapshotAndStopsTheTimer() =
        runComposeUiTest {
            val data = mutableStateOf(initial)
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(data.value, { actions.add(it) }, {}) } }
            onNodeWithText("Monitor").performClick()
            onNodeWithText("Start live").performClick()
            runOnIdle { data.value = initial.copy(monitor = monitor.failed("Connection closed")) }
            mainClock.advanceTimeBy(31_000)
            onNodeWithText("Last successful sample · 11:31:00").assertIsDisplayed()
            onNodeWithText("Start live").assertIsNotEnabled()
            assertEquals(1, actions.filterIsInstance<MonitorIntent.Sample>().size)
            onNodeWithText("Sample now").performClick()
            assertEquals(2, actions.filterIsInstance<MonitorIntent.Sample>().size)
        }

    @Test
    fun globalCountersAndPartialSessionsAreLabelled() =
        runComposeUiTest {
            val db = DatabaseConnectionProfile.create(DatabaseDialect.MYSQL).copy(name = "Warehouse", database = "shop")
            val activity =
                DatabaseMonitor(
                    db,
                    points.map { it.copy(rollbacks = null, temporary = 2, waiting = 0) },
                    listOf(activitySession(listOf("81", "Query", "Sending data", "55"), false)),
                    partial = true,
                )
            val state = DatabaseState(profiles = listOf(db), selectedProfileId = db.id, monitor = activity)
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(state, {}, {}) } }
            onNodeWithText("Monitor").performClick()
            onNodeWithText("Server counters", substring = true).assertIsDisplayed()
            onNodeWithText("Partial session data", substring = true).assertIsDisplayed()
            onNodeWithText("Questions/s").assertIsDisplayed()
            onNodeWithText("Database tools · Warehouse").onParent().saveUiArtifacts("database-monitor-mysql")
        }

    @Test
    fun transactionsAndRemotePasswordReviewPreventLiveSampling() =
        runComposeUiTest {
            val remote = profile.copy(host = "db.example")
            val state =
                DatabaseState(
                    profiles = listOf(remote),
                    selectedProfileId = remote.id,
                    profilesWithCredential = setOf(remote.id),
                )
            val data = mutableStateOf(state)
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(data.value, {}, {}) } }
            onNodeWithText("Monitor").performClick()
            onNodeWithText("Start live").assertIsNotEnabled()
            onNodeWithText("Manual only", substring = true).assertIsDisplayed()
            runOnIdle { data.value = state.copy(transaction = SqlTransaction("token", "tab", remote.id)) }
            onNodeWithText("Sample now").assertIsNotEnabled()
            onNodeWithText("Start live").assertIsNotEnabled()
        }

    @Test
    fun localProfilerComparesMediansWithoutQueryingServer() =
        runComposeUiTest {
            val context = QueryContext(profile.id, profile.name, 200, false)
            val query = SqlChoice("SELECT region, count(*) FROM orders GROUP BY region")
            val runs = (6L downTo 1L).map { SqlRun(it, context, query, "billing", time = "10:12:0$it") }
            val measurements =
                runs.mapIndexed { i, run ->
                    val duration = listOf(340L, 310L, 320L, 108L, 120L, 112L)[i]
                    checkNotNull(
                        run.measure(
                            profile,
                            DatabaseQueryResult(emptyList(), emptyList(), null, duration, false, emptyList()),
                        ),
                    )
                }
            val state = initial.copy(history = runs, measurements = measurements, monitor = null)
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = true) { DatabaseAdminDialog(state, { actions.add(it) }, {}) } }
            onNodeWithText("Total time").performClick()
            onNodeWithText("Slowdowns").performClick()
            onNodeWithText("+208 ms").assertIsDisplayed()
            onNodeWithText("latest 3  320 ms", substring = true).assertIsDisplayed()
            onNodeWithText(title).onParent().saveUiArtifacts("database-slowdown")
            assertTrue(actions.none { it is MonitorIntent.Sample })
        }
}
