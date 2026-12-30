package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Covers the tool-call ledger grouping, reasoning disclosure, and duration formatting. */
@OptIn(ExperimentalTestApi::class)
class AgentTranscriptLedgerUiTest {
    private companion object {
        const val THOUGHT = "I should check the parser first\nand then run the tests."
    }

    @Test
    fun consecutiveToolsFormOneGroupAndOtherBlocksKeepTheirPlace() {
        val read = tool("read", status = ToolStatus.OK)
        val edit = tool("edit", status = ToolStatus.OK)
        val run = tool("run", status = ToolStatus.OK)
        val blocks =
            listOf<Block>(
                Block.Text("t1", "First", streaming = false),
                read,
                edit,
                Block.Diff("d1", "A.kt", "", 1, 0, emptyList(), DiffDecision.PROPOSED, "/p/A.kt", null),
                run,
                Block.Text("t2", "Second", streaming = false),
            )
        val runs = groupToolBlocks(blocks)
        assertEquals(5, runs.size)
        assertEquals(listOf(read, edit), (runs[1] as BlockRun.Tools).group.tools)
        assertEquals(listOf(run), (runs[3] as BlockRun.Tools).group.tools)
        assertTrue(runs[0] is BlockRun.Single && runs[2] is BlockRun.Single && runs[4] is BlockRun.Single)
    }

    @Test
    fun groupOpensItselfWhileRunningOrAfterFailure() {
        assertFalse(ToolGroup(listOf(tool("a", status = ToolStatus.OK))).openByDefault)
        assertTrue(ToolGroup(listOf(tool("a", status = ToolStatus.RUNNING))).openByDefault)
        assertTrue(
            ToolGroup(listOf(tool("a", status = ToolStatus.OK), tool("b", status = ToolStatus.FAILED))).openByDefault,
        )
    }

    @Test
    fun groupLabelCarriesCountAndTotalDuration() {
        val ok = tool("a", status = ToolStatus.OK, durationMillis = 250L)
        assertEquals("Ran 1 tool · 250ms", ToolGroup(listOf(ok)).label)
        assertEquals(
            "Ran 2 tools · 1.2s",
            ToolGroup(listOf(ok, tool("b", status = ToolStatus.OK, durationMillis = 950L))).label,
        )
        assertEquals("Ran 1 tool", ToolGroup(listOf(tool("c", status = ToolStatus.OK))).label)
    }

    @Test
    fun durationFormattingIsStable() {
        assertEquals("", formatDuration(0L))
        assertEquals(" · 5ms", formatDuration(5L))
        assertEquals(" · 1.0s", formatDuration(1_000L))
        assertEquals(" · 12.3s", formatDuration(12_345L))
    }

    @Test
    fun ledgerRendersToolsAndCollapsesReasoningOnceCompleteInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(480.dp, 760.dp)) {
                            AgentSurfaceContent(state = ledgerState(), dispatch = { intents += it }, showRail = false)
                        }
                    }
                }
                // A group containing a failure opens by itself so the error is not hidden.
                onNodeWithText(
                    "Ran 2 tools · 1.3s",
                ).performScrollTo().assertIsDisplayed().assert(hasStateDescription("Expanded"))
                onNodeWithContentDescription(
                    "Read Reader.kt tool call",
                ).assertIsDisplayed().assert(hasStateDescription("Collapsed"))
                onNodeWithText("Reader.kt:12").assertIsDisplayed()
                onNodeWithContentDescription("Running tests tool call").assertIsDisplayed()
                onNodeWithText("exit 1").assertIsDisplayed()
                onNodeWithText("View command checks").performClick()
                assertEquals(AgentIntent.RevealChecks(true), intents.last())
                onRoot().saveUiArtifacts("agent-failed-command-$dark")

                // Reasoning is complete, so it starts collapsed: only its first line is the summary.
                onNodeWithText(
                    "Thinking",
                ).performScrollTo().assertIsDisplayed().assert(hasStateDescription("Collapsed"))
                onNodeWithText("I should check the parser first").assertIsDisplayed()
                onNodeWithText("and then run the tests.").assertDoesNotExist()
                onNodeWithText("Thinking").performScrollTo().performClick()
                onNodeWithText("Thinking").assert(hasStateDescription("Expanded"))
                // The reasoning body sits in a SelectionContainer, whose merged node carries the full text.
                onNodeWithText(THOUGHT, substring = true).performScrollTo().assertIsDisplayed()

                // Collapsing the group hides its rows.
                onNodeWithText("Ran 2 tools · 1.3s").performScrollTo().performClick()
                onNodeWithContentDescription("Read Reader.kt tool call").assertDoesNotExist()

                onRoot().saveUiArtifacts("agent-ledger-$dark")
            }
        }
    }

    private fun tool(
        id: String,
        status: ToolStatus,
        durationMillis: Long? = null,
    ): Block.Tool =
        Block.Tool(
            id = id,
            name = if (id == "read") "Read Reader.kt" else "Running tests",
            kind = if (id == "read") "read" else "execute",
            args = "",
            status = status,
            result = null,
            expanded = false,
            durationMillis = durationMillis,
            exitCode = if (id == "run") 1 else null,
            locations =
                if (id == "read") {
                    listOf(Block.ToolLocation(path = "/project/src/Reader.kt", line = 12))
                } else {
                    emptyList()
                },
        )

    private fun ledgerState(): AgentUiState =
        AgentUiState(
            connection = AgentConnection.CONNECTED,
            turns =
                listOf(
                    Turn.User(id = "u1", text = "Fix the parser", timeLabel = "now"),
                    Turn.Agent(
                        id = "a1",
                        timeLabel = "now",
                        blocks =
                            listOf(
                                Block.Text(
                                    "think",
                                    THOUGHT,
                                    thought = true,
                                ),
                                tool("read", ToolStatus.OK, durationMillis = 300L),
                                tool("run", ToolStatus.FAILED, durationMillis = 1_000L),
                                Block.Text("answer", "The parser handles EOF."),
                            ),
                    ),
                ),
        )
}
