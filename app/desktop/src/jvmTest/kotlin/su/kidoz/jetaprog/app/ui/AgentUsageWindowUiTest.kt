package su.kidoz.jetaprog.app.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentUsageWindowUiTest {
    @Test
    fun opensFromViewAndActivityReadsHistoryOnDemandAndRevealsALinkedSession() =
        runDesktopComposeUiTest(1280, 800) {
            val root = createTempDirectory("usage-window").toFile().canonicalFile
            val project = root.resolve("Shop").apply { mkdir() }
            val worktree = root.resolve("Tax").apply { mkdir() }
            val home = System.setProperty("user.home", root.path)
            val window = ProjectWindows().open.single()
            val visible = mutableStateOf(true)
            try {
                runBlocking {
                    window.initialize()
                    window.requestOpen(project.path)
                }
                val session = checkNotNull(window.app.session.value)
                val host = session.agentSessionHost
                host.attach(AgentWorktree(worktree.path, "feature/tax", "Apply tax rules"), activate = false)
                val report = AgentUsageReport(1780000000000L, "Claude", "Sonnet", 40000, 200000, 0.32, "USD")
                val record =
                    AgentSessionRecord(title = "Archived cart task", projectPath = project.path, usage = report)
                val history = AgentHistoryStore(JvmFileSystem(), project.path)
                runBlocking { assertTrue(history.save(record)) }
                setContent {
                    if (visible.value) JetaProgTheme { MainScreen(window) }
                }
                waitUntil(timeoutMillis = 10000) { onAllNodesWithText("Trust").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Trust").performClick()
                waitUntil(timeoutMillis = 10000) { window.app.gradleApprovals.requests.value == null }
                window.app.notificationCenter.dismissAll()

                fun view(label: String) {
                    onNodeWithText("View").performSemanticsAction(SemanticsActions.OnClick)
                    onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
                }

                view("Agent Usage and Cost…")
                onNodeWithText("No cost data reported").assertIsDisplayed()
                onNodeWithText("Include saved chats").performClick()
                waitUntil(timeoutMillis = 10000) {
                    onAllNodesWithText("0.320 USD").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("All (3)").assertIsDisplayed()
                onNodeWithContentDescription("Close usage dashboard").performClick()
                view("Agent Activity Center")
                onNodeWithText("Usage").performClick()
                onNodeWithText("Agent Usage and Cost").assertIsDisplayed()
                onNode(hasSetTextAction()).performTextReplacement("feature/tax")
                onNodeWithText("Open").performClick()
                waitUntil(timeoutMillis = 10000) { host.active.value.state.value.workspacePath == worktree.path }
                assertEquals(AgentConnection.DISCONNECTED, host.main.state.value.connection)
                assertEquals(AgentConnection.DISCONNECTED, host.active.value.state.value.connection)
                runBlocking { assertEquals(record, history.list().single()) }
            } finally {
                runOnIdle { visible.value = false }
                waitForIdle()
                runBlocking { window.app.shutdown() }
                System.setProperty("user.home", home)
                root.deleteRecursively()
            }
        }
}
