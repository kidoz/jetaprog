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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import su.kidoz.jetaprog.app.TrustDecision
import su.kidoz.jetaprog.app.agent.GitHubPulls
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.app.gallery.IntegrationPullSpecimen
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class IntegrationMonitorUiTest {
    private fun ComposeUiTest.awaitLabel(label: String) {
        waitUntil(timeoutMillis = 20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun watchControlsFitBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(if (dark) 960 else 510, 690) {
                setContent { JetaProgTheme(darkTheme = dark) { IntegrationPullSpecimen(watching = true) } }
                onNodeWithText("Stop watching").assertIsDisplayed()
                onNodeWithText("Watching every minute", substring = true).assertIsDisplayed()
                onNodeWithText("Review required").assertIsDisplayed()
                onRoot().saveUiArtifacts("integration-monitor-$dark")
            }
        }
    }

    @Test
    fun watchSurvivesDismissalAndRefreshesHistoryAndDashboardWithoutPublishing() =
        withExplorer { scope ->
            val plan = verifiedPlan()
            val journal = planJournal().apply { load() }
            val saved =
                journal.state.value.integrations
                    .single()
            journal.integration(scope, saved, saved.copy(pull = IntegrationLink("example/shop", 47))).join()
            val commands = PublicationFixture(plan).apply { pull = sample() }
            val center = NotificationCenter()
            val project = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val trust = MutableStateFlow(TrustDecision.TRUSTED)
            val owner = WatchProject(project, trust, center, GitHubPulls(commands)::tracked)
            val monitor = IntegrationMonitor(journal.state) { if (it == local.path) owner else null }
            val verifier = planVerifier()
            val client = IntegrationPulls(commands)
            val badge = "Watching example/shop #47 · CI failed · Approved"
            try {
                for (first in listOf(true, false)) {
                    runDesktopComposeUiTest(950, 725) {
                        setContent {
                            val dialog = rememberCoroutineScope()
                            val model =
                                remember {
                                    DashboardModel(
                                        copies,
                                        dialog,
                                        journal = journal,
                                        verifier = verifier,
                                        pulls = client,
                                        monitor = monitor,
                                    ) {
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
                                    mapOf(local.path to null),
                                    DashboardActions(model::dispatch, {}, {}) { _, _ -> },
                                )
                            }
                        }
                        awaitLabel("Worktree agents…")
                        if (!first) {
                            awaitLabel(badge)
                            onNodeWithText(badge).performScrollTo().assertIsDisplayed()
                            onRoot().saveUiArtifacts("integration-monitor-dashboard")
                            onNodeWithText(badge).performClick()
                            awaitLabel("Stop watching")
                            onNodeWithText("Back to dashboard").performClick()
                            awaitLabel(badge)
                        }
                        onNodeWithText("Task history").performClick()
                        onNodeWithText("Integration history…").performClick()
                        awaitLabel("GitHub PR #47")
                        if (!first) onNodeWithText(badge).assertIsDisplayed()
                        onNodeWithText("GitHub PR #47").performClick()
                        if (first) {
                            awaitLabel("Watch PR")
                            onNodeWithText("Watch PR").performClick()
                            awaitLabel("Stop watching")
                            commands.pull =
                                commands.sample().copy(
                                    reviewDecision = "APPROVED",
                                    statusCheckRollup = listOf(PullCheck("Build", conclusion = "FAILURE")),
                                )
                            onNodeWithText("Refresh").performClick()
                            awaitLabel("CI failed")
                            onNodeWithText("Approved").assertIsDisplayed()
                        } else {
                            awaitLabel("Stop watching")
                            onNodeWithText("Stop watching").performClick()
                            awaitLabel("Watch PR")
                        }
                    }
                }
                assertTrue(monitor.state.value.isEmpty())
                assertEquals(listOf("CI failed", "PR approved"), center.notifications.value.map { it.title })
                assertEquals(0, commands.reads)
                assertEquals(0, commands.pushes)
                assertTrue(commands.posts.isEmpty())
            } finally {
                project.cancel()
            }
        }
}
