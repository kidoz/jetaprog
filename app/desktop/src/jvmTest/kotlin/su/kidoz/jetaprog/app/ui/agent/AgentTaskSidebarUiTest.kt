package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.AgentKeptWorktree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentTaskSidebarUiTest {
    private val main =
        AgentCheckoutSummary(
            AgentCheckout.MAIN,
            "Main",
            "main",
            "/shop",
            active = true,
            title = "Review checkout flow",
        )
    private val postal =
        AgentCheckoutSummary(
            AgentCheckout.WORKTREE,
            "Worktree",
            "fix/postal",
            "/trees/postal",
            taskName = "Validate postal codes",
            title = "Address form",
            isRunning = true,
            status = AgentSessionStatus.WAITING_APPROVAL,
            statusLabel = "Waiting for approval",
            unseen = true,
            pendingFiles = 2,
            ciFailed = true,
            pullLabel = "#42 · CI failed",
        )
    private val tax =
        AgentCheckoutSummary(
            AgentCheckout.WORKTREE,
            "Worktree",
            "fix/tax",
            "/trees/tax",
            taskName = "Apply tax rules",
            failedCheck = true,
            pendingFiles = 1,
        )
    private val kept = AgentKeptWorktree(AgentWorktree("/trees/old", "fix/archive", "Archived checkout"), 3)
    private val switcher = AgentWorkspaceSwitcherState(main, worktrees = listOf(postal, tax), kept = listOf(kept))
    private val destinations = mutableListOf<Pair<String, ActivityTarget>>()
    private val selected = mutableListOf<String>()
    private val sidebar = AgentTaskSidebarState { path, target -> destinations += path to target }
    private val actions =
        AgentWorkspaceSwitcherActions(
            onSelectCheckout = { selected += it.name },
            onSelectWorktree = { selected += it },
            onReopenWorktree = { selected += "reopen $it" },
            onCreateWorktree = { selected += "create" },
            onActivity = { selected += "activity" },
        )
    private val conversation =
        AgentUiState(
            connection = AgentConnection.CONNECTED,
            workspacePath = main.path,
            telemetry = AgentSessionTelemetry(title = main.title, contextUsed = 16_000, contextSize = 128_000),
            composerInput = "Check edge cases before sending",
            turns =
                listOf(
                    Turn.User("u", "What still needs my attention?", "2m"),
                    Turn
                        .Agent(
                            "a",
                            "now",
                            listOf(Block.Text("t", "The address form needs a decision. Tax tests failed.")),
                        ),
                ),
        )

    @Test
    fun wideSidebarRoutesIndependentActionsAndKeepsTheDraftInBothThemes() {
        for (dark in listOf(true, false)) {
            runDesktopComposeUiTest(1240, 740) {
                destinations.clear()
                selected.clear()
                sidebar.pinned = null
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(
                            conversation,
                            {},
                            true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = sidebar,
                        )
                    }
                }
                onNodeWithContentDescription("Task /shop").assertIsSelected()
                onNodeWithContentDescription("Agent prompt").assertTextContains(conversation.composerInput)
                onRoot().saveUiArtifacts("agent-tasks-wide-$dark")
                onNodeWithContentDescription("Task /trees/postal").performClick()
                onNodeWithText("2 pending").performClick()
                onNodeWithText("#42 · CI failed").performClick()
                onNodeWithText("Checks").performClick()
                assertEquals(
                    listOf(
                        postal.path to ActivityTarget.CHAT,
                        postal.path to ActivityTarget.REVIEW,
                        postal.path to ActivityTarget.GITHUB,
                        tax.path to ActivityTarget.CHECKS,
                    ),
                    destinations,
                )
                assertTrue(selected.isEmpty())
                onNodeWithContentDescription("Task /trees/tax").performClick()
                onNodeWithContentDescription("Task /shop").performClick()
                onNodeWithContentDescription("Task /trees/old").performClick()
                onNodeWithContentDescription("New worktree").performClick()
                onNodeWithContentDescription("Agent Activity Center").performClick()
                assertEquals(listOf(tax.path, "MAIN", "reopen /trees/old", "create", "activity"), selected)
                onNodeWithContentDescription("Hide tasks").performClick()
                onNodeWithContentDescription("Search tasks").assertDoesNotExist()
                onNodeWithContentDescription("Show tasks").performClick()
                onNodeWithContentDescription("Agent prompt").assertTextContains(conversation.composerInput)
                onNodeWithContentDescription("Search tasks").assertIsDisplayed()
            }
        }
    }

    @Test
    fun filtersFollowLiveDecisionsAndKeepSearchAcrossCheckoutSwitches() =
        runDesktopComposeUiTest(1140, 720) {
            val current = mutableStateOf(switcher)
            setContent {
                JetaProgTheme {
                    key(current.value.active.path) {
                        AgentSurfaceContent(
                            conversation.copy(
                                workspacePath = current.value.active.path,
                                telemetry = conversation.telemetry.copy(title = current.value.active.title),
                            ),
                            {},
                            true,
                            workspaceSwitcher = current.value,
                            workspaceSwitcherActions = actions,
                            taskSidebar = sidebar,
                        )
                    }
                }
            }
            onNodeWithText("All (4)").performClick()
            onNodeWithText("Unseen (1)").performClick()
            onNodeWithContentDescription("Task /trees/postal").performClick()
            runOnIdle {
                val seen = postal.copy(active = true, unseen = false)
                current.value = switcher.copy(main = main.copy(active = false), worktrees = listOf(seen, tax))
            }
            onNodeWithText("Seen").assertIsDisplayed()
            onNodeWithText("Unseen (0)").performClick()
            onNodeWithText("All (4)").performClick()
            onNodeWithText("All (4)").performClick()
            onNodeWithText("Unseen (0)").performClick()
            onNodeWithText("No matching tasks").assertIsDisplayed()
            onNodeWithText("Clear search and filters").performClick()
            runOnIdle { current.value = switcher }
            onNodeWithText("All (4)").performClick()
            onNodeWithText("Failed (2)").performClick()
            onNodeWithContentDescription("Task /shop").assertDoesNotExist()
            onNodeWithContentDescription("Task /trees/postal").assertIsDisplayed()
            val search = onNodeWithContentDescription("Search tasks")
            search.performTextReplacement("ADDRESS")
            onNodeWithText("Failed (1)").assertIsDisplayed()
            runOnIdle {
                val answered = postal.copy(status = AgentSessionStatus.RUNNING, statusLabel = "Running", active = true)
                current.value = switcher.copy(main = main.copy(active = false), worktrees = listOf(answered, tax))
            }
            onNodeWithContentDescription("Task /trees/postal").assertIsSelected()
            search.assertTextContains("ADDRESS")
            onNodeWithText("Failed (1)").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-tasks-filtered")
            onNodeWithText("GitHub #42").performClick()
            assertEquals(listOf(postal.path to ActivityTarget.CHAT, postal.path to ActivityTarget.GITHUB), destinations)
            onNodeWithContentDescription("Clear task search").performClick()
            search.assertIsFocused()
            onNodeWithText("Failed (2)").assertIsDisplayed()
            search.performTextReplacement("no match")
            onNodeWithText("No matching tasks").assertIsDisplayed()
            onNodeWithText("Clear search and filters").performClick()
            onNodeWithText("All (4)").assertIsDisplayed()
            onNodeWithContentDescription("Task /shop").assertIsDisplayed()
        }

    @Test
    fun dockUsesKeyboardSearchWithoutRedirectingClosedRows() =
        runDesktopComposeUiTest(320, 560) {
            val current = mutableStateOf(switcher)
            setContent {
                JetaProgTheme(darkTheme = false) {
                    AgentSurfaceContent(
                        conversation,
                        {},
                        false,
                        workspaceSwitcher = current.value,
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            onNodeWithContentDescription("Show tasks").performClick()
            val search = onNodeWithContentDescription("Search tasks").assertIsFocused()
            onRoot().saveUiArtifacts("agent-tasks-dock")
            search.performTextReplacement("fix/")
            search.performKeyInput { pressKey(Key.DirectionDown) }
            runOnIdle {
                val closed = AgentKeptWorktree(AgentWorktree(tax.path, "fix/tax"))
                current.value = switcher.copy(worktrees = listOf(postal), kept = listOf(kept, closed))
            }
            search.performKeyInput { pressKey(Key.Enter) }
            assertTrue(selected.isEmpty() && destinations.isEmpty())
            search.performTextReplacement("/trees/old")
            search.performKeyInput { pressKey(Key.Enter) }
            assertEquals(listOf("reopen /trees/old"), selected)
            search.assertDoesNotExist()
            onNodeWithContentDescription("Show tasks").performClick()
            search.performKeyInput { pressKey(Key.Escape) }
            search.assertDoesNotExist()
            onNodeWithContentDescription("Agent prompt").assertTextContains(conversation.composerInput)
        }

    @Test
    fun aSingleFolderStartsCollapsedAndDoesNotOfferWorktreeCreationWithoutGit() =
        runDesktopComposeUiTest(1140, 720) {
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        conversation,
                        {},
                        true,
                        workspaceSwitcher = AgentWorkspaceSwitcherState(main, isGitRepository = false),
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            onNodeWithContentDescription("Search tasks").assertDoesNotExist()
            onNodeWithContentDescription("Show tasks").performClick()
            onNodeWithText("All (1)").assertIsDisplayed()
            onNodeWithContentDescription("New worktree").assertDoesNotExist()
            onNodeWithContentDescription("Task /shop").assertIsSelected()
        }

    @Test
    fun smallDockKeepsTheApprovalAndStopAvailableAfterTaskSearch() =
        runDesktopComposeUiTest(200, 236) {
            val request =
                Block.Approval(
                    "test",
                    "Run tests",
                    "./gradlew test",
                    choices = listOf(ApprovalChoice("once", "Allow once", ApprovalChoiceRole.ALLOW_ONCE)),
                )
            val busy =
                conversation.copy(
                    isStreaming = true,
                    turns = listOf(Turn.Agent("agent", "", listOf(request))),
                    queuedPrompts = listOf(QueuedFollowUp("Next", emptyList(), id = "queued")),
                )
            val intents = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    AgentSurfaceContent(
                        busy,
                        { intents += it },
                        false,
                        workspaceSwitcher = switcher.copy(main = checkoutSummary(AgentCheckout.MAIN, busy, true)),
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            onNodeWithContentDescription("Show tasks").assertIsDisplayed().performClick()
            onNodeWithContentDescription("Search tasks").performKeyInput { pressKey(Key.Escape) }
            onRoot().saveUiArtifacts("agent-tasks-return")
            onNodeWithContentDescription("Active workspace").assertIsDisplayed()
            onNodeWithText("Review request").assertIsDisplayed()
            onNodeWithContentDescription("Agent prompt").assertIsDisplayed()
            onNodeWithText("Stop").assertIsDisplayed().performClick()
            assertEquals(AgentIntent.Stop, intents.last())
        }

    @Test
    fun resizingPreservesTheSidebarPreferenceAndSearch() =
        runDesktopComposeUiTest(1240, 740) {
            val narrow = mutableStateOf(false)
            setContent {
                JetaProgTheme {
                    Box(if (narrow.value) Modifier.size(200.dp, 236.dp) else Modifier.size(1240.dp, 740.dp)) {
                        AgentSurfaceContent(
                            conversation,
                            {},
                            true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = sidebar,
                        )
                    }
                }
            }
            onNodeWithContentDescription("Search tasks").performTextReplacement("tax")
            runOnIdle { narrow.value = true }
            onNodeWithContentDescription("Show tasks").performClick()
            onNodeWithContentDescription("Search tasks").assertTextContains("tax")
            onNodeWithContentDescription("Task /trees/tax").assertIsDisplayed()
            onRoot().saveUiArtifacts("agent-tasks-compact")
            onNodeWithContentDescription("Hide tasks").performClick()
            runOnIdle { narrow.value = false }
            onNodeWithContentDescription("Search tasks").assertTextContains("tax")
        }
}
