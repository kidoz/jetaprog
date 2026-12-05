package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.platform.attention.SystemAttention
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The shell's side of the attention tracker, from a session's change to what the user
 * sees: the badge of the system, the Agent window, and the attention of the system.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentAttentionLinkTest : AttentionScenarios {
    private val notifications = NotificationCenter()

    /** What the shell was asked to do. */
    private class Shell {
        val shown = mutableListOf<String>()
        var windowOpens = 0
    }

    /** The desktop as the link sees it: whether the user is in the application, and what was asked of it. */
    private class Desktop : SystemAttention {
        var userIsHere = true
        var requests = 0
        val badges = mutableListOf<Int>()

        override fun isAppActive(): Boolean = userIsHere

        override fun requestAttention() {
            requests++
        }

        override fun setBadgeCount(count: Int) {
            badges += count
        }
    }

    @Test
    fun aSessionThatNeedsTheUserIsBadgedWhileTheWindowIsHidden() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val (link, desktop) = link(AttentionTestSession("/project", "Main"), worktree)

            worktree.state.value = waitingForApproval()
            runCurrent()

            assertEquals(1, link.unseen.value.count)
            assertTrue(link.unseen.value.needsDecision)
            assertEquals(listOf(0, 1), desktop.badges, "the system's badge counts what the icon's badge counts")
            assertEquals(
                "a1b2c3d4 is waiting for your approval",
                notifications.notifications.value
                    .single()
                    .title,
            )
        }

    @Test
    fun showingASessionMarksItSeenAndClearsTheBadge() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val (link, desktop) = link(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = failed()
            runCurrent()
            assertEquals(listOf(0, 1), desktop.badges)

            link.window(shown = true, path = "/project-wt")
            runCurrent()

            assertEquals(0, link.unseen.value.count)
            assertEquals(listOf(0, 1, 0), desktop.badges)
            assertTrue(notifications.notifications.value.isEmpty(), "the user now sees the failure")
        }

    @Test
    fun aToastOpensTheAgentWindowOnItsSession() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            link(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = questioned()
            runCurrent()

            notifications.notifications.value
                .single()
                .actions
                .single()
                .onClick()
            runCurrent()

            assertEquals(listOf("/project-wt"), asked.shown)
            assertEquals(1, asked.windowOpens)
        }

    @Test
    fun newsAsksTheSystemForAttentionOnlyWhileTheUserIsAway() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            var time = 1_000L
            val (_, desktop) = link(main, worktree, now = { time })

            worktree.state.value = waitingForApproval()
            runCurrent()
            assertEquals(0, desktop.requests, "inside JetaProg the toast and the badge tell the story")

            desktop.userIsHere = false
            main.state.value = failed()
            runCurrent()
            assertEquals(1, desktop.requests)

            // Another session comes to wait while the icon still shows the first request.
            time = 2_000L
            worktree.state.value = AgentUiState(isStreaming = true)
            runCurrent()
            worktree.state.value = questioned()
            runCurrent()
            assertEquals(1, desktop.requests)
        }

    @Test
    fun revealFirstUnseenShowsTheFirstInTabOrderOrSaysThereIsNone() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val (link, _) = link(main, worktree)

            link.revealFirstUnseen()
            assertEquals(
                NOTHING_UNSEEN,
                notifications.notifications.value
                    .single()
                    .title,
            )

            worktree.state.value = running()
            main.state.value = running()
            runCurrent()
            worktree.state.value = finishedWith(files = 1)
            main.state.value = finishedWith(files = 2)
            runCurrent()
            link.revealFirstUnseen()
            runCurrent()

            assertEquals(listOf("/project"), asked.shown, "Main's tab comes first")
            assertEquals(1, asked.windowOpens)
            assertTrue(
                link.unseen.value.paths
                    .contains("/project-wt"),
                "the other one waits for the next press",
            )
        }

    @Test
    fun closeClearsTheBadgeAndEndsTheConnection() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val (link, desktop) = link(main, worktree)
            worktree.state.value = failed()
            runCurrent()
            assertEquals(1, desktop.badges.last())

            link.close()
            desktop.userIsHere = false
            main.state.value = failed()
            runCurrent()

            assertEquals(0, desktop.badges.last())
            assertEquals(0, desktop.requests, "the connection no longer follows the news")
            assertTrue(asked.shown.isEmpty())
        }

    /** What the shell was asked to do across the links of a test. */
    private val asked = Shell()

    /**
     * A link over a tracker of [sessions], whose starting state is already taken in, and the
     * desktop it talks to.
     */
    private fun TestScope.link(
        vararg sessions: AttentionTestSession,
        now: () -> Long = { 1_000L },
    ): Pair<AgentAttentionLink, Desktop> {
        val desktop = Desktop()
        val tracker =
            AgentAttentionTracker(
                sessions = MutableStateFlow(sessions.map { it.asTracked() }),
                notifications = notifications,
                show = { path, _ -> asked.shown += path },
                scope = backgroundScope,
            )
        val link =
            AgentAttentionLink(
                tracker = tracker,
                system = desktop,
                notifications = notifications,
                showAgentWindow = { asked.windowOpens++ },
                scope = backgroundScope,
                signal = AttentionSignal(desktop, intervalMillis = 5_000, now = now),
            )
        runCurrent()
        return link to desktop
    }
}
