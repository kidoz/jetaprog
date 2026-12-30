package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DatabaseAccessibilityUiTest {
    private val stage = DatabaseConnectionProfile.create().copy(name = "Orders staging", database = "sales")
    private val prod = DatabaseConnectionProfile.create().copy(name = "Orders", database = "sales", production = true)
    private val initial =
        DatabaseState(
            profiles = listOf(stage, prod),
            selectedProfileId = stage.id,
            isLoadingProfiles = false,
        )

    @Test
    fun focusedHeaderSortsLoadedRowsAndKeepsFocus() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val data =
                    DatabaseQueryResult(
                        listOf(DatabaseResultColumn("id", "int4"), DatabaseResultColumn("region", "text")),
                        listOf(listOf("41", "West"), listOf("2", "North"), listOf(null, "East")),
                        null,
                        2,
                        false,
                        emptyList(),
                    )
                val state =
                    initial.copy(
                        query = "SELECT id, region FROM orders;",
                        result = data,
                        queryContext = QueryContext(stage.id, stage.name, 100, false),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseQueryResultsPanel(
                            state,
                            { error("Local sort sent $it") },
                            Modifier.requiredSize(560.dp, 350.dp).testTag("results"),
                        )
                    }
                }
                val grid = onNodeWithContentDescription("Query results")
                val shape = grid.fetchSemanticsNode().config[SemanticsProperties.CollectionInfo]
                assertEquals(3, shape.rowCount)
                assertEquals(2, shape.columnCount)
                grid.requestFocus().performKeyInput { pressKey(Key.Tab) }
                onNodeWithText("id").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                onNodeWithText("id").assertIsFocused().assert(hasStateDescription("Ascending, loaded rows only"))
                assertTrue(onNodeWithText("North").getBoundsInRoot().top < onNodeWithText("West").getBoundsInRoot().top)
                onNodeWithTag("results").saveUiArtifacts("database-sort-$dark")
                onNodeWithText("id").performKeyInput { pressKey(Key.Enter) }
                onNodeWithText("id").assertIsFocused().assert(hasStateDescription("Descending, loaded rows only"))
                assertTrue(onNodeWithText("North").getBoundsInRoot().top < onNodeWithText("East").getBoundsInRoot().top)
                onNodeWithText("id").performKeyInput { pressKey(Key.Enter) }
                onNodeWithText("id")
                    .assertIsFocused()
                    .assert(hasStateDescription("Unsorted, loaded rows only"))
                    .performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
                grid.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                onNodeWithContentDescription("Close cell inspector").assertIsDisplayed()
            }
        }
    }

    @Test
    fun cellNavigationDistinguishesDatabaseNullLiteralNullAndEmptyText() =
        runComposeUiTest {
            val result =
                DatabaseQueryResult(
                    listOf(DatabaseResultColumn("notes", "text")),
                    listOf(listOf(null), listOf("NULL"), listOf("")),
                    null,
                    2,
                    false,
                    emptyList(),
                )
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(initial.copy(result = result), {}, Modifier.requiredSize(560.dp, 420.dp))
                }
            }
            val grid = onNodeWithContentDescription("Query results")
            grid.requestFocus().performKeyInput { pressKey(Key.Enter) }
            grid.assert(hasStateDescription("Row 1, notes, text, SQL NULL"))
            grid.performKeyInput { pressKey(Key.DirectionDown) }
            grid.assert(hasStateDescription("Row 2, notes, text, Text NULL"))
            grid.performKeyInput { pressKey(Key.DirectionDown) }
            grid.assert(hasStateDescription("Row 3, notes, text, Empty string"))
            val cell =
                onNode(hasStateDescription("Empty string"))
                    .fetchSemanticsNode()
                    .config[SemanticsProperties.CollectionItemInfo]
            assertEquals(2, cell.rowIndex)
            assertEquals(0, cell.columnIndex)
        }

    @Test
    fun wideGridKeepsTheLastHeaderDuringBackgroundSortAtLargeText() =
        runComposeUiTest {
            val name = "reconciliation_amount_cents"
            val columns = List(12) { DatabaseResultColumn(if (it == 11) name else "field_$it", "int4") }
            val rows = List(5000) { i -> List(12) { if (it == 11) (5000 - i).toString() else "v$it" } }
            val data = DatabaseQueryResult(columns, rows, null, 2, false, emptyList())
            val state =
                initial.copy(
                    result = data,
                    query = "SELECT * FROM orders;",
                    queryContext = QueryContext(stage.id, stage.name, 5000, false),
                )
            setContent {
                JetaProgTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                        DatabaseQueryResultsPanel(
                            state,
                            { error("Unexpected $it") },
                            Modifier.requiredSize(640.dp, 500.dp).testTag("wide"),
                        )
                    }
                }
            }
            val grid = onNodeWithContentDescription("Query results")
            grid.requestFocus().performKeyInput { pressKey(Key.MoveEnd) }
            val header = onNodeWithText(name)
            header.assertIsDisplayed().requestFocus().performKeyInput { pressKey(Key.Enter) }
            waitUntil(timeoutMillis = 5000) {
                grid.fetchSemanticsNode().config[SemanticsProperties.CollectionInfo].rowCount == 500
            }
            onNodeWithText(name)
                .assertIsFocused()
                .assertIsDisplayed()
                .assert(hasStateDescription("Ascending, loaded rows only"))
            onNodeWithTag("wide").saveUiArtifacts("database-sort-large")
        }

    @Test
    fun connectionFocusIsIndependentOfSelectionAndExposesEdit() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val state = mutableStateOf(initial)
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        DatabaseToolWindow(state.value, {
                            if (it is DatabaseIntent.SelectProfile) {
                                state.value =
                                    state.value.copy(selectedProfileId = it.profileId)
                            }
                        }, {}, Modifier.requiredSize(280.dp, 440.dp).testTag("tree"))
                    }
                }
                val next = onNodeWithText("PROD · Orders")
                next.requestFocus().assertIsFocused()
                onNodeWithTag("tree").saveUiArtifacts("database-connections-$dark")
                onNodeWithText("Orders staging").assertIsSelected()
                next.assertIsNotSelected().assert(hasStateDescription("PostgreSQL, Writes enabled"))
                onNodeWithContentDescription("Edit Orders").assertIsDisplayed()
                next.performKeyInput { pressKey(Key.Enter) }
                next.assertIsSelected()
                onNodeWithText("Orders staging").assertIsNotSelected()
                next.performKeyInput { pressKey(Key.Tab) }
                onNodeWithContentDescription("Edit Orders").assertIsFocused()
                next.requestFocus()
                state.value = state.value.copy(operation = DatabaseOperation.TESTING)
                onNodeWithContentDescription("Edit Orders").assertIsNotEnabled()
            }
        }
    }
}
