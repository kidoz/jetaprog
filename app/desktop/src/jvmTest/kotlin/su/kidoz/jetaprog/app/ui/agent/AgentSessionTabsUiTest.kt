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
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 800
private const val NARROW = 200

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
        var creations = 0

        val actions =
            AgentWorkspaceSwitcherActions(
                onSelectCheckout = { checkouts += it },
                onSelectWorktree = { worktreePaths += it },
                onCreateWorktree = { creations++ },
                onCloseWorktree = { closed += it },
                onCycleSession = { cycles += it },
                sessionShortcuts = AgentSessionShortcutHints("Ctrl+Tab", "Ctrl+Shift+Tab"),
            )
    }

    @Composable
    private fun Strip(
        switcher: AgentWorkspaceSwitcherState,
        host: Host,
        width: Int,
        dark: Boolean,
    ) {
        JetaProgTheme(darkTheme = dark) {
            Box(Modifier.size(width.dp, 120.dp).background(LocalIntelliJColors.current.background)) {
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

    private fun main(active: Boolean = true): AgentCheckoutSummary =
        AgentCheckoutSummary(
            checkout = AgentCheckout.MAIN,
            label = "Main",
            branch = "main",
            path = "/project",
            active = active,
            status = AgentSessionStatus.IDLE,
            statusLabel = "Idle",
        )

    private fun worktree(
        id: String,
        active: Boolean = false,
        running: Boolean = false,
        status: AgentSessionStatus = AgentSessionStatus.IDLE,
        statusLabel: String = "Idle",
        unseen: Boolean = false,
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
        )
}

/** Matches a tab by the status its semantics publish. */
private fun SemanticsNodeInteraction.hasStatus(status: String): SemanticsNodeInteraction =
    assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
