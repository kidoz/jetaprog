package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SchemaLoad
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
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
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DatabaseProductivityUiTest {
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

    @Test
    fun compareAndOpenOnlyTheSelectedAdditions() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseToolWindow(state, { actions.add(it) }, {}, Modifier.size(330.dp, 540.dp))
                }
            }
            onNodeWithContentDescription("Connection actions").performClick()
            onNodeWithText("Compare schemas…").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodes(hasText("orders.region")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Preview migration").assertIsNotEnabled()
            onNodeWithContentDescription("Include orders.region").performClick()
            onNodeWithText("Compare schemas").onParent().saveUiArtifacts("database-schema-diff")
            onNodeWithText("Preview migration").performClick()
            onNodeWithText("ADD COLUMN", substring = true).assertIsDisplayed()
            onNodeWithText("Compare schemas").onParent().saveUiArtifacts("database-migration")
            assertTrue(actions.isEmpty())
            onNodeWithText("Back").performClick()
            onNodeWithText("Swap").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodes(hasText("orders.region")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Preview migration").assertIsNotEnabled()
            onNodeWithText("Swap").performClick()
            waitUntil(timeoutMillis = 5000) { onAllNodes(hasText("orders.region")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("Include orders.region").performClick()
            onNodeWithText("Preview migration").performClick()
            onNodeWithText("Open migration in console").performClick()
            val open = assertIs<DatabaseIntent.OpenSqlConsole>(actions.single())
            assertEquals(destination.id, open.profileId)
            assertEquals("staging", open.schema)
            assertEquals("ALTER TABLE \"staging\".\"orders\" ADD COLUMN \"region\" text;", open.initialSql)
        }

    @Test
    fun diagramDirectionRefocusAndStructure() =
        runComposeUiTest {
            val metadata =
                DatabaseQueryResult(
                    emptyList(),
                    listOf(
                        listOf(
                            "sales",
                            "orders",
                            "sales",
                            "accounts",
                            "orders_account_fk",
                            "FOREIGN KEY (account_id) REFERENCES sales.accounts(id)",
                        ),
                        listOf(
                            "sales",
                            "invoices",
                            "sales",
                            "orders",
                            "invoice_order_fk",
                            "FOREIGN KEY (order_id) REFERENCES sales.orders(id)",
                        ),
                        listOf(
                            "archive",
                            "events",
                            "sales",
                            "orders",
                            "event_order_fk",
                            "FOREIGN KEY (order_id) REFERENCES sales.orders(id)",
                        ),
                    ),
                    null,
                    3L,
                    false,
                    emptyList(),
                )
            val target = TableStructure(source, model, orders, diagramFirst = true, diagram = metadata)
            val actions = mutableListOf<DatabaseIntent>()
            val dark = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = dark.value) {
                    TableBrowser(state.copy(browser = listOf(target)), { actions.add(it) })
                }
            }
            onNodeWithText("Model · ", substring = true).onParent().saveUiArtifacts("database-diagram")
            val card = onNodeWithText("orders_account_fk")

            fun left() = card.fetchSemanticsNode().boundsInRoot.left
            val start = left()
            card.performTouchInput { swipe(center, center + Offset(-112f, 0f)) }
            assertTrue(left() < start - 60f)
            onNodeWithText("Reset layout").assertIsEnabled().performClick()
            assertEquals(start, left())
            onNodeWithText("Reset layout").assertIsNotEnabled()
            card.requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            val moved = left()
            assertTrue(moved < start)
            val canvas = onNodeWithContentDescription("Pan diagram")
            canvas.requestFocus().performKeyInput { pressKey(Key.DirectionLeft) }
            assertTrue(left() < moved)
            dark.value = false
            onNodeWithText("Model · ", substring = true).onParent().saveUiArtifacts("database-diagram-light")
            onNodeWithText("Reset layout").performClick()
            assertEquals(start, left())
            onNodeWithText("event_order_fk").performClick()
            onNodeWithText("Outside loaded scope").assertIsDisplayed()
            onNodeWithText("Open structure").assertIsNotEnabled()
            onNodeWithText("invoice_order_fk").performClick()
            onNodeWithText("sales.invoices → sales.orders", substring = true).assertIsDisplayed()
            onNodeWithText("Focus related").performClick()
            onNodeWithText("event_order_fk").assertDoesNotExist()
            onNodeWithText("Reset focus").performClick()
            onNodeWithText("Open structure").performClick()
            assertEquals(account, assertIs<SqlIntent.Browse>(actions.single()).choices.single().table)
        }

    @Test
    fun foldSearchAndInspectPlan() =
        runComposeUiTest {
            val rows =
                listOf(
                    "Sort  (cost=11.2..42.0 rows=24 width=56)",
                    "  Sort Key: o.id",
                    "  -> Hash Join  (cost=4.4..28.0 rows=24 width=56)",
                    "        Hash Cond: (o.account_id = a.id)",
                    "        -> Seq Scan on orders o  (cost=0.0..11.0 rows=24 width=40)",
                    "        -> Hash  (cost=1.0..4.0 rows=12 width=16)",
                    "              -> Seq Scan on accounts a  (cost=0.0..3.0 rows=12 width=16)",
                )
            val result =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("QUERY PLAN", "text")),
                    rows.map { listOf(it) },
                    null,
                    5L,
                    false,
                    emptyList(),
                )
            setContent { JetaProgTheme(darkTheme = true) { PlanDialog(result) {} } }
            onNodeWithText("Hash Join").performClick()
            onNodeWithText("Source · 3").assertIsDisplayed()
            onNodeWithText("Execution plan", substring = true).onParent().saveUiArtifacts("database-plan-tree")
            onNodeWithContentDescription("Collapse Hash Join").performClick()
            onNodeWithText("3 of 7").assertIsDisplayed()
            val field = onNodeWithContentDescription("Search plan")
            field.performTextReplacement("accounts")
            onNodeWithText("1 of 7").assertIsDisplayed()
            onNodeWithText("Source · 7").assertIsDisplayed()
            field.performTextReplacement("")
            onNodeWithText("Expand all").performClick()
            onNodeWithText("7 of 7").assertIsDisplayed()
        }

    @Test
    fun partialSnapshotCannotOpenMigration() =
        runComposeUiTest {
            val partial = state.copy(loads = state.loads + (destination.id to SchemaLoad("12:33", true)))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SchemaComparisonDialog(partial, { error("No actions expected") }) {}
                }
            }
            waitUntil(timeoutMillis = 5000) { onAllNodes(hasText("orders.region")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Partial · 12:33", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("Include orders.region").assertDoesNotExist()
            onNodeWithText("Preview migration").assertIsNotEnabled()
        }

    @Test
    fun projectionCopyIsOptIn() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val sql = "SELECT o.* FROM sales.orders o WHERE o.bad = :id"
            setContent {
                JetaProgTheme(darkTheme = false) {
                    SqlToolsDialog(state, source, "doc", SqlChoice(sql), sql.indexOf("orders"), { actions.add(it) }) {}
                }
            }
            onNodeWithText("o.bad is absent", substring = true).assertIsDisplayed()
            onNodeWithText("Expand * to loaded columns").performClick()
            onNodeWithText("Inspect SQL · Model").onParent().saveUiArtifacts("database-projection")
            onNodeWithText("Open formatted copy").performClick()
            val open = assertIs<DatabaseIntent.OpenSqlConsole>(actions.single())
            assertTrue("o.\"region\"" in open.initialSql.orEmpty())
            assertEquals(source.id, open.profileId)
        }
}
