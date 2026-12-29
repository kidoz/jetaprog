package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.PreviewOrigin
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.ServerPage
import su.kidoz.jetaprog.app.database.SourceFilter
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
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

@OptIn(ExperimentalTestApi::class)
internal class PreviewPagerUiTest {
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

    private val context = QueryContext(profile.id, profile.name, 5, false)
    private val run =
        SqlRun(
            12,
            context,
            SqlChoice("SELECT * FROM sales.orders ORDER BY region, order_id LIMIT 6 OFFSET 5;"),
            "localhost:5432/billing",
            outcome = "Done",
            previewLimit = 5,
            origin = PreviewOrigin(profile, null, "sales", "orders"),
            objectName = "orders",
            sourceFiltered = true,
            serverPage = ServerPage(1, listOf("order_id")),
        )
    private val result =
        DatabaseQueryResult(
            listOf(DatabaseResultColumn("region", "text"), DatabaseResultColumn("order_id", "int8")),
            List(5) { listOf(if (it < 2) "East" else "South", (4528 + it).toString()) },
            null,
            14,
            true,
            emptyList(),
        )
    private val data =
        model.copy(
            run = run,
            queryContext = context,
            result = result,
            activeFilter = SourceFilter(emptyList(), sort = "region"),
        )

    @Test
    fun pageNavigationAndReloadUseCurrentResultIdentity() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val initial =
                run.copy(
                    id = 10,
                    choice = SqlChoice("SELECT * FROM sales.orders ORDER BY region LIMIT 5;"),
                    serverPage = null,
                )
            val preview =
                result.copy(
                    rows = List(5) { listOf("East", (4523 + it).toString()) },
                    truncated = false,
                )
            val state = mutableStateOf(data.copy(run = initial, result = preview))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(
                        state.value,
                        { actions.add(it) },
                        Modifier.size(920.dp, 350.dp).testTag("panel"),
                    )
                }
            }
            onNodeWithTag("panel").saveUiArtifacts("database-pages-start")
            onNodeWithText("Browse server pages").performClick()
            assertEquals(SqlIntent.FetchPage(10, 0), actions.removeFirst())
            state.value =
                data.copy(
                    run = run.copy(id = 11, serverPage = ServerPage(0, listOf("order_id"))),
                    result = preview.copy(truncated = true),
                )
            onNodeWithText("Previous").assertIsNotEnabled()
            onNodeWithText("Next").performClick()
            assertEquals(SqlIntent.FetchPage(11, 1), actions.removeFirst())
            state.value = data
            onNodeWithText("Server page 2 · Rows 6–10 · More available · orders").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("database-pages-wide")
            onNodeWithText("Previous").performClick()
            assertEquals(SqlIntent.FetchPage(12, 0), actions.removeFirst())
            onNodeWithText("Next").requestFocus().performKeyInput { pressKey(Key.Enter) }
            assertEquals(SqlIntent.FetchPage(12, 2), actions.removeFirst())
            onNodeWithContentDescription("Grid actions").performClick()
            onNodeWithText("Reload server page").performClick()
            assertEquals(SqlIntent.FetchPage(12, 1), actions.removeFirst())
            state.value = data.copy(operation = DatabaseOperation.PAGING)
            onNodeWithText("Loading server page…").assertIsDisplayed()
            onNodeWithText("Fetching…").assertIsDisplayed()
            onNodeWithText("Pin").assertIsNotEnabled()
            onNodeWithText("Next").assertIsNotEnabled()
            onNodeWithTag("panel").saveUiArtifacts("database-pages-loading")
            onNodeWithText("4528").assertIsDisplayed()
            onNodeWithText("Stop").performClick()
            assertEquals(DatabaseIntent.CancelOperation, actions.removeFirst())
        }

    @Test
    fun compactEndOfDataAndPinnedPageDoNotAllowAnotherFetch() =
        runComposeUiTest {
            val end = result.copy(rows = result.rows.take(3), truncated = false)
            val state = mutableStateOf(data.copy(result = end))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(state.value, {}, Modifier.size(480.dp, 300.dp).testTag("panel"))
                }
            }
            onNodeWithText("Next").assertIsNotEnabled()
            onNodeWithText("Previous").assertIsDisplayed()
            onNodeWithText("Server page 2 · Rows 6–8").assertIsDisplayed()
            onNodeWithText("4528").assertIsDisplayed()
            onNodeWithTag("panel").saveUiArtifacts("database-pages-compact")
            state.value = data.copy(pinned = PinnedResult(run, end), showPinned = true)
            onNodeWithText("Pinned · Server page 2 · Rows 6–8").assertIsDisplayed()
            onNodeWithText("Next").assertDoesNotExist()
            onNodeWithTag("panel").saveUiArtifacts("database-pages-pin")
            onNodeWithText("Run #12").assertIsDisplayed()
            state.value = data.copy(run = run.copy(serverPage = ServerPage(0, listOf("order_id"))))
            onNodeWithText("Previous").assertIsNotEnabled()
        }
}
