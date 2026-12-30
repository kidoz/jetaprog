package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.MigrationBoard
import su.kidoz.jetaprog.app.database.MigrationCatalog
import su.kidoz.jetaprog.app.database.MigrationEvent
import su.kidoz.jetaprog.app.database.MigrationIntent
import su.kidoz.jetaprog.app.database.MigrationInventory
import su.kidoz.jetaprog.app.database.MigrationScript
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseSchema
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class MigrationLifecycleUiTest {
    private val profile =
        DatabaseConnectionProfile.create().copy(
            name = "Billing",
            production = true,
            database = "sales",
        )
    private val first =
        MigrationScript(
            "12",
            "invoice_region",
            """ALTER TABLE "public"."invoices" ADD COLUMN "region" text;""",
            """ALTER TABLE "public"."invoices" DROP COLUMN "region";""",
        )
    private val second =
        MigrationScript(
            "13",
            "order_tracking",
            """ALTER TABLE "public"."orders" ADD COLUMN "tracking" text;""",
            """ALTER TABLE "public"."orders" DROP COLUMN "tracking";""",
        )
    private val catalog = MigrationCatalog(listOf(listOf("orders", "r", "id", "int8", "yes", "")))
    private val applied =
        MigrationEvent(
            "12",
            first.name,
            first.checksum,
            "Applied",
            "2026-12-29 12:31 UTC",
            "1 statement",
            catalog.digest,
        )
    private val inventory =
        MigrationInventory(listOf(first, second), catalog, listOf(applied), catalog.signatures, true)
    private val board = MigrationBoard(profile, "public", inventory)
    private val title = "Project migrations · PROD · Billing"
    private val state =
        DatabaseState(
            profiles = listOf(profile),
            selectedProfileId = profile.id,
            schemasByProfileId = mapOf(profile.id to listOf(DatabaseSchema(null, "public", emptyList()))),
            migrationBoard = board,
        )

    @Test
    fun productionRequiresReviewAndExactDatabaseName() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseToolWindow(state, { actions.add(it) }, {}, Modifier.size(340.dp, 600.dp))
                }
            }
            onNodeWithContentDescription("Connection actions").performClick()
            onNodeWithText("Project migrations…").performClick()
            onNodeWithText("Apply V13").assertIsNotEnabled()
            onNodeWithContentDescription("Type the database name to confirm").performTextReplacement("sales")
            onNodeWithText("Apply V13").assertIsNotEnabled()
            onNodeWithText("I reviewed the SQL and target").performClick()
            onNodeWithText("Show rollback").performClick()
            onNodeWithText("Preview only").assertIsDisplayed()
            onNodeWithText("Apply V13").assertDoesNotExist()
            onNodeWithText("Show forward").performClick()
            onNodeWithText("Apply V13").assertIsNotEnabled()
            onNodeWithText("I reviewed the SQL and target").performClick()
            onNodeWithContentDescription("Type the database name to confirm").performTextReplacement("staging")
            onNodeWithText("Apply V13").assertIsNotEnabled()
            onNodeWithContentDescription("Type the database name to confirm").performTextReplacement("sales")
            onNodeWithText("Apply V13").performScrollTo()
            onNodeWithText(title).onParent().saveUiArtifacts("database-migrations")
            onNodeWithText("Apply V13").performClick()
            val run = assertIs<MigrationIntent.Execute>(actions.last())
            assertTrue(run.confirmed())
            assertEquals(second, run.entry.script)
        }

    @Test
    fun appliedScriptShowsRollbackRiskAndHistory() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = false) { MigrationDialog(state, { actions.add(it) }, {}) } }
            onNodeWithText("History · 1").performClick()
            onNodeWithText("Applied · V12__invoice_region").assertIsDisplayed()
            onNodeWithText(title).onParent().saveUiArtifacts("database-migration-history")
            onNodeWithText("Files · 2").performClick()
            onNodeWithText(first.file).performClick()
            onNodeWithText("Dropping a column", substring = true).assertIsDisplayed()
            onNodeWithText("Roll back V12").assertIsNotEnabled()
            onNodeWithText("I reviewed the rollback and data loss").performClick()
            onNodeWithContentDescription("Type the database name to confirm").performTextReplacement("sales")
            onNodeWithText("Roll back V12").performScrollTo()
            onNodeWithText(title).onParent().saveUiArtifacts("database-revert")
            onNodeWithText("Roll back V12").performClick()
            assertTrue(assertIs<MigrationIntent.Execute>(actions.single()).entry.undo)
        }

    @Test
    fun driftPreventsExecutionAndHighlightsAffectedObjects() =
        runComposeUiTest {
            val drift = MigrationBoard(profile, "public", inventory.copy(expected = mapOf("orders" to "old")))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    MigrationDialog(state.copy(migrationBoard = drift), { error("Unexpected action") }, {})
                }
            }
            onNodeWithText("Changed object · orders").assertIsDisplayed()
            onNodeWithText(title).onParent().saveUiArtifacts("database-drift")
            onNodeWithText("Files · 2").performClick()
            onNodeWithText("Resolve drift", substring = true).assertIsDisplayed()
            onNodeWithText("Apply V13").assertDoesNotExist()
        }

    @Test
    fun projectExportCreatesNewFilesWithoutOverwriting() =
        runComposeUiTest {
            val root = Files.createTempDirectory("designer-project").toFile()
            val naming =
                MigrationNaming().apply {
                    version = second.version
                    description = second.name
                }
            try {
                setContent {
                    JetaProgTheme(darkTheme = false) {
                        MigrationExport(second.forward, true, naming, project = root.path)
                    }
                }
                onNodeWithText("Save to project").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(hasText("Saved db/migration/${second.file}")).fetchSemanticsNodes().isNotEmpty()
                }
                val file = root.resolve("db/migration/${second.file}")
                assertEquals(second.forward + "\n", file.readText())
                onNodeWithText("Save to project").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(hasText("File exists.", substring = true)).fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(second.forward + "\n", file.readText())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun progressDisablesRefreshAndDismissalDuringCommit() =
        runComposeUiTest {
            val busy =
                state.copy(
                    operation = DatabaseOperation.TRANSACTION,
                    migrationBoard = null,
                    migrationStatus = "Committing migration history…",
                )
            setContent { JetaProgTheme(darkTheme = true) { MigrationDialog(busy, {}, {}) } }
            onNodeWithText("Committing migration history…").assertIsDisplayed()
            onNodeWithText("Refresh status").assertIsNotEnabled()
            onNodeWithText("Close").assertIsNotEnabled()
        }
}
