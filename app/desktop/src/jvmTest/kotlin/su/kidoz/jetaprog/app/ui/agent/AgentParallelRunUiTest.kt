package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Covers background checkout parallel-run banners and pre-bring file list summaries. */
@OptIn(ExperimentalTestApi::class)
class AgentParallelRunUiTest {
    @Test
    fun backgroundCheckoutBannerPrioritizesBlockingStatesAndHidesIdle() {
        val mainIdle =
            AgentCheckoutSummary(
                checkout = AgentCheckout.MAIN,
                label = "Main",
                branch = "main",
                active = true,
            )
        val wtIdle =
            AgentCheckoutSummary(
                checkout = AgentCheckout.WORKTREE,
                label = "Worktree",
                branch = "jetaprog/wt",
                active = false,
            )
        assertNull(backgroundCheckoutBanner(AgentWorkspaceSwitcherState(mainIdle, wtIdle)))

        val approvalState =
            AgentUiState(
                workspacePath = "/wt",
                isStreaming = true,
                turns =
                    listOf(
                        Turn.Agent(
                            id = "a1",
                            timeLabel = "now",
                            blocks =
                                listOf(
                                    Block.Approval(
                                        id = "ap1",
                                        title = "Run command",
                                        command = "./gradlew test",
                                        resolved = false,
                                        choices =
                                            listOf(
                                                ApprovalChoice("allow", "Allow", ApprovalChoiceRole.ALLOW_ONCE),
                                            ),
                                    ),
                                ),
                        ),
                    ),
            )
        val approvalSummary = checkoutSummary(AgentCheckout.WORKTREE, approvalState, active = false, branch = "wt")
        assertEquals("./gradlew test", approvalSummary.activitySummary)
        val approvalBanner =
            assertNotNull(backgroundCheckoutBanner(AgentWorkspaceSwitcherState(mainIdle, approvalSummary)))
        assertEquals("Worktree needs approval", approvalBanner.title)
        assertEquals("./gradlew test", approvalBanner.detail)
        assertTrue(approvalBanner.blocking)
        assertFalse(approvalBanner.opensReview)

        val questionState =
            AgentUiState(
                workspacePath = "/wt",
                questions = listOf(AgentQuestion("q1", "Choose migration strategy", emptyList())),
            )
        val questionSummary = checkoutSummary(AgentCheckout.WORKTREE, questionState, active = false)
        assertEquals("Choose migration strategy", questionSummary.activitySummary)
        val questionBanner =
            assertNotNull(backgroundCheckoutBanner(AgentWorkspaceSwitcherState(mainIdle, questionSummary)))
        assertEquals("Worktree needs your input", questionBanner.title)
        assertTrue(questionBanner.blocking)

        val runningState =
            AgentUiState(
                workspacePath = "/wt",
                isStreaming = true,
                presence = Presence(action = "Editing", fileName = "Reader.kt", startedAtEpochMillis = 0L),
            )
        val runningSummary = checkoutSummary(AgentCheckout.WORKTREE, runningState, active = false)
        assertEquals("Editing · Reader.kt", runningSummary.activitySummary)
        val runningBanner =
            assertNotNull(backgroundCheckoutBanner(AgentWorkspaceSwitcherState(mainIdle, runningSummary)))
        assertEquals("Worktree is working", runningBanner.title)
        assertEquals("Editing · Reader.kt", runningBanner.detail)
        assertFalse(runningBanner.blocking)

        val reviewState =
            AgentUiState(
                workspacePath = "/wt",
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
                                        removed = 0,
                                        lines = emptyList(),
                                        decision = DiffDecision.PROPOSED,
                                        absolutePath = "/wt/src/Reader.kt",
                                        oldText = null,
                                    ),
                                ),
                        ),
                    ),
            )
        val reviewSummary = checkoutSummary(AgentCheckout.WORKTREE, reviewState, active = false, branch = "jetaprog/wt")
        assertEquals(listOf("src/Reader.kt"), reviewSummary.bringablePaths)
        val reviewBanner =
            assertNotNull(backgroundCheckoutBanner(AgentWorkspaceSwitcherState(mainIdle, reviewSummary)))
        assertEquals("Worktree ready · 1 file", reviewBanner.title)
        assertTrue(reviewBanner.opensReview)
        assertTrue(reviewBanner.canBring)
        assertFalse(reviewBanner.blocking)

        val secondRunning =
            runningSummary.copy(path = "/wt-2", branch = "jetaprog/wt-2")
        val multiBanner =
            assertNotNull(
                backgroundCheckoutBanner(
                    AgentWorkspaceSwitcherState(
                        main = mainIdle,
                        worktrees = listOf(secondRunning, approvalSummary),
                    ),
                ),
            )
        assertEquals(approvalSummary.path, multiBanner.path)
        assertEquals("Worktree needs approval", multiBanner.title)
        assertEquals(1, multiBanner.otherActiveCount)
    }

    @Test
    fun backgroundApprovalBannerCannotBeDismissedAndSwitchesInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val selected = mutableListOf<AgentCheckout>()
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main =
                            AgentCheckoutSummary(
                                checkout = AgentCheckout.MAIN,
                                label = "Main",
                                branch = "main",
                                path = "/project",
                                active = true,
                            ),
                        worktree =
                            AgentCheckoutSummary(
                                checkout = AgentCheckout.WORKTREE,
                                label = "Worktree",
                                branch = "jetaprog/a1b2c3d4",
                                path = "/project-wt",
                                active = false,
                                status = AgentSessionStatus.WAITING_APPROVAL,
                                statusLabel = "Waiting for approval",
                                activitySummary = "./gradlew test",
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
                                workspaceSwitcher = switcher,
                                workspaceSwitcherActions =
                                    AgentWorkspaceSwitcherActions(
                                        onSelectCheckout = { selected += it },
                                    ),
                            )
                        }
                    }
                }
                onNodeWithText("a1b2c3d4 needs approval").assertIsDisplayed()
                onNodeWithText("./gradlew test").assertIsDisplayed()
                onNodeWithContentDescription("Dismiss background status").assertDoesNotExist()
                onRoot().saveUiArtifacts("agent-parallel-approval-${if (dark) "dark" else "light"}")

                onNodeWithContentDescription("Switch to background checkout · a1b2c3d4 needs approval").performClick()
                assertEquals(listOf(AgentCheckout.WORKTREE), selected)
            }
        }
    }

    @Test
    fun backgroundReviewBannerPreviewsBringFilesAndTriggersOneClickReviewInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val reviewed = mutableListOf<AgentCheckout>()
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
                                pendingFiles = 2,
                                bringableFiles = 2,
                                bringablePaths = listOf("src/Reader.kt", "src/Parser.kt"),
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
                                workspaceSwitcher = switcher,
                                workspaceSwitcherActions =
                                    AgentWorkspaceSwitcherActions(
                                        onSelectCheckout = {},
                                        onBringChanges = { bringClicks += 1 },
                                        onReviewCheckout = { reviewed += it },
                                    ),
                            )
                        }
                    }
                }
                onNodeWithText("a1b2c3d4 ready · 2 files").assertIsDisplayed()
                onNodeWithContentDescription("Preview worktree files to bring into main").performClick()

                // Inspecting the pre-bring file list never copies files until explicitly confirmed.
                onNodeWithText("Bring 2 files into main").assertIsDisplayed()
                onNodeWithText("jetaprog/a1b2c3d4 → main").assertIsDisplayed()
                onNodeWithText("src/Reader.kt").assertIsDisplayed()
                onNodeWithText("src/Parser.kt").assertIsDisplayed()
                assertEquals(0, bringClicks)
                onRoot().saveUiArtifacts("agent-parallel-bring-summary-${if (dark) "dark" else "light"}")

                onNodeWithText("Cancel").performClick()
                onNodeWithText("Bring 2 files into main").assertDoesNotExist()
                assertEquals(0, bringClicks)

                onNodeWithContentDescription("Preview worktree files to bring into main").performClick()
                onNodeWithContentDescription("Confirm bring changes to main").performClick()
                assertEquals(1, bringClicks)

                onNodeWithContentDescription("Review background checkout · a1b2c3d4 ready · 2 files").performClick()
                assertEquals(listOf(AgentCheckout.WORKTREE), reviewed)

                onNodeWithContentDescription("Dismiss background status").performClick()
                onNodeWithText("a1b2c3d4 ready · 2 files").assertDoesNotExist()
            }
        }
    }

    @Test
    fun perspectiveRailBringActionShowsPreBringFileListBeforeCopying() =
        runComposeUiTest {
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
                            pendingFiles = 2,
                            bringableFiles = 2,
                            bringablePaths = listOf("src/Reader.kt", "src/Parser.kt"),
                        ),
                )
            setContent {
                JetaProgTheme {
                    Box(Modifier.size(1000.dp, 680.dp).background(LocalIntelliJColors.current.background)) {
                        AgentSurfaceContent(
                            state =
                                AgentUiState(
                                    connection = AgentConnection.CONNECTED,
                                    workspacePath = "/project",
                                    docked = false,
                                ),
                            dispatch = {},
                            showRail = true,
                            workspaceSwitcher = switcher,
                            workspaceSwitcherActions =
                                AgentWorkspaceSwitcherActions(
                                    onSelectCheckout = {},
                                    onBringChanges = { bringClicks += 1 },
                                ),
                        )
                    }
                }
            }
            onNodeWithContentDescription("Bring changes to main (2)").performScrollTo().performClick()
            onNodeWithText("Bring 2 files into main").performScrollTo().assertIsDisplayed()
            onNodeWithText("src/Reader.kt").performScrollTo().assertIsDisplayed()
            assertEquals(0, bringClicks)
            onNodeWithContentDescription("Confirm bring changes to main").performScrollTo().performClick()
            assertEquals(1, bringClicks)
        }
}
