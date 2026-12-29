package su.kidoz.jetaprog.app.ui.database

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SchemaLoad
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseColumn
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.DatabaseTable
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class SchemaDesignerUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(name = "Staging", database = "billing")
    private val id = DatabaseColumn("id", "int8", false, 1)
    private val accounts = DatabaseTable("accounts", "TABLE", listOf(id))
    private val orders = DatabaseTable("orders", "TABLE", listOf(id, DatabaseColumn("total", "numeric", false, 2)))
    private val schema = DatabaseSchema(null, "sales", listOf(accounts, orders))
    private val state =
        DatabaseState(
            profiles = listOf(profile),
            loads = mapOf(profile.id to SchemaLoad("12:31", false)),
            schemasByProfileId = mapOf(profile.id to listOf(schema)),
            browser = listOf(TableStructure(profile, schema, orders)),
        )

    @Test
    fun stageFieldIndexAndReferenceThenReviewBothDirections() =
        runComposeUiTest {
            val actions = mutableListOf<DatabaseIntent>()
            setContent { JetaProgTheme(darkTheme = true) { TableBrowser(state) { actions.add(it) } } }
            onNodeWithText("Schema designer").performClick()
            onNodeWithText("Review migration").assertIsNotEnabled()
            onNode(hasSetTextAction()).performTextReplacement("account_id")
            onNodeWithText("text").performClick()
            onNodeWithText("bigint").performClick()
            onNodeWithText("Stage change").performClick()
            onNodeWithText("Add column").performClick()
            onNodeWithText("Create index").performClick()
            onNodeWithText("Index on orders.account_id").assertIsDisplayed()
            onNode(hasSetTextAction()).performTextReplacement("orders_account_idx")
            onNodeWithText("Stage change").performClick()
            onNodeWithText("Create index").performClick()
            onNodeWithText("Foreign key").performClick()
            onNode(hasSetTextAction()).performTextReplacement("orders_account_fk")
            onNodeWithText("Stage change").performClick()
            onNodeWithText("Undo").performClick()
            onNodeWithText("FK →", substring = true).assertDoesNotExist()
            onNodeWithText("Redo").performClick()
            onNodeWithText("FK → accounts.id", substring = true).assertIsDisplayed()
            onNodeWithText("Schema designer · Staging · sales").onParent().saveUiArtifacts("database-designer")
            onNodeWithText("Back to structure").performClick()
            onNodeWithText("Schema designer").performClick()
            onNodeWithText("Review migration").performClick()
            onAllNodes(hasSetTextAction())[0].performTextReplacement("42")
            onAllNodes(hasSetTextAction())[1].performTextReplacement("add_order_account")
            onNodeWithText("Edit plan").performClick()
            onNodeWithText("Review migration").performClick()
            onNodeWithText("Rollback SQL").performClick()
            onNodeWithText("U42__add_order_account.sql").assertIsDisplayed()
            onNodeWithText("DROP CONSTRAINT", substring = true).assertIsDisplayed()
            onNodeWithText("Open migration in console").assertDoesNotExist()
            onNodeWithText("Schema designer · Staging · sales").onParent().saveUiArtifacts("database-rollback")
            onNodeWithText("Forward SQL").performClick()
            onNodeWithText("V42__add_order_account.sql").assertIsDisplayed()
            assertTrue(actions.isEmpty())
            onNodeWithText("Open migration in console").performClick()
            val open = assertIs<DatabaseIntent.OpenSqlConsole>(actions.first())
            assertEquals(profile.id, open.profileId)
            assertEquals("sales", open.schema)
            val statements = checkNotNull(open.initialSql).lines()
            assertEquals(3, statements.size)
            assertTrue(
                "ADD COLUMN" in statements[0] && "CREATE INDEX" in statements[1] && "REFERENCES" in statements[2],
            )
        }

    @Test
    fun newTableAndFieldSelectionKeepTheDraftBoundToTheSameSchema() =
        runComposeUiTest {
            setContent { JetaProgTheme(darkTheme = false) { TableBrowser(state) { error("Unexpected dispatch") } } }
            onNodeWithText("Schema designer").performClick()
            onNodeWithText("Add column").performClick()
            onNodeWithText("New table").performClick()
            onNode(hasSetTextAction()).performTextReplacement("shipments")
            onNodeWithText("Stage change").performClick()
            onNode(hasSetTextAction()).performTextReplacement("tracking")
            onNodeWithText("Stage change").performClick()
            onNodeWithText("id").performClick()
            onNodeWithText("Add column").performClick()
            onNodeWithText("Create index").performClick()
            onNodeWithText("Index on shipments.id").assertIsDisplayed()
            onNodeWithText("Review migration").performClick()
            onNodeWithText("""CREATE TABLE "sales"."shipments"""", substring = true).assertIsDisplayed()
            onNodeWithText("Schema designer · Staging · sales").onParent().saveUiArtifacts("database-design-review")
            onNodeWithText("Edit plan").performClick()
            onNodeWithText("New table · shipments").assertIsDisplayed()
        }

    @Test
    fun partialSnapshotBlocksChanges() =
        runComposeUiTest {
            val partial = state.copy(loads = mapOf(profile.id to SchemaLoad("12:31", true)))
            setContent { JetaProgTheme(darkTheme = false) { TableBrowser(partial) { error("Unexpected dispatch") } } }
            onNodeWithText("Schema designer").performClick()
            onNodeWithText("Refresh complete metadata", substring = true).assertIsDisplayed()
            onNode(hasSetTextAction()).performTextReplacement("region")
            onNodeWithText("Stage change").assertIsNotEnabled()
        }

    @Test
    fun saveDialogExportsExactlyTheReviewedScript() =
        runComposeUiTest {
            val folder = Files.createTempDirectory("migration").toFile()
            try {
                val sql = """ALTER TABLE "sales"."orders" ADD COLUMN "region" text;"""
                val naming = MigrationNaming()
                setContent {
                    JetaProgTheme(darkTheme = false) {
                        MigrationExport(sql, true, naming) { folder.resolve(it) }
                    }
                }
                onAllNodes(hasSetTextAction())[0].performTextReplacement("23")
                onAllNodes(hasSetTextAction())[1].performTextReplacement("region")
                onNodeWithText("Save SQL…").performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodes(hasText("Saved V23__region.sql")).fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(sql + "\n", checkNotNull(folder.listFiles()).single().readText())
            } finally {
                folder.deleteRecursively()
            }
        }
}
