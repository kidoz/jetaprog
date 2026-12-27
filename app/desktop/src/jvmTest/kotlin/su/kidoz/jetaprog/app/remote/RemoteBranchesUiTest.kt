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

@OptIn(ExperimentalTestApi::class)
class RemoteBranchesUiTest {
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
        onNodeWithText("Branches…").performClick()
        awaitLabel("Git branches")
    }

    @Test
    fun reviewCreateAndSwitchInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val base = branchFixture()
                host.allowBranchChange = true
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Current").assertIsDisplayed()
                    onNodeWithText("ahead 1", substring = true).assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-branches-$dark")
                    val filter = onNodeWithContentDescription("Filter branches")
                    filter.performTextReplacement("no match")
                    onNodeWithText("No matching branches.").assertIsDisplayed()
                    filter.performTextReplacement("TOPIC")
                    onNodeWithContentDescription("Track origin/topic").performClick()
                    onNodeWithText("Create local branch").assertIsDisplayed()
                    val name = onNodeWithContentDescription("Local branch name")
                    name.performTextReplacement("main")
                    onNodeWithText("Create branch").assertIsNotEnabled()
                    onNodeWithText("This local branch already exists.").assertIsDisplayed()
                    name.performTextReplacement("feature/cart")
                    onRoot().saveUiArtifacts("remote-branches-track-$dark")
                    onNodeWithText("Create branch").performClick()
                    awaitLabel("Created feature/cart on the host.")
                    assertEquals("main", fixtureGit("branch", "--show-current").trim())
                    onNodeWithContentDescription("Switch feature/cart").performClick()
                    onNodeWithText("Switch branch").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-branches-switch-$dark")
                    onNodeWithText("Back to branches").performClick()
                    assertEquals("main", fixtureGit("branch", "--show-current").trim())
                    onNodeWithContentDescription("Switch feature/cart").performClick()
                    onNodeWithText("Switch on host").performClick()
                    awaitLabel("Switched to feature/cart on the host.")
                    assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
                    assertEquals("feature/cart", fixtureGit("branch", "--show-current").trim())
                    onNodeWithText("Back to Git").performClick()
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithText("Cart.kt").assertIsDisplayed()
                    onNodeWithText("New.kt").assertDoesNotExist()
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun dirtySwitchIsRefusedAndNewBranchDoesNotChangeTheCheckout() =
        withExplorer {
            val fixture = this
            branchFixture()
            host.allowBranchChange = true
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithContentDescription("Switch release").performClick()
                remote.resolve("Cart.kt").writeText("draft")
                onNodeWithText("Switch on host").performClick()
                waitUntil(timeoutMillis = 15000) {
                    onAllNodesWithText("untracked", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Switch on host").assertDoesNotExist()
                onRoot().saveUiArtifacts("remote-branches-dirty")
                onNodeWithText("Branches…").performClick()
                awaitLabel("Git branches")
                onNodeWithText("New branch…").performClick()
                onNodeWithText("Create branch").assertIsNotEnabled()
                onNodeWithContentDescription("Local branch name").performTextReplacement("save-point")
                onNodeWithText("Create branch").performClick()
                awaitLabel("Created save-point on the host.")
                assertEquals("main", fixtureGit("branch", "--show-current").trim())
                assertEquals("draft", remote.resolve("Cart.kt").readText())
            }
        }
}
