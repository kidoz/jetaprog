package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.CheckpointPlan
import su.kidoz.jetaprog.app.agent.CheckpointSkip
import su.kidoz.jetaprog.app.agent.FileSnapshot
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentProductivityUiTest {
    private val main = AgentCheckoutSummary(AgentCheckout.MAIN, "Main", "main", "/store", active = true)
    private val review =
        AgentCheckoutSummary(
            AgentCheckout.WORKTREE,
            "Worktree",
            "fix/tax",
            "/tax",
            taskName = "Apply tax rules",
            pendingFiles = 2,
            statusLabel = "Review ready",
        )
    private val request =
        review.copy(
            path = "/shipping",
            branch = "fix/shipping",
            taskName = "Validate postal codes",
            status = AgentSessionStatus.WAITING_APPROVAL,
            statusLabel = "Waiting for approval",
            activitySummary = "Run the shipping tests?",
            pendingFiles = 0,
            unseen = true,
        )
    private val failed =
        review.copy(
            path = "/cart",
            branch = "fix/cart",
            taskName = "Recalculate totals",
            failedCheck = true,
            pendingFiles = 0,
        )
    private val done =
        review.copy(
            path = "/help",
            branch = "docs/checkout",
            taskName = "Update checkout guide",
            pendingFiles = 0,
            unseen = true,
            finished = true,
        )
    private val switcher = AgentWorkspaceSwitcherState(main, worktrees = listOf(done, review, failed, request))
    private val opened = mutableListOf<Pair<String, ActivityTarget>>()
    private val sidebar = AgentTaskSidebarState { path, target -> opened += path to target }
    private val links = mutableListOf<String>()
    private val actions =
        AgentWorkspaceSwitcherActions(
            onSelectCheckout = {},
            onActivity = {},
            onCompareTasks = {},
            onParallelAgents = { links += "runs" },
            onUsage = { links += "usage" },
            onProjects = { links += "projects" },
        )
    private val diff =
        Block.Diff(
            "edit",
            "Order.kt",
            "src/Order.kt",
            1,
            1,
            listOf(
                DiffLine(14, '-', "val total = subtotal", DiffLineKind.REMOVED),
                DiffLine(14, '+', "val total = subtotal + tax", DiffLineKind.ADDED),
            ),
            DiffDecision.PROPOSED,
            "/store/src/Order.kt",
            "val total = subtotal",
            "val total = subtotal + tax",
            writeConfirmed = true,
        )
    private val check =
        Block.Tool(
            "test",
            "Test checkout",
            "execute",
            "",
            ToolStatus.OK,
            "12 tests passed",
            false,
            command = "./gradlew test",
            exitCode = 0,
            checkRevision = 0,
            durationMillis = 3200,
        )
    private val session =
        AgentUiState(
            workspacePath = main.path,
            agentName = "Codex",
            availableAgents = listOf(AgentOption("codex", "Codex"), AgentOption("local", "Local assistant")),
            connection = AgentConnection.CONNECTED,
            telemetry =
                AgentSessionTelemetry(
                    title = "Include tax in totals",
                    contextUsed = 19_200,
                    contextSize = 128_000,
                    cost = AgentCost(0.16, "USD"),
                ),
            composerInput = "Check edge cases before we merge.",
            turns =
                listOf(
                    Turn.User("u", "Include local tax when calculating the order total.", "2m"),
                    Turn
                        .Agent(
                            "a",
                            "now",
                            listOf(
                                Block.Approval(
                                    "permit",
                                    "Run tests",
                                    null,
                                    resolved = true,
                                    decisionLabel = "Allowed once",
                                ),
                                diff,
                                check,
                                Block.Text("reply", "The order total now includes local tax."),
                            ),
                        ),
                ),
        )

    @Test
    fun projectDragOnlyAttachesInsideOriginalComposer() =
        runDesktopComposeUiTest(1140, 750) {
            val drag = AgentFileDrag()
            val file = File("/store/Order total.kt")
            val intents = mutableListOf<AgentIntent>()
            val owner = mutableStateOf("one")
            setContent {
                JetaProgTheme {
                    CompositionLocalProvider(LocalAgentFileDrag provides drag) {
                        Row {
                            Text("File source", Modifier.projectFileDrag(file))
                            AgentSurfaceContent(session.copy(activeRecordId = owner.value), { intents += it }, true)
                        }
                    }
                }
            }
            val source = onNodeWithText("File source")
            val start = source.fetchSemanticsNode().boundsInRoot.center
            val end = onNodeWithContentDescription("Agent prompt").fetchSemanticsNode().boundsInRoot.center

            fun startDrag() {
                source.performMouseInput {
                    updatePointerTo(center)
                    press()
                    moveTo(center + (end - start))
                }
            }
            startDrag()
            source.performMouseInput {
                moveTo(center)
                release()
            }
            assertTrue(intents.none { it is AgentIntent.AttachPaths })
            startDrag()
            source.performMouseInput { release() }
            assertEquals(
                listOf(AgentIntent.AttachPaths(listOf(file.path), "one")),
                intents.filterIsInstance<AgentIntent.AttachPaths>(),
            )
            startDrag()
            runOnIdle { owner.value = "two" }
            waitForIdle()
            source.performMouseInput { release() }
            assertEquals(1, intents.filterIsInstance<AgentIntent.AttachPaths>().size)
        }

    @Test
    fun paletteRoutesCommandsFilesAgentsAndTasks() {
        for (dark in listOf(true, false)) {
            val intents = mutableListOf<AgentIntent>()
            val layout = AgentTaskSidebarState { path, target -> opened += path to target }
            runDesktopComposeUiTest(1360, 850) {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(
                            session,
                            { intents += it },
                            true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = layout,
                            fileSearch = { _, _ ->
                                PaletteFiles(listOf(MentionMatch("Order.kt", "/store/src/Order.kt")))
                            },
                        )
                    }
                }

                fun search(query: String) {
                    onNodeWithContentDescription("Agent command palette").performClick()
                    onNodeWithContentDescription("Search agent workspace")
                        .assertIsFocused()
                        .performTextReplacement(query)
                }
                search("Order.kt")
                mainClock.advanceTimeBy(300)
                onNodeWithText("Attach to draft").assertIsDisplayed()
                onNodeWithContentDescription("Search agent workspace").performKeyInput {
                    pressKey(Key.DirectionDown)
                    pressKey(Key.Enter)
                }
                assertEquals(AgentIntent.AttachPaths(listOf("/store/src/Order.kt"), null), intents.last())
                search("Local assistant")
                onNodeWithContentDescription("Search agent workspace").performKeyInput { pressKey(Key.Enter) }
                assertEquals(AgentIntent.SelectAgent("local"), intents.last())
                search("fix/tax")
                onNodeWithContentDescription("Search agent workspace").performKeyInput { pressKey(Key.Enter) }
                assertEquals("/tax", opened.last().first)
                onNodeWithContentDescription("Agent command palette").performClick()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Search agent workspace")))
                    .saveUiArtifacts("productivity-palette-$dark")
                onNodeWithText("Execution timeline").performClick()
                onNodeWithContentDescription("Filter timeline").assertIsDisplayed()
                onNodeWithContentDescription("Jump to Completed · ./gradlew test").assertIsDisplayed()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("productivity-timeline-$dark")
                onNodeWithContentDescription("Jump to Completed · ./gradlew test").performClick()
                onAllNodesWithText("Branch")[0].performClick()
                onNode(isRoot() and hasAnyDescendant(hasText("Create branch")))
                    .saveUiArtifacts("productivity-branch-$dark")
                onNodeWithText("Create branch").performClick()
                assertEquals(AgentIntent.BranchFrom("u", null), intents.last())
            }
        }
    }

    @Test
    fun restoreStartsUncheckedAndOnlyAppliesSelectedFiles() {
        val path = "/store/src/Order.kt"
        val added = "/store/src/Fixture.kt"
        val plan =
            CheckpointPlan(
                listOf(path to FileSnapshot(true, diff.oldText), added to FileSnapshot(false, null)),
                listOf("/store/src/Cart.kt" to CheckpointSkip.CHANGED),
                true,
            )
        val preview =
            CheckpointPreview(
                "u",
                null,
                plan,
                mapOf(
                    path to FileSnapshot(true, diff.newText),
                    added to FileSnapshot(true, "fixture"),
                ),
            )
        for (dark in listOf(true, false)) {
            val intents = mutableListOf<AgentIntent>()
            runDesktopComposeUiTest(1280, 800) {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(session.copy(checkpointPreview = preview), { intents += it }, true)
                    }
                }
                onNodeWithText("Restore selected (0)").assertIsNotEnabled()
                onNodeWithContentDescription("Delete src/Fixture.kt").assertIsDisplayed()
                onNodeWithContentDescription("Replace src/Order.kt").performClick()
                onNodeWithText("Changed or unsaved · src/Cart.kt").assertIsDisplayed()
                onNode(isRoot() and hasAnyDescendant(hasText("Restore selected (1)")))
                    .saveUiArtifacts("productivity-preview-$dark")
                onNodeWithText("Restore selected (1)").performClick()
                assertEquals(AgentIntent.ApplyCheckpoint(preview, setOf(path)), intents.last())
            }
        }
    }

    @Test
    fun nextMessageShowsMeasuredAndDraftContextSeparately() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(1120, 740) {
                val model =
                    session.copy(
                        contextVisible = true,
                        instructionPreview = ProjectInstructionPreview(text = "Use integer cents for money."),
                        composerAttachments = listOf(ComposerAttachment("Order.kt", "src/Order.kt")),
                    )
                setContent { JetaProgTheme(darkTheme = dark) { AgentSurfaceContent(model, {}, true) } }
                onNodeWithText("Draft characters", substring = true).assertIsDisplayed()
                onNode(isRoot() and hasAnyDescendant(hasText("Conversation usage")))
                    .saveUiArtifacts("productivity-context-$dark")
            }
        }
    }

    @Test
    fun resizeByKeyboardAndRestoreProjectPreferences() =
        runDesktopComposeUiTest(1440, 840) {
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        session,
                        {},
                        true,
                        workspaceSwitcher = switcher,
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            val original = sidebar.preferences()
            onNodeWithContentDescription("Resize agent tasks")
                .performSemanticsAction(SemanticsActions.RequestFocus)
                .performKeyInput { pressKey(Key.DirectionRight) }
            onNodeWithContentDescription("Resize agent inspector")
                .performSemanticsAction(SemanticsActions.RequestFocus)
                .performKeyInput { pressKey(Key.DirectionLeft) }
            onNodeWithContentDescription("Inspect files").performClick()
            runOnIdle {
                val saved = sidebar.preferences()
                assertTrue(saved.tasks > original.tasks && saved.inspector > original.inspector)
                val copy = AgentTaskSidebarState { _, _ -> }
                copy.restoreLayout(saved)
                assertEquals(saved, copy.preferences())
                assertEquals(InspectorPage.FILES, copy.page)
            }
        }
}
