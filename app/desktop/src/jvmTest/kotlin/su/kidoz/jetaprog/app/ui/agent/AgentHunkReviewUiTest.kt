package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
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
import kotlin.test.assertTrue

/** Covers the per-file hunk drawer and its Keep hunk / Revert hunk actions. */
@OptIn(ExperimentalTestApi::class)
class AgentHunkReviewUiTest {
    private val hunks =
        mapOf(
            "/project/src/Reader.kt" to
                listOf(
                    AgentReviewHunk(
                        index = 0,
                        header = "@@ -3 +3 @@",
                        oldLines = listOf("return parse(head)"),
                        newLines = listOf("if (head == null) return Token.EOF", "return parse(head)"),
                    ),
                    AgentReviewHunk(
                        index = 1,
                        header = "@@ -9 +10 @@",
                        oldLines = listOf("val old = 1"),
                        newLines = listOf("val replacement = 2"),
                    ),
                ),
        )

    @Test
    fun drawerExpandsAndDispatchesPerHunkDecisionsInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val intents = mutableListOf<AgentIntent>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(460.dp, 760.dp).background(LocalIntelliJColors.current.background)) {
                            AgentSurfaceContent(
                                state =
                                    AgentUiState(
                                        connection = AgentConnection.CONNECTED,
                                        workspacePath = "/project",
                                        reviewVisible = true,
                                        reviewFileHunks = hunks,
                                        turns =
                                            listOf(
                                                Turn.Agent(
                                                    id = "a1",
                                                    timeLabel = "now",
                                                    blocks =
                                                        listOf(
                                                            Block.Diff(
                                                                id = "d1",
                                                                fileName = "Reader.kt",
                                                                path = "src",
                                                                added = 2,
                                                                removed = 1,
                                                                lines = emptyList(),
                                                                decision = DiffDecision.PROPOSED,
                                                                absolutePath = "/project/src/Reader.kt",
                                                                oldText = null,
                                                            ),
                                                        ),
                                                ),
                                            ),
                                    ),
                                dispatch = { intents += it },
                                showRail = false,
                            )
                        }
                    }
                }
                // The first patch is visible immediately. Disclosure still toggles by keyboard or pointer.
                onNodeWithText("2 hunks").performScrollTo().assertIsDisplayed()
                onNodeWithText("2 hunks").performClick()
                onNodeWithText("Keep hunk").assertDoesNotExist()

                onNodeWithText("2 hunks").performClick()
                onNodeWithText("@@ -3 +3 @@").performScrollTo().assertIsDisplayed()
                onNodeWithText("Review individually").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-hunk-review-${if (dark) "dark" else "light"}")

                // Each hunk carries its own actions, addressed by stable index.
                onAllNodesWithText("Keep hunk")[0].performScrollTo().performClick()
                assertTrue(AgentIntent.KeepReviewHunk("/project/src/Reader.kt", 0) in intents)
                onAllNodesWithText("Revert hunk")[1].performScrollTo().performClick()
                assertTrue(AgentIntent.RevertReviewHunk("/project/src/Reader.kt", 1) in intents)

                // The file-level actions remain available alongside the per-hunk ones.
                onNodeWithText("Keep file").performScrollTo().assertIsDisplayed()
                onNodeWithText("Revert file").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun aFileWithoutSafeHunksOffersOnlyFileLevelReview() =
        runComposeUiTest {
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(460.dp, 760.dp).background(LocalIntelliJColors.current.background)) {
                        AgentSurfaceContent(
                            state =
                                AgentUiState(
                                    connection = AgentConnection.CONNECTED,
                                    workspacePath = "/project",
                                    reviewVisible = true,
                                    // No hunks recorded: a created or diverged file.
                                    reviewFileHunks = emptyMap(),
                                    turns =
                                        listOf(
                                            Turn.Agent(
                                                id = "a1",
                                                timeLabel = "now",
                                                blocks =
                                                    listOf(
                                                        Block.Diff(
                                                            id = "d1",
                                                            fileName = "Generated.kt",
                                                            path = "src",
                                                            added = 3,
                                                            removed = 0,
                                                            lines = emptyList(),
                                                            decision = DiffDecision.PROPOSED,
                                                            absolutePath = "/project/src/Generated.kt",
                                                            oldText = null,
                                                        ),
                                                    ),
                                            ),
                                        ),
                                ),
                            dispatch = {},
                            showRail = false,
                        )
                    }
                }
            }
            onNodeWithText("Keep file").performScrollTo().assertIsDisplayed()
            onNodeWithText("Revert file").performScrollTo().assertIsDisplayed()
            onNodeWithText("hunks").assertDoesNotExist()
            onNodeWithText("Keep hunk").assertDoesNotExist()
        }
}
