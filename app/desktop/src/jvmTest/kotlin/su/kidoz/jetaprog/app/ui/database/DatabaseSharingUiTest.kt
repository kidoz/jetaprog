package su.kidoz.jetaprog.app.ui.database

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.DatabaseStartup
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseKeychain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class DatabaseSharingUiTest {
    private val profile = DatabaseConnectionProfile.create().copy(username = "reader")
    private val option = "Share when this project opens"

    @Test
    fun projectSharingNeedsObjectsAndPreservesReview() =
        runComposeUiTest {
            var sent: DatabaseIntent? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseSharing(profile, DatabaseState(), { sent = it }) {}
                }
            }
            onNodeWithText("Developer").performClick()
            onNodeWithText(option).assertIsNotEnabled()
            onNodeWithContentDescription("Allowed database objects").performTextReplacement("dev.items")
            onNodeWithText(option).performClick().assertIsOn()
            onNodeWithText("Share").performClick()
            runOnIdle {
                val expected =
                    DatabaseIntent.ShareWithMcp(profile, DatabaseAccess.REVIEW, DatabaseScope("dev.items"), true)
                assertEquals(expected, sent)
            }
        }

    @Test
    fun pausedSharingRequiresPasswordAndKeepsLimits() =
        runComposeUiTest {
            val saved = DatabaseStartup(DatabaseAccess.READ, DatabaseScope("dev.items", maxRows = 10), true)
            val state = DatabaseState(mcpStartup = mapOf(profile.id to saved))
            var sent: DatabaseIntent? = null
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DatabaseSharing(profile, state, { sent = it }) {}
                }
            }
            onNodeWithText(option).assertIsOn()
            onNodeWithText("Resume").assertIsNotEnabled()
            onNodeWithContentDescription("MCP session password").performTextReplacement("fixture")
            onNodeWithText("Resume").performClick()
            runOnIdle {
                val intent = assertIs<DatabaseIntent.ShareWithMcp>(sent)
                assertTrue(intent.onOpen && intent.password?.hasPassword == true)
                assertEquals(saved.access, intent.access)
                assertEquals(saved.scope, intent.scope)
            }
        }

    @Test
    fun rememberPasswordRequiresExplicitOptIn() =
        runComposeUiTest {
            if (!DatabaseKeychain.supported) return@runComposeUiTest
            val saved = DatabaseStartup(DatabaseAccess.REVIEW, DatabaseScope("dev.items", maxRows = 10), true)
            val state = DatabaseState(mcpStartup = mapOf(profile.id to saved))
            var sent: DatabaseIntent? = null
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DatabaseSharing(profile, state, { sent = it }) {}
                }
            }
            val remember = "Save password in macOS Keychain"
            onNodeWithText(remember).assertIsOff().performClick().assertIsOn()
            onNodeWithText("Resume").assertIsNotEnabled()
            onNodeWithText("Share with MCP").onParent().saveUiArtifacts("keychain-dialog")
            onNodeWithContentDescription("MCP session password").performTextReplacement("fixture")
            onNodeWithText("Resume").performClick()
            runOnIdle {
                val intent = assertIs<DatabaseIntent.ShareWithMcp>(sent)
                assertTrue(intent.rememberPassword && intent.onOpen)
                assertEquals(saved.scope, intent.scope)
                assertEquals(saved.access, intent.access)
            }
        }
}
