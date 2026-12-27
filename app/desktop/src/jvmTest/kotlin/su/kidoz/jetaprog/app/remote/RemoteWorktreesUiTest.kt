package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RemoteWorktreesUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).assertIsDisplayed()
    }

    private fun ComposeUiTest.open(
        fixture: ExplorerFixture,
        dark: Boolean,
    ) {
        setContent {
            val scope = rememberCoroutineScope()
            val model = remember { fixture.model(scope) }
            val state by model.state.collectAsState()
            JetaProgTheme(darkTheme = dark) { RemotePanel(state, model::dispatch, {}) }
        }
        onNodeWithText("Browse files…").performScrollTo().performClick()
        awaitLabel("Git…")
        onNodeWithText("Git…").performClick()
        onNodeWithText("Worktrees…").performClick()
        awaitLabel("Git worktrees")
    }

    @Test
    fun reviewCreateMonitorAndRemoveInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                commitSetup()
                val head = commitRevision("Cart.kt", "base", "Start")
                host.allowWorktree = true
                val linked = root.resolve("shop-agent")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("New worktree…").performClick()
                    onNodeWithText("Review worktree…").assertIsNotEnabled()
                    onNodeWithContentDescription("Worktree folder").performTextReplacement("shop-agent")
                    onNodeWithContentDescription("Worktree branch").performTextReplacement("main")
                    onNodeWithText("Review worktree…").assertIsNotEnabled()
                    onNodeWithContentDescription("Worktree branch").performTextReplacement("agent/cart")
                    onRoot().saveUiArtifacts("remote-worktrees-create-$dark")
                    onNodeWithText("Review worktree…").performClick()
                    onNodeWithText("Create on host").assertIsDisplayed()
                    onNodeWithText("Back to setup").performClick()
                    assertFalse(linked.exists())
                    onNodeWithText("Review worktree…").performClick()
                    onNodeWithText("Create on host").performClick()
                    awaitLabel("Git worktrees")
                    onNodeWithContentDescription("Switch to agent/cart").assertIsDisplayed()
                    onNodeWithText("Monitor").performClick()
                    onNodeWithText("Every 15 s").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-worktrees-list-$dark")
                    onNodeWithText("Monitor").performClick()
                    onNodeWithContentDescription("Remove agent/cart").performClick()
                    onRoot().saveUiArtifacts("remote-worktrees-remove-$dark")
                    onNodeWithText("Back to worktrees").performClick()
                    assertTrue(linked.isDirectory)
                    onNodeWithContentDescription("Remove agent/cart").performClick()
                    onNodeWithText("Remove on host").performClick()
                    awaitLabel("Removed worktree. Kept agent/cart.")
                    assertFalse(linked.exists())
                    assertEquals(head, fixtureGit("rev-parse", "agent/cart").trim())
                }
            }
        }
    }

    @Test
    fun dirtyWorktreeCanBeOpenedButNotRemoved() =
        withExplorer {
            val fixture = this
            val linked = worktreeFixture()
            linked.resolve("Agent.kt").writeText("in progress")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNodeWithText("Changes · 1").assertIsDisplayed()
                onNodeWithContentDescription("Remove agent/cart").assertDoesNotExist()
                onNodeWithContentDescription("Switch to agent/cart").performClick()
                awaitLabel("Remote files")
                onNodeWithText(target.copy(folder = linked.path).label).assertIsDisplayed()
                onNodeWithText("Agent.kt").assertIsDisplayed()
                assertEquals("in progress", linked.resolve("Agent.kt").readText())
            }
        }
}
