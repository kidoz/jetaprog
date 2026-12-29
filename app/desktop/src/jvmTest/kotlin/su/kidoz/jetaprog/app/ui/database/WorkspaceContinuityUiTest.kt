package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseLayout
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SchemaLoad
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlReview
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlSource
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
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

/** Layout regressions using the same long profile across execution states. */
@OptIn(ExperimentalTestApi::class)
internal class WorkspaceContinuityUiTest {
    private val profile =
        DatabaseConnectionProfile.create().copy(
            name = "Orders Europe · billing",
            database = "sales",
            defaultSchema = "billing",
            host = "orders.example.test",
        )
    private val source = SqlSource("doc", 1, 0, 8, "monthly_reconciliation.sql")
    private val choice = SqlChoice("SELECT order_id, status FROM billing.orders;", source)
    private val context = QueryContext(profile.id, profile.name, 500, false)
    private val run = SqlRun(1, context, choice, "orders.example.test:5432/sales · billing", outcome = "Done")
    private val initial =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            isLoadingProfiles = false,
            documentProfileBindings = mapOf("doc" to profile.id),
        )

    private val columns = listOf(DatabaseResultColumn("id", "int8"), DatabaseResultColumn("region", "text"))
    private val data =
        DatabaseQueryResult(
            columns,
            listOf(listOf("101", "East"), listOf("102", "West")),
            null,
            18L,
            false,
            emptyList(),
        )
    private val ready =
        initial.copy(
            run = run,
            queryContext = context,
            result = data,
            history = listOf(run.copy(elapsedMillis = 18)),
        )
    private val modifier = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft

    @Test
    fun resultTabsNavigateAndSurviveToolWindowRemount() =
        runComposeUiTest {
            val visible = mutableStateOf(true)
            val memory = DatabaseWorkspace()
            val focus = mutableStateOf(true)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalDatabaseWorkspace provides memory) {
                        if (visible.value) {
                            DatabaseQueryResultsPanel(
                                ready,
                                {},
                                Modifier.requiredSize(960.dp, 360.dp).testTag("view"),
                                focusResults = focus.value,
                                onFocusHandled = { focus.value = false },
                            )
                        }
                    }
                }
            }
            val grid = onNodeWithContentDescription("Query results")
            grid.assertIsFocused().performKeyInput { withKeyDown(modifier) { pressKey(Key.F) } }
            val input = onNodeWithContentDescription("Filter loaded rows")
            input.assertIsFocused().performTextReplacement("No possible match")
            onNodeWithText("No loaded rows match").assertIsDisplayed()
            input.performKeyInput { pressKey(Key.Escape) }
            grid.assertIsFocused().performKeyInput { withKeyDown(modifier) { pressKey(Key.F) } }
            input.assertIsFocused().performTextReplacement("East")
            onNodeWithText("West").assertDoesNotExist()
            input.performKeyInput { pressKey(Key.Escape) }
            grid.assertIsFocused()
            onNodeWithText("Results").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithText("Output").assertIsSelected()
            onNodeWithText(choice.sql).assertIsDisplayed()
            onNodeWithText("Output").performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithText("History").assertIsSelected()
            onNodeWithText("Session history").assertIsDisplayed()
            onNodeWithTag("view").saveUiArtifacts("database-workspace-history")
            visible.value = false
            waitForIdle()
            visible.value = true
            onNodeWithText("History").assertIsSelected()
            onNodeWithText("Results").performClick()
            input.assertTextContains("East")
            onNodeWithText("West").assertDoesNotExist()
            onNodeWithText("101").assertIsDisplayed()
        }

    @Test
    fun filtersAndSelectedViewsAreIndependentForPins() =
        runComposeUiTest {
            val state = mutableStateOf(ready.copy(run = run.copy(id = 2), pinned = PinnedResult(run, data)))
            val memory = DatabaseWorkspace()
            val dispatch: (DatabaseIntent) -> Unit = { intent ->
                val pinned =
                    when (intent) {
                        is SqlIntent.SelectPin -> intent.id == run.id
                        is SqlIntent.ShowPinned -> intent.show
                        else -> error("Unexpected action $intent")
                    }
                state.value = state.value.copy(showPinned = pinned)
            }
            setContent {
                JetaProgTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalDatabaseWorkspace provides memory) {
                        DatabaseQueryResultsPanel(state.value, dispatch, Modifier.requiredSize(960.dp, 360.dp))
                    }
                }
            }
            val filter = onNodeWithContentDescription("Filter loaded rows")
            filter.performTextReplacement("East")
            onNodeWithText("Pinned #1").performClick()
            onNodeWithText("102").assertIsDisplayed()
            filter.performTextReplacement("West")
            onNodeWithText("Output").performClick()
            onNodeWithText("Run #2").performClick()
            filter.assertTextContains("East")
            onNodeWithText("102").assertDoesNotExist()
            onNodeWithText("Pinned #1").performClick()
            onNodeWithText("Output").assertIsSelected()
            onNodeWithText("Results").performClick()
            filter.assertTextContains("West")
            onNodeWithText("101").assertDoesNotExist()
        }

    @Test
    fun saveLayoutCapturesUpdatedSearchAndCurrentView() =
        runComposeUiTest {
            val layout = DatabaseLayout(startView = "TABLES", startFilter = "orders")
            val model = initial.copy(layouts = mapOf(profile.id to layout), schemaFilter = "invoices")
            val memory = DatabaseWorkspace()
            val navigation = memory.explorer(profile, layout)
            assertEquals(ExplorerView.TABLES, navigation.view)
            navigation.change(ExplorerView.VIEWS)
            val effects = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseLayoutDialog(model, { effects.add(it) }, memory) {}
                }
            }
            onNodeWithText("Views only · invoices").assertIsDisplayed()
            onNodeWithText("Save layout").performClick()
            val saved = effects.single() as SqlIntent.SetLayout
            assertEquals(profile.id, saved.profileId)
            assertEquals(layout.copy(startView = "VIEWS", startFilter = "invoices"), saved.layout)
        }

    @Test
    fun productionManualChangesAndLatestGridAreDistinct() =
        runComposeUiTest {
            val memory = DatabaseWorkspace()
            val tx =
                SqlTransaction(
                    "owner",
                    "doc",
                    profile.id,
                    source.name,
                    gridUpdates = 2,
                    statements = 1,
                    activity = listOf("SELECT * FROM billing.orders", "UPDATE billing.orders SET region = :region"),
                    changes = GridChanges(1, updates = mapOf(0 to mapOf(1 to "South"))),
                )
            val active =
                run.copy(
                    transaction = tx.token,
                    table = "billing.orders",
                    context = context.copy(production = true),
                )
            val rows =
                data.copy(
                    columns =
                        columns +
                            listOf(
                                DatabaseResultColumn("ctid", "tid"),
                                DatabaseResultColumn("xmin", "xid"),
                            ),
                    rows = data.rows.mapIndexed { i, row -> row + listOf("(0,$i)", "9") },
                )
            val model =
                ready.copy(
                    profiles = listOf(profile.copy(production = true)),
                    run = active,
                    transaction = tx,
                    result = rows,
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalDatabaseWorkspace provides memory) {
                        DatabaseQueryResultsPanel(model, {}, Modifier.requiredSize(960.dp, 380.dp).testTag("view"))
                    }
                }
            }
            onNodeWithText("PROD").assertIsDisplayed()
            onNodeWithText("1 local · 2 uncommitted").assertIsDisplayed()
            onNodeWithTag("view").saveUiArtifacts("database-workspace-production")
            onNodeWithText("Changes").performClick()
            onNodeWithText("Local edits · ", substring = true).assertIsDisplayed()
            onNodeWithTag("view").saveUiArtifacts("database-workspace-changes")
            onNodeWithText("Review in grid").performClick()
            onNodeWithText("South").assertIsDisplayed()
            onNodeWithText("Review changes…").assertIsDisplayed()
        }

    @Test
    fun compactOutputAndInlinePlanReturnToResults() =
        runComposeUiTest {
            val plan = run.copy(context = context.copy(explain = true))
            val result =
                data.copy(
                    columns = listOf(DatabaseResultColumn("QUERY PLAN", "text")),
                    rows =
                        listOf(
                            listOf("Sort  (cost=1.00..42.00 rows=18 width=64)"),
                            listOf("  -> Seq Scan on orders  (cost=0.00..18.00 rows=18 width=64)"),
                        ),
                )
            val model = ready.copy(run = plan, result = result, queryContext = plan.context)
            val width = mutableStateOf(480)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(model, {}, Modifier.requiredSize(width.value.dp, 360.dp).testTag("view"))
                }
            }
            onNodeWithContentDescription("Result actions").performClick()
            onNodeWithText("Output").performClick()
            onNodeWithText(choice.sql).assertIsDisplayed()
            onNodeWithTag("view").saveUiArtifacts("database-workspace-compact")
            onNodeWithText("Results").performClick()
            width.value = 1000
            onNodeWithText("Plan").performClick()
            onNodeWithContentDescription("Search plan").assertIsDisplayed()
            onNodeWithTag("view").saveUiArtifacts("database-workspace-plan")
            onNodeWithText("Results").performClick()
            onNodeWithText("QUERY PLAN").assertIsDisplayed()
        }

    @Test
    fun productionReviewShowsTargetAndCancelDoesNotExecute() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val review = SqlReview(profile.copy(production = true), listOf(choice), false, null)
            setContent { JetaProgTheme(darkTheme = true) { SqlReviewDialog(review, { actions.add(it) }) } }
            onNodeWithText("PRODUCTION", substring = true).assertIsDisplayed()
            onNodeWithText(run.target).assertIsDisplayed()
            onNodeWithText(
                "Review statement",
                substring = true,
            ).onParent().saveUiArtifacts("database-production-review")
            onNodeWithText("Cancel").performClick()
            assertEquals(listOf<DatabaseIntent>(SqlIntent.CancelReview), actions)
        }

    @Test
    fun sqlDiagnosticsUseAbsoluteOffsetsAndSkipStaleMetadata() =
        runComposeUiTest {
            val table = DatabaseTable("orders", "TABLE", listOf(DatabaseColumn("region", "text", false, 1)))
            val sql = SqlChoice("SELECT o.missing FROM orders o", source.copy(offset = 12))
            val scope = SqlScope(listOf(sql), false)
            val stale = mutableStateOf(false)
            val schema = DatabaseSchema(null, "billing", listOf(table))
            val ranges = mutableStateOf(emptyList<IntRange>())
            setContent {
                JetaProgTheme(darkTheme = false) {
                    val model =
                        initial.copy(
                            schemasByProfileId = mapOf(profile.id to listOf(schema)),
                            loads = mapOf(profile.id to SchemaLoad("12:00", false, stale.value)),
                        )
                    val markers = sqlWarningRanges(model, profile, scope)
                    SideEffect { ranges.value = markers }
                    Column(Modifier.requiredSize(960.dp, 130.dp).testTag("diagnostics")) {
                        SqlContextBar(model, "doc", profile, scope, {}, warningCount = markers.size) {}
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { ranges.value.isNotEmpty() }
            assertEquals(listOf(19..27), ranges.value)
            onNodeWithText("1 SQL warning").performClick()
            onNodeWithText("o.missing is absent", substring = true).assertIsDisplayed()
            onNodeWithText("Close").performClick()
            stale.value = true
            waitForIdle()
            assertTrue(ranges.value.isEmpty())
            onNodeWithText("1 SQL warning").assertDoesNotExist()
        }
}
