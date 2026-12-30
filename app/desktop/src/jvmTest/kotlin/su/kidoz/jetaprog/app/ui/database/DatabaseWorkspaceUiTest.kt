package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SchemaLoad
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlSource
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Layout regressions using the same long profile across execution states. */
@OptIn(ExperimentalTestApi::class)
internal class DatabaseWorkspaceUiTest {
    private val profile =
        DatabaseConnectionProfile.create().copy(
            name = "Orders Europe · staging",
            database = "sales",
            defaultSchema = "billing",
            host = "staging.example.test",
        )
    private val source = SqlSource("doc", 1, 0, 8, "monthly_reconciliation.sql")
    private val choice = SqlChoice("SELECT order_id, status FROM billing.orders;", source)
    private val context = QueryContext(profile.id, profile.name, 500, false)
    private val run = SqlRun(1, context, choice, "staging.example.test:5432/sales · billing", outcome = "Done")
    private val initial =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            isLoadingProfiles = false,
            documentProfileBindings = mapOf("doc" to profile.id),
        )

    @Test
    fun destinationSurvivesSelectionAndStop() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val tx = SqlTransaction("id", "doc", profile.id, source.name, gridUpdates = 1)
                val width = mutableStateOf(480)
                val stage = mutableStateOf("idle")
                val scale = mutableStateOf(1f)
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        val ready = initial.copy(transaction = tx)
                        val state =
                            if (stage.value == "busy") {
                                ready
                                    .copy(
                                        operation = DatabaseOperation.EXECUTING,
                                        run = run.copy(outcome = "Running", transaction = tx.token),
                                        queryContext = context,
                                    )
                            } else {
                                ready
                            }
                        val density = Density(LocalDensity.current.density, scale.value)
                        CompositionLocalProvider(LocalDensity provides density) {
                            Column(Modifier.requiredSize(width.value.dp, 190.dp).testTag("editor")) {
                                DatabaseConsoleBar(
                                    state,
                                    profile,
                                    stage.value != "idle",
                                    {},
                                    {},
                                    {},
                                    {},
                                    {},
                                    {},
                                    {},
                                    documentUri = "doc",
                                )
                                SqlContextBar(
                                    state,
                                    "doc",
                                    profile,
                                    SqlScope(listOf(choice), false),
                                    {},
                                    selection = stage.value != "idle",
                                ) {}
                            }
                        }
                    }
                }
                val widths = listOf(480, 599, 600, 640, 699, 700, 960)
                for (factor in listOf(1f, 1.3f)) {
                    scale.value = factor
                    for (size in widths) {
                        width.value = size
                        var start = 0.dp
                        for (name in listOf("idle", "selection", "busy")) {
                            stage.value = name
                            waitForIdle()
                            val bounds = onNodeWithText("[PG] ${profile.name}").getBoundsInRoot()
                            assertTrue(bounds.right - bounds.left >= 200.dp, "Picker at $size during $name: $bounds")
                            val text = if (name == "busy") "Stop" else "Run"
                            val action = onNodeWithText(text).assertIsDisplayed().getBoundsInRoot()
                            if (name == "idle") start = action.left
                            assertEquals(start, action.left)
                            onNodeWithText("sales · billing", substring = true).assertIsDisplayed()
                            if (name == "busy") {
                                val suffix = if (factor > 1f) "-large" else ""
                                onNodeWithTag("editor").saveUiArtifacts("database-busy-$size-$dark$suffix")
                            }
                        }
                    }
                }
                onNodeWithContentDescription("Console actions").performClick()
                onNodeWithText("Target details").performClick()
                onNodeWithText(run.target).assertIsDisplayed()
            }
        }
    }

    @Test
    fun resumingInputRestoresTextAndSelection() =
        runComposeUiTest {
            val state = mutableStateOf(initial)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(
                        state.value,
                        { intent ->
                            if (intent is DatabaseIntent.UpdateQuery) {
                                state.value =
                                    state.value.copy(
                                        query = intent.query,
                                        panelSelection = intent.selection,
                                        panelEdited = true,
                                    )
                            }
                        },
                        Modifier.requiredSize(640.dp, 320.dp),
                    )
                }
            }
            val field = onNodeWithContentDescription("SQL statement")
            field.performClick()
            field.performTextReplacement("SELECT 'draft'")
            field.performTextInputSelection(TextRange(8, 13))
            waitForIdle()
            assertEquals(TextRange(8, 13), state.value.panelSelection)
            state.value = state.value.copy(run = run, queryContext = context)
            onNodeWithText("Resume draft").performClick()
            assertEquals(TextRange(8, 13), state.value.panelSelection, "Selection after resume")
            val config = field.fetchSemanticsNode().config
            assertEquals("SELECT 'draft'", config[SemanticsProperties.EditableText].text)
            assertEquals(TextRange(8, 13), config[SemanticsProperties.TextSelectionRange])
            field.performClick()
            field.performTextInputSelection(TextRange(5))
            onNodeWithText("Hide input").performClick()
            onNodeWithText("Resume draft").performClick()
            assertEquals(TextRange(5), field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange])
        }

    @Test
    fun pinnedSnapshotShowsSourceAndCoverage() =
        runComposeUiTest {
            val result =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("order_id", "bigint"), DatabaseResultColumn("status", "text")),
                    List(500) { listOf((42150 - it).toString(), "Pending") },
                    null,
                    18L,
                    true,
                    emptyList(),
                )
            val state =
                initial.copy(
                    run = run.copy(id = 2),
                    pinned = PinnedResult(run, result),
                    showPinned = true,
                    result = result,
                    queryContext = context,
                )
            val focus = mutableStateOf(false)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(
                        state,
                        {},
                        Modifier.requiredSize(480.dp, 230.dp).testTag("pin"),
                        focusResults = focus.value,
                        onFocusHandled = { focus.value = false },
                    )
                }
            }
            onNodeWithTag("pin").saveUiArtifacts("database-pin-480")
            focus.value = true
            waitForIdle()
            onNodeWithContentDescription("Query results").assertIsFocused()
            assertTrue(!focus.value)
            onNodeWithText("500 loaded · more available").assertIsDisplayed()
            onNodeWithText("View source").performClick()
            onNodeWithText(choice.sql).assertIsDisplayed()
            onNodeWithText("Close").performClick()
            onNodeWithText("42150").performClick()
            onNodeWithText("Record").performClick()
            onNodeWithText("Record 1 · 2 fields").assertIsDisplayed()
        }

    @Test
    fun editingSortedRowsUsesOriginalKeysAndRequiresReview() =
        runComposeUiTest {
            val result =
                DatabaseQueryResult(
                    listOf(
                        DatabaseResultColumn("id", "int4"),
                        DatabaseResultColumn("name", "text"),
                        DatabaseResultColumn("ctid", "tid"),
                        DatabaseResultColumn("xmin", "xid"),
                    ),
                    listOf(listOf("41", "West", "(0,1)", "1"), listOf("2", "East", "(0,2)", "1")),
                    null,
                    18L,
                    false,
                    emptyList(),
                )
            val tx = SqlTransaction("tx", "doc", profile.id)
            val state =
                mutableStateOf(
                    initial.copy(
                        run = run.copy(transaction = tx.token, table = "billing.orders"),
                        result = result,
                        transaction = tx,
                        queryContext = context,
                    ),
                )
            val intents = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(state.value, { intent ->
                        intents.add(intent)
                        if (intent is SqlIntent.Stage) {
                            state.value =
                                state.value.copy(transaction = tx.copy(changes = intent.draft))
                        }
                    }, Modifier.requiredSize(960.dp, 460.dp).testTag("table"))
                }
            }
            onNodeWithText("id").performClick()
            onNodeWithText("id").assertIsDisplayed().assert(hasStateDescription("Ascending, loaded rows only"))
            assertTrue(onNodeWithText("East").getBoundsInRoot().top < onNodeWithText("West").getBoundsInRoot().top)
            onNodeWithText("East").performClick()
            onNodeWithText("Edit…").performClick()
            onNode(hasSetTextAction() and hasText("East")).performTextReplacement("North")
            onNodeWithText("Stage edit").performClick()
            val expected = GridChanges(run.id, updates = mapOf(1 to mapOf(1 to "North")))
            assertEquals(listOf<DatabaseIntent>(SqlIntent.Stage(expected)), intents)
            onNodeWithContentDescription("Close cell inspector").performClick()
            onNodeWithText("North").assertIsDisplayed()
            onNodeWithTag("table").saveUiArtifacts("database-staged")
            onNodeWithText("Review changes…").performClick()
            onNodeWithText("UPDATE ONLY", substring = true).assertIsDisplayed()
            onNodeWithText("Update row 1 · original row 2").assertIsDisplayed()
            onNodeWithText("name · \"East\" → \"North\"").assertIsDisplayed()
            onNodeWithText("Review changes · billing.orders").onParent().saveUiArtifacts("database-batch")
            onNodeWithText("Apply to transaction").performClick()
            assertEquals(SqlIntent.Apply(expected), intents.last())
            onNodeWithContentDescription("Grid actions").performClick()
            onNodeWithText("Columns…").performClick()
            onNodeWithText("Columns · 2 of 2 shown").assertIsDisplayed()
            onNodeWithText("Columns · 2 of 2 shown").onParent().saveUiArtifacts("database-layout")
        }

    @Test
    fun completeJsonOpensAsRawThenExpandsInRecord() =
        runComposeUiTest {
            val value = """{"order":{"id":17}}"""
            val result =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("document", "json")),
                    listOf(listOf(value)),
                    null,
                    8L,
                    false,
                    emptyList(),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(
                        initial.copy(run = run, result = result, queryContext = context),
                        {},
                        Modifier.requiredSize(640.dp, 320.dp),
                    )
                }
            }
            onNodeWithText(value).performClick()
            onNodeWithText("Record").performClick()
            onNodeWithText("Expand JSON").performClick()
            onNodeWithText("\"id\": 17", substring = true).assertIsDisplayed()
            onNodeWithText("Show raw").performClick()
            onNodeWithText("Expand JSON").assertIsDisplayed()
        }

    @Test
    fun cappedKeysOfferAnEditableScanWithoutExecuting() =
        runComposeUiTest {
            val intents = mutableListOf<DatabaseIntent>()
            val redis = DatabaseConnectionProfile.create(DatabaseDialect.REDIS).copy(name = "Orders cache")
            val filter = mutableStateOf("invoice")
            val schema = DatabaseSchema(null, "0", List(500) { DatabaseTable("orders:$it", "KEY", emptyList()) })
            val state =
                initial.copy(
                    profiles = listOf(redis),
                    selectedProfileId = redis.id,
                    schemasByProfileId = mapOf(redis.id to listOf(schema)),
                    loads = mapOf(redis.id to SchemaLoad("12:41:04", limited = true)),
                    schemaFilter = "invoice",
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseToolWindow(
                        state.copy(schemaFilter = filter.value),
                        { intents.add(it) },
                        {},
                        Modifier.requiredSize(280.dp, 520.dp).testTag("tree"),
                    )
                }
            }
            onNodeWithTag("tree").saveUiArtifacts("database-tree-280")
            onNodeWithText("No match in 500 loaded keys.").assertIsDisplayed()
            onNodeWithText("Prepare SCAN").performClick()
            assertEquals(
                listOf<DatabaseIntent>(DatabaseIntent.OpenSqlConsole(redis.id, """SCAN 0 MATCH "*invoice*""" + '"')),
                intents,
            )
            assertEquals("""SCAN 0 MATCH "*a\\*b*""" + '"', redisScanDraft("a*b"))
            filter.value = ":333"
            onNodeWithText("orders:333").performClick()
            onNodeWithContentDescription("Preview orders:333").assertIsDisplayed()
            assertTrue(intents.last() is DatabaseIntent.PreviewTable)
            onNodeWithText("orders:333").requestFocus()
            onNodeWithContentDescription("Actions for orders:333").performClick()
            onNodeWithText("Prepare TTL").performClick()
            assertEquals(DatabaseIntent.OpenSqlConsole(redis.id, "TTL \"orders:333\""), intents.last())
            assertEquals(3, intents.size)
        }
}
