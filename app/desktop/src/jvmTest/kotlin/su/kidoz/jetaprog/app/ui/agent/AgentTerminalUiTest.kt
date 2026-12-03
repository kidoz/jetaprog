package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Covers live ACP terminal output blocks, truncation badges, exit chips, and Kill controls. */
@OptIn(ExperimentalTestApi::class)
class AgentTerminalUiTest {
    @Test
    fun liveTerminalStreamsOutputShowsTruncatedBadgeAndKillsWithoutTogglingRowInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                val state =
                    mutableStateOf(
                        AgentUiState(
                            connection = AgentConnection.CONNECTED,
                            workspacePath = "/project",
                            isStreaming = true,
                            turns =
                                listOf(
                                    Turn.User("u1", "Run the desktop tests", "now"),
                                    Turn.Agent(
                                        id = "a1",
                                        timeLabel = "now",
                                        blocks =
                                            listOf(
                                                Block.Tool(
                                                    id = "run-tests",
                                                    name = "Run Gradle tests",
                                                    kind = "execute",
                                                    args = "",
                                                    status = ToolStatus.RUNNING,
                                                    result =
                                                        "> Task :app:desktop:compileKotlinJvm\n" +
                                                            "> Task :app:desktop:jvmTest\n" +
                                                            "AgentTerminalManagerTest PASSED",
                                                    expanded = false,
                                                    command = "./gradlew :app:desktop:jvmTest",
                                                    terminalId = "term-1",
                                                    terminalRunning = true,
                                                    terminalOutputTruncated = true,
                                                ),
                                            ),
                                    ),
                                ),
                        ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(480.dp, 640.dp).background(LocalIntelliJColors.current.background)) {
                            AgentSurfaceContent(
                                state = state.value,
                                dispatch = { intent ->
                                    intents += intent
                                    if (intent is AgentIntent.ToggleToolCall) {
                                        state.value =
                                            state.value.copy(
                                                turns =
                                                    state.value.turns.map { turn ->
                                                        if (turn is Turn.Agent) {
                                                            turn.copy(
                                                                blocks =
                                                                    turn.blocks.map { block ->
                                                                        if (block is Block.Tool &&
                                                                            block.id == intent.blockId
                                                                        ) {
                                                                            block.copy(expanded = !block.expanded)
                                                                        } else {
                                                                            block
                                                                        }
                                                                    },
                                                            )
                                                        } else {
                                                            turn
                                                        }
                                                    },
                                            )
                                    }
                                },
                                showRail = false,
                            )
                        }
                    }
                }
                // Live running terminal auto-displays output, command header, Running + Truncated chips, and Kill button.
                onNodeWithText("$ ./gradlew :app:desktop:jvmTest").performScrollTo().assertIsDisplayed()
                onNodeWithText("Truncated").assertIsDisplayed()
                onNodeWithText("AgentTerminalManagerTest PASSED", substring = true).assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-terminal-live-${if (dark) "dark" else "light"}")

                onNodeWithContentDescription("Kill Run Gradle tests").performClick()
                assertTrue(AgentIntent.KillTerminal("term-1") in intents)
                assertFalse(AgentIntent.ToggleToolCall("run-tests") in intents)

                // Once finished with an error, expanding shows the exit chip and hides the Kill button.
                runOnIdle {
                    val existing =
                        (state.value.turns[1] as Turn.Agent).blocks[0] as Block.Tool
                    state.value =
                        state.value.copy(
                            isStreaming = false,
                            turns =
                                listOf(
                                    state.value.turns[0],
                                    Turn.Agent(
                                        id = "a1",
                                        timeLabel = "now",
                                        blocks =
                                            listOf(
                                                existing.copy(
                                                    status = ToolStatus.FAILED,
                                                    terminalRunning = false,
                                                    exitCode = 1,
                                                    expanded = true,
                                                ),
                                            ),
                                    ),
                                ),
                        )
                }
                onNodeWithContentDescription("Kill Run Gradle tests").assertDoesNotExist()
                onNodeWithText("exit 1").assertIsDisplayed()
            }
        }
    }
}
