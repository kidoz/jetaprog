package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.viewmodel.AgentKeptWorktree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 800
private const val NARROW = 200

/** Room for the strip on its own. */
private const val STRIP_HEIGHT = 120

/** Room for the strip and the card that lists a worktree's files under it. */
private const val STRIP_WITH_CARD_HEIGHT = 360

/**
 * The session strip: a tab for every open session, the dropdown for the ones that do not
 * fit, and the menu of each tab.
 */
@OptIn(ExperimentalTestApi::class)
class AgentSessionTabsUiTest {
    /** What the shell does with the strip's actions. */
    private class Host {
        val checkouts = mutableListOf<AgentCheckout>()
        val worktreePaths = mutableListOf<String>()
        val closed = mutableListOf<String>()
        val cycles = mutableListOf<Boolean>()
        val brought = mutableListOf<String>()
        val reopened = mutableListOf<String>()
        var creations = 0

        val actions =
            AgentWorkspaceSwitcherActions(
                onSelectCheckout = { checkouts += it },
                onSelectWorktree = { worktreePaths += it },
                onCreateWorktree = { creations++ },
                onBringWorktreeChanges = { brought += it },
                onCloseWorktree = { closed += it },
                onCycleSession = { cycles += it },
                sessionShortcuts = AgentSessionShortcutHints("Ctrl+Tab", "Ctrl+Shift+Tab"),
                onReopenWorktree = { reopened += it },
            )
    }

    @Composable
    private fun Strip(
        switcher: AgentWorkspaceSwitcherState,
        host: Host,
        width: Int,
        dark: Boolean,
        height: Int = STRIP_HEIGHT,
    ) {
        JetaProgTheme(darkTheme = dark) {
            Box(Modifier.size(width.dp, height.dp).background(LocalIntelliJColors.current.background)) {
                AgentSessionTabs(switcher = switcher, actions = host.actions)
            }
        }
    }

    @Test
    fun eachSessionHasATabWithItsStatusInBothThemes() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main = main(),
                        worktrees =
                            listOf(
                                // Running, and not looked at since it started: its label reads as clearly as Main's.
                                worktree("a1b2c3d4", running = true, unseen = true),
                                worktree(
                                    "b2c3d4e5",
                                    status = AgentSessionStatus.REVIEW_READY,
                                    statusLabel = "Review ready",
                                ),
                            ),
                    )
                setContent { Strip(switcher, Host(), WIDE, dark) }

                tab("Main").assertIsDisplayed().assertIsSelected().hasStatus("Idle")
                tab("a1b2c3d4").assertIsDisplayed().hasStatus("Running")
                tab("b2c3d4e5").assertIsDisplayed().hasStatus("Review ready")
                onNodeWithContentDescription("New worktree session").assertIsDisplayed().assertIsEnabled()
                onNodeWithContentDescription("hidden session", substring = true).assertDoesNotExist()
                // Nothing waits to be opened again, so the strip has no button for it.
                onNodeWithContentDescription("Open a kept worktree").assertDoesNotExist()
                onRoot().saveUiArtifacts("agent-session-tabs-${theme(dark)}")
            }
        }
    }

    @Test
    fun clickingATabSelectsItsSessionAndTheLastButtonStartsAnother() {
        runComposeUiTest {
            val host = Host()
            val switcher = AgentWorkspaceSwitcherState(main = main(), worktrees = listOf(worktree("a1b2c3d4")))
            setContent { Strip(switcher, host, WIDE, dark = true) }

            tab("a1b2c3d4").performClick()
            onNodeWithContentDescription("New worktree session").performClick()

            assertEquals(listOf("/project-a1b2c3d4"), host.worktreePaths)
            assertEquals(1, host.creations)
            assertTrue(host.checkouts.isEmpty())
        }
    }

    @Test
    fun aProjectWithoutGitCannotStartASessionFromTheStrip() {
        runComposeUiTest {
            val switcher = AgentWorkspaceSwitcherState(main = main(), isGitRepository = false)
            setContent { Strip(switcher, Host(), WIDE, dark = true) }

            onNodeWithContentDescription("New worktree session").assertIsNotEnabled()
        }
    }

    @Test
    fun onlyAnIdleWorktreeTabOffersToClose() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val host = Host()
                val switcher =
                    mutableStateOf(
                        AgentWorkspaceSwitcherState(
                            main = main(active = false),
                            worktrees = listOf(worktree("a1b2c3d4", active = true)),
                        ),
                    )
                setContent { Strip(switcher.value, host, WIDE, dark) }

                onNodeWithContentDescription("Close jetaprog/a1b2c3d4 worktree").assertIsDisplayed().performClick()
                assertEquals(listOf("/project-a1b2c3d4"), host.closed)
                onRoot().saveUiArtifacts("agent-session-tabs-close-${theme(dark)}")

                // A running worktree keeps its session, and Main never closes from its tab.
                runOnIdle {
                    switcher.value =
                        switcher.value.copy(
                            main = main(active = true),
                            worktrees = listOf(worktree("a1b2c3d4", active = false, running = true)),
                        )
                }
                onNodeWithContentDescription("Close", substring = true).assertDoesNotExist()
            }
        }
    }

    @Test
    fun sessionsThatDoNotFitWaitInTheDropdown() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val host = Host()
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main = main(active = false),
                        worktrees =
                            listOf(
                                worktree("a1b2c3d4"),
                                worktree("b2c3d4e5", active = true),
                                worktree("c3d4e5f6"),
                            ),
                    )
                setContent { Strip(switcher, host, NARROW, dark) }

                // Only the active worktree fits beside the two buttons.
                tab("b2c3d4e5").assertIsDisplayed()
                tab("Main").assertDoesNotExist()
                tab("a1b2c3d4").assertDoesNotExist()
                onNodeWithContentDescription("Show 3 hidden sessions").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-session-tabs-overflow-${theme(dark)}")
                onNodeWithContentDescription("Show 3 hidden sessions").performClick()

                onNodeWithText("Main").assertIsDisplayed()
                onNodeWithText("a1b2c3d4").assertIsDisplayed()
                onNodeWithText("c3d4e5f6").assertIsDisplayed()
                popupWithText("a1b2c3d4").saveUiArtifacts("agent-session-tabs-dropdown-${theme(dark)}")

                onNodeWithText("Main").performClick()

                assertEquals(listOf(AgentCheckout.MAIN), host.checkouts)
                onNodeWithText("a1b2c3d4").assertDoesNotExist()
            }
        }
    }

    @Test
    fun aTabsMenuClosesTheWorktreeAndCyclesTheSessions() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val host = Host()
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main = main(active = false),
                        worktrees =
                            listOf(
                                worktree("a1b2c3d4", active = true),
                                worktree("b2c3d4e5", running = true),
                            ),
                    )
                setContent { Strip(switcher, host, WIDE, dark) }

                rightClick("a1b2c3d4")
                onNodeWithText("Close worktree").assertIsEnabled()
                onNodeWithText("Next session").assertIsEnabled()
                onNodeWithText("Ctrl+Tab").assertIsDisplayed()
                onNodeWithText("Previous session").assertIsEnabled()
                onNodeWithText("Ctrl+Shift+Tab").assertIsDisplayed()
                popupWithText("Close worktree").saveUiArtifacts("agent-session-tabs-menu-${theme(dark)}")
                onNodeWithText("Close worktree").performClick()
                assertEquals(listOf("/project-a1b2c3d4"), host.closed)

                rightClick("b2c3d4e5")
                onNodeWithText("Close worktree").assertIsNotEnabled()
                onNodeWithText("Next session").performClick()
                assertEquals(listOf(true), host.cycles)

                rightClick("Main")
                onNodeWithText("Close worktree").assertDoesNotExist()
                onNodeWithText("Previous session").performClick()
                assertEquals(listOf(true, false), host.cycles)
            }
        }
    }

    @Test
    fun aFinishedWorktreeOffersItsChangesFromTheTabMenu() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val host = Host()
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main = main(active = true),
                        worktrees = listOf(worktree("a1b2c3d4", files = listOf("src/Parser.kt", "src/Lexer.kt"))),
                    )
                setContent { Strip(switcher, host, WIDE, dark, height = STRIP_WITH_CARD_HEIGHT) }

                rightClick("a1b2c3d4")
                popupWithText(
                    "Bring changes to main (2)",
                ).saveUiArtifacts("agent-session-tabs-bring-menu-${theme(dark)}")
                onNodeWithText("Bring changes to main (2)").performClick()

                // Its session comes into view, where a refusal would show.
                assertEquals(listOf("/project-a1b2c3d4"), host.worktreePaths)
                onNodeWithText("Bring 2 files into main").assertIsDisplayed()
                onNodeWithText("src/Parser.kt").assertIsDisplayed()
                onRoot().saveUiArtifacts("agent-session-tabs-bring-${theme(dark)}")

                onNodeWithContentDescription("Confirm bring changes to main").performClick()

                assertEquals(listOf("/project-a1b2c3d4"), host.brought)
                onNodeWithText("Bring 2 files into main").assertDoesNotExist()
            }
        }
    }

    @Test
    fun theBringRowWaitsForAnIdleWorktreeWithFilesAndAnIdleMain() {
        val files = listOf("src/Parser.kt")
        val waiting =
            listOf(
                // A worktree without files.
                AgentWorkspaceSwitcherState(main = main(), worktrees = listOf(worktree("a1b2c3d4"))),
                // A worktree still working.
                AgentWorkspaceSwitcherState(
                    main = main(),
                    worktrees = listOf(worktree("a1b2c3d4", running = true, files = files)),
                ),
                // A Main that still works.
                AgentWorkspaceSwitcherState(
                    main = main(running = true),
                    worktrees = listOf(worktree("a1b2c3d4", files = files)),
                ),
            )
        waiting.forEach { switcher ->
            runComposeUiTest {
                setContent { Strip(switcher, Host(), WIDE, dark = true) }

                rightClick("a1b2c3d4")
                onNodeWithText("Bring changes to main", substring = true).assertDoesNotExist()
            }
        }

        // Main has no worktree to bring from.
        runComposeUiTest {
            setContent {
                Strip(
                    AgentWorkspaceSwitcherState(main = main(), worktrees = listOf(worktree("a1b2c3d4", files = files))),
                    Host(),
                    WIDE,
                    dark = true,
                )
            }

            rightClick("Main")
            onNodeWithText("Bring changes to main", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun theBringCardLeavesWhenCancelledAndWhenTheWorktreeCloses() {
        runComposeUiTest {
            val host = Host()
            val state =
                mutableStateOf(
                    AgentWorkspaceSwitcherState(
                        main = main(),
                        worktrees = listOf(worktree("a1b2c3d4", files = listOf("src/Parser.kt"))),
                    ),
                )
            setContent { Strip(state.value, host, WIDE, dark = true, height = STRIP_WITH_CARD_HEIGHT) }
            rightClick("a1b2c3d4")
            onNodeWithText("Bring changes to main (1)").performClick()
            onNodeWithText("Bring 1 file into main").assertIsDisplayed()

            onNodeWithContentDescription("Cancel bring summary").performClick()
            onNodeWithText("Bring 1 file into main").assertDoesNotExist()

            // Asked for again; then the worktree closes.
            rightClick("a1b2c3d4")
            onNodeWithText("Bring changes to main (1)").performClick()
            onNodeWithText("Bring 1 file into main").assertIsDisplayed()
            runOnIdle { state.value = state.value.copy(worktrees = emptyList()) }

            onNodeWithText("Bring 1 file into main").assertDoesNotExist()
            assertTrue(host.brought.isEmpty())
        }
    }

    @Test
    fun aKeptWorktreeOpensAgainFromTheStrip() {
        for (dark in listOf(true, false)) {
            runComposeUiTest {
                val host = Host()
                val switcher =
                    AgentWorkspaceSwitcherState(
                        main = main(),
                        kept =
                            listOf(
                                keptWorktree("kept0001", files = 3),
                                keptWorktree("clean002", files = 0),
                            ),
                    )
                setContent { Strip(switcher, host, WIDE, dark) }

                onNodeWithContentDescription("Open a kept worktree").assertIsDisplayed().performClick()
                popupWithText("kept0001").saveUiArtifacts("agent-session-tabs-kept-${theme(dark)}")
                onNodeWithText("3 files not in Main").assertIsDisplayed()
                onNodeWithText("clean002").assertIsDisplayed()
                onNodeWithText("Nothing to bring").assertIsDisplayed()

                onNodeWithText("kept0001").performClick()

                assertEquals(listOf("/project-kept0001"), host.reopened)
                onNodeWithText("kept0001").assertDoesNotExist()
            }
        }
    }

    /** A worktree whose session closed while its folder stayed, holding [files] Main lacks. */
    private fun keptWorktree(
        id: String,
        files: Int,
    ): AgentKeptWorktree = AgentKeptWorktree(AgentWorktree("/project-$id", "jetaprog/$id"), filesNotInMain = files)

    /** The tab of the session named [id]: `Main` or a worktree's own name. */
    private fun ComposeUiTest.tab(id: String): SemanticsNodeInteraction =
        onNodeWithContentDescription("Switch to $id session")

    /** The open popup, a dropdown or a menu, which is a root of its own showing [text]. */
    private fun ComposeUiTest.popupWithText(text: String): SemanticsNodeInteraction =
        onNode(isRoot() and hasAnyDescendant(hasText(text)))

    /** Opens the menu on the tab labelled [tabLabel]. */
    private fun ComposeUiTest.rightClick(tabLabel: String) {
        onNodeWithText(tabLabel).performMouseInput { click(center, button = MouseButton.Secondary) }
        waitForIdle()
    }

    private fun theme(dark: Boolean): String = if (dark) "dark" else "light"

    private fun main(
        active: Boolean = true,
        running: Boolean = false,
    ): AgentCheckoutSummary =
        AgentCheckoutSummary(
            checkout = AgentCheckout.MAIN,
            label = "Main",
            branch = "main",
            path = "/project",
            active = active,
            status = if (running) AgentSessionStatus.RUNNING else AgentSessionStatus.IDLE,
            statusLabel = if (running) "Running" else "Idle",
            isRunning = running,
        )

    private fun worktree(
        id: String,
        active: Boolean = false,
        running: Boolean = false,
        status: AgentSessionStatus = AgentSessionStatus.IDLE,
        statusLabel: String = "Idle",
        unseen: Boolean = false,
        files: List<String> = emptyList(),
    ): AgentCheckoutSummary =
        AgentCheckoutSummary(
            checkout = AgentCheckout.WORKTREE,
            label = "Worktree",
            branch = "jetaprog/$id",
            path = "/project-$id",
            active = active,
            status = if (running) AgentSessionStatus.RUNNING else status,
            statusLabel = if (running) "Running" else statusLabel,
            isRunning = running,
            unseen = unseen,
            bringableFiles = files.size,
            bringablePaths = files,
        )
}

/** Matches a tab by the status its semantics publish. */
private fun SemanticsNodeInteraction.hasStatus(status: String): SemanticsNodeInteraction =
    assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
