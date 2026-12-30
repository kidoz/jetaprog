package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ReviewWorkspaceUiTest {
    private val reader = "/shop/src/Reader.kt"
    private val parser = "/shop/src/Parser.kt"
    private val previous = "fun read(input: String?) {\n    parse(input!!)\n}"
    private val latest = "fun read(input: String?) {\n    val text = input ?: return\n    parse(text)\n}"
    private val draft = "Keep the existing tests."

    private fun edit(
        path: String,
        after: String = latest,
    ) = Block.Diff(
        path,
        path.substringAfterLast('/'),
        "src",
        2,
        1,
        emptyList(),
        DiffDecision.PROPOSED,
        path,
        previous,
        after,
        writeConfirmed = true,
    )

    private val state =
        AgentUiState(
            workspacePath = "/shop",
            activeRecordId = "review",
            connection = AgentConnection.CONNECTED,
            reviewVisible = true,
            composerInput = draft,
            telemetry = AgentSessionTelemetry(title = "Handle empty input"),
            turns =
                listOf(
                    Turn.User("u", "Stop empty input from reaching the parser.", "2m"),
                    Turn.Agent(
                        "a",
                        "now",
                        listOf(
                            Block.Text("reply", "I added an early return and updated the parser."),
                            edit(reader),
                            edit(parser),
                        ),
                    ),
                ),
            reviewContents = mapOf(reader to latest, parser to latest),
            reviewPending = mapOf(reader to previous, parser to previous),
            reviewOriginals = mapOf(reader to previous, parser to previous),
            reviewCounts = mapOf(reader to ReviewDelta(2, 1), parser to ReviewDelta(2, 1)),
            reviewRevisions =
                mapOf(
                    reader to ReviewRevision(feedback = ReviewVersion("fun read(input: String?) = parse(input!!)")),
                    "/shop/src/Token.kt" to ReviewRevision(kept = true, reviewed = ReviewVersion("class Token")),
                ),
        )
    private val switcher =
        AgentWorkspaceSwitcherState(
            checkoutSummary(AgentCheckout.MAIN, state, true, "main")
                .copy(pullLabel = "#42 · CI failed", ciFailed = true),
            AgentCheckoutSummary(
                AgentCheckout.WORKTREE,
                "Worktree",
                "fix/parser",
                "/alt",
                taskName = "Reject invalid input",
            ),
        )

    @Test
    fun reviewInBothThemesKeepsFileActionsAndFeedbackLocal() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(1440, 940) {
                val current = mutableStateOf(state)
                val events = mutableListOf<AgentIntent>()
                val opens = mutableListOf<String>()
                val sidebar = AgentTaskSidebarState { _, _ -> }
                val actions =
                    AgentWorkspaceSwitcherActions(
                        onSelectCheckout = {},
                        onPullRequest = { opens += "PR $it" },
                        onCompareTasks = { opens += "Compare $it" },
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(
                            current.value,
                            { intent ->
                                events += intent
                                if (intent is AgentIntent.SelectReviewFile) {
                                    current.value = current.value.copy(reviewTarget = intent.path)
                                }
                            },
                            true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = sidebar,
                        )
                    }
                }
                val line = "Annotate $reader:2"
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithContentDescription(line).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("1 of 3 reviewed").assertIsDisplayed()
                onNodeWithText("Keep all").assertDoesNotExist()
                onNodeWithContentDescription("Agent prompt").assertTextContains(draft)
                onRoot().saveUiArtifacts("review-workspace-$dark")
                onNodeWithText("GitHub #42 · CI failed").performClick()
                onNodeWithText("Compare tasks").performClick()
                assertEquals(listOf("PR /shop", "Compare /shop"), opens)
                val next = onNodeWithContentDescription("Next review file")
                next.performSemanticsAction(SemanticsActions.RequestFocus)
                next.performKeyInput { pressKey(Key.DirectionRight) }
                assertEquals(parser, current.value.reviewTarget)
                next.performKeyInput { pressKey(Key.MoveEnd) }
                assertEquals("/shop/src/Token.kt", current.value.reviewTarget)
                next.performKeyInput { pressKey(Key.MoveHome) }
                assertEquals(reader, current.value.reviewTarget)
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithContentDescription(line).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithContentDescription(line).performScrollTo().performClick()
                onNodeWithContentDescription("Inline review comment")
                    .performScrollTo()
                    .performTextInput("Cover null input")
                onNodeWithText("Save comment").performScrollTo()
                onRoot().saveUiArtifacts("review-annotation-$dark")
                onNodeWithText("Save comment").performClick()
                assertTrue(AgentIntent.AddReviewComment(reader, "2", "Cover null input") in events)
                assertFalse(events.any { it is AgentIntent.Send || it is AgentIntent.DismissReviewFile })
                onNodeWithContentDescription("Agent prompt").assertTextContains(draft)
                onNodeWithText("Checklist").performScrollTo().performClick()
                onNodeWithText("Since review 2").performScrollTo().assertIsDisplayed()
            }
        }
    }

    @Test
    fun settlingAFileAdvancesToTheNextUnresolvedPathWithoutApplyingAnotherDecision() =
        runDesktopComposeUiTest(950, 770) {
            val current = mutableStateOf(state.copy(reviewTarget = reader))
            val events = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        current.value,
                        { intent ->
                            events += intent
                            if (intent is AgentIntent.AcceptReviewFile) {
                                val kept = edit(reader).copy(decision = DiffDecision.ACCEPTED)
                                val edits = listOf(kept, edit(parser))
                                current.value = current.value.copy(turns = listOf(Turn.Agent("a", "now", edits)))
                            }
                            if (intent is AgentIntent.SelectReviewFile) {
                                current.value = current.value.copy(reviewTarget = intent.path)
                            }
                        },
                        true,
                        workspaceSwitcher = switcher,
                        workspaceSwitcherActions = AgentWorkspaceSwitcherActions({}),
                    )
                }
            }
            onNodeWithText("Keep file").performScrollTo().performClick()
            onNodeWithText("2 of 3 reviewed").performScrollTo().assertIsDisplayed()
            assertEquals(parser, current.value.reviewTarget)
            val decisions = events.filterIsInstance<AgentIntent.AcceptReviewFile>()
            assertEquals(listOf(AgentIntent.AcceptReviewFile(reader)), decisions)
            assertTrue(events.none { it is AgentIntent.DismissReviewFile })
        }

    @Test
    fun dockCanInspectRevisionsAndReturnToTheChecklist() =
        runDesktopComposeUiTest(350, 660) {
            setContent { JetaProgTheme { AgentSurfaceContent(state, {}, false) } }
            onNodeWithText("Diff").performClick()
            waitUntil(timeoutMillis = 5000) {
                onAllNodesWithContentDescription("Annotate $reader:2").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Pending edits").performScrollTo().performClick()
            onNodeWithText("Before feedback").performClick()
            onNodeWithText("Before feedback").performScrollTo().assertIsDisplayed()
            onRoot().saveUiArtifacts("review-workspace-dock")
            onNodeWithText("Checklist").performScrollTo().performClick()
            onNodeWithText("After feedback 1").performScrollTo().assertIsDisplayed()
        }

    @Test
    fun comparisonUsesOnlyAvailableSnapshotsAndDoesNotRedirectOnClose() =
        runDesktopComposeUiTest(1110, 760) {
            val left =
                ReviewTask("/shop", "Handle empty input", "main", "Not run", "#42 · CI failed", state.taskVersions())
            val other =
                state.copy(
                    workspacePath = "/alt",
                    reviewRevisions = emptyMap(),
                    reviewOriginals = mapOf("/alt/src/Reader.kt" to previous),
                    reviewContents = mapOf("/alt/src/Reader.kt" to latest.replace("return", "error(\"empty\")")),
                    turns = listOf(Turn.Agent("b", "now", listOf(edit("/alt/src/Reader.kt")))),
                )
            val right =
                ReviewTask(
                    "/alt",
                    "Reject invalid input",
                    "fix/parser",
                    "Command passed",
                    null,
                    other
                        .taskVersions(),
                )
            val third = right.copy(path = "/third", title = "Try another approach")
            val tasks = mutableStateOf(listOf(left, right, third))
            setContent { JetaProgTheme(darkTheme = true) { CompareTasksDialog("/shop", tasks.value) {} } }
            waitUntil(timeoutMillis = 5000) {
                onAllNodesWithText("Recorded edits · Read-only").fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Same starting text", substring = true).assertIsDisplayed()
            onRoot().saveUiArtifacts("review-compare")
            onNodeWithText("src/Reader.kt").performClick()
            onNodeWithText("src/Parser.kt · Left only").performClick()
            onNodeWithText("No recorded text for", substring = true).assertIsDisplayed()
            runOnIdle { tasks.value = listOf(left, third) }
            onNodeWithText("The selected checkout closed.", substring = true).assertIsDisplayed()
            onNodeWithText("Recorded edits · Read-only").assertDoesNotExist()
        }

    @Test
    fun comparisonRejectsForeignPathsAndBoundsEagerPreviews() {
        val edits = listOf(edit("/shop-other/Reader.kt"), edit("/shop/../Reader.kt"), edit(reader))
        val session = state.copy(turns = listOf(Turn.Agent("a", "now", edits)), reviewRevisions = emptyMap())
        assertEquals(setOf("src/Reader.kt"), session.taskVersions().keys)
        assertFalse("a\n".repeat(501).fitsInlineReview())
        assertFalse("a".repeat(100001).fitsInlineReview())
    }
}
