package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The policy of the attention tracker, driven by scripted session states. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentAttentionTrackerTest : AttentionScenarios {
    private val notifications = NotificationCenter()

    /** Each `[checkout, open review]` pair the tracker asked to show. */
    private val shown = mutableListOf<Pair<String, Boolean>>()

    @Test
    fun desktopEventsIgnoreRestorationAndExpiredDecisionsAndReportCompletedTurns() =
        runTest {
            val session = AttentionTestSession("/project", "Private task", failed())
            val tracker = tracker(session)
            val events = mutableListOf<AgentDesktopEvent>()
            backgroundScope.launch { tracker.desktopEvents.collect { events += it } }
            runCurrent()
            assertTrue(events.isEmpty())
            session.state.value = waitingForApproval()
            runCurrent()
            val approvalEvent = events.single()
            assertTrue(approvalEvent.current())
            assertEquals("Approval requested", approvalEvent.message)
            session.state.value = running()
            runCurrent()
            assertFalse(approvalEvent.current())
            session.state.value = AgentUiState(turns = agentTurns())
            runCurrent()
            assertEquals("Agent turn finished", events.last().message)
            session.state.value = running()
            runCurrent()
            session.state.value = finishedWith(2)
            runCurrent()
            assertEquals("Changes ready for review", events.last().message)
            session.state.value = running()
            runCurrent()
            session.state.value = AgentUiState(turns = agentTurns(), interrupted = true)
            runCurrent()
            assertEquals(3, events.size)
            tracker.close()
        }

    @Test
    fun eachPieceOfNewsReachesTheSystemWhateverTheUserLooksAt() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val watched = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(main, watched)
            val news = mutableListOf<String>()
            backgroundScope.launch { tracker.news.collect { news += it } }
            runCurrent()
            // The Agent window is open, on the second session.
            tracker.watch(shown = true, path = "/project-wt")
            main.state.value = running()
            watched.state.value = running()
            runCurrent()
            assertTrue(news.isEmpty(), "nothing happened yet")

            watched.state.value = waitingForApproval()
            main.state.value = finishedWith(files = 1)
            runCurrent()
            // A request that settles and a review that is dismissed are not news.
            watched.state.value = AgentUiState(isStreaming = true)
            main.state.value = AgentUiState()
            runCurrent()
            watched.state.value = finishedWith(files = 3)
            runCurrent()

            assertEquals(
                listOf("/project-wt", "/project", "/project-wt"),
                news,
                "the session on screen counts too: the user may be in another program",
            )
        }

    @Test
    fun theStateASessionStartsWithIsNotNews() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4", waitingForApproval())
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)

            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty())
        }

    @Test
    fun aRequestInAHiddenWindowRaisesAToastAndCountsAsUnseen() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)

            worktree.state.value = waitingForApproval()
            runCurrent()

            assertEquals(listOf("/project-wt"), tracker.unseen.value.paths)
            assertTrue(tracker.unseen.value.needsDecision)
            val toast = notifications.notifications.value.single()
            assertEquals("a1b2c3d4 is waiting for your approval", toast.title)
            assertEquals("./gradlew test", toast.message)
            assertEquals(NotificationSeverity.WARNING, toast.severity)
            assertEquals(Notification.DEFAULT_AUTO_DISMISS_MS, toast.autoDismissMs)

            toast.actions.single().onClick()
            assertEquals(listOf("/project-wt" to false), shown)
        }

    @Test
    fun aSessionBeingWatchedRaisesNothing() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            tracker.watch(shown = true, path = "/project-wt")
            runCurrent()

            worktree.state.value = waitingForApproval()
            runCurrent()

            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty())
        }

    @Test
    fun anOpenWindowOnAnotherSessionMarksUnseenWithoutAToast() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            tracker.watch(shown = true, path = "/project")
            runCurrent()

            worktree.state.value = failed()
            runCurrent()

            assertEquals(AgentUnseen(listOf("/project-wt"), needsDecision = true), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty(), "the tab and the banner already tell it")
        }

    @Test
    fun watchingASessionMarksItSeenAndDismissesItsToast() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = questioned()
            runCurrent()
            assertEquals(1, notifications.notifications.value.size)

            // Opening the window on another session changes nothing for this one.
            tracker.watch(shown = true, path = "/project")
            runCurrent()
            assertEquals(listOf("/project-wt"), tracker.unseen.value.paths)
            assertEquals(1, notifications.notifications.value.size)

            tracker.watch(shown = true, path = "/project-wt")
            runCurrent()
            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty())

            // Leaving the window does not make the same request news again.
            tracker.watch(shown = false, path = null)
            runCurrent()
            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertFalse(tracker.revealFirstUnseen(), "nothing is left to show")
        }

    @Test
    fun aSettledRequestLeavesNothingToSee() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = waitingForApproval()
            runCurrent()

            worktree.state.value = AgentUiState(isStreaming = true)
            runCurrent()

            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty())
        }

    @Test
    fun aChangedRequestReplacesTheToast() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = waitingForApproval()
            runCurrent()

            worktree.state.value = questioned()
            runCurrent()

            val toast = notifications.notifications.value.single()
            assertEquals("a1b2c3d4 has a question for you", toast.title)
            assertEquals("Which module?", toast.message)
            assertEquals("Answer", toast.actions.single().label)
        }

    @Test
    fun aFailureStaysUntilItIsOpenedOrDismissed() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val tracker = tracker(main)

            main.state.value = failed()
            runCurrent()

            val toast = notifications.notifications.value.single()
            assertEquals("Main stopped with an error", toast.title)
            assertEquals(NotificationSeverity.ERROR, toast.severity)
            assertNull(toast.autoDismissMs, "errors wait for the user")

            toast.actions.single().onClick()
            assertEquals(listOf("/project" to false), shown)
        }

    @Test
    fun aFinishedTurnWithFilesWaitsForReview() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = running()
            runCurrent()
            worktree.state.value = finishedWith(files = 2, title = "Add the parser")
            runCurrent()

            assertEquals(AgentUnseen(listOf("/project-wt")), tracker.unseen.value)
            assertFalse(tracker.unseen.value.needsDecision, "nobody is blocked on the user")
            val toast = notifications.notifications.value.single()
            assertEquals("a1b2c3d4 finished with 2 files to review", toast.title)
            assertEquals(NotificationSeverity.SUCCESS, toast.severity)
            assertEquals("Add the parser", toast.message)
            assertEquals("Review", toast.actions.single().label)
            toast.actions.single().onClick()
            assertEquals(listOf("/project-wt" to true), shown)
        }

    @Test
    fun aFinishedTurnWithoutFilesAndADismissedReviewRaiseNothingMore() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(main, worktree)
            main.state.value = running()
            worktree.state.value = running()
            runCurrent()
            main.state.value = AgentUiState()
            runCurrent()
            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty())

            worktree.state.value = finishedWith(files = 1)
            runCurrent()
            assertEquals(listOf("/project-wt"), tracker.unseen.value.paths)
            worktree.state.value = AgentUiState()
            runCurrent()
            assertEquals(AgentUnseen(), tracker.unseen.value, "the review was settled from elsewhere")
            assertTrue(notifications.notifications.value.isEmpty())
        }

    @Test
    fun aDismissedToastIsNotRaisedAgainForTheSameRequest() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(AttentionTestSession("/project", "Main"), worktree)
            worktree.state.value = waitingForApproval()
            runCurrent()

            notifications.dismiss(
                notifications.notifications.value
                    .single()
                    .id,
            )
            runCurrent()
            assertEquals(listOf("/project-wt"), tracker.unseen.value.paths, "the badge keeps reminding")
            assertTrue(notifications.notifications.value.isEmpty())

            worktree.state.value = questioned()
            runCurrent()
            assertEquals(
                "a1b2c3d4 has a question for you",
                notifications.notifications.value
                    .single()
                    .title,
            )
        }

    @Test
    fun aClosedSessionIsForgotten() =
        runTest {
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val sessions = MutableStateFlow(listOf(worktree.asTracked()))
            val tracker = tracker(sessions)
            worktree.state.value = failed()
            runCurrent()
            assertEquals(1, notifications.notifications.value.size)

            sessions.value = emptyList()
            runCurrent()

            assertEquals(AgentUnseen(), tracker.unseen.value)
            assertTrue(notifications.notifications.value.isEmpty())
        }

    @Test
    fun revealFirstUnseenFollowsTabOrderAndAsksForTheWindow() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val first = AttentionTestSession("/project-a", "a1b2c3d4")
            val second = AttentionTestSession("/project-b", "b2c3d4e5")
            val tracker = tracker(main, first, second)
            val reveals = mutableListOf<String>()
            backgroundScope.launch { tracker.reveals.collect { reveals += it } }
            runCurrent()
            assertFalse(tracker.revealFirstUnseen(), "nothing happened yet")

            second.state.value = running()
            runCurrent()
            second.state.value = finishedWith(files = 1)
            main.state.value = questioned()
            runCurrent()
            assertEquals(listOf("/project", "/project-b"), tracker.unseen.value.paths)

            assertTrue(tracker.revealFirstUnseen())
            runCurrent()

            assertEquals(listOf("/project" to false), shown)
            assertEquals(listOf("/project"), reveals)
        }

    @Test
    fun closeDismissesEveryToastAndEndsTheTracking() =
        runTest {
            val main = AttentionTestSession("/project", "Main")
            val worktree = AttentionTestSession("/project-wt", "a1b2c3d4")
            val tracker = tracker(main, worktree)
            worktree.state.value = failed()
            main.state.value = waitingForApproval()
            runCurrent()
            assertEquals(2, notifications.notifications.value.size)

            tracker.close()
            tracker.close()

            assertTrue(notifications.notifications.value.isEmpty())
            worktree.state.value = questioned()
            runCurrent()
            assertTrue(notifications.notifications.value.isEmpty())
            tracker.revealFirstUnseen()
            assertTrue(shown.isEmpty())
        }

    private fun TestScope.tracker(vararg sessions: AttentionTestSession): AgentAttentionTracker =
        tracker(MutableStateFlow(sessions.map { it.asTracked() }))

    /** A tracker that has already taken in the starting state of every session. */
    private fun TestScope.tracker(sessions: MutableStateFlow<List<AgentAttentionSession>>): AgentAttentionTracker =
        AgentAttentionTracker(
            sessions = sessions,
            notifications = notifications,
            show = { path, openReview -> shown += path to openReview },
            scope = backgroundScope,
        ).also { runCurrent() }
}
