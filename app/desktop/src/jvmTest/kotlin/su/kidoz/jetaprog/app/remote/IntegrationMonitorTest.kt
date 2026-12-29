package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.TrustDecision
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.agent.GitHubReview
import su.kidoz.jetaprog.app.agent.PullAuthor
import su.kidoz.jetaprog.app.agent.PullCheck
import su.kidoz.jetaprog.app.agent.PullCheckout
import su.kidoz.jetaprog.app.agent.PullReport
import su.kidoz.jetaprog.app.notification.NotificationCenter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class WatchFixture(
    scope: CoroutineScope,
) {
    val endpoint = SshEndpoint("fixture", "/shop")
    val branch = PlanBranch(endpoint, endpoint.folder, "refs/heads/main", "a".repeat(40))
    val passed = PlanAttempt("Build", true, 0, 100, false)
    val plan =
        IntegrationPlan(
            "plan",
            1,
            branch,
            listOf(branch.copy(ref = "refs/heads/cart")),
            1,
            emptyList(),
            listOf(PlanReceipt(0, branch.head, listOf(passed))),
            false,
            false,
            pull = IntegrationLink("example/shop", 47),
        )
    val target = PullCheckout("/local", "example/shop", plan.publicationBranch, branch.head)
    var pull =
        GitHubPull(
            47,
            "Checkout",
            "https://github.com/example/shop/pull/47",
            "OPEN",
            target.branch,
            target.sha,
            "main",
            false,
        )
    val view = IntegrationPull(plan, PullReport(target, "main", pull), published = true)
    val saved = MutableStateFlow(TaskArchive(integrations = listOf(plan)))
    val trust = MutableStateFlow(TrustDecision.TRUSTED)
    val center = NotificationCenter()
    val titles get() = center.notifications.value.map { it.title }
    var reads = 0
    var read: suspend () -> GitHubPull = { pull }
    val project =
        WatchProject(scope, trust, center) { checkout, number ->
            assertEquals(target, checkout)
            assertEquals(47, number)
            reads++
            read()
        }
    val monitor = IntegrationMonitor(saved) { if (it == target.path) project else null }
    val watch get() = monitor.state.value[plan.id]
}

@OptIn(ExperimentalCoroutinesApi::class)
class IntegrationMonitorTest {
    private fun TestScope.minute() {
        advanceTimeBy(60000)
        runCurrent()
    }

    @Test
    fun onlyExplicitVerifiedLinkedWatchesReadAndWindowsShareThePoller() =
        runTest {
            val f = WatchFixture(backgroundScope)
            minute()
            assertFalse(f.monitor.start(f.view.copy(plan = f.plan.copy(pull = null))))
            assertFalse(f.monitor.start(f.view.copy(plan = f.plan.copy(paused = true))))
            f.trust.value = TrustDecision.RESTRICTED
            assertFalse(f.monitor.start(f.view))
            f.trust.value = TrustDecision.TRUSTED
            assertTrue(f.monitor.start(f.view))
            assertTrue(f.monitor.start(f.view))
            advanceTimeBy(59999)
            assertEquals(0, f.reads)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(1, f.reads)
            assertTrue(f.titles.isEmpty())
            f.monitor.stop(f.plan.id)
            minute()
            assertEquals(1, f.reads)
            assertTrue(
                f.monitor.state.value
                    .isEmpty(),
            )
        }

    @Test
    fun failuresAndApprovalsNotifyOncePerTransitionIncludingManualRefresh() =
        runTest {
            val f = WatchFixture(backgroundScope)
            f.monitor.start(f.view)
            f.pull = f.pull.copy(statusCheckRollup = listOf(PullCheck("Build", conclusion = "FAILURE")))
            minute()
            minute()
            assertEquals(listOf("CI failed"), f.titles)
            f.pull = f.pull.copy(latestReviews = listOf(GitHubReview(PullAuthor("morgan"), "APPROVED")))
            assertTrue(f.monitor.refresh(f.plan.id))
            runCurrent()
            assertEquals("New review approval", f.titles.last())
            f.pull = f.pull.copy(reviewDecision = "APPROVED", statusCheckRollup = emptyList())
            minute()
            minute()
            val failures = listOf(PullCheck(state = "ERROR"))
            f.pull = f.pull.copy(reviewDecision = "CHANGES_REQUESTED", statusCheckRollup = failures)
            minute()
            assertEquals(
                listOf("CI failed", "New review approval", "PR approved", "CI failed", "Changes requested"),
                f.titles,
            )
        }

    @Test
    fun outageKeepsBaselineAndChangedHeadsNeverClaimApprovalForVerifiedCommit() =
        runTest {
            val f = WatchFixture(backgroundScope)
            f.monitor.start(f.view)
            f.read = { error("private diagnostic") }
            minute()
            minute()
            assertEquals(listOf("PR status unavailable"), f.titles)
            assertTrue(f.watch!!.unavailable)
            f.read = { f.pull }
            f.pull = f.pull.copy(headRefOid = "b".repeat(40), reviewDecision = "APPROVED")
            minute()
            minute()
            assertEquals(listOf("PR status unavailable", "PR head changed"), f.titles)
            assertEquals("#47 · Head changed", f.watch!!.badge)
            assertFalse(f.watch!!.unavailable)
        }

    @Test
    fun mergedOrClosedPullsStopPollingAndKeepTheLastResult() =
        runTest {
            for (state in listOf("MERGED", "CLOSED")) {
                val f = WatchFixture(backgroundScope)
                f.monitor.start(f.view)
                f.pull = f.pull.copy(state = state)
                minute()
                minute()
                assertFalse(f.monitor.refresh(f.plan.id))
                assertEquals(state, f.watch!!.pull.state)
                assertFalse(f.watch!!.active)
                assertEquals(1, f.reads)
                assertEquals(listOf("Pull request ${state.lowercase()}"), f.titles)
            }
        }

    @Test
    fun removingThePlanRevokingTrustOrClosingTheProjectClearsWatches() =
        runTest {
            val f = WatchFixture(backgroundScope)
            f.monitor.start(f.view)
            runCurrent()
            f.saved.value = TaskArchive()
            runCurrent()
            assertTrue(
                f.monitor.state.value
                    .isEmpty(),
            )
            f.saved.value = TaskArchive(integrations = listOf(f.plan))
            f.monitor.start(f.view)
            runCurrent()
            f.trust.value = TrustDecision.RESTRICTED
            runCurrent()
            assertTrue(
                f.monitor.state.value
                    .isEmpty(),
            )
            f.trust.value = TrustDecision.TRUSTED
            f.monitor.start(f.view)
            runCurrent()
            backgroundScope.cancel()
            runCurrent()
            assertTrue(
                f.monitor.state.value
                    .isEmpty(),
            )
            assertEquals(0, f.reads)
        }

    @Test
    fun stoppedReadCannotNotifyOrOverwriteANewWatch() =
        runTest {
            val f = WatchFixture(backgroundScope)
            val reply = CompletableDeferred<GitHubPull>()
            f.read = { withContext(NonCancellable) { reply.await() } }
            f.monitor.start(f.view)
            minute()
            assertEquals(1, f.reads)
            f.monitor.stop(f.plan.id)
            f.monitor.start(f.view)
            reply.complete(f.pull.copy(reviewDecision = "APPROVED"))
            runCurrent()
            assertEquals(f.pull, f.watch!!.pull)
            assertTrue(f.titles.isEmpty())
        }
}
