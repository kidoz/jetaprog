package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.agent.GitHubReview
import su.kidoz.jetaprog.app.agent.PullAuthor
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.app.gallery.IntegrationPullSpecimen
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class IntegrationPullUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun reviewAndCheckDetailsFitBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 690) {
                setContent { JetaProgTheme(darkTheme = dark) { IntegrationPullSpecimen() } }
                onNodeWithText("GitHub pull request").assertIsDisplayed()
                onNodeWithText("Review required").assertIsDisplayed()
                onNodeWithText("@morgan · Approved").assertIsDisplayed()
                onNodeWithText("CI pending").assertIsDisplayed()
                onNodeWithText("In progress").assertIsDisplayed()
                onRoot().saveUiArtifacts("integration-pull-$dark")
            }
        }
    }

    @Test
    fun draftsFromHistoryThenRefreshesFailedChecksAndApprovals() =
        withExplorer {
            val plan = verifiedPlan()
            val journal = planJournal()
            val verifier = planVerifier()
            val commands = PublicationFixture(plan)
            val client = IntegrationPulls(commands)
            runDesktopComposeUiTest(950, 710) {
                setContent {
                    val scope = rememberCoroutineScope()
                    val model =
                        remember {
                            DashboardModel(copies, scope, journal = journal, verifier = verifier, pulls = client) {
                                error("Unexpected open")
                            }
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
                onNodeWithText("Integration history…").performClick()
                awaitLabel("GitHub PR…")
                onNodeWithText("GitHub PR…").performClick()
                awaitLabel("Review draft…")
                onNodeWithContentDescription("Pull request title").performTextReplacement("Checkout changes")
                onNodeWithContentDescription("Description").performTextReplacement("Check order totals")
                onRoot().saveUiArtifacts("integration-pull-edit")
                onNodeWithText("Review draft…").performClick()
                onNodeWithText("Draft into main").assertIsDisplayed()
                onNodeWithText(plan.target.head).assertIsDisplayed()
                onNodeWithText("Edit draft").performClick()
                assertEquals(0, commands.pushes)
                onNodeWithText("Review draft…").performClick()
                onRoot().saveUiArtifacts("integration-pull-review")
                onNodeWithText("Push branch and create draft").performScrollTo().performClick()
                awaitLabel("CI pending")
                assertEquals(1, commands.posts.size)
                commands.pull =
                    commands.sample().copy(
                        isDraft = false,
                        reviewDecision = "CHANGES_REQUESTED",
                        latestReviews = listOf(GitHubReview(PullAuthor("morgan"), "CHANGES_REQUESTED")),
                        statusCheckRollup = listOf(PullCheck("Build", conclusion = "FAILURE")),
                    )
                onNodeWithText("Refresh").performClick()
                awaitLabel("CI failed")
                onNodeWithText("@morgan · Changes requested").assertIsDisplayed()
                onRoot().saveUiArtifacts("integration-pull-failed")
                commands.pull =
                    commands.sample().copy(
                        isDraft = false,
                        reviewDecision = "APPROVED",
                        latestReviews = listOf(GitHubReview(PullAuthor("morgan"), "APPROVED")),
                        statusCheckRollup = listOf(PullCheck("Build", conclusion = "SUCCESS")),
                    )
                onNodeWithText("Refresh").performClick()
                awaitLabel("CI passed")
                onNodeWithText("@morgan · Approved").assertIsDisplayed()
                onRoot().saveUiArtifacts("integration-pull-approved")
                onNodeWithText("Back to history").performClick()
                onNodeWithText("GitHub PR #47").assertIsDisplayed()
                assertEquals(1, commands.posts.size)
            }
        }
}
