package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlSource
import su.kidoz.jetaprog.app.database.SqlTransaction
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bar must keep Run, Explain and Results on screen whatever width the editor gets. */
@OptIn(ExperimentalTestApi::class)
class DatabaseConsoleBarUiTest {
    @Test
    fun `wide editor keeps the target summary and the row limit`() =
        runComposeUiTest {
            showBar(width = 1100)

            onNodeWithText(PROFILE_LABEL).assertIsDisplayed()
            onNodeWithText(TARGET_SUMMARY).assertIsDisplayed()
            onNodeWithText("Limit 500").assertIsDisplayed()
            assertActionsOnScreen(width = 1100)
        }

    @Test
    fun `medium editor drops the target summary first`() =
        runComposeUiTest {
            showBar(width = 640)

            onNodeWithText(TARGET_SUMMARY).assertDoesNotExist()
            onNodeWithText("Limit 500").assertIsDisplayed()
            assertActionsOnScreen(width = 640)
        }

    @Test
    fun `default window with a side panel open keeps Run, Explain and Results on screen`() =
        runComposeUiTest {
            showBar(width = NARROW_WIDTH)

            onNodeWithText(TARGET_SUMMARY).assertDoesNotExist()
            onNodeWithText("Limit 500").assertDoesNotExist()
            val picker = onNodeWithText(PROFILE_LABEL).getBoundsInRoot()
            assertTrue(picker.left >= 0.dp && picker.right <= NARROW_WIDTH.dp, "Connection picker is cut off: $picker")
            assertTrue(picker.right - picker.left >= READABLE_PICKER_MIN, "Connection name is truncated: $picker")
            assertActionsOnScreen(width = NARROW_WIDTH)
        }

    @Test
    fun `removed binding disables run and explain and offers an explicit picker`() =
        runComposeUiTest {
            val state = DatabaseState(profiles = listOf(PROFILE), documentProfileBindings = mapOf("a" to "removed"))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Column(Modifier.requiredSize(640.dp, 100.dp).testTag("unbound")) {
                        DatabaseConsoleBar(state, null, false, {}, {}, {}, {}, {}, {}, {})
                        SqlContextBar(state, "a", null, SqlScope(emptyList(), false), {}) {}
                    }
                }
            }
            onNodeWithText("Run").assertIsNotEnabled()
            onNodeWithText("Explain").assertIsNotEnabled()
            onNodeWithText("Connection removed", substring = true).assertIsDisplayed()
            onNodeWithText("Choose connection").assertIsDisplayed()
            onNodeWithTag("unbound").saveUiArtifacts("database-unbound")
        }

    @Test
    fun productionRequiresReviewAndShowsTheTransactionMode() =
        runComposeUiTest {
            val target = PROFILE.copy(production = true)
            val state = DatabaseState(profiles = listOf(target))
            val source = SqlSource("doc", 1, 0, 1, "orders.sql")
            val scope = SqlScope(listOf(SqlChoice("SELECT 1", source)), false)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Column(Modifier.requiredSize(960.dp, 120.dp).testTag("production")) {
                        DatabaseConsoleBar(state, target, false, {}, {}, {}, {}, {}, {}, {}, documentUri = "doc")
                        SqlContextBar(state, "doc", target, scope, {}) {}
                    }
                }
            }
            onNodeWithText("PRODUCTION").assertIsDisplayed()
            onNodeWithText("Review…").assertIsDisplayed()
            onNodeWithText("Auto-commit").assertIsDisplayed()
            onNodeWithTag("production").saveUiArtifacts("database-toolbar-production")
        }

    @Test
    fun `manual session actions stay with owner and commit needs review`() =
        runComposeUiTest {
            val tx = SqlTransaction("id", "doc", PROFILE.id)
            val state = DatabaseState(profiles = listOf(PROFILE), transaction = tx)
            val source = SqlSource("doc", 1, 0, 1, "orders.sql")
            val scope = SqlScope(listOf(SqlChoice("SELECT 1", source)), false)
            val actions = mutableListOf<DatabaseIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.requiredSize(960.dp, 100.dp).testTag("manual")) {
                        DatabaseConsoleBar(state, PROFILE, false, {}, {}, {}, {}, {}, {}, {}, documentUri = "doc")
                        SqlContextBar(state, "doc", PROFILE, scope, { actions.add(it) }) {}
                    }
                }
            }
            onNodeWithTag("manual").saveUiArtifacts("database-manual")
            onNodeWithText("Commit…").performClick()
            onNodeWithText("Cancel").performClick()
            assertTrue(actions.isEmpty())
            onNodeWithText("Rollback…").performClick()
            onNodeWithText("Cancel").performClick()
            assertTrue(actions.isEmpty())
            onNodeWithText("Rollback…").performClick()
            onNodeWithText("Roll back").performClick()
            assertEquals(listOf<DatabaseIntent>(SqlIntent.Finish(tx.token, false)), actions)
        }

    private fun ComposeUiTest.showBar(width: Int) {
        setContent {
            JetaProgTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    DatabaseConsoleBar(
                        databaseState = DatabaseState(profiles = listOf(PROFILE), isLoadingProfiles = false),
                        attachedProfile = PROFILE,
                        hasSelection = false,
                        onSelectProfile = {},
                        onRowLimitChange = {},
                        onRun = {},
                        onExplain = {},
                        onStop = {},
                        onOpenResults = {},
                        onOpenDatabasePanel = {},
                        modifier = Modifier.requiredSize(width.dp, BAR_HEIGHT),
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.assertActionsOnScreen(width: Int) {
        listOf("Run", "Explain", "Results").forEach { label ->
            val bounds = onNodeWithText(label).getBoundsInRoot()
            assertTrue(bounds.left >= 0.dp && bounds.right <= width.dp, "$label is cut off: $bounds")
        }
    }

    private companion object {
        const val PROFILE_LABEL = "[PG] Local PG"
        const val TARGET_SUMMARY = "127.0.0.1:5432/postgres"

        /** Tall enough for the bar; only the width varies between tests. */
        val BAR_HEIGHT = 80.dp

        /** Width in which "[PG] Local PG" fits without an ellipsis. */
        val READABLE_PICKER_MIN = 150.dp

        /** Editor width of the default 800dp window with the Project panel open. */
        const val NARROW_WIDTH = 480

        val PROFILE =
            DatabaseConnectionProfile(
                id = "pg-1",
                name = "Local PG",
                dialect = DatabaseDialect.POSTGRESQL,
                host = "127.0.0.1",
                port = 5432,
                database = "postgres",
                username = "verify",
            )
    }
}
