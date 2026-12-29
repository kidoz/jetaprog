package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.AdminPage
import su.kidoz.jetaprog.app.database.AdminSnapshot
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseLayout
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.database.measure
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DatabaseAdminUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Orders staging", database = "billing")
    private val table = DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("region", "text", false, 1)))
    private val schema = DatabaseSchema(null, "sales", listOf(table))
    private val initial =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            schemasByProfileId = mapOf(profile.id to listOf(schema)),
        )
    private val result = DatabaseQueryResult(emptyList(), emptyList(), null, 18L, false, emptyList())

    @Test
    fun catalogNavigationFilterAndRename() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val data = mutableStateOf(initial)
            val rows =
                mapOf(
                    AdminPage.SESSIONS to
                        listOf(
                            listOf("4021", "reporting", "active", "IO", "12"),
                            listOf("4019", "warehouse", "idle", "Client", "8"),
                            listOf("3982", "billing", "active", "Lock", "3"),
                        ),
                    AdminPage.ROUTINES to
                        listOf(
                            listOf(
                                "FUNCTION",
                                "order_total",
                                "id bigint",
                                "sql",
                                "SELECT sum(amount) FROM sales.items WHERE order_id = id",
                            ),
                            listOf("PROCEDURE", "refresh_sales", "", "plpgsql", "CALL update_report()"),
                        ),
                    AdminPage.TRIGGERS to
                        listOf(
                            listOf("TRIGGER", "check_order", "orders", "Enabled", "BEFORE UPDATE ON sales.orders"),
                        ),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseToolWindow(data.value, { action ->
                        actions.add(action)
                        if (action is SqlIntent.ReadAdmin) {
                            val response = result.copy(rows = rows.getValue(action.request.page))
                            data.value = initial.copy(admin = AdminSnapshot(action.request, response, "11:02:54"))
                        } else if (action == SqlIntent.ClearAdmin) {
                            data.value = initial
                        }
                    }, {}, Modifier.size(360.dp, 560.dp))
                }
            }
            onNodeWithContentDescription("Connection actions").performClick()
            onNodeWithText("Database tools…").performClick()
            onNodeWithText("Sessions").performClick()
            onNodeWithText("Load sessions").performClick()
            onNodeWithText("Database tools · Orders staging").onParent().saveUiArtifacts("database-sessions")
            onNodeWithContentDescription("Filter sessions").performTextReplacement("Lock")
            onNodeWithText("4021").assertDoesNotExist()
            onNodeWithText("3982").assertIsDisplayed()
            onNodeWithText("Refresh sessions").performClick()
            assertEquals(2, actions.filterIsInstance<SqlIntent.ReadAdmin>().size)
            onNodeWithText("Triggers").performClick()
            onNodeWithText("Load triggers").performClick()
            onNodeWithText("Preview disable").performClick()
            onNodeWithText("DISABLE TRIGGER", substring = true).assertIsDisplayed()
            onNodeWithText("Database tools · Orders staging").onParent().saveUiArtifacts("database-trigger")
            onNodeWithText("Back").performClick()
            onNodeWithText("Routines").performClick()
            onNodeWithText("Load routines").performClick()
            onNodeWithText("Preview rename").assertIsNotEnabled()
            onNodeWithContentDescription("New routine name").performTextReplacement("invoice_total")
            onNodeWithText("Preview rename").performClick()
            onNodeWithText("Database tools · Orders staging").onParent().saveUiArtifacts("database-routine")
            assertTrue(actions.none { it is DatabaseIntent.OpenSqlConsole })
            onNodeWithText("Open draft in console").performClick()
            val open = actions.filterIsInstance<DatabaseIntent.OpenSqlConsole>().single()
            assertEquals("sales", open.schema)
            assertEquals(profile.id, open.profileId)
            assertEquals(
                "ALTER FUNCTION \"sales\".\"order_total\"(id bigint) RENAME TO \"invoice_total\";",
                open.initialSql,
            )
        }

    @Test
    fun profileTimingAndClearAreLocal() =
        runComposeUiTest {
            val context = QueryContext(profile.id, profile.name, 200, false)
            val runs =
                listOf(
                    "SELECT region, sum(amount) FROM sales.orders GROUP BY region",
                    "SELECT * FROM sales.accounts WHERE id = :id",
                    "SELECT region, sum(amount) FROM sales.orders GROUP BY region",
                    "SELECT * FROM sales.items LIMIT 20",
                    "SELECT region, sum(amount) FROM sales.orders GROUP BY region",
                ).mapIndexed {
                    i,
                    text,
                    ->
                    SqlRun(i + 1L, context, SqlChoice(text), "billing", schema = "sales", time = "10:32:0$i")
                }
            val measurements =
                runs
                    .mapIndexed { i, run ->
                        checkNotNull(
                            run.measure(
                                profile,
                                result.copy(
                                    elapsedMillis = listOf(190L, 104L, 240L, 28L, 120L)[i],
                                    rows = List(12) { listOf("East") },
                                ),
                            ),
                        )
                    }.reversed()
            val model = initial.copy(history = runs.reversed(), measurements = measurements)
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(model, { actions.add(it) }) {} } }
            onNodeWithText("P95 240 ms", substring = true).assertIsDisplayed()
            onNodeWithText("Database tools · Orders staging").onParent().saveUiArtifacts("database-profiler")
            onNodeWithText("#2 · SELECT").performClick()
            onNodeWithText("P95 104 ms", substring = true).assertIsDisplayed()
            onNodeWithText("Clear timings").performClick()
            assertEquals(SqlIntent.ClearMeasurements(profile.id), actions.single())
        }

    @Test
    fun layoutChangesAreExplicitAndScoped() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val data = mutableStateOf(initial.copy(schemaFilter = "orders"))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseToolWindow(data.value, { intent ->
                        actions.add(intent)
                        if (intent is SqlIntent.SetLayout) {
                            data.value =
                                data.value.copy(
                                    layouts = mapOf(profile.id to intent.layout),
                                )
                        }
                    }, {}, Modifier.size(360.dp, 560.dp))
                }
            }
            onNodeWithText("region: text").assertIsDisplayed()
            onNodeWithContentDescription("Connection actions").performClick()
            onNodeWithText("Workspace layout…").performClick()
            onNodeWithText("Always show object actions").performClick()
            onNodeWithText("Wider row spacing in explorer and results").performClick()
            onNodeWithText("Show column types in the explorer").performClick()
            onNodeWithText("Start with tables and views grouped").performClick()
            onNodeWithText("Workspace layout · Orders staging").onParent().saveUiArtifacts("database-workspace-layout")
            onNodeWithText("Save layout").performClick()
            val action = assertIs<SqlIntent.SetLayout>(actions.single())
            assertEquals(profile.id, action.profileId)
            assertEquals(DatabaseLayout(true, false, true, true), action.layout)
            onNodeWithText("region").assertIsDisplayed()
            onNodeWithText("Tables").assertIsDisplayed()
            onNodeWithContentDescription("Actions for orders").assertIsDisplayed()
        }

    @Test
    fun sqliteOnlyOffersTriggersAndProfileAndBlocksManualSession() =
        runComposeUiTest {
            val local = DatabaseConnectionProfile.create(DatabaseDialect.SQLITE)
            val state =
                initial.copy(
                    profiles = listOf(local),
                    selectedProfileId = local.id,
                    schemasByProfileId = mapOf(local.id to listOf(schema.copy(name = "main"))),
                    transaction = SqlTransaction("owner", "doc", local.id),
                )
            setContent { JetaProgTheme(darkTheme = false) { DatabaseAdminDialog(state, {}) {} } }
            onNodeWithText("Routines").assertDoesNotExist()
            onNodeWithText("Sessions").assertDoesNotExist()
            onNodeWithText("Triggers").performClick()
            onNodeWithText("Load triggers").assertIsNotEnabled()
        }
}
