package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.GitHubIssue
import su.kidoz.jetaprog.app.agent.WorktreePlan
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentActivityUiTest {
    private val task =
        AgentCheckoutSummary(
            AgentCheckout.WORKTREE,
            "Worktree",
            "jetaprog/postal",
            "/project/postal",
            title = "Validate postal codes",
            unseen = true,
            status = AgentSessionStatus.WAITING_APPROVAL,
            statusLabel = "Waiting for approval",
            isRunning = true,
            activitySummary = "Run tests",
        )

    @Test
    fun questionsTakePriorityOverChecksAndRestoredFailuresStayQuiet() {
        val history =
            task.copy(
                status = AgentSessionStatus.FAILED,
                historicalFailure = true,
                isRunning = false,
                pendingFiles = 1,
            )
        val restored = SessionActivity(history)
        assertEquals(false, ActivityFilter.FAILED.matches(restored))
        assertEquals(ActivityTarget.REVIEW, restored.primaryTarget())
        assertEquals(StatusTone.NEUTRAL, checkoutStatusTone(history))
        val question = SessionActivity(history.copy(waitingForInput = true, failedCheck = true))
        assertTrue(ActivityFilter.WAITING.matches(question))
        assertTrue(ActivityFilter.FAILED.matches(question))
        assertTrue(ActivityFilter.REVIEW.matches(question))
        assertEquals(ActivityTarget.CHAT, question.primaryTarget())
        assertEquals(StatusTone.WARNING, checkoutStatusTone(question.summary))
        assertEquals(ActivityTarget.CHECKS, SessionActivity(history.copy(failedCheck = true)).primaryTarget())
    }

    @Test
    fun filtersFollowLiveStateAndActionsStayOnTheSelectedTask() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val failed =
                    task.copy(
                        path = "/project/tax",
                        branch = "jetaprog/tax",
                        title = "Apply tax rules",
                        unseen = false,
                        status = AgentSessionStatus.IDLE,
                        statusLabel = "Idle",
                        isRunning = false,
                        pendingFiles = 2,
                        failedCheck = true,
                        activitySummary = null,
                    )
                val done =
                    failed.copy(
                        path = "/project/catalog",
                        title = "Import catalog",
                        branch = "jetaprog/catalog",
                        pendingFiles = 0,
                        failedCheck = false,
                    )
                val rows =
                    mutableStateOf(
                        listOf(
                            SessionActivity(task),
                            SessionActivity(failed, reviewed = 3),
                            SessionActivity(done, finished = true),
                        ),
                    )
                val opened = mutableListOf<Pair<String, ActivityTarget>>()
                val alerts = mutableStateOf(false)
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        val width = if (dark) Dimensions.dialogFilePickerWidth else Dimensions.popupCompletionWidth
                        Box(Modifier.width(width.dp)) {
                            ActivityDialog(rows.value, alerts.value, { alerts.value = it }, {}) { row, target ->
                                opened += row.summary.path to target
                            }
                        }
                    }
                }
                onNodeWithText("Desktop alerts", substring = true).performClick()
                runOnIdle { assertTrue(alerts.value) }
                onRoot().saveUiArtifacts("agent-activity-$dark")
                onNodeWithContentDescription("Search activity").performTextReplacement("JETAPROG/POST")
                onNodeWithText("All 1").assertIsDisplayed()
                onNodeWithText("Failed 0").assertIsDisplayed()
                onNodeWithText("Needs you 1").performClick()
                onNodeWithContentDescription("Clear task search").performClick()
                onNodeWithText("View request").performScrollTo().performClick()
                runOnIdle { rows.value = rows.value.drop(1) }
                onNodeWithText("No sessions in this group").assertIsDisplayed()
                onNodeWithText("Failed 1").performClick()
                onNodeWithText("3 of 5 reviewed").performScrollTo().assertIsDisplayed()
                onNodeWithText("Failed checks").performScrollTo().performClick()
                onNodeWithText("Review (2)").performScrollTo().performClick()
                onNodeWithText("Finished 1").performClick()
                onNodeWithText("Import catalog").assertIsDisplayed()
                runOnIdle {
                    assertEquals(
                        listOf(
                            task.path to ActivityTarget.CHAT,
                            failed.path to ActivityTarget.CHECKS,
                            failed.path to ActivityTarget.REVIEW,
                        ),
                        opened,
                    )
                }
            }
        }
    }

    @Test
    fun issueMustBeLoadedAndReviewedBeforeCreation() =
        runComposeUiTest {
            val plan = WorktreePlan("/repo", AgentWorktree("/repo/task", "task"), mapOf("HEAD" to "1234"), emptyList())
            val issue = GitHubIssue(42, "Handle empty input", "https://github.com/example/repo/issues/42", "OPEN")
            val created = mutableListOf<Pair<GitHubIssue?, String>>()
            setContent {
                JetaProgTheme {
                    NewWorktreeDialog(
                        prepare = { Result.success(plan) },
                        lookup = { _, number ->
                            if (number == "#42") {
                                Result.success(issue)
                            } else {
                                Result.failure(IllegalStateException("Retry"))
                            }
                        },
                        create = { ready, _, name ->
                            created += ready.issue to name
                            Result.success(ready.tree)
                        },
                        onDismiss = {},
                    )
                }
            }
            onNodeWithText("Start from a GitHub issue").performClick()
            onNodeWithText("Create worktree").assertIsNotEnabled()
            onAllNodes(hasSetTextAction())[0].performTextReplacement("#404")
            onNodeWithText("Load issue").performClick()
            onNodeWithText("Retry").assertIsDisplayed()
            onAllNodes(hasSetTextAction())[0].performTextReplacement("#42")
            onNodeWithText("Load issue").performClick()
            onNodeWithText(issue.url).assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-issue-task")
            assertTrue(created.isEmpty())
            onNodeWithText("Create worktree").performScrollTo().performClick()
            runOnIdle {
                assertEquals(issue, created.single().first)
                assertEquals(issue.label, created.single().second)
            }
        }

    @Test
    fun dismissAndOpenAreDistinctDesktopActions() =
        runComposeUiTest {
            val clicked = mutableListOf<String>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.width(Dimensions.notificationWidth.dp)) {
                        DesktopAlertCard("Approval requested", { clicked += "open" }, { clicked += "dismiss" })
                    }
                }
            }
            onRoot().saveUiArtifacts("agent-desktop-alert")
            onNodeWithText("Dismiss").performClick()
            onNodeWithText("Open session").performClick()
            runOnIdle { assertEquals(listOf("dismiss", "open"), clicked) }
        }
}
