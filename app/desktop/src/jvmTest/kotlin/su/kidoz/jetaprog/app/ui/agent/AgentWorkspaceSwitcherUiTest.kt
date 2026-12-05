package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers checkout summary derivation, the session tabs of the docked surface, and the perspective workspaces rail. */
@OptIn(ExperimentalTestApi::class)
class AgentWorkspaceSwitcherUiTest {
    @Test
    fun checkoutSummaryDerivesStatusPendingAndBringableCounts() {
        val mainState =
            AgentUiState(
                connection = AgentConnection.CONNECTED,
                workspacePath = "/project",
                isStreaming = true,
                queuedPrompts = listOf(QueuedFollowUp(prompt = "Run tests", attachments = emptyList(), id = "q1")),
                turns = listOf(Turn.User("u1", "Refactor parser", "now")),
            )
        val mainSummary = checkoutSummary(AgentCheckout.MAIN, mainState, active = true, branch = "main")
        assertEquals("Main", mainSummary.label)
        assertEquals("main", mainSummary.branch)
        assertEquals(AgentSessionStatus.RUNNING, mainSummary.status)
        assertEquals("Refactor parser", mainSummary.title)
        assertEquals(1, mainSummary.queuedCount)
        assertEquals(0, mainSummary.bringableFiles)
        assertTrue(mainSummary.isRunning)

        val worktreeState =
            AgentUiState(
                connection = AgentConnection.CONNECTED,
                workspacePath = "/wt",
                turns =
                    listOf(
                        Turn.User("u1", "Add diff annotations", "now"),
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
                                        removed = 0,
                                        lines = emptyList(),
                                        decision = DiffDecision.PROPOSED,
                                        absolutePath = "/wt/src/Reader.kt",
                                        oldText = null,
                                    ),
                                    Block.Diff(
                                        id = "d2",
                                        fileName = "Ignored.kt",
                                        path = "src",
                                        added = 1,
                                        removed = 0,
                                        lines = emptyList(),
                                        decision = DiffDecision.REJECTED,
                                        absolutePath = "/wt/src/Ignored.kt",
                                        oldText = null,
                                    ),
                                ),
                        ),
                    ),
            )
        val worktreeSummary =
            checkoutSummary(AgentCheckout.WORKTREE, worktreeState, active = false, branch = "jetaprog/a1b2c3d4")
        assertEquals("Worktree", worktreeSummary.label)
        assertEquals("jetaprog/a1b2c3d4", worktreeSummary.branch)
        assertEquals(AgentSessionStatus.REVIEW_READY, worktreeSummary.status)
        assertEquals(1, worktreeSummary.pendingFiles)
        assertEquals(1, worktreeSummary.bringableFiles)

        val whileMainRunning = AgentWorkspaceSwitcherState(main = mainSummary, worktree = worktreeSummary)
        assertFalse(whileMainRunning.canBringWorktreeChanges)
        assertTrue(whileMainRunning.canStartWorktree, "a running agent does not stand in the way of another session")
        assertEquals(worktreeSummary, whileMainRunning.background)

        val idleMain = checkoutSummary(AgentCheckout.MAIN, AgentUiState(workspacePath = "/project"), active = true)
        val readyToBring = AgentWorkspaceSwitcherState(main = idleMain, worktree = worktreeSummary)
        assertTrue(readyToBring.canBringWorktreeChanges)
        val noWorktree = AgentWorkspaceSwitcherState(main = idleMain, worktree = null, isGitRepository = true)
        assertTrue(noWorktree.canStartWorktree)
        assertNull(noWorktree.background)
        val nonGit = AgentWorkspaceSwitcherState(main = idleMain, worktree = null, isGitRepository = false)
        assertFalse(nonGit.canStartWorktree)
    }

    @Test
    fun dockedSurfaceShowsSessionTabsAboveTheHeaderInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                var createClicks = 0
                val worktreePaths = mutableListOf<String>()
                val switcher =
                    mutableStateOf(
                        AgentWorkspaceSwitcherState(
                            main =
                                AgentCheckoutSummary(
                                    checkout = AgentCheckout.MAIN,
                                    label = "Main",
                                    branch = "main",
                                    path = "/project",
                                    active = true,
                                    status = AgentSessionStatus.IDLE,
                                    statusLabel = "Idle",
                                    title = "Refactor parser",
                                ),
                            isGitRepository = true,
                        ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(420.dp, 640.dp).background(LocalIntelliJColors.current.background)) {
                            AgentSurfaceContent(
                                state =
                                    AgentUiState(
                                        connection = AgentConnection.CONNECTED,
                                        workspacePath = "/project",
                                    ),
                                dispatch = {},
                                showRail = false,
                                // The plain checkout chip of hosts that list no sessions.
                                checkoutLabel = "Worktree",
                                onSwitchCheckout = {},
                                workspaceSwitcher = switcher.value,
                                workspaceSwitcherActions =
                                    AgentWorkspaceSwitcherActions(
                                        onSelectCheckout = {},
                                        onSelectWorktree = { worktreePaths += it },
                                        onCreateWorktree = { createClicks += 1 },
                                    ),
                            )
                        }
                    }
                }

                // The tab sits above the header, and neither checkout chip competes with it.
                val tab = onNodeWithContentDescription("Switch to Main session").assertIsDisplayed()
                val header = onNodeWithContentDescription("New chat").assertIsDisplayed()
                assertTrue(
                    tab.fetchSemanticsNode().boundsInRoot.bottom <= header.fetchSemanticsNode().boundsInRoot.top,
                    "the tabs come first",
                )
                onNodeWithText("Worktree").assertDoesNotExist()
                onNodeWithContentDescription("Switch workspace checkout").assertDoesNotExist()

                onNodeWithContentDescription("New worktree session").performClick()
                assertEquals(1, createClicks)

                // A worktree that appears gets its own tab and takes over as the selected one.
                runOnIdle {
                    switcher.value =
                        switcher.value.copy(
                            worktrees =
                                listOf(
                                    AgentCheckoutSummary(
                                        checkout = AgentCheckout.WORKTREE,
                                        label = "Worktree",
                                        branch = "jetaprog/a1b2c3d4",
                                        path = "/project-wt",
                                        active = true,
                                        status = AgentSessionStatus.REVIEW_READY,
                                        statusLabel = "Review ready",
                                        title = "Add diff annotations",
                                        pendingFiles = 2,
                                        bringableFiles = 2,
                                    ),
                                ),
                            main = switcher.value.main.copy(active = false),
                        )
                }
                onNodeWithContentDescription("Switch to a1b2c3d4 session").assertIsDisplayed().assertIsSelected()
                onRoot().saveUiArtifacts("agent-session-tabs-surface-${if (dark) "dark" else "light"}")

                onNodeWithContentDescription("Switch to Main session").performClick()
                assertTrue(worktreePaths.isEmpty())
            }
        }
    }

    @Test
    fun aProjectWithNoWorktreeToOfferShowsNoStrip() {
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Box(Modifier.size(420.dp, 640.dp).background(LocalIntelliJColors.current.background)) {
                        AgentSurfaceContent(
                            state =
                                AgentUiState(
                                    connection = AgentConnection.CONNECTED,
                                    workspacePath = "/project",
                                ),
                            dispatch = {},
                            showRail = false,
                            workspaceSwitcher =
                                AgentWorkspaceSwitcherState(
                                    main =
                                        AgentCheckoutSummary(
                                            checkout = AgentCheckout.MAIN,
                                            label = "Main",
                                            path = "/project",
                                            active = true,
                                        ),
                                    isGitRepository = false,
                                ),
                            workspaceSwitcherActions = AgentWorkspaceSwitcherActions(onSelectCheckout = {}),
                        )
                    }
                }
            }

            onNodeWithContentDescription("New worktree session").assertDoesNotExist()
            onNodeWithContentDescription("New chat").assertIsDisplayed()
        }
    }

    @Test
    fun perspectiveTaskPanelDisplaysWorkspacesRailAndBringActionInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val selected = mutableListOf<AgentCheckout>()
                var bringClicks = 0
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main =
                            AgentCheckoutSummary(
                                checkout = AgentCheckout.MAIN,
                                label = "Main",
                                branch = "main",
                                path = "/project",
                                active = true,
                                status = AgentSessionStatus.IDLE,
                                statusLabel = "Idle",
                                title = "Refactor parser",
                            ),
                        worktree =
                            AgentCheckoutSummary(
                                checkout = AgentCheckout.WORKTREE,
                                label = "Worktree",
                                branch = "jetaprog/a1b2c3d4",
                                path = "/project-wt",
                                active = false,
                                status = AgentSessionStatus.REVIEW_READY,
                                statusLabel = "Review ready",
                                title = "Add diff annotations",
                                pendingFiles = 2,
                                bringableFiles = 2,
                            ),
                    )
                setContent {
                    JetaProgTheme(darkTheme = dark) {
                        Box(Modifier.size(1000.dp, 680.dp).background(LocalIntelliJColors.current.background)) {
                            AgentSurfaceContent(
                                state =
                                    AgentUiState(
                                        connection = AgentConnection.CONNECTED,
                                        workspacePath = "/project",
                                        docked = false,
                                        turns = listOf(Turn.User("u1", "Refactor parser", "now")),
                                    ),
                                dispatch = {},
                                showRail = true,
                                workspaceSwitcher = switcher,
                                workspaceSwitcherActions =
                                    AgentWorkspaceSwitcherActions(
                                        onSelectCheckout = { selected += it },
                                        onBringChanges = { bringClicks += 1 },
                                    ),
                            )
                        }
                    }
                }
                onNodeWithText("WORKSPACES").assertIsDisplayed()
                onNodeWithText("jetaprog/a1b2c3d4").assertIsDisplayed()
                onNodeWithText("2 files").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-workspace-switcher-rail-${if (dark) "dark" else "light"}")

                onNodeWithContentDescription("Switch to Worktree checkout").performScrollTo().performClick()
                assertEquals(listOf(AgentCheckout.WORKTREE), selected)
                onNodeWithContentDescription("Bring changes to main (2)").performScrollTo().performClick()
                assertEquals(1, bringClicks)
            }
        }
    }
}
