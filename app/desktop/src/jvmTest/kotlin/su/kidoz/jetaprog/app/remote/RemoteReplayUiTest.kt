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
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RemoteReplayUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(label).assertIsDisplayed()
    }

    private fun ComposeUiTest.open(
        fixture: ExplorerFixture,
        dark: Boolean,
        point: IntegrationTarget,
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
        onNodeWithContentDescription("Compare discounts").performClick()
        awaitLabel("Compare branches")
        onNodeWithText("Cherry-pick…").performClick()
        awaitLabel("Incoming commits")
        onNodeWithContentDescription("Inspect ${point.oid.take(8)}").performClick()
        awaitLabel("Commit details")
        onNodeWithText("Cherry-pick…").performClick()
        awaitLabel("Review cherry-pick")
    }

    @Test
    fun reviewCherryPickAndRevertWithDirectionalPatches() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val point = integrationFixture()
                host.allowIntegration = true
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark, point)
                    onNodeWithText("Commit patch · 1").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-replay-pick-$dark")
                    onNodeWithContentDescription("Patch for Cart.kt").performClick()
                    awaitLabel("Revision diff")
                    onNodeWithText("Back to files").performClick()
                    onNodeWithText("Back to commit").performClick()
                    assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
                    onNodeWithText("Cherry-pick…").performClick()
                    onNodeWithText("Cherry-pick on host").performClick()
                    awaitLabel("Cherry-picked on the host.")
                    assertEquals("discount\n", remote.resolve("Cart.kt").readText())
                    val picked = fixtureGit("rev-parse", "HEAD").trim()
                    onNodeWithText("History…").performClick()
                    awaitLabel("Git history")
                    onNodeWithContentDescription("Inspect ${picked.take(8)}").performClick()
                    awaitLabel("Commit details")
                    onNodeWithText("Revert…").performClick()
                    awaitLabel("Review revert")
                    onNodeWithText("Inverse patch · 1").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-replay-revert-$dark")
                    onNodeWithContentDescription("Patch for Cart.kt").performClick()
                    awaitLabel("Revision diff")
                    onNodeWithText("Back to files").performClick()
                    onNodeWithText("Revert on host").performClick()
                    awaitLabel("Reverted on the host.")
                    assertEquals("base\n", remote.resolve("Cart.kt").readText())
                    assertEquals(picked, fixtureGit("rev-parse", "HEAD^").trim())
                }
            }
        }
    }

    @Test
    fun resumeConflictedCherryPickFromGitStatusAndAbort() =
        withExplorer {
            val fixture = this
            val point = integrationFixture(conflict = true)
            host.allowIntegration = true
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false, point)
                onNodeWithText("Cherry-pick on host").performClick()
                awaitLabel("Paused cherry-pick")
                onNodeWithText("Continue…").assertIsNotEnabled()
                onRoot().saveUiArtifacts("remote-replay-paused")
                onNodeWithText("Review changes…").performClick()
                awaitLabel("Conflicts · 1")
                onNodeWithContentDescription("Resolve Cart.kt").assertIsDisplayed()
                onNodeWithText("Resume cherry-pick…").performClick()
                awaitLabel("Paused cherry-pick")
                onNodeWithText("Abort…").performClick()
                onNodeWithText("Abort on host").performScrollTo().performClick()
                awaitLabel("Operation aborted on the host.")
                assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
                assertEquals("", fixtureGit("status", "--porcelain"))
            }
        }
}
