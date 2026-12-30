package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentInboxUiTest {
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
            "src",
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
                            listOf(diff, check, Block.Text("reply", "The order total now includes local tax.")),
                        ),
                ),
        )

    @Test
    fun inboxAndInspectorKeepTheDraftAndRouteToSpecificSessions() {
        for (dark in listOf(true, false)) {
            sidebar.reset()
            opened.clear()
            links.clear()
            val intents = mutableListOf<AgentIntent>()
            runDesktopComposeUiTest(1360, 850) {
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        AgentSurfaceContent(
                            session,
                            { intents += it },
                            true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = sidebar,
                        )
                    }
                }
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("inbox-workspace-$dark")
                onNodeWithContentDescription("Search tasks").performTextReplacement("tax")
                onNodeWithContentDescription("Agent Inbox").performClick()
                onNodeWithContentDescription("Search inbox").assertIsFocused()
                onNodeWithText("Inbox (4)").assertIsDisplayed()
                onNodeWithText("Run the shipping tests?").assertIsDisplayed()
                onNodeWithContentDescription("Inspect files").performClick()
                onNodeWithContentDescription("Inspect files").assertIsSelected()
                onNodeWithText("IDE recorded a write").assertIsDisplayed()
                onNodeWithText("+ val total = subtotal + tax").assertIsDisplayed()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("inbox-files-$dark")
                onNodeWithText("Open review").performClick()
                assertEquals(AgentIntent.ReviewPath(diff.absolutePath), intents.last())
                onNodeWithContentDescription("Inspect files")
                    .performClick()
                    .assertIsFocused()
                    .performKeyInput { pressKey(Key.DirectionRight) }
                onNodeWithContentDescription("Inspect checks").assertIsFocused().assertIsSelected()
                onNodeWithText("Terminal output", substring = true).assertIsDisplayed()
                onNodeWithText("Exit code 0 reported", substring = true).assertIsDisplayed()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("inbox-checks-$dark")
                onNodeWithText("Open all checks").performClick()
                assertEquals(AgentIntent.RevealChecks(true), intents.last())
                onNodeWithContentDescription("Inspect usage").performClick()
                onNodeWithText("Inspect prompt context").performClick()
                assertEquals(AgentIntent.ShowContext, intents.last())
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("inbox-usage-$dark")
                onNodeWithText("View request").performClick()
                onNodeWithText("View checks").performClick()
                onNodeWithText("Review 2 files").performClick()
                onNodeWithText("View result").performClick()
                assertEquals(
                    listOf(
                        request.path to ActivityTarget.CHAT,
                        failed.path to ActivityTarget.CHECKS,
                        review.path to ActivityTarget.REVIEW,
                        done.path to ActivityTarget.CHAT,
                    ),
                    opened,
                )
                onNodeWithContentDescription("Browse tasks").performClick()
                onNodeWithContentDescription("Search tasks").assertTextContains("tax")
                onNodeWithContentDescription("Agent prompt").assertTextContains(session.composerInput)
                onNodeWithText("Projects").performClick()
                onNodeWithText("Parallel runs").performClick()
                onNodeWithText("All costs").performClick()
                assertEquals(listOf("projects", "runs", "usage"), links)
            }
        }
    }

    @Test
    fun keyboardNavigationDoesNotRetargetAnEntryThatDisappears() =
        runDesktopComposeUiTest(1200, 780) {
            val current = mutableStateOf(switcher)
            sidebar.pinned = false
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        session,
                        {},
                        true,
                        workspaceSwitcher = current.value,
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            runOnIdle { sidebar.requestInbox() }
            val search = onNodeWithContentDescription("Search inbox").assertIsFocused()
            search.performKeyInput { pressKey(Key.DirectionDown) }
            current.value = switcher.copy(worktrees = listOf(review, request))
            search.performKeyInput { pressKey(Key.Enter) }
            assertTrue(opened.isEmpty())
            search.performTextReplacement("shipping tests")
            search.performKeyInput { pressKey(Key.Enter) }
            assertEquals(listOf(request.path to ActivityTarget.CHAT), opened)
            search.performKeyInput { pressKey(Key.Escape) }
            search.assertTextContains("")
            current.value = switcher.copy(worktrees = listOf(done.copy(unseen = false)))
            onNodeWithText("You're all caught up").assertIsDisplayed()
            search.performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("Search tasks").assertIsDisplayed()
        }

    @Test
    fun compactInspectorAndInboxRestoreTheComposer() {
        for (wide in listOf(false, true)) {
            runDesktopComposeUiTest(if (wide) 710 else 360, 650) {
                val model = session.copy(turns = emptyList())
                setContent {
                    JetaProgTheme(darkTheme = wide) {
                        AgentSurfaceContent(
                            model,
                            {},
                            wide,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions = actions,
                            taskSidebar = sidebar,
                        )
                    }
                }
                val icon = if (wide) "Toggle task panel" else "Inspect session"
                onNodeWithContentDescription(icon).performClick()
                onNodeWithContentDescription("Close inspector").assertIsFocused()
                onNodeWithContentDescription("Inspect files").performClick()
                onNodeWithText("No recorded edits", substring = true).assertIsDisplayed()
                onNodeWithContentDescription("Inspect checks").performClick()
                onNodeWithText("No commands recorded", substring = true).assertIsDisplayed()
                onNodeWithContentDescription("Inspect usage").performClick()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("inbox-compact-$wide")
                onNodeWithContentDescription("Close inspector").performClick()
                onNodeWithContentDescription("Agent inspector").assertDoesNotExist()
                runOnIdle { sidebar.requestInbox() }
                onNodeWithContentDescription("Search inbox").assertIsFocused()
                onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                    .saveUiArtifacts("inbox-search-$wide")
                onNodeWithContentDescription("Search inbox").performKeyInput { pressKey(Key.Escape) }
                onNodeWithContentDescription("Agent prompt").assertTextContains(session.composerInput)
            }
        }
    }

    @Test
    fun filePreviewsKeepDistinctPathsAndExcludeStaleText() =
        runDesktopComposeUiTest(360, 640) {
            val other =
                diff.copy(
                    id = "other",
                    path = "test",
                    absolutePath = "/store/test/Order.kt",
                    writeConfirmed = false,
                )
            val state = mutableStateOf(session.copy(turns = listOf(Turn.Agent("a", "now", listOf(diff, other)))))
            val events = mutableListOf<AgentIntent>()
            setContent {
                JetaProgTheme {
                    AgentInspector(state.value, emptyList(), { events += it })
                }
            }
            onNodeWithContentDescription("Inspect files").performClick()
            onNodeWithText("IDE recorded a write").assertIsDisplayed()
            onNodeWithText("Next file").performClick()
            onNodeWithText("Agent-reported edit").assertIsDisplayed()
            onNodeWithText("Open review").performClick()
            assertEquals(listOf<AgentIntent>(AgentIntent.ReviewPath(other.absolutePath)), events)
            val missing = other.copy(previewAvailable = false)
            state.value = state.value.copy(turns = listOf(Turn.Agent("a", "now", listOf(missing))))
            onNodeWithText("Preview unavailable").assertIsDisplayed()
            onNodeWithText("+ val total = subtotal + tax").assertDoesNotExist()
        }

    @Test
    fun tinyDockStillOffersTheInboxAndKeyboardSelection() =
        runDesktopComposeUiTest(200, 300) {
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        session,
                        {},
                        false,
                        workspaceSwitcher = switcher,
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            onNodeWithContentDescription("Show tasks").performClick()
            onNodeWithContentDescription("Agent Inbox").assertIsDisplayed().performClick()
            onNodeWithContentDescription("Search inbox").performTextReplacement("cart")
            onNodeWithText("Recalculate totals").assertIsDisplayed()
            onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                .saveUiArtifacts("inbox-tiny")
            onNodeWithContentDescription("Search inbox").performKeyInput { pressKey(Key.Enter) }
            assertEquals(listOf(failed.path to ActivityTarget.CHECKS), opened)
            onNodeWithContentDescription("Search inbox").assertDoesNotExist()
        }

    @Test
    fun quietUpdatesCanBeDismissedWithoutMarkingTheTaskSeen() =
        runDesktopComposeUiTest(1220, 770) {
            val current = mutableStateOf(switcher.copy(worktrees = listOf(done, failed)))
            setContent {
                JetaProgTheme {
                    AgentSurfaceContent(
                        session,
                        {},
                        true,
                        workspaceSwitcher = current.value,
                        workspaceSwitcherActions = actions,
                        taskSidebar = sidebar,
                    )
                }
            }
            onNodeWithText("View checks").assertIsDisplayed()
            onNodeWithContentDescription("Dismiss update").performClick()
            onNodeWithText("View result").assertIsDisplayed()
            onNodeWithContentDescription("Dismiss update").performClick()
            onNodeWithText("View result").assertDoesNotExist()
            onNodeWithText("Inbox (2)").assertIsDisplayed()
            current.value = switcher.copy(worktrees = listOf(request, failed))
            onNodeWithContentDescription("Dismiss update").assertDoesNotExist()
            onNode(isRoot() and hasAnyDescendant(hasContentDescription("Agent prompt")))
                .saveUiArtifacts("inbox-notification")
            onNodeWithText("+1 more").performClick()
            onNodeWithContentDescription("Search inbox").assertIsFocused()
            onNodeWithText("+1 more").assertDoesNotExist()
            assertTrue(opened.isEmpty())
        }
}
