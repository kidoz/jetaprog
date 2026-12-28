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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.gallery.VerificationSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class MergeVerificationUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun failureKeepsDiagnosticsAndRecoveryVisibleInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 690) {
                setContent { JetaProgTheme(darkTheme = dark) { VerificationSpecimen() } }
                onNodeWithText("Verification paused").assertIsDisplayed()
                onNodeWithText("CartTest > roundsTotal FAILED").assertIsDisplayed()
                onNodeWithText("Retry failed check").assertIsDisplayed()
                onNodeWithText("Review merge…").assertDoesNotExist()
                onRoot().saveUiArtifacts("merge-verification-$dark")
                onNodeWithText("Integration report").performClick()
                onNodeWithText("Show output").performScrollTo().performClick()
                onNodeWithText("CartTest > roundsTotal FAILED").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun selectsChecksAndCopiesOnlyTheSummaryBeforeRetrying() =
        withExplorer {
            val journal = mergeTasks()
            val verifier = MergeVerifier(TestHost(testConfig()), { testChecks() + checkPresets(remote.path) }) { true }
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
                onNodeWithText("Compare tasks…").performClick()
                onNodeWithContentDescription("Select agent/cart for comparison").performClick()
                onNodeWithContentDescription("Select agent/tax for comparison").performClick()
                onNodeWithText("Read results").performClick()
                awaitLabel("Plan merges…")
                onNodeWithText("Plan merges…").performClick()
                awaitLabel("Choose merge target")
                waitUntil(timeoutMillis = 15000) { onAllNodesWithText("Preview").fetchSemanticsNodes().size == 3 }
                onNodeWithContentDescription("Preview merges into main").performClick()
                awaitLabel("0 of 2 integrated")
                onNodeWithText("Choose checks…").performClick()
                onNodeWithContentDescription("Filter checks").performTextInput("unit")
                onNodeWithContentDescription("Verify with Unit tests").performClick()
                onRoot().saveUiArtifacts("merge-verification-select")
                onNodeWithText("Done").performClick()
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("1. Unit tests").assertIsDisplayed()
                host.allowIntegration = true
                onNodeWithText("Merge on host").performScrollTo().performClick()
                awaitLabel("Verification paused")
                onNodeWithText("private diagnostics").assertIsDisplayed()
                onRoot().saveUiArtifacts("merge-verification-failed")
                onNodeWithText("Integration report").performClick()
                onNodeWithText("Copy report").performClick()
                awaitLabel("Report copied")
                assertTrue("Verification failed" in board.text)
                assertTrue("private diagnostics" !in board.text && "python3" !in board.text)
                onRoot().saveUiArtifacts("merge-verification-report")
                onNodeWithText("Back to plan").performClick()
                root.resolve("ready").writeText("ok")
                onNodeWithText("Retry failed check").performClick()
                awaitLabel("Review merge…")
                assertEquals(1, host.merges())
                onNodeWithText("Review merge…").performClick()
                onNodeWithText("Merge on host").performScrollTo().performClick()
                awaitLabel("Integration complete")
                onNodeWithText("Integration report").performClick()
                onNodeWithText("Copy report").performClick()
                awaitLabel("Report copied")
                assertTrue("2 of 2 integrated" in board.text)
                assertEquals(2, host.merges())
                onRoot().saveUiArtifacts("merge-verification-complete")
            }
        }
}
