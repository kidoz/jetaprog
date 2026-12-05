package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals

/** The surface asks what to do with a running agent before it leaves its conversation. */
@OptIn(ExperimentalTestApi::class)
class AgentSwitchPromptUiTest {
    @Test
    fun aNewChatOffersStopOrAWorktreeInBothThemes() =
        runComposeUiTest {
            for (dark in listOf(true, false)) {
                val intents = mutableListOf<AgentIntent>()
                show(AgentSwitchPrompt(worktreeAvailable = true), darkTheme = dark, onDispatch = { intents += it })

                onNodeWithText("Agent is still working").assertIsDisplayed()
                onNodeWithText(
                    "A new chat here stops the agent in this one. Its messages are saved to History, but the " +
                        "running task is cut short.",
                ).assertIsDisplayed()
                onAllNodesWithText("Start in worktree").assertCountEquals(1)
                onNodeWithText("Stop and switch").assertIsDisplayed()
                onNodeWithText("Cancel").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-switch-prompt-${if (dark) "dark" else "light"}")
            }
        }

    @Test
    fun choosingTheWorktreeLeavesTheDecisionToTheViewModel() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            show(AgentSwitchPrompt(worktreeAvailable = true), onDispatch = { intents += it })

            onNodeWithText("Start in worktree").performClick()

            runOnIdle { assertEquals(listOf(AgentIntent.SwitchInWorktree), decisions(intents)) }
        }

    @Test
    fun stoppingAndCancellingEachDispatchTheirOwnIntent() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            show(AgentSwitchPrompt(recordId = "saved"), onDispatch = { intents += it })

            onNodeWithText(
                "Opening another conversation stops the agent in this one. Its messages are saved to History, " +
                    "but the running task is cut short.",
            ).assertIsDisplayed()
            onNodeWithText("Start in worktree").assertDoesNotExist()
            onNodeWithText("Cancel").performClick()
            onNodeWithText("Stop and switch").performClick()

            runOnIdle {
                assertEquals(listOf(AgentIntent.CancelSwitch, AgentIntent.StopAndSwitch), decisions(intents))
            }
        }

    @Test
    fun aProjectWithoutGitIsNotOfferedAWorktree() =
        runComposeUiTest {
            show(AgentSwitchPrompt(worktreeAvailable = true), isGitRepository = false)

            onNodeWithText("Start in worktree").assertDoesNotExist()
            onNodeWithText("Stop and switch").assertIsDisplayed()
        }

    @Test
    fun theHeaderStaysCoveredUntilTheUserDecides() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            show(AgentSwitchPrompt(worktreeAvailable = true), onDispatch = { intents += it })

            // The scrim over the header answers the click, not the button underneath.
            onNodeWithContentDescription("New chat").performClick()

            runOnIdle { assertEquals(listOf(AgentIntent.CancelSwitch), decisions(intents)) }
        }

    /** The surface connects on first composition; only the answers to the prompt matter here. */
    private fun decisions(intents: List<AgentIntent>): List<AgentIntent> =
        intents.filter { it != AgentIntent.EnsureConnected }

    private fun ComposeUiTest.show(
        prompt: AgentSwitchPrompt,
        darkTheme: Boolean = true,
        isGitRepository: Boolean = true,
        onDispatch: (AgentIntent) -> Unit = {},
    ) {
        setContent {
            JetaProgTheme(darkTheme = darkTheme) {
                Box(
                    Modifier
                        .size(640.dp, 640.dp)
                        .background(LocalIntelliJColors.current.background),
                ) {
                    AgentSurfaceContent(
                        state = AgentUiState(isStreaming = true, switchPrompt = prompt),
                        dispatch = onDispatch,
                        showRail = false,
                        workspaceSwitcher =
                            AgentWorkspaceSwitcherState(
                                main = AgentCheckoutSummary(checkout = AgentCheckout.MAIN, label = "Main"),
                                isGitRepository = isGitRepository,
                            ),
                    )
                }
            }
        }
    }
}
