package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.gallery.WorktreeAgentsSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class WorktreeCoordinationUiTest {
    private fun ComposeUiTest.awaitText(text: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun galleryKeepsSessionActionsAndWarningsVisibleInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 640) {
                setContent { JetaProgTheme(darkTheme = dark) { WorktreeAgentsSpecimen() } }
                onNodeWithText("2 agents share", substring = true).assertIsDisplayed()
                onNodeWithText("Resume agent").assertIsDisplayed()
                onNodeWithText("Terminal 2").assertIsDisplayed()
                onNodeWithText("2 changes").assertIsDisplayed()
                onRoot().saveUiArtifacts("worktree-agents-$dark")
            }
        }
    }

    @Test
    fun linkedAgentActionsUpdateLiveAndDiffIsReadOnly() =
        withExplorer {
            val linked = worktreeFixture()
            saveDashboardCopy()
            val cart = target.copy(folder = linked.path)
            val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
            sync.download(sync.compare(cart)) { false }
            val path = copies.directory(cart).path
            linked.resolve("Cart.kt").writeText("changed")
            val chat =
                mutableStateOf(
                    RemoteChatState(
                        status = ChatStatus.BUSY,
                        approval = ChatApproval("request", "private input", null),
                        lines = listOf(ChatLine("You", "private task")),
                    ),
                )
            val tab = AgentTerminal(4, "test-id", "Gemini CLI")
            val events = mutableListOf<Pair<SshEndpoint, ChatIntent>>()
            var jump: Pair<String, AgentTerminal>? = null
            runDesktopComposeUiTest(950, 710) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model = remember { DashboardModel(copies, scope) { error("Unexpected open") } }
                    LaunchedEffect(model) { model.load(local.path) }
                    val state by model.state.collectAsState()
                    val actions =
                        DashboardActions(
                            model::dispatch,
                            {},
                            {},
                            terminal = { copy, terminal -> jump = copy.path to terminal },
                            agent = { copy, intent -> events.add(copy.target to intent) },
                        )
                    JetaProgTheme {
                        RemoteDashboardPanel(
                            state,
                            local.path,
                            mapOf(path to chat.value),
                            actions,
                            mapOf(path to listOf(tab)),
                        )
                    }
                }
                awaitText("Worktree agents…")
                onNodeWithText("Worktree agents…").performClick()
                onNodeWithText("Read worktrees").performClick()
                awaitText("Refresh worktrees")
                onNodeWithText("private input", substring = true).assertDoesNotExist()
                onNodeWithText("private task", substring = true).assertDoesNotExist()
                onNodeWithText("2 agents share", substring = true).assertIsDisplayed()
                onNodeWithText("Review request").performClick()
                onNodeWithText("Terminal 4").performClick()
                assertEquals(path to tab, jump)
                chat.value = RemoteChatState(status = ChatStatus.OFFLINE, canResume = true)
                onNodeWithText("2 agents share", substring = true).assertDoesNotExist()
                onNodeWithText("Resuming would share", substring = true).assertIsDisplayed()
                onNodeWithText("Resume agent").performClick()
                onNodeWithText("View agent").performClick()
                assertEquals(
                    listOf(cart to ChatIntent.Show(true), cart to ChatIntent.Resume, cart to ChatIntent.Show(true)),
                    events,
                )
                onNodeWithContentDescription("Show changes in agent/cart").performClick()
                awaitText("Working tree · 1")
                onRoot().saveUiArtifacts("worktree-agent-changes")
                onNodeWithText("Diff").performScrollTo().performClick()
                awaitText("Working tree")
                onNodeWithText("Stage file").assertDoesNotExist()
                onNodeWithText("Unstage file").assertDoesNotExist()
                onRoot().saveUiArtifacts("worktree-agent-diff")
                onNodeWithText("Back to files").performClick()
                onNodeWithText("Back to worktrees").performClick()
                onNodeWithText("Back to dashboard").performClick()
                onNodeWithText("Remote Dashboard").assertIsDisplayed()
                assertFalse(host.allowIndexChange)
                assertEquals("base", copies.directory(cart).resolve("Cart.kt").readText())
            }
        }
}
