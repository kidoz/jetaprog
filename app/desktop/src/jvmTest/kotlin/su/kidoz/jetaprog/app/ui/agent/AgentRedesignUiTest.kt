package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Covers the redesigned task panel, docked overflow menu, and composer ergonomics. */
@OptIn(ExperimentalTestApi::class)
class AgentRedesignUiTest {
    @Test
    fun perspectiveTaskPanelSurfacesUsageNoticesPermissionsAndToggleInBothThemes() {
        for (dark in listOf(true, false)) {
            val intents = mutableListOf<AgentIntent>()
            val state = mutableStateOf(perspectiveTelemetryState())
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(1000.dp, 720.dp)) {
                            AgentSurfaceContent(
                                state = state.value,
                                dispatch = {
                                    intents += it
                                    if (it == AgentIntent.ToggleTaskPanel) {
                                        state.value = state.value.copy(taskPanelVisible = !state.value.taskPanelVisible)
                                    }
                                },
                                showRail = true,
                            )
                        }
                    }
                }
                onNodeWithText("Refactor parser").assertIsDisplayed()
                onNodeWithText("32k/200k · 16%").assertDoesNotExist()
                onNodeWithText("32k / 200k").assertIsDisplayed()
                onNodeWithText("Cost · $0.142").assertIsDisplayed()
                onNodeWithText("Rate limit approaching").assertIsDisplayed()
                onNodeWithText("1 protocol issue").assertIsDisplayed()
                // Reader.kt appears in the diff card and as a clickable row in the task panel.
                onAllNodesWithText("Reader.kt").assertCountEquals(2)[1].assertIsDisplayed().performClick()
                assertTrue(AgentIntent.ReviewPath("/projects/jetaprog/src/Reader.kt") in intents)
                onRoot().saveUiArtifacts("agent-perspective-panel-$dark")

                onNodeWithText("USAGE").performClick()
                onNodeWithText("32k/200k · 16%").assertIsDisplayed()
                onNodeWithText("32k / 200k").assertDoesNotExist()
                onNodeWithContentDescription("Toggle task panel").assertIsDisplayed().performClick()
                onNodeWithText("32k / 200k").assertDoesNotExist()
                onNodeWithText("32k/200k · 16%").assertIsDisplayed()
            }
        }
    }

    @Test
    fun taskPanelKeepsUsageWithoutALimitAndOpensCommandEvidence() =
        runComposeUiTest {
            val command = Block.Tool("run", "Run tests", "execute", "", ToolStatus.OK, null, false, exitCode = 0)
            val state =
                AgentUiState(
                    telemetry = AgentSessionTelemetry(contextUsed = 32_000),
                    turns = listOf(Turn.Agent("turn", "now", listOf(command))),
                )
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(1000.dp, 720.dp)) {
                        AgentSurfaceContent(state, { intents += it }, showRail = true)
                    }
                }
            }
            onNodeWithText("32k").assertIsDisplayed()
            onNodeWithText("EVIDENCE").performClick()
            assertEquals(AgentIntent.RevealChecks(true), intents.last())
        }

    @Test
    fun dockedOverflowExposesUsageNoticesAndPermissions() {
        val intents = mutableListOf<AgentIntent>()
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(420.dp, 640.dp)) {
                        AgentSurfaceContent(
                            state = perspectiveTelemetryState().copy(docked = true),
                            dispatch = { intents += it },
                            showRail = false,
                        )
                    }
                }
            }
            onNodeWithContentDescription("More options").assertIsDisplayed().performClick()
            onNodeWithText("Review changes").assertIsDisplayed()
            onNodeWithText("Inspect context").assertIsDisplayed()
            onNodeWithText("32k / 200k").assertIsDisplayed()
            onNodeWithContentDescription("Edit files permission").assertIsDisplayed()
            onAllNodes(isRoot())[1].saveUiArtifacts("agent-docked-overflow-dark")
            onNodeWithText("Review changes").performClick()
            assertTrue(AgentIntent.ShowReview in intents)
        }
    }

    @Test
    fun overflowCountsOnlyDistinctPendingFilesAndKeepsReviewAfterResolution() =
        runComposeUiTest {
            val base = perspectiveTelemetryState().copy(docked = true)
            val turn = base.turns.last() as Turn.Agent
            val diff = turn.blocks.single() as Block.Diff
            val settled =
                (1..4).map { index ->
                    diff.copy(
                        id = "settled-$index",
                        fileName = "Other$index.kt",
                        absolutePath = "/projects/jetaprog/src/Other$index.kt",
                        decision = if (index == 4) DiffDecision.REJECTED else DiffDecision.ACCEPTED,
                    )
                }
            val files = mutableStateOf(settled + diff + diff.copy(id = "another-edit"))
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(420.dp, 640.dp)) {
                        val state = base.copy(turns = listOf(turn.copy(blocks = files.value)))
                        AgentSurfaceContent(state, {}, showRail = false)
                    }
                }
            }
            onNodeWithText("Review changes (1)").assertIsDisplayed()
            onNodeWithContentDescription("More options").performClick()
            onNodeWithText("1 pending").assertIsDisplayed()
            runOnIdle { files.value = settled + diff.copy(decision = DiffDecision.ACCEPTED) }
            onNodeWithText("1 pending").assertDoesNotExist()
            onNodeWithText("Review changes").assertIsDisplayed()
        }

    @Test
    fun composerAddContextMenuAndPromptRecallAndMentionTabNavigationWork() {
        val intents = mutableListOf<AgentIntent>()
        val state =
            mutableStateOf(
                AgentUiState(
                    connection = AgentConnection.CONNECTED,
                    turns =
                        listOf(
                            Turn.User("u1", "First prompt", "1m"),
                            Turn.User("u2", "Second prompt", "now"),
                        ),
                    editorAvailability = AgentEditorAvailability.SELECTION,
                    mentionFiles = listOf(MentionMatch("Reader.kt", "src/Reader.kt")),
                ),
            )
        runComposeUiTest {
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(480.dp, 480.dp)) {
                        AgentSurfaceContent(
                            state = state.value,
                            dispatch = { intent ->
                                intents += intent
                                if (intent is AgentIntent.SetComposerInput) {
                                    state.value = state.value.copy(composerInput = intent.text)
                                }
                            },
                            showRail = false,
                        )
                    }
                }
            }
            // Add context menu exposes the current file and path browser.
            onNodeWithContentDescription("Add context").assertIsDisplayed().performClick()
            onNodeWithText("Current file").assertIsDisplayed().performClick()
            assertTrue(AgentIntent.AttachCurrentFile in intents)

            // Up/Down in empty draft recalls prior user messages.
            val prompt = onNodeWithContentDescription("Agent prompt")
            prompt.performClick()
            prompt.performKeyInput { pressKey(Key.DirectionUp) }
            assertEquals("Second prompt", state.value.composerInput)
            prompt.performKeyInput { pressKey(Key.DirectionUp) }
            assertEquals("First prompt", state.value.composerInput)
            prompt.performKeyInput { pressKey(Key.DirectionDown) }
            assertEquals("Second prompt", state.value.composerInput)

            // Typing @ opens mention menu; Tab accepts highlighted row.
            runOnIdle { state.value = state.value.copy(composerInput = "@Rea") }
            prompt.performKeyInput { pressKey(Key.DirectionDown) }
            onNodeWithText("Current file").assertIsSelected()
            prompt.performKeyInput { pressKey(Key.DirectionUp) }
            prompt.performKeyInput { pressKey(Key.Tab) }
            assertTrue(AgentIntent.AttachMention(path = "src/Reader.kt", label = "Reader.kt") in intents)
        }
    }

    private fun perspectiveTelemetryState(): AgentUiState =
        AgentUiState(
            connection = AgentConnection.CONNECTED,
            workspacePath = "/projects/jetaprog",
            protocolIssues = 1,
            telemetry =
                AgentSessionTelemetry(
                    title = "Refactor parser",
                    usage = "Context: 32000 / 200000 tokens · Session cost: 0.142 USD",
                    contextUsed = 32_000,
                    contextSize = 200_000,
                    cost = AgentCost(0.142, "USD"),
                    noticeItems = listOf(AgentNotice("warning", "Rate limit approaching", "80% window used.")),
                    compactions = listOf(AgentCompaction("c1", "completed", "Summarized 18 turns.")),
                ),
            reviewCounts = mapOf("/projects/jetaprog/src/Reader.kt" to ReviewDelta(4, 1)),
            turns =
                listOf(
                    Turn.User("u1", "Clean up EOF handling", "1m"),
                    Turn.Agent(
                        "a1",
                        "now",
                        listOf(
                            Block.Diff(
                                id = "d1",
                                fileName = "Reader.kt",
                                path = "src",
                                added = 4,
                                removed = 1,
                                lines = listOf(DiffLine(12, '+', "if (eof) return null", DiffLineKind.ADDED)),
                                decision = DiffDecision.PROPOSED,
                                absolutePath = "/projects/jetaprog/src/Reader.kt",
                                oldText = "",
                            ),
                        ),
                    ),
                ),
        )
}
