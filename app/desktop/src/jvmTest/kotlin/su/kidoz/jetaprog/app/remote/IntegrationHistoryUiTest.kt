package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.gallery.IntegrationHistorySpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class IntegrationHistoryUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun savedHistoryFiltersBySourceBranchInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 690) {
                setContent { JetaProgTheme(darkTheme = dark) { IntegrationHistorySpecimen() } }
                onNodeWithText("Integration history").assertIsDisplayed()
                onNodeWithText("Verification paused").assertIsDisplayed()
                onNodeWithText("Complete").assertIsDisplayed()
                onNodeWithText("Reopen plan…").assertIsDisplayed()
                onRoot().saveUiArtifacts("integration-history-$dark")
                onNodeWithContentDescription("Filter integration history").performTextReplacement("cart")
                onNodeWithText("Complete").assertIsDisplayed()
                onNodeWithContentDescription("Filter integration history").performTextReplacement("nonexistent")
                onNodeWithText("No matching plans").assertIsDisplayed()
            }
        }
    }

    @Test
    fun opensAnOfflineReportResumesOnRequestAndCanRemoveThePlan() =
        withExplorer {
            failedPlan()
            val journal = planJournal()
            val verifier = planVerifier()
            val count = host.requests.size
            val board = PlanClipboard()
            runDesktopComposeUiTest(950, 710) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            DashboardModel(copies, scope, journal = journal, verifier = verifier) {
                                error("Unexpected open")
                            }
                        }
                    LaunchedEffect(model) { model.load(local.path) }
                    val state by model.state.collectAsState()
                    val archive by journal.state.collectAsState()
                    CompositionLocalProvider(LocalClipboard provides board) {
                        JetaProgTheme(darkTheme = true) {
                            RemoteDashboardPanel(
                                state.copy(archive = archive),
                                local.path,
                                emptyMap(),
                                DashboardActions(model::dispatch, {}, {}) { _, _ -> },
                            )
                        }
                    }
                }
                awaitLabel("Worktree agents…")
                onNodeWithText("Task history").performClick()
                onNodeWithText("Integration history…").performClick()
                awaitLabel("Verification paused")
                onNodeWithText("View report").performClick()
                onNodeWithText("Saved report").assertIsDisplayed()
                onNodeWithText("Show output").assertDoesNotExist()
                onNodeWithText("Copy report").performClick()
                awaitLabel("Report copied")
                assertTrue("Unit tests · Failed" in board.text && "private diagnostics" !in board.text)
                assertEquals(count, host.requests.size)
                onRoot().saveUiArtifacts("integration-history-report")
                onNodeWithText("Back to history").performClick()
                onNodeWithText("Reopen plan…").performClick()
                awaitLabel("Retry failed check")
                onNodeWithText("Review merge…").assertDoesNotExist()
                assertEquals(1, host.merges())
                onRoot().saveUiArtifacts("integration-history-resume")
                root.resolve("ready").writeText("ok")
                onNodeWithText("Retry failed check").performScrollTo().performClick()
                awaitLabel("Review merge…")
                onNodeWithText("Back to history").performClick()
                onNodeWithText("Ready to resume").assertIsDisplayed()
                assertEquals(1, host.merges())
                onNodeWithText("Remove…").performClick()
                onNodeWithText("Cancel").performClick()
                onNodeWithText("Remove…").performClick()
                onNodeWithText("Remove plan").performClick()
                awaitLabel("Choose Save plan locally in a merge preview to keep its progress here.")
                onNodeWithText("Back to tasks").performClick()
                onNodeWithText("2 of 2").assertIsDisplayed()
                onNodeWithText("Compare tasks…").performClick()
                onNodeWithContentDescription("Select agent/cart for comparison").performClick()
                onNodeWithContentDescription("Select agent/tax for comparison").performClick()
                onNodeWithText("Read results").performClick()
                awaitLabel("Plan merges…")
                onNodeWithText("Plan merges…").performClick()
                waitUntil(timeoutMillis = 15000) { onAllNodesWithText("Preview").fetchSemanticsNodes().size == 3 }
                onNodeWithContentDescription("Preview merges into main").performClick()
                awaitLabel("Save plan locally")
                onNodeWithText("Save plan locally").performClick()
                onNodeWithText("In integration history").assertIsDisplayed()
                onRoot().saveUiArtifacts("integration-history-save")
                assertEquals(1, host.merges())
            }
        }
}
