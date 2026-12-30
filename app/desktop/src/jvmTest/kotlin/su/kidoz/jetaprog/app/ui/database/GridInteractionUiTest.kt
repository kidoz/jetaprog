package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.FailedGridBatch
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.database.moveEdit
import su.kidoz.jetaprog.app.database.stage
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class GridInteractionUiTest {
    private val context = QueryContext("test", "Orders staging", 500, false)
    private val run = SqlRun(1, context, SqlChoice("SELECT * FROM orders"), "localhost · sales", outcome = "Done")
    private val columns =
        listOf("id", "region", "product", "units", "status", "ctid", "xmin")
            .map { DatabaseResultColumn(it, if (it == "id" || it == "units") "int4" else "text") }
    private val data =
        DatabaseQueryResult(
            columns,
            List(12) { i ->
                listOf(
                    (i + 1).toString(),
                    listOf("West", "South", "East")[i % 3],
                    listOf("Notebook", "Pencils", "Paper")[i % 3],
                    (i + 5).toString(),
                    "Open",
                    "(0,$i)",
                    "1",
                )
            },
            null,
            18L,
            false,
            emptyList(),
        )
    private val initial =
        DatabaseState(
            run = run.copy(table = "sales.orders", transaction = "tx"),
            queryContext = context,
            transaction = SqlTransaction("tx", "doc", context.profileId),
            result = data,
        )

    @Test
    fun columnsFilterByTypeAndDensityPreservesHiddenFields() =
        runComposeUiTest {
            val layout = mutableStateOf(GridLayout(columns.indices.toList(), hidden = setOf(0)))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    GridColumnsDialog(data, layout.value, { layout.value = it }, {}, {})
                }
            }
            val search = onNodeWithContentDescription("Find result columns")
            search.performTextReplacement("INT4")
            onNodeWithText("region").assertDoesNotExist()
            onNodeWithText("units").assertIsDisplayed()
            onNodeWithText("Workspace density").performClick()
            onNodeWithText("Roomy").performClick()
            assertEquals(true, layout.value.roomy)
            assertEquals(setOf(0), layout.value.hidden)
            onNodeWithText("Columns · 6 of 7 shown").onParent().saveUiArtifacts("database-columns-light")
            onNodeWithText("Show all").performClick()
            assertEquals(emptySet(), layout.value.hidden)
            search.performTextReplacement("missing")
            onNodeWithText("No matching columns").assertIsDisplayed()
            onNodeWithText("Reset").performClick()
            assertNull(layout.value.roomy)
        }

    @Test
    fun inlineNullIsDistinctFromEmptyText() =
        runComposeUiTest {
            val stages = mutableListOf<SqlIntent.Stage>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseQueryResultsPanel(
                        initial,
                        { stages.add(it as SqlIntent.Stage) },
                        Modifier.requiredSize(880.dp, 390.dp),
                        focusResults = true,
                    )
                }
            }
            val grid = onNodeWithContentDescription("Query results")
            grid.performKeyInput { pressKey(Key.DirectionRight) }
            for (label in listOf("Stage NULL", "Stage empty string")) {
                grid.performKeyInput { pressKey(Key.Enter) }
                onNodeWithContentDescription("Stage a special value").performClick()
                onNodeWithText(label).performClick()
            }
            assertEquals(mapOf<Int, String?>(1 to null), stages.first().draft.updates[0])
            assertEquals(mapOf<Int, String?>(1 to ""), stages.last().draft.updates[0])
        }

    @Test
    fun keyboardRangePasteUndoAndInlineEditing() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val model = mutableStateOf(initial)
                val width = mutableStateOf(880)
                val copied = mutableStateOf("")
                val board =
                    object : Clipboard {
                        @Deprecated("Use awtClipboard")
                        override val nativeClipboard: Any = java.awt.datatransfer.Clipboard("fixture")

                        override suspend fun getClipEntry(): ClipEntry = ClipEntry(StringSelection("A\tBlue\nB\tGreen"))

                        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                            val content = checkNotNull(clipEntry?.asAwtTransferable)
                            copied.value = content.getTransferData(DataFlavor.stringFlavor) as String
                        }
                    }
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        CompositionLocalProvider(LocalClipboard provides board) {
                            DatabaseQueryResultsPanel(model.value, { action ->
                                val tx = checkNotNull(model.value.transaction)
                                val next =
                                    when (action) {
                                        is SqlIntent.Stage -> tx.stage(action.draft)
                                        is SqlIntent.MoveEdit -> tx.moveEdit(action.runId, action.forward)
                                        else -> error("Unexpected action")
                                    }
                                model.value = model.value.copy(transaction = next)
                            }, Modifier.requiredSize(width.value.dp, 390.dp).testTag("view"), focusResults = true)
                        }
                    }
                }
                val grid = onNodeWithContentDescription("Query results")
                grid.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
                grid.performKeyInput { pressKey(Key.Enter) }
                val input = onNodeWithContentDescription("Edit region in place")
                input.assertIsFocused().performTextReplacement("North")
                onNodeWithText("Stage edit").assertIsDisplayed()
                onNodeWithTag("view").saveUiArtifacts("database-inline-$dark")
                input.performKeyInput { pressKey(Key.Escape) }
                assertNull(model.value.transaction?.changes)
                grid.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
                input.performTextReplacement("North")
                input.performKeyInput { pressKey(Key.Enter) }
                onNodeWithText("Review changes…").assertIsDisplayed()
                assertEquals(
                    "North",
                    model.value.transaction
                        ?.changes
                        ?.updates
                        ?.get(0)
                        ?.get(1),
                )
                grid.assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) } }
                grid.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionDown) } }
                onNodeWithText("2 rows × 2 columns").assertIsDisplayed()
                onNodeWithContentDescription("Copy selected cells").performClick()
                waitUntil(timeoutMillis = 5000) { copied.value.isNotEmpty() }
                assertEquals("North\tNotebook\nSouth\tPencils", copied.value)
                onNodeWithContentDescription("Paste cells").performClick()
                waitUntil(timeoutMillis = 5000) {
                    model.value.transaction
                        ?.changes
                        ?.size == 2
                }
                val pasted = model.value.transaction?.changes
                assertEquals(mapOf(1 to "B", 2 to "Green"), pasted?.updates?.get(1))
                onNodeWithTag("view").saveUiArtifacts("database-range-$dark")
                onNodeWithContentDescription("Undo edit").performClick()
                assertEquals(
                    "North",
                    model.value.transaction
                        ?.changes
                        ?.updates
                        ?.get(0)
                        ?.get(1),
                )
                onNodeWithContentDescription("Redo edit").performClick()
                width.value = 480
                onNodeWithText("Review changes…").assertIsDisplayed()
                onNodeWithTag("view").saveUiArtifacts("database-range-small-$dark")
                assertEquals(pasted, model.value.transaction?.changes)
            }
        }
    }

    @Test
    fun loadedPagesAndFailureReport() =
        runComposeUiTest {
            val batch =
                FailedGridBatch(
                    "Orders staging · sales.orders",
                    "Change 2 of 2 failed",
                    "Failed · 2. Update original row 3\nid · \"3\"\nregion · \"East\" → \"North\"",
                )
            val wide =
                data.copy(
                    columns = List(12) { DatabaseResultColumn("col$it", "text") },
                    rows = List(5000) { r -> List(12) { c -> "value-$r-$c" } },
                )
            val model = mutableStateOf(initial.copy(run = run, transaction = null, result = wide, failedBatch = batch))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(model.value, { intent ->
                        assertEquals(SqlIntent.ForgetFailedBatch(batch), intent)
                        model.value = model.value.copy(failedBatch = null)
                    }, Modifier.requiredSize(860.dp, 410.dp).testTag("pages"))
                }
            }
            onNodeWithText("Next").performClick()
            onNodeWithText("Rows 501–1000 of 5000").assertIsDisplayed()
            onNodeWithText("value-500-0").assertIsDisplayed()
            onNodeWithText("value-500-0").performClick()
            onNodeWithText("Record").performClick()
            onNodeWithText("Record 501 · 12 fields").assertIsDisplayed()
            onNodeWithText("Close").performClick()
            onNodeWithContentDescription("Close cell inspector").performClick()
            onNodeWithTag("pages").saveUiArtifacts("database-pages")
            onNodeWithText("Failed edits…").performClick()
            onNodeWithText("Change 2 of 2 failed", substring = true).onParent().saveUiArtifacts("database-failed")
            onNodeWithText("Forget report").performClick()
            assertNull(model.value.failedBatch)
            onNodeWithContentDescription("Filter loaded rows").performTextReplacement("value-3999-")
            waitUntil(
                timeoutMillis = 5000,
            ) { runCatching { onNodeWithText("value-3999-0").fetchSemanticsNode() }.isSuccess }
            onNodeWithText("Next").assertDoesNotExist()
        }
}
