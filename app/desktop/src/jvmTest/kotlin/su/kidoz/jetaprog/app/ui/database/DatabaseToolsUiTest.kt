package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.FilterTerm
import su.kidoz.jetaprog.app.database.PreviewOrigin
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SourceFilter
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DatabaseToolsUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Orders staging", database = "billing")
    private val table =
        DatabaseTable(
            "orders",
            "TABLE",
            listOf(
                DatabaseColumn("region", "text", true, 1),
                DatabaseColumn("order_id", "int8", false, 2),
            ),
        )
    private val view = table.copy(name = "recent", type = "VIEW")
    private val schema = DatabaseSchema(null, "sales", listOf(view, table))
    private val model =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            schemasByProfileId = mapOf(profile.id to listOf(schema)),
            isLoadingProfiles = false,
            documentSchemas = mapOf("doc" to "sales"),
        )

    @Test
    fun sourceFilterUsesFullTableFromQualifiedSearch() =
        runComposeUiTest {
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseToolWindow(
                        model.copy(schemaFilter = "sales.orders.order_id"),
                        { intents.add(it) },
                        {},
                        Modifier.size(350.dp, 620.dp),
                    )
                }
            }
            onNodeWithText("order_id: int8").assertIsDisplayed()
            onNodeWithText("region: text?").assertDoesNotExist()
            onNodeWithText("orders").requestFocus()
            onNodeWithContentDescription("Actions for orders").performClick()
            onNodeWithText("Filter at source…").performClick()
            onNodeWithText("Run preview").assertIsNotEnabled()
            onNodeWithText("Add condition").performClick()
            onNodeWithContentDescription("Value 1").performTextReplacement("North")
            onNodeWithText("Add condition").performClick()
            onNodeWithContentDescription("Value 2").performTextReplacement("South")
            onNodeWithText("Match all · AND").performClick()
            onNodeWithText("Match any · OR").performClick()
            onNodeWithText("Unsorted").performClick()
            onNodeWithText("order_id").performClick()
            onNodeWithText("Ascending").performClick()
            onNodeWithText("Descending").performClick()
            onNodeWithText("Filter at source · ", substring = true).onParent().saveUiArtifacts("database-filter")
            onNodeWithText("Run preview").performClick()
            val request = assertIs<SqlIntent.FilterTable>(intents.single())
            assertEquals(table, request.target.table)
            val command = request.filter.command(request.target, request.limit)
            assertTrue("ORDER BY \"order_id\" DESC" in command.sql)
            assertTrue(" OR " in command.sql && "North" !in command.sql)
            assertEquals(listOf("North", "South"), command.values.values.toList())
        }

    @Test
    fun groupedExplorerAndScopedFavorites() =
        runComposeUiTest {
            val saved = ExplorerFavorites(profile.id)
            val key = objectKey(schema, table)
            saved.write(key, true)
            try {
                assertTrue(key in ExplorerFavorites(profile.id).read())
                assertTrue(key !in ExplorerFavorites(DatabaseConnectionProfile.create().id).read())
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        DatabaseToolWindow(model, {}, {}, Modifier.size(360.dp, 560.dp).testTag("grouped"))
                    }
                }
                onNodeWithContentDescription("Object view").performClick()
                onNodeWithText("Group by type").performClick()
                onNodeWithText("Tables").assertIsDisplayed()
                onNodeWithText("Views").assertIsDisplayed()
                onNodeWithTag("grouped").saveUiArtifacts("database-explorer")
                onNodeWithContentDescription("Object view").performClick()
                onNodeWithText("Favorites").performClick()
                onNodeWithText("orders").assertIsDisplayed()
                onNodeWithText("recent").assertDoesNotExist()
                onNodeWithText("Show all").performClick()
                onNodeWithText("Show all").assertDoesNotExist()
            } finally {
                saved.write(key, false)
            }
        }

    @Test
    fun gridReopensAndClearsCurrentConditions() =
        runComposeUiTest {
            val context = QueryContext(profile.id, profile.name, 100, false)
            val run =
                SqlRun(
                    1,
                    context,
                    SqlChoice("SELECT * FROM sales.orders"),
                    "billing",
                    origin = PreviewOrigin(profile, null, "sales", "orders"),
                    sourceFiltered = true,
                )
            val data =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("region", "text")),
                    listOf(listOf("North")),
                    null,
                    1L,
                    false,
                    emptyList(),
                )
            val filtered =
                model.copy(
                    run = run,
                    queryContext = context,
                    result = data,
                    activeFilter = SourceFilter(listOf(FilterTerm("region", value = "North"))),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(filtered, {}, Modifier.size(920.dp, 450.dp))
                }
            }
            onNodeWithContentDescription("Grid actions").performClick()
            onNodeWithText("Filter at source…").performClick()
            onNodeWithText("Run preview").assertIsDisplayed()
            onNodeWithText("Reset").performClick()
            onNodeWithContentDescription("Value 1").assertDoesNotExist()
            onNodeWithText("Run preview").assertIsNotEnabled()
        }

    @Test
    fun mongoCountOpensDraft() =
        runComposeUiTest {
            val mongo = DatabaseConnectionProfile.create(DatabaseDialect.MONGODB)
            val collection = table.copy(name = "orders", type = "COLLECTION", columns = emptyList())
            val loaded = schema.copy(tables = listOf(collection))
            val data =
                model.copy(
                    profiles = listOf(mongo),
                    selectedProfileId = mongo.id,
                    schemaFilter = "ord",
                    schemasByProfileId = mapOf(mongo.id to listOf(loaded)),
                )
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseToolWindow(data, { intents.add(it) }, {}, Modifier.size(350.dp, 620.dp))
                }
            }
            onNodeWithText("orders").requestFocus()
            onNodeWithContentDescription("Actions for orders").performClick()
            onNodeWithText("Filter at source…").assertDoesNotExist()
            onNodeWithText("Prepare count").performClick()
            val opened = assertIs<DatabaseIntent.OpenSqlConsole>(intents.single())
            assertEquals(mongo.id, opened.profileId)
            assertEquals("""{"count": "orders", "query": {}}""", opened.initialSql)
        }

    @Test
    fun inspectorOpensScopedCopyWithoutExecution() =
        runComposeUiTest {
            val intents = mutableListOf<DatabaseIntent>()
            val sql = "SELECT * FROM sales.orders o WHERE o.region = :region ORDER BY o.order_id"
            val choice = SqlChoice(sql)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    SqlContextBar(
                        model,
                        "doc",
                        profile.copy(defaultSchema = "sales"),
                        SqlScope(listOf(choice), false),
                        { intents.add(it) },
                        caretOffset = { sql.indexOf("region") },
                    ) {}
                }
            }
            onNodeWithContentDescription("Statement actions").performClick()
            onNodeWithText("Inspect SQL…").performClick()
            onNodeWithText("region text?", substring = true).assertIsDisplayed()
            onNodeWithText("Inspect SQL · Orders staging").onParent().saveUiArtifacts("database-inspect")
            onNodeWithText("Open formatted copy").performClick()
            val opened = assertIs<DatabaseIntent.OpenSqlConsole>(intents.single())
            assertEquals("sales", opened.schema)
            assertEquals(
                "SELECT *\nFROM sales.orders o\nWHERE o.region = :region\nORDER BY o.order_id",
                opened.initialSql,
            )
        }
}
