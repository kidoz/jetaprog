package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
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

}
