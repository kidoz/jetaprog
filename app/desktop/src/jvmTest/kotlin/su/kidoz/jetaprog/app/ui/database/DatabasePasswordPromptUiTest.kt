package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PendingDatabaseAction
import su.kidoz.jetaprog.app.database.PendingPasswordPrompt
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.database.DatabaseDialect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Only the prompt host is composed here, with no Database tool window on screen. */
@OptIn(ExperimentalTestApi::class)
class DatabasePasswordPromptUiTest {
    private val dispatched = mutableListOf<DatabaseIntent>()

    @Test
    fun `prompt opens without the database tool window and submits the session password`() =
        runComposeUiTest {
            showPrompt()

            onNodeWithText("Database password · Prod PG", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Enter the session password for this PostgreSQL connection.").assertIsDisplayed()
            onNode(hasSetTextAction()).performTextInput("secret")
            onNodeWithText("Connect").performClick()

            runOnIdle {
                val submitted = assertIs<DatabaseIntent.SubmitSessionPassword>(dispatched.single())
                assertEquals("pg-1", submitted.profileId)
            }
        }

    @Test
    fun `cancel dismisses the prompt without submitting a password`() =
        runComposeUiTest {
            showPrompt()

            onNodeWithText("Cancel").performClick()

            runOnIdle { assertEquals(listOf<DatabaseIntent>(DatabaseIntent.DismissPasswordPrompt), dispatched) }
        }

    @Test
    fun `nothing renders while no prompt is pending`() =
        runComposeUiTest {
            showPrompt(prompt = null)

            onNodeWithText("Database password · Prod PG", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithText("Connect").assertDoesNotExist()
        }

    private fun androidx.compose.ui.test.ComposeUiTest.showPrompt(prompt: PendingPasswordPrompt? = TEST_PROMPT) {
        dispatched.clear()
        setContent {
            JetaProgTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
                    DatabasePasswordPromptHost(
                        state = DatabaseState(pendingPasswordPrompt = prompt, isLoadingProfiles = false),
                        dispatch = { dispatched += it },
                    )
                }
            }
        }
    }

    private companion object {
        val TEST_PROMPT =
            PendingPasswordPrompt(
                profileId = "pg-1",
                profileName = "Prod PG",
                dialect = DatabaseDialect.POSTGRESQL,
                action = PendingDatabaseAction.EXECUTE_QUERY,
            )
    }
}
