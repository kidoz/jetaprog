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
class RemoteIntegrationUiTest {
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
        onNodeWithContentDescription("Compare discounts").performClick()
        awaitLabel("Compare branches")
    }

    @Test
    fun comparePreviewAndAbortInBothThemes() {
        for (dark in listOf(true, false)) {
            withExplorer {
                val fixture = this
                val point = integrationFixture(conflict = true)
                host.allowIntegration = true
                runDesktopComposeUiTest(if (dark) 960 else 500, if (dark) 740 else 560) {
                    open(fixture, dark)
                    onNodeWithText("Incoming · 1").assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-integration-compare-$dark")
                    onNodeWithText("Rebase…").performClick()
                    onNodeWithText("Review rebase").assertIsDisplayed()
                    onNodeWithText("Replay 1 commit from main onto discounts.", substring = true).assertIsDisplayed()
                    onNodeWithText("Merge commit needed", substring = true).assertDoesNotExist()
                    onNodeWithText("Rebase on host").performScrollTo().assertIsDisplayed()
                    onRoot().saveUiArtifacts("remote-integration-rebase-$dark")
                    onNodeWithText("Back to preview").performClick()
                    onNodeWithText("Merge…").performClick()
                    onNodeWithText("Review merge").assertIsDisplayed()
                    assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
                    onNodeWithText("Merge on host").performScrollTo().performClick()
                    awaitLabel("Paused merge")
                    onNodeWithText("Continue…").assertIsNotEnabled()
                    onRoot().saveUiArtifacts("remote-integration-paused-$dark")
                    onNodeWithText("Review changes…").performClick()
                    awaitLabel("Conflicts · 1")
                    onNodeWithContentDescription("Resolve Cart.kt").assertIsDisplayed()
                    onNodeWithText("Merge / rebase…").performClick()
                    awaitLabel("Paused merge")
                    onNodeWithText("Abort…").performClick()
                    onNodeWithText("Abort merge").assertIsDisplayed()
                    onNodeWithText("Abort on host").performScrollTo().performClick()
                    awaitLabel("Operation aborted on the host.")
                    assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
                    assertEquals("", fixtureGit("status", "--porcelain"))
                }
            }
        }
    }
}
