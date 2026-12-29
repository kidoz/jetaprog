package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.QueryContext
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
internal class DatabasePanelsUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Warehouse", database = "sales")
    private val initial =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            isLoadingProfiles = false,
            query = "SELECT * FROM sales.orders ORDER BY order_id DESC;",
            rowLimit = 500,
            queryContext = QueryContext(profile.id, profile.name, 100, false),
        )

    @Test
    fun projectSharingIsExplicitAndCanBeRevoked() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val target = profile.copy(username = "tester")
                val state = mutableStateOf(initial.copy(profiles = listOf(target)))
                val changes = mutableListOf<DatabaseIntent.ShareWithMcp>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseToolWindow(
                            state.value,
                            {
                                if (it is DatabaseIntent.InspectMcpActivity) {
                                    val entries = listOf("db_read · success", "db_transaction · denied")
                                    state.value = state.value.copy(mcpActivity = target to entries)
                                }
                                if (it is DatabaseIntent.ShareWithMcp) {
                                    changes.add(it)
                                    val grants = it.access?.let { access -> mapOf(target.id to access) }.orEmpty()
                                    state.value = state.value.copy(mcpAccess = grants)
                                }
                            },
                            {},
                            Modifier.size(320.dp, 600.dp).testTag("database"),
                        )
                    }
                }
                onNodeWithText("MCP").assertIsDisplayed().performClick()
                onNodeWithText("Read data").performClick()
                onNodeWithText("Allow reviewed SELECT queries").performClick()
                onNodeWithText("Allow changes after individual review").performClick()
                onNodeWithText("Share with MCP").onParent().saveUiArtifacts("sharing-dialog-$dark")
                onNodeWithText("Share").performClick()
                onNodeWithTag("database").saveUiArtifacts("database-mcp-$dark")
                onNodeWithText("MCP on").assertIsDisplayed().performClick()
                onNodeWithContentDescription("Allowed database objects").performTextInput("sales.orders")
                onNodeWithText("Administrator").performClick()
                onNodeWithText("Limits").performClick()
                val limit = onNodeWithContentDescription("Rows per request or metadata page (1–200)")
                limit.performTextClearance()
                limit.performTextInput("12")
                onNodeWithText("Share with MCP").onParent().saveUiArtifacts("limits-dialog-$dark")
                onNodeWithText("Activity").performClick()
                onNodeWithContentDescription("Filter database activity").performTextInput("denied")
                onNodeWithText("db_transaction · denied").assertIsDisplayed()
                onNodeWithText("db_read · success").assertDoesNotExist()
                onNodeWithText("Share with MCP").onParent().saveUiArtifacts("activity-dialog-$dark")
                onNodeWithText("Update").performClick()
                onNodeWithText("MCP on").performClick()
                onNodeWithText("Revoke").performClick()
                onNodeWithText("MCP").assertIsDisplayed()
                assertEquals(
                    listOf(
                        DatabaseIntent.ShareWithMcp(target, DatabaseAccess.SQL_REVIEW),
                        DatabaseIntent
                            .ShareWithMcp(
                                target,
                                DatabaseAccess.REVIEW,
                                DatabaseScope("sales.orders", true, maxRows = 12),
                            ),
                        DatabaseIntent.ShareWithMcp(target, null),
                    ),
                    changes,
                )
            }
        }
    }

    @Test
    fun `keyboard navigation reveals distant cells with the correct header and pinned row number`() =
        runComposeUiTest {
            val names = listOf("order_id", "region", "status", "amount", "currency", "ordered_at", "notes")
            val types = listOf("bigint", "text", "text", "numeric", "text", "date", "text")
            val columns =
                List(96) {
                    DatabaseResultColumn(
                        names.getOrElse(it) { "field_$it" },
                        types.getOrNull(it) ?: "text",
                    )
                }
            val rows =
                List(100) { row ->
                    listOf(
                        (42150 - row).toString(),
                        listOf("Central", "West", "North")[row % 3],
                        listOf("Pending", "Shipped", "Delivered")[row % 3],
                        "${125 + row * 17}.50",
                        "USD",
                        "2026-12-10",
                        if (row == 1) "Express delivery" else null,
                    ) + List(89) { "$row-${it + 7}" }
                }
            val model = initial.copy(result = DatabaseQueryResult(columns, rows, null, 18L, true, emptyList()))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(model, {}, Modifier.size(920.dp, 450.dp).testTag("results"))
                }
            }
            onNodeWithText("Warehouse · 100 rows (limit 100) · 96 cols · 18 ms").assertIsDisplayed()
            onNodeWithText("field_95").assertDoesNotExist()
            onNodeWithText("42149").performClick()
            val grid = onNodeWithContentDescription("Query results")
            grid.performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithText("Row 2 · region (text)").assertIsDisplayed()
            onNodeWithTag("results").saveUiArtifacts("database-grid")
            grid.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.MoveEnd) } }
            onNodeWithText("field_95").assertIsDisplayed()
            onNode(hasText("99-95") and isSelected()).assertIsDisplayed()
            onNodeWithText("100").assertIsDisplayed()
            grid.performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.MoveHome) } }
            onNode(hasText("42150") and isSelected()).assertIsDisplayed()
            grid.performKeyInput { pressKey(Key.PageDown) }
            onNode(hasText("42150") and isSelected()).assertDoesNotExist()
            grid.performKeyInput { pressKey(Key.PageUp) }
            onNode(hasText("42150") and isSelected()).assertIsDisplayed()
            grid.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("Close cell inspector").assertDoesNotExist()
        }

    @Test
    fun `filtered tables support keyboard folding and reveal actions on focus`() =
        runComposeUiTest {
            val table =
                DatabaseTable(
                    "orders",
                    "TABLE",
                    listOf(
                        DatabaseColumn("order_id", "bigint", false, 1),
                        DatabaseColumn("status", "text", false, 2),
                        DatabaseColumn("amount", "numeric", false, 3),
                        DatabaseColumn("notes", "text", true, 4),
                    ),
                )
            val schema = DatabaseSchema(null, "sales", listOf(table, table.copy(name = "orders_archive")))
            val model = initial.copy(schemasByProfileId = mapOf(profile.id to listOf(schema)))
            val filter = mutableStateOf("orders")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseToolWindow(
                        model.copy(schemaFilter = filter.value),
                        { if (it is DatabaseIntent.UpdateSchemaFilter) filter.value = it.filter },
                        {},
                        Modifier.size(360.dp, 620.dp).testTag("schema"),
                    )
                }
            }
            val field = onNodeWithContentDescription("Filter database objects")
            field.requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("sales").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            val orders = onNodeWithContentDescription("Preview 100 rows from orders")
            onNodeWithTag("schema").saveUiArtifacts("database-schema")
            orders.assertIsDisplayed()
            field.performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithText("order_id: bigint").assertIsDisplayed()
            field.performKeyInput { pressKey(Key.DirectionRight) }
            onAllNodes(hasText("order_id: bigint"))[1].assertIsDisplayed()
            filter.value = "missing"
            onNodeWithText("No database objects match \"missing\".").assertIsDisplayed()
            field.requestFocus().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertEquals("", filter.value)
            onNodeWithText("order_id: bigint").assertDoesNotExist()
        }

    @Test
    fun `the inspector keeps the full value when the preview ends at a surrogate pair`() =
        runComposeUiTest {
            val prefix = "A".repeat(119)
            val value = prefix + "🌐\nsecond line"
            val result =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("notes", "text")),
                    listOf(listOf(value)),
                    null,
                    1L,
                    false,
                    emptyList(),
                )
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(initial.copy(result = result), {}, Modifier.size(720.dp, 400.dp))
                }
            }
            onNodeWithText("$prefix…").assertIsDisplayed().performClick()
            onNodeWithText(value).assertIsDisplayed()
        }

    @Test
    fun `local filter keeps the original row count and does not execute SQL`() =
        runComposeUiTest {
            val result =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("region", "text")),
                    listOf(listOf("East"), listOf("West"), listOf(null)),
                    null,
                    2,
                    true,
                    emptyList(),
                )
            val run = SqlRun(1, checkNotNull(initial.queryContext), SqlChoice(initial.query), "Warehouse · sales")
            val model = mutableStateOf(initial.copy(run = run, result = result))
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(
                        model.value,
                        { intents.add(it) },
                        Modifier.size(920.dp, 350.dp).testTag("panel"),
                    )
                }
            }
            val filter = onNodeWithContentDescription("Filter loaded rows")
            filter.performTextInput("west")
            onNodeWithText("1 of 3 loaded rows", substring = true).assertIsDisplayed()
            onNodeWithText("East").assertDoesNotExist()
            onNodeWithText("West").assertIsDisplayed()
            filter.performTextClearance()
            filter.performTextInput("none")
            onNodeWithText("0 of 3 loaded rows", substring = true).assertIsDisplayed()
            filter.performTextClearance()
            filter.performTextInput("NULL")
            onNodeWithText("East").assertDoesNotExist()
            assertEquals(emptyList(), intents)
            onNodeWithText("Pin").performClick()
            assertEquals(listOf<DatabaseIntent>(SqlIntent.Pin), intents)
            model.value = initial.copy(result = result, run = run.copy(id = 2), pinned = PinnedResult(run, result))
            onNodeWithText("East").assertIsDisplayed()
            onNodeWithText("Pinned #1").performClick()
            model.value = model.value.copy(showPinned = true)
            onNodeWithText("East").assertDoesNotExist()
            onNodeWithTag("panel").saveUiArtifacts("database-pinned")
        }

    @Test
    fun `compact panel lets the user stop a query and shows the original target`() =
        runComposeUiTest {
            val model = mutableStateOf(initial.copy(operation = DatabaseOperation.EXECUTING))
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(model.value, { intents.add(it) }, Modifier.size(400.dp, 230.dp))
                }
            }
            onNodeWithText("Executing query… · Warehouse").assertIsDisplayed()
            onNodeWithText("Stop").assertIsDisplayed().performClick()
            assertEquals(listOf<DatabaseIntent>(DatabaseIntent.CancelOperation), intents)
            model.value = initial.copy(queryStopped = true)
            onNodeWithText("Stop requested · Warehouse").assertIsDisplayed()
            onNodeWithText("Clear").assertIsDisplayed().performClick()
            assertEquals(DatabaseIntent.ClearResult, intents.last())
        }
}
