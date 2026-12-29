package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.ExportRequest
import su.kidoz.jetaprog.app.database.FilterTerm
import su.kidoz.jetaprog.app.database.ImportRequest
import su.kidoz.jetaprog.app.database.PreviewOrigin
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SourceFilter
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.TransferKind
import su.kidoz.jetaprog.app.database.TransferOptions
import su.kidoz.jetaprog.app.database.TransferRecord
import su.kidoz.jetaprog.app.database.transferScope
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DataTransferUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Orders Europe", production = true)
    private val ctx = QueryContext(profile.id, profile.name, 100, false, production = true)
    private val run =
        SqlRun(
            3,
            ctx,
            SqlChoice("SELECT * FROM sales.orders"),
            "orders.example.test · sales",
            outcome = "Done",
            previewLimit = 100,
            objectName = "orders",
            sourceFiltered = true,
            origin = PreviewOrigin(profile, null, "sales", "orders"),
        )
    private val table =
        DatabaseTable(
            "orders",
            "TABLE",
            listOf(
                DatabaseColumn("id", "int4", false, 1),
                DatabaseColumn("region", "text", true, 2),
            ),
        )
    private val data =
        DatabaseQueryResult(
            listOf(DatabaseResultColumn("id", "int4"), DatabaseResultColumn("region", "text")),
            listOf(listOf("18", "North"), listOf("24", "North")),
            null,
            18,
            false,
            emptyList(),
        )
    private val model =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            run = run,
            queryContext = ctx,
            result = data,
            schemasByProfileId = mapOf(profile.id to listOf(DatabaseSchema(null, "sales", listOf(table)))),
            activeFilter = SourceFilter(listOf(FilterTerm("region", value = "North")), sort = "id"),
            isLoadingProfiles = false,
        )

    @Test
    fun fullAndVisibleScopesStaySeparateInTheGrid() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(model, {}, Modifier.size(920.dp, 350.dp))
                }
            }
            onNodeWithContentDescription("Grid actions").performClick()
            onNodeWithText("Export visible data…").assertIsDisplayed()
            onNodeWithText("Export all matching rows…").performClick()
            onNodeWithText("Export all matching rows").assertIsDisplayed()
            onNodeWithText("I reviewed the target and the full export scope").assertIsDisplayed()
            onNodeWithText("Close").performClick()
            onNodeWithContentDescription("Grid actions").performClick()
            onNodeWithText("Export visible data…").performClick()
            onNodeWithText("Export 2 visible rows").assertIsDisplayed()
            onNodeWithText("I reviewed the production target").assertIsDisplayed()
            onNodeWithText("Export…").assertIsNotEnabled()
        }

    @Test
    fun fullExportReviewAndCsvOptions() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    GridTransferDialog(
                        model,
                        run,
                        data,
                        data,
                        TransferKind.MATCHING,
                        TransferOptions("csv"),
                        { actions.add(it) },
                        {},
                        { File("review.csv") },
                    )
                }
            }
            onNodeWithText("Export…").assertIsNotEnabled()
            onNodeWithText("Comma").performClick()
            onNodeWithText("Semicolon").performClick()
            onNodeWithText("Blank as text").performClick()
            onNodeWithText("NULL").performClick()
            onNodeWithText("I reviewed the target and the full export scope").performClick()
            onNodeWithText("Export all matching rows").onParent().saveUiArtifacts("database-transfer-review")
            onNodeWithText("Export…").performClick()
            val request = assertIs<ExportRequest>(actions.single())
            assertTrue(request.confirmed && request.matching)
            assertEquals(';', request.options.separator)
            assertEquals("NULL", request.options.nullText)
        }

    @Test
    fun invalidInputAndLargeImportReview() =
        runComposeUiTest {
            val dir = Files.createTempDirectory("import").toFile()
            val file = dir.resolve("orders.csv")
            val actions = mutableListOf<DatabaseIntent>()
            try {
                file.writeText("id,region\n1,East\nwrong,West")
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        GridTransferDialog(
                            model,
                            run,
                            data,
                            data,
                            TransferKind.IMPORT,
                            TransferOptions("csv"),
                            { actions.add(it) },
                            {},
                            { file },
                        )
                    }
                }
                onNodeWithText("Choose file…").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Row 2 · id · expected an integer.").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Stage inserts").assertIsNotEnabled()
                onNodeWithText("Import as new rows").onParent().saveUiArtifacts("database-transfer-invalid")
                file.writeText("id,region\n" + (1..501).joinToString("\n") { "$it,West" })
                onNodeWithText("Choose file…").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Apply inserts").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Apply inserts").assertIsNotEnabled()
                onNodeWithText("I reviewed the target and 501 inserts. Commit separately.").performClick()
                onNodeWithText("Import as new rows").onParent().saveUiArtifacts("database-transfer-batch")
                onNodeWithText("Apply inserts").performClick()
                assertEquals(501, assertIs<ImportRequest>(actions.single()).rows.size)
            } finally {
                dir.deleteRecursively()
            }
        }

    @Test
    fun progressAndHistoryReopenSettingsWithoutReplaying() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            val item =
                TransferRecord(
                    run.transferScope(),
                    TransferKind.MATCHING,
                    TransferOptions("csv", separator = ';'),
                    profile.name,
                    count = 31232,
                )
            val state = mutableStateOf(model.copy(transfers = listOf(item), operation = DatabaseOperation.EXPORTING))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseQueryResultsPanel(
                        state.value,
                        { actions.add(it) },
                        Modifier.size(920.dp, 350.dp).testTag("view"),
                    )
                }
            }
            onNodeWithText("Exporting… · 31232", substring = true).assertIsDisplayed()
            onNodeWithTag("view").saveUiArtifacts("database-transfer-progress")
            onNodeWithText("Cancel transfer").performClick()
            assertEquals(DatabaseIntent.CancelOperation, actions.removeFirst())
            state.value = model.copy(transfers = listOf(item.copy(outcome = "Cancelled")))
            onNodeWithContentDescription("Grid actions").performClick()
            onNodeWithText("Transfer history…").performClick()
            onNodeWithText("Transfer history").onParent().saveUiArtifacts("database-transfer-history")
            onNodeWithText("Reuse settings").performClick()
            onNodeWithText("Semicolon").assertIsDisplayed()
            onNodeWithText("Export…").assertIsNotEnabled()
            assertTrue(actions.isEmpty())
        }
}
