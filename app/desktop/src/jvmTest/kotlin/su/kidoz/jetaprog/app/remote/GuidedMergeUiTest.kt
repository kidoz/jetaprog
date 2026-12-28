package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.LaunchedEffect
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
import su.kidoz.jetaprog.app.gallery.GuidedMergeSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class GuidedMergeUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun reviewRequiresSeparateApprovalInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 690) {
                setContent { JetaProgTheme(darkTheme = dark) { GuidedMergeSpecimen() } }
                onNodeWithText("Fast-forward").assertIsDisplayed()
                onNodeWithText("Conflicts · 1").assertIsDisplayed()
                onNodeWithText("src/Cart.kt").assertIsDisplayed()
                onNodeWithText("Merge on host").assertDoesNotExist()
                onRoot().saveUiArtifacts("guided-merge-$dark")
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("Merge agent/cart into main.").assertIsDisplayed()
                onNodeWithText("Merge on host").assertIsDisplayed()
                onNodeWithText("Back to preview").performClick()
                onNodeWithText("Merge on host").assertDoesNotExist()
            }
        }
    }

    @Test
    fun dashboardWalksTheOrderAndStopsAtARealConflictUntilAbortIsApproved() =
        withExplorer {
            val journal = mergeTasks(conflict = true)
            runDesktopComposeUiTest(950, 710) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            DashboardModel(copies, scope, journal = journal) { error("Unexpected open") }
                        }
                    LaunchedEffect(model) { model.load(local.path) }
                    val state by model.state.collectAsState()
                    val archive by journal.state.collectAsState()
                    JetaProgTheme(darkTheme = true) {
                        RemoteDashboardPanel(
                            state.copy(archive = archive),
                            local.path,
                            emptyMap(),
                            DashboardActions(model::dispatch, {}, {}) { _, _ -> },
                        )
                    }
                }
                awaitLabel("Worktree agents…")
                onNodeWithText("Task history").performClick()
                onNodeWithText("Compare tasks…").performClick()
                onNodeWithContentDescription("Select agent/cart for comparison").performClick()
                onNodeWithContentDescription("Select agent/tax for comparison").performClick()
                onNodeWithText("Read results").performClick()
                awaitLabel("Plan merges…")
                onNodeWithText("Plan merges…").performClick()
                awaitLabel("Choose merge target")
                waitUntil(timeoutMillis = 15000) { onAllNodesWithText("Preview").fetchSemanticsNodes().size == 3 }
                onRoot().saveUiArtifacts("guided-merge-target")
                onNodeWithContentDescription("Preview merges into main").performClick()
                awaitLabel("0 of 2 integrated")
                onNodeWithText("Conflicts · 1").assertIsDisplayed()
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("Merge on host").performScrollTo().assertIsDisplayed()
                onRoot().saveUiArtifacts("guided-merge-approval")
                assertEquals(0, host.merges())
                host.allowIntegration = true
                onNodeWithText("Merge on host").performClick()
                awaitLabel("1 of 2 integrated")
                onNodeWithText("Merge on host").assertDoesNotExist()
                onNodeWithText("Review merge…").performClick()
                assertEquals(1, host.merges())
                onNodeWithText("Merge on host").performClick()
                awaitLabel("Merge paused")
                onNodeWithText("Continue…").assertIsNotEnabled()
                onRoot().saveUiArtifacts("guided-merge-paused")
                onNodeWithText("Abort…").performClick()
                onNodeWithText("Abort on host").performClick()
                awaitLabel("Merge aborted. Earlier completed merges are unchanged.")
                assertEquals("cart", fixtureGit("show", "HEAD:Cart.kt"))
                assertEquals("", fixtureGit("status", "--porcelain"))
                onNodeWithText("Back to tasks").performClick()
                onNodeWithText("2 selected").assertIsDisplayed()
            }
        }
}
