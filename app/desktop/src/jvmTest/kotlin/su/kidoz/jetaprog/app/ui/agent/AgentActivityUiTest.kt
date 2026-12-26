package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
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
