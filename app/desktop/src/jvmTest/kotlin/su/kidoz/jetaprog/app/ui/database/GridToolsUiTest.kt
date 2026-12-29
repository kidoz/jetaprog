package su.kidoz.jetaprog.app.ui.database

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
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
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class GridToolsUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Orders staging")
    private val columns = listOf(DatabaseResultColumn("id", "int8"), DatabaseResultColumn("region", "text"))
    private val result =
        DatabaseQueryResult(columns, listOf(listOf("4", "West"), listOf("7", "East")), null, 18L, false, emptyList())
    private val context = QueryContext(profile.id, profile.name, 500, false)
    private val run = SqlRun(1, context, SqlChoice("SELECT * FROM orders"), "localhost · billing")

    @Test
    fun reviewMarksHiddenRowsAndDistinguishesLiteralNull() =
        runComposeUiTest {
            val table = run.copy(table = "billing.orders", transaction = "tx")
            val identity = listOf(DatabaseResultColumn("ctid", "tid"), DatabaseResultColumn("xmin", "xid"))
            val original =
                result.copy(
                    columns = columns + identity,
                    rows = listOf(listOf("4", "NULL", "(0,1)", "1"), listOf("7", "East", "(0,2)", "1")),
                )
            val changes = GridChanges(run.id, updates = mapOf(0 to mapOf(1 to null)))
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    GridEditor(
                        GridDialog.REVIEW,
                        table,
                        original,
                        changes,
                        listOf(1),
                        null,
                        null,
                        { intents.add(it) },
                    ) {}
                }
            }
            onNodeWithText("Update original row 1 · hidden by filter").assertIsDisplayed()
            onNodeWithText("region · \"NULL\" → NULL").assertIsDisplayed()
            onNodeWithText("Undo").performClick()
            assertEquals(SqlIntent.Stage(GridChanges(run.id)), intents.single())
        }

    @Test
    fun compareAndViewPlan() =
        runComposeUiTest {
            val comparing = mutableStateOf(true)
            val earlier = PinnedResult(run, result)
            val later =
                PinnedResult(run.copy(id = 2), result.copy(rows = listOf(listOf("4", "West"), listOf("7", "South"))))
            val plan =
                result.copy(
                    rows =
                        listOf(
                            listOf("Sort  (cost=22.3..24.8 rows=50 width=48)"),
                            listOf("  ->  Seq Scan on orders  (cost=0.00..12.4 rows=50 width=48)"),
                        ),
                )
            setContent {
                JetaProgTheme(darkTheme = false) {
                    if (comparing.value) {
                        CompareResults(listOf(earlier, later)) { comparing.value = false }
                    } else {
                        PlanDialog(plan) {}
                    }
                }
            }
            onNodeWithText("≠ East").assertIsDisplayed()
            onNodeWithText("≠ South").assertIsDisplayed()
            onNodeWithText("Compare loaded snapshots", substring = true).onParent().saveUiArtifacts("database-compare")
            onNodeWithText("Close").performClick()
            onNodeWithText("Seq Scan on orders", substring = true).assertIsDisplayed()
            onNodeWithText("Execution plan", substring = true).onParent().saveUiArtifacts("database-plan")
        }

    @Test
    fun structureNavigationAndDdlAreLocal() =
        runComposeUiTest {
            val orders = DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("id", "bigint", false, 1)))
            val accounts = orders.copy(name = "accounts")
            val schema = DatabaseSchema(null, "billing", listOf(orders, accounts))
            val details =
                result.copy(
                    rows =
                        listOf(
                            listOf(
                                "References",
                                "account_fk",
                                "FOREIGN KEY (account) REFERENCES accounts(id)",
                                "billing",
                                "accounts",
                            ),
                        ),
                )
            val target = TableStructure(profile, schema, orders, details = details)
            val state =
                DatabaseState(
                    profiles = listOf(profile),
                    schemasByProfileId = mapOf(profile.id to listOf(schema)),
                    browser = listOf(target),
                )
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TableBrowser(state, { intents.add(it) })
                }
            }
            onNodeWithText("Required").assertIsDisplayed()
            onNodeWithText("Relationships").performClick()
            onNodeWithText("Orders staging", substring = true).onParent().saveUiArtifacts("database-relationships")
            onNodeWithText("billing.accounts").performClick()
            assertEquals(accounts, (intents.single() as SqlIntent.Browse).choices.single().table)
            onNodeWithText("Design DDL").performClick()
            onNode(hasSetTextAction()).performTextReplacement("customer")
            onNodeWithText("ADD COLUMN", substring = true).assertIsDisplayed()
            onNodeWithText("Orders staging", substring = true).onParent().saveUiArtifacts("database-ddl")
            onNodeWithText("Open DDL in console").performClick()
            val open = intents[1] as DatabaseIntent.OpenSqlConsole
            assertEquals(profile.id, open.profileId)
            assertTrue(open.initialSql.orEmpty().contains("ADD COLUMN \"customer\" text"))
            assertEquals(SqlIntent.Browse(emptyList()), intents.last())
        }
}
