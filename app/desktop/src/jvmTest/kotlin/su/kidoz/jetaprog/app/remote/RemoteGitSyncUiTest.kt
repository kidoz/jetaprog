package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class RemoteGitSyncUiTest {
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
        onNodeWithText("Sync…").performClick()
        awaitLabel("Git sync")
    }

    @Test
    fun fetchReviewCancelAndFastForwardInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val base = syncFixture()
                val tip = peerCommit("Add shipping totals")
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Up to date with the cached upstream.").assertIsDisplayed()
                    onNodeWithText("Fetch").performClick()
                    awaitLabel("Review pull…")
                    onNodeWithText("Incoming · 1").assertIsDisplayed()
                    onNodeWithText("Add shipping totals").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-sync-incoming-$dark")
                    onNodeWithText("Review pull…").performClick()
                    awaitLabel("Review fast-forward pull")
                    onNodeWithText("Back to sync").performClick()
                    assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
                    onNodeWithText("Review pull…").performClick()
                    onRoot().saveUiArtifacts("remote-sync-pull-$dark")
                    onNodeWithText("Fast-forward on host").performClick()
                    awaitLabel("Fast-forwarded main on the host.")
                    assertEquals(tip, fixtureGit("rev-parse", "HEAD").trim())
                    onNodeWithText("Back to Git").performClick()
                    onNodeWithText("Back to folder").performClick()
                    onNodeWithText("Order.kt").assertIsDisplayed()
                    assertFalse(storage.exists())
                }
            }
        }
    }

    @Test
    fun pushOnlyRunsAfterReviewAndConfirmation() =
        withExplorer {
            val fixture = this
            val base = syncFixture()
            commitRevision("Cart.kt", "new", "Calculate discounts")
            val tip = commitRevision("Cart.kt", "fixed", "Handle empty carts")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, true)
                onNodeWithText("Outgoing · 2").assertIsDisplayed()
                onNodeWithText("Push commits").assertDoesNotExist()
                onNodeWithText("Review push…").performClick()
                awaitLabel("Review push")
                onNodeWithText("Handle empty carts").assertIsDisplayed()
                onNodeWithText("Calculate discounts").assertIsDisplayed()
                onRoot().saveUiArtifacts("remote-sync-push")
                assertEquals(base, upstreamHead())
                onNodeWithText("Push commits").performClick()
                awaitLabel("Pushed to origin/main.")
                assertEquals(tip, upstreamHead())
                onNodeWithText("Review push…").assertDoesNotExist()
            }
        }

    @Test
    fun divergedBranchesOfferReadOnlyPreviewsInBothDirections() =
        withExplorer {
            val fixture = this
            syncFixture()
            val upstream = peerCommit("Add delivery dates")
            val local = commitRevision("Cart.kt", "draft", "Add cart totals")
            runDesktopComposeUiTest(500, 560) {
                open(fixture, false)
                onNodeWithText("Fetch").performClick()
                awaitLabel("Branches have diverged. Resolve on the host, then fetch again.")
                onNodeWithText("Add delivery dates").assertIsDisplayed()
                onNodeWithText("Outgoing · 1").performClick()
                awaitLabel("Add cart totals")
                onRoot().saveUiArtifacts("remote-sync-diverged")
                onNodeWithText("Review push…").assertDoesNotExist()
                onNodeWithText("Review pull…").assertDoesNotExist()
                onNodeWithText("Incoming · 1").performClick()
                awaitLabel("Add delivery dates")
                assertEquals(local, fixtureGit("rev-parse", "HEAD").trim())
                assertEquals(upstream, upstreamHead())
            }
        }
}
