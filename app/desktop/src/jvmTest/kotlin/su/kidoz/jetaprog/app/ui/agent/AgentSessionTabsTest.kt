package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.viewmodel.AgentKeptWorktree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tab labels and the choice of tabs that stay on the session strip. */
class AgentSessionTabsTest {
    /** Main, then three worktrees of equal width. */
    private val widths: List<Dp> = listOf(60.dp, 110.dp, 110.dp, 110.dp)

    @Test
    fun aWorktreeToOpenAgainSaysWhatItStillHolds() {
        fun kept(files: Int?) = AgentKeptWorktree(AgentWorktree("/kept", "jetaprog/kept"), files)

        assertEquals("1 file not in Main", keptWorktreeDetail(kept(1)))
        assertEquals("3 files not in Main", keptWorktreeDetail(kept(3)))
        assertEquals("Nothing to bring", keptWorktreeDetail(kept(0)))
        assertEquals("", keptWorktreeDetail(kept(null)), "unsaid when Git could not tell")
    }

    @Test
    fun sessionsListMainFirstThenEachWorktree() {
        val second = worktreeSummary(id = "b")
        val switcher =
            AgentWorkspaceSwitcherState(
                main = mainSummary(),
                worktrees = listOf(worktreeSummary(id = "a"), second),
            )

        assertEquals(listOf(mainSummary(), worktreeSummary(id = "a"), second), switcher.sessions)
    }

    @Test
    fun worktreeTabsTakeTheirNameFromTheBranch() {
        assertEquals("Main", agentSessionTabLabel(mainSummary()))
        assertEquals("a1b2c3d4", agentSessionTabLabel(worktreeSummary(id = "a1b2c3d4")))

        // A worktree restored from another branch keeps that name; without one, its folder names it.
        assertEquals("feature/login", agentSessionTabLabel(worktreeSummary(id = "a", branch = "feature/login")))
        assertEquals("linked", agentSessionTabLabel(worktreeSummary(id = "a", branch = null, path = "/repo/linked")))
        assertEquals("Worktree", agentSessionTabLabel(worktreeSummary(id = "a", branch = "", path = "")))
    }

    @Test
    fun everythingFitsShowsEveryTab() {
        assertEquals(0..3, visibleSessionTabRange(widths, available = 500.dp, activeIndex = 2))
    }

    @Test
    fun tabsThatDoNotFitHideFromTheRightWhileTheActiveOneFits() {
        assertEquals(0..2, visibleSessionTabRange(widths, available = 300.dp, activeIndex = 1))
    }

    @Test
    fun theActiveTabStepsForwardWhenItDoesNotFitBehindTheOthers() {
        // Main and two worktrees fill the strip, so the active last worktree drops tabs from the left.
        assertEquals(2..3, visibleSessionTabRange(widths, available = 290.dp, activeIndex = 3))
    }

    @Test
    fun theWindowGrowsPastTheActiveTabWhileTabsFit() {
        val wideMain = listOf(200.dp, 80.dp, 80.dp, 80.dp)

        assertEquals(1..3, visibleSessionTabRange(wideMain, available = 250.dp, activeIndex = 1))
    }

    @Test
    fun aLoneTabShowsEvenWhenItIsWiderThanTheStrip() {
        assertEquals(0..0, visibleSessionTabRange(listOf(300.dp), available = 100.dp, activeIndex = 0))
        assertTrue(visibleSessionTabRange(emptyList(), available = 100.dp, activeIndex = 0).isEmpty())
    }

    private fun mainSummary(): AgentCheckoutSummary =
        AgentCheckoutSummary(
            checkout = AgentCheckout.MAIN,
            label = "Main",
            branch = "main",
            path = "/project",
            active = true,
        )

    private fun worktreeSummary(
        id: String,
        branch: String? = "jetaprog/$id",
        path: String = "/project-$id",
    ): AgentCheckoutSummary =
        AgentCheckoutSummary(
            checkout = AgentCheckout.WORKTREE,
            label = "Worktree",
            branch = branch,
            path = path,
            status = AgentSessionStatus.RUNNING,
            statusLabel = "Running",
            isRunning = true,
        )
}
