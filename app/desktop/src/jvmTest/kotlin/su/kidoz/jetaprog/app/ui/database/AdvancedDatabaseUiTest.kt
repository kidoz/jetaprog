package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.AdminSnapshot
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SchemaLoad
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.syncDraft
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class AdvancedDatabaseUiTest {
    private val source = DatabaseConnectionProfile.create().copy(name = "Model", database = "billing")
    private val destination = DatabaseConnectionProfile.create().copy(name = "Staging", database = "billing_stage")
    private val id = DatabaseColumn("id", "int8", false, 1)
    private val orders =
        DatabaseTable(
            "orders",
            "TABLE",
            listOf(
                id,
                DatabaseColumn("account_id", "int8", false, 2),
                DatabaseColumn("region", "text", true, 3),
            ),
        )
    private val account = DatabaseTable("accounts", "TABLE", listOf(id))
    private val invoice = account.copy(name = "invoices")
    private val model = DatabaseSchema(null, "sales", listOf(orders, account, invoice))
    private val staging =
        model.copy(
            name = "staging",
            tables =
                listOf(
                    orders.copy(columns = listOf(id, DatabaseColumn("account_id", "int4", false, 2))),
                    account,
                    account.copy(name = "customers"),
                ),
        )
    private val state =
        DatabaseState(
            profiles = listOf(source, destination),
            selectedProfileId = source.id,
            schemasByProfileId = mapOf(source.id to listOf(model), destination.id to listOf(staging)),
            loads = mapOf(source.id to SchemaLoad("12:31", false), destination.id to SchemaLoad("12:32", false)),
        )

    private val context = QueryContext(source.id, source.name, 100, false)
    private val run = SqlRun(1, context, SqlChoice("SELECT id, region FROM sales.orders"), "Model · billing")
    private val data =
        DatabaseQueryResult(
            listOf(DatabaseResultColumn("id", "int8"), DatabaseResultColumn("region", "text")),
            listOf(listOf("101", "East"), listOf("104", "South")),
            null,
            8L,
            false,
            emptyList(),
        )

    @Test
    fun builderOpensQualifiedSqlWithJoin() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val target = TableStructure(source, model, orders)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    TableBrowser(state.copy(browser = listOf(target)), { actions.add(it) })
                }
            }
            onNodeWithText("Build query").performClick()
            onNodeWithText("Clear fields").performClick()
            onNodeWithText("Open query in console").assertIsNotEnabled()
            onNodeWithText("No join").performClick()
            onNodeWithText("Left join").performClick()
            onNodeWithContentDescription("Left key,", substring = true).performClick()
            onAllNodes(hasText("a.account_id")).let { it[it.fetchSemanticsNodes().lastIndex].performClick() }
            onNodeWithText("a.region").performClick()
            onNodeWithText("No filter").performClick()
            onNodeWithText("Where a.region").performClick()
            onNodeWithText("Unsorted").performClick()
            onNodeWithText("Sort by a.id").performClick()
            onNodeWithText("Descending").performClick()
            onNodeWithText("Model · ", substring = true).onParent().saveUiArtifacts("database-visual-query")
            onNodeWithText("Open query in console").performClick()
            val open = actions.filterIsInstance<DatabaseIntent.OpenSqlConsole>().single()
            val sql = assertNotNull(open.initialSql)
            assertTrue("LEFT JOIN" in sql && "ON a.\"account_id\" = b.\"id\"" in sql, sql)
            assertTrue("WHERE a.\"region\" = :value" in sql && "DESC LIMIT 100" in sql, sql)
            assertEquals("sales", open.schema)
        }

    @Test
    fun filterAndOpenDependency() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val records =
                data.copy(
                    rows =
                        listOf(
                            listOf("Uses", "Foreign key", "sales", "accounts", "orders_account_fk"),
                            listOf("Used by", "Foreign key", "sales", "invoices", "invoice_order_fk"),
                            listOf("Used by", "View reference", "reporting", "weekly_sales", "View definition"),
                            listOf("Used by", "Trigger", "sales", "audit_orders", "BEFORE UPDATE ON sales.orders"),
                        ),
                )
            val target = TableStructure(source, model, orders, dependencies = records)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TableBrowser(state.copy(browser = listOf(target)), { actions.add(it) })
                }
            }
            onNodeWithText("Dependencies").performClick()
            onNodeWithText("Outside loaded objects").assertIsDisplayed()
            onNodeWithText("Model · ", substring = true).onParent().saveUiArtifacts("database-dependencies")
            onNodeWithContentDescription("Find dependency").performTextReplacement("accounts")
            onNodeWithText("Showing 1 of 4").assertIsDisplayed()
            onNodeWithText("Open structure").performClick()
            assertEquals(account, assertIs<SqlIntent.Browse>(actions.single()).choices.single().table)
        }

    @Test
    fun previewTableMaintenance() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val current = mutableStateOf(state)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseAdminDialog(current.value, { action ->
                        actions.add(action)
                        if (action is SqlIntent.ReadAdmin) {
                            val rows =
                                listOf(
                                    listOf(
                                        "TABLE",
                                        "orders",
                                        "82700",
                                        "2305",
                                        "Last analyze  2026-12-27   ·   Last vacuum  2026-12-28",
                                    ),
                                    listOf("TABLE", "invoices", "60280", "78", "Last analyze  2026-12-28"),
                                )
                            current.value =
                                state.copy(
                                    admin = AdminSnapshot(action.request, data.copy(rows = rows), "12:15:03"),
                                )
                        }
                    }) {}
                }
            }
            onNodeWithText("Maintenance").performClick()
            onNodeWithText("Load tables").performClick()
            onNodeWithText("Preview ANALYZE").performClick()
            onNodeWithText("Database tools · Model").onParent().saveUiArtifacts("database-maintenance")
            assertTrue(actions.none { it is DatabaseIntent.OpenSqlConsole })
            onNodeWithText("Open draft in console").performClick()
            val draft = actions.filterIsInstance<DatabaseIntent.OpenSqlConsole>().single()
            assertEquals("ANALYZE \"sales\".\"orders\";", draft.initialSql)
        }

    @Test
    fun inspectPlanComparisonFromResultMenu() =
        runComposeUiTest {
            val plan = run.copy(context = context.copy(explain = true))
            val before =
                data.copy(
                    columns = listOf(DatabaseResultColumn("QUERY PLAN", "text")),
                    rows =
                        listOf(
                            listOf("Sort  (cost=8.00..128.50 rows=800 width=64)"),
                            listOf("  -> Seq Scan on orders  (cost=0.00..99.40 rows=800 width=64)"),
                            listOf("       Filter: (region = 'East')"),
                        ),
                )
            val after =
                before.copy(
                    rows =
                        listOf(
                            listOf("Sort  (cost=4.00..18.50 rows=50 width=64)"),
                            listOf("  -> Index Scan on orders  (cost=0.00..15.20 rows=50 width=64)"),
                            listOf("       Filter: (region = 'East')"),
                        ),
                )
            val model = state.copy(run = plan.copy(id = 2), result = after, pinned = PinnedResult(plan, before))
            setContent { JetaProgTheme(darkTheme = false) { ResultTabs(model, {}, false, {}, {}) } }
            onNodeWithContentDescription("Result actions").performClick()
            onNodeWithText("Compare plans…").performClick()
            onNodeWithText("Δ -110.00").assertIsDisplayed()
            onNodeWithText("Compare execution plans").onParent().saveUiArtifacts("database-plan-comparison")
            onNodeWithText("Differences only").performClick()
            onNodeWithText("Unchanged").assertDoesNotExist()
            onNodeWithText("Added").performClick()
            onNodeWithText("After · ", substring = true).assertIsDisplayed()
        }

    @Test
    fun synchronizeOnlyChosenRows() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val result =
                data.copy(
                    columns =
                        data.columns +
                            listOf(
                                DatabaseResultColumn("ctid", "text"),
                                DatabaseResultColumn("xmin", "text"),
                            ),
                    rows =
                        listOf(
                            listOf("101", "West", "(0,1)", "40"),
                            listOf("105", "North", "(0,2)", "40"),
                        ),
                )
            val target =
                run.copy(
                    id = 2,
                    context = context.copy(profileName = "Staging", profileId = destination.id),
                    table = "\"staging\".\"orders\"",
                    target = "Staging · billing_stage",
                    transaction = "manual",
                )
            val model =
                state.copy(
                    run = target,
                    result = result,
                    pinned = PinnedResult(run, data),
                    transaction = SqlTransaction("manual", "doc", destination.id),
                )
            setContent { JetaProgTheme(darkTheme = false) { ResultTabs(model, { actions.add(it) }, false, {}, {}) } }
            onNodeWithContentDescription("Result actions").performClick()
            onNodeWithText("Synchronize rows…").performClick()
            onNodeWithText("Stage selected (0)").assertIsNotEnabled()
            onNodeWithText("Update · id = 101").performClick()
            onNodeWithText("Synchronize rows · stage local edits").onParent().saveUiArtifacts("database-row-sync")
            onNodeWithText("Stage selected (1)").performClick()
            val request = assertIs<SqlIntent.SyncRows>(actions.single())
            val changes = assertNotNull(model.syncDraft(request))
            assertEquals(1, changes.size)
            assertEquals("East", changes.updates[0]?.get(1))
            assertTrue(changes.inserts.isEmpty() && changes.deletes.isEmpty())
        }
}
