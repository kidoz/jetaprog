package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.WorkspaceChange
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Click-to-annotate on workspace diffs, and `path:line` jumps into the editor. */
@OptIn(ExperimentalTestApi::class)
class AgentDiffAnnotationUiTest {
    private companion object {
        const val DIFF_PREVIEW =
            "Working-tree changes\n" +
                "@@ -10,3 +10,4 @@ fun readToken() {\n" +
                " val head = buffer.peek()\n" +
                "-return parse(head)\n" +
                "+if (head == null) return Token.EOF\n" +
                "+return parse(head)\n" +
                " }"
    }

    @Test
    fun clickingThenExtendingALineSavesARangeCommentInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val state =
                    mutableStateOf(
                        AgentUiState(
                            workspacePath = "/project",
                            reviewVisible = true,
                            reviewScope = ReviewScope.WORKSPACE,
                            workspaceReview =
                                WorkspaceReviewState(
                                    files = listOf(WorkspaceChange("src/Reader.kt", ' ', 'M')),
                                    revision = 0,
                                    preExistingPaths = emptySet(),
                                    previewPath = "src/Reader.kt",
                                    preview = DIFF_PREVIEW,
                                ),
                        ),
                    )
                val intents = mutableListOf<AgentIntent>()
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(420.dp, 760.dp).background(LocalIntelliJColors.current.background)) {
                            AgentSurfaceContent(
                                state.value,
                                dispatch = { intent ->
                                    intents += intent
                                    when (intent) {
                                        is AgentIntent.AddReviewComment -> {
                                            state.value =
                                                state.value.copy(
                                                    reviewComments =
                                                        state.value.reviewComments +
                                                            ReviewComment(
                                                                "c${state.value.reviewComments.size}",
                                                                intent.path,
                                                                intent.lines,
                                                                intent.text,
                                                                ReviewScope.WORKSPACE,
                                                            ),
                                                )
                                        }

                                        is AgentIntent.RemoveReviewComment -> {
                                            state.value =
                                                state.value.copy(
                                                    reviewComments =
                                                        state.value.reviewComments.filterNot { it.id == intent.id },
                                                )
                                        }

                                        else -> {
                                            // Navigation and connect intents are recorded in [intents].
                                        }
                                    }
                                },
                                showRail = false,
                            )
                        }
                    }
                }
                // File row jumps straight to the file in the editor.
                onNodeWithContentDescription("Open src/Reader.kt in editor").performClick()
                assertTrue(AgentIntent.OpenFileLocation("src/Reader.kt") in intents)

                // Line 12 is the added `return parse(head)`; a click anchors a single-line selection.
                onNodeWithContentDescription("Annotate src/Reader.kt:12").performScrollTo().performClick()
                onNodeWithText("Annotate · src/Reader.kt:12").assertIsDisplayed()

                // The explicit extend action grows the selection to the next annotatable line (13).
                onNodeWithContentDescription("Extend selection to next line").performClick()
                onNodeWithText("Annotate · src/Reader.kt:12-13").assertIsDisplayed()

                // The annotation bar can also jump straight to the selected line in the editor.
                onNodeWithContentDescription("Open src/Reader.kt:12 in editor").performClick()
                assertTrue(AgentIntent.OpenFileLocation("src/Reader.kt", 12) in intents)

                onNodeWithContentDescription("Inline review comment").performTextInput("Handle EOF")
                onNodeWithText("Save comment").assertIsEnabled().performClick()
                assertTrue(AgentIntent.AddReviewComment("src/Reader.kt", "12-13", "Handle EOF") in intents)

                // The saved note is pinned beneath the preview and reflected on the file row.
                onNodeWithText("src/Reader.kt:12-13").assertIsDisplayed()
                onNodeWithText("Handle EOF").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-diff-annotation-${if (dark) "dark" else "light"}")

                onNodeWithContentDescription("Remove inline comment").performClick()
                assertTrue(AgentIntent.RemoveReviewComment("c0") in intents)
            }
        }
    }

    @Test
    fun ledgerLocationLinkJumpsToTheEditorLineWithoutTogglingTheRow() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(480.dp, 760.dp)) {
                        AgentSurfaceContent(
                            AgentUiState(
                                connection = AgentConnection.CONNECTED,
                                turns =
                                    listOf(
                                        Turn.Agent(
                                            id = "a1",
                                            timeLabel = "now",
                                            blocks =
                                                listOf(
                                                    Block.Tool(
                                                        id = "read",
                                                        name = "Read Reader.kt",
                                                        kind = "read",
                                                        args = "",
                                                        status = ToolStatus.OK,
                                                        result = null,
                                                        expanded = false,
                                                        locations =
                                                            listOf(
                                                                Block.ToolLocation(
                                                                    path = "/project/src/Reader.kt",
                                                                    line = 12,
                                                                ),
                                                            ),
                                                    ),
                                                ),
                                        ),
                                    ),
                            ),
                            { intents += it },
                            false,
                        )
                    }
                }
            }
            // A completed tool group starts collapsed; expand it to expose its location link.
            onNodeWithText("Ran 1 tool").performScrollTo().performClick()
            onNodeWithContentDescription("Open Reader.kt:12 in editor").performScrollTo().performClick()
            assertTrue(AgentIntent.OpenFileLocation("/project/src/Reader.kt", 12) in intents)
            assertFalse(AgentIntent.ToggleToolCall("read") in intents)
        }

    @Test
    fun proposedDiffGutterAnnotatesIntoReviewFeedback() =
        runComposeUiTest {
            val intents = mutableListOf<AgentIntent>()
            val state =
                mutableStateOf(
                    AgentUiState(
                        connection = AgentConnection.CONNECTED,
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
                                                added = 1,
                                                removed = 0,
                                                lines =
                                                    listOf(
                                                        DiffLine(
                                                            11,
                                                            ' ',
                                                            "val head = buffer.peek()",
                                                            DiffLineKind.CONTEXT,
                                                        ),
                                                        DiffLine(12, '+', "return parse(head)", DiffLineKind.ADDED),
                                                    ),
                                                decision = DiffDecision.PROPOSED,
                                                absolutePath = "/project/src/Reader.kt",
                                                oldText = null,
                                            ),
                                        ),
                                ),
                            ),
                    ),
                )
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(480.dp, 760.dp).background(LocalIntelliJColors.current.background)) {
                        AgentSurfaceContent(
                            state.value,
                            dispatch = { intent ->
                                intents += intent
                                if (intent == AgentIntent.ShowReview) {
                                    state.value = state.value.copy(reviewVisible = true)
                                }
                            },
                            false,
                        )
                    }
                }
            }
            onNodeWithContentDescription("Annotate Reader.kt:12").performScrollTo().performClick()
            // The gutter click opens review and hands the exact line to the feedback card.
            assertTrue(AgentIntent.ShowReview in intents)
            onNodeWithText("Hide feedback").assertIsDisplayed()
            onNodeWithContentDescription("Line or range (for example 12-18)").assertTextEquals("12")
        }
}
