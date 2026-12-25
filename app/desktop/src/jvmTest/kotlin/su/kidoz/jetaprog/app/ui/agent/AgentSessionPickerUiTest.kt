package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.WorktreePlan
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentSessionPickerUiTest {
    @Test
    fun pickerKeepsSelectedTargetDuringUpdatesAndNeverRedirectsEnter() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val rows =
                    List(10) { i ->
                        AgentCheckoutSummary(
                            AgentCheckout.WORKTREE,
                            "Worktree",
                            "jetaprog/branch$i",
                            "/project/$i",
                            title = if (i == 9) "Read database" else "Update postal codes",
                            waitingForInput = i in 5..6,
                            statusLabel = if (i in 5..6) "Waiting for input" else "Running",
                            isRunning = true,
                            pendingFiles = if (i == 2) 3 else 0,
                            failedCheck = i == 3,
                        )
                    }
                val sessions = mutableStateOf(rows)
                val opened = mutableListOf<String>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(if (dark) 680.dp else 380.dp, 520.dp)) {
                            SessionPickerDialog(sessions.value, {}) { opened += it.path }
                        }
                    }
                }
                val search = onNode(hasSetTextAction())
                search.performKeyInput { pressKey(Key.DirectionDown) }
                onRoot().saveUiArtifacts("session-picker-$dark")
                runOnIdle {
                    sessions.value =
                        rows.map { if (it.path == "/project/0") it.copy(waitingForInput = true) else it }
                }
                search.performKeyInput { pressKey(Key.Enter) }
                runOnIdle { sessions.value = rows.filterNot { it.path == "/project/6" } }
                search.performKeyInput { pressKey(Key.Enter) }
                search.performTextReplacement("no match")
                onNodeWithText("No matching sessions").assertIsDisplayed()
                search.performTextReplacement("branch9")
                search.performKeyInput { pressKey(Key.Enter) }
                runOnIdle { assertEquals(listOf("/project/6", "/project/9"), opened) }
            }
        }
    }

    @Test
    fun worktreeNameAndBaseArePreviewedBeforeExplicitCreation() =
        runComposeUiTest {
            val tree = AgentWorktree("/repo.worktrees/name", "jetaprog/name")
            val plan = WorktreePlan("/repo", tree, mapOf("HEAD" to "abc123"), listOf(".local"))
            val calls = mutableListOf<String>()
            setContent {
                JetaProgTheme {
                    NewWorktreeDialog({ Result.success(plan) }, { _, ref, name ->
                        calls += "$ref $name"
                        Result.success(tree)
                    }, {})
                }
            }
            onNode(hasSetTextAction()).performTextReplacement("Fix taxes")
            onNodeWithText(tree.path).assertIsDisplayed()
            onRoot().saveUiArtifacts("new-worktree")
            assertTrue(calls.isEmpty())
            onNodeWithText("Create worktree").performClick()
            runOnIdle { assertEquals(listOf("HEAD Fix taxes"), calls) }
        }

    @Test
    fun fixUsesTheDisplayedAttemptAndOnlyExplicitlyIncludesOutput() =
        runComposeUiTest {
            val tool =
                Block.Tool(
                    "tool",
                    "Tests",
                    "execute",
                    "test",
                    ToolStatus.OK,
                    "failure",
                    false,
                    exitCode = 1,
                    checkRevision = 4,
                )
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    AgentChecksSection(
                        listOf(AgentCheck(tool, CheckStatus.FAILED, "turn")),
                        "/repo",
                        expanded = true,
                        owner = "record",
                        dispatch = { intents += it },
                    )
                }
            }
            onNodeWithText("Include output excerpt").performScrollTo().performClick()
            onNodeWithText("Draft fix request").performScrollTo().performClick()
            onRoot().saveUiArtifacts("draft-fix")
            assertEquals(AgentIntent.DraftCheckFix("record", "/repo", "turn", "tool", 4, true), intents.single())
        }

    @Test
    fun resolvedFeedbackCanBeReopened() =
        runComposeUiTest {
            val item = ReviewComment("n", "A.kt", "", "Handle EOF", ReviewScope.AGENT)
            val state = mutableStateOf(AgentUiState(reviewComments = listOf(item)))
            setContent {
                JetaProgTheme {
                    AgentReviewFeedback(state.value, listOf("A.kt"), { intent ->
                        if (intent is AgentIntent.ResolveNote) {
                            state.value =
                                state.value.copy(reviewComments = listOf(item.copy(resolved = intent.resolved)))
                        }
                    })
                }
            }
            onNodeWithText("Review feedback (1)").performClick()
            onNodeWithText("Resolve").performScrollTo().performClick()
            onNodeWithText("Reopen").performScrollTo().performClick()
            onNodeWithText("Resolve").performScrollTo().assertIsDisplayed()
            onRoot().saveUiArtifacts("review-checklist")
        }
}
