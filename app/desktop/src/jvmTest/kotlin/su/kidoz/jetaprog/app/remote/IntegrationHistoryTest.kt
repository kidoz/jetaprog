package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.planJournal() = TaskJournal(root.resolve("tasks/history.json"))

internal fun ExplorerFixture.planVerifier() = MergeVerifier(TestHost(testConfig()), { testChecks() }) { true }

private suspend fun DashboardModel.saveChecks() {
    step(VerificationIntent.Configure)
    for (id in listOf("build", "test", "lint")) step(VerificationIntent.Toggle(id))
    step(VerificationIntent.Done)
    assertNotNull(step(GuideIntent.Save).saved)
}

internal suspend fun ExplorerFixture.failedPlan(): IntegrationPlan =
    coroutineScope {
        val journal = mergeTasks()
        val model = planner(this, journal, planVerifier())
        model.preview()
        assertTrue(
            journal.state.value.integrations
                .isEmpty(),
        )
        model.saveChecks()
        host.allowIntegration = true
        val failed = model.confirm(GitAction.MERGE)
        assertTrue(failed.verification.failed)
        assertEquals(1, host.merges())
        assertNotNull(failed.saved)
    }

private suspend fun ExplorerFixture.history(
    scope: CoroutineScope,
    journal: TaskJournal = planJournal(),
    verifier: MergeVerifier = planVerifier(),
): DashboardModel {
    val model = DashboardModel(copies, scope, journal = journal, verifier = verifier) { error("Unexpected open") }
    model.load(local.path)
    model.dispatch(JournalIntent.History(TaskFilters()))
    model.dispatch(PlanIntent.History(true))
    return model
}

private suspend fun DashboardModel.reopen(id: String): DashboardState {
    dispatch(PlanIntent.Resume(id))
    return state.first { it.guide?.busy != true }
}

class IntegrationHistoryTest {
    @Test
    fun offlineReportReloadsOnlySummaryAndRetryContinuesTheOrder() =
        withExplorer { scope ->
            val plan = failedPlan()
            val contents = root.resolve("tasks/history.json").readText()
            assertTrue("private diagnostics" !in contents && "python3" !in contents && "ready" !in contents)
            val count = host.requests.size
            val journal = planJournal()
            val model = history(scope, journal)
            assertEquals(
                plan,
                journal.state.value.integrations
                    .single(),
            )
            model.dispatch(PlanIntent.Report(plan.id))
            val report = assertNotNull(model.state.value.summary).restore().report()
            assertTrue("Unit tests · Failed · exit 5" in report && "Pending" in report)
            assertEquals(count, host.requests.size)
            model.dispatch(PlanIntent.Report(null))
            val reopened = model.reopen(plan.id)
            assertNull(reopened.error)
            val guide = assertNotNull(reopened.guide)
            assertEquals(listOf("agent/cart", "agent/tax"), guide.sources.map { it.branch })
            assertTrue(guide.verification.failed)
            assertEquals(
                2,
                guide.verification.receipts
                    .single()
                    .attempts.size,
            )
            root.resolve("ready").writeText("ok")
            val verified = model.step(VerificationIntent.Retry)
            assertEquals(1, host.merges())
            assertNull(verified.preview?.review)
            val attempts =
                verified.verification.receipts
                    .single()
                    .attempts
            assertEquals(listOf("Build", "Unit tests", "Unit tests", "Lint"), attempts.map { it.label })
            val done = model.confirm(GitAction.MERGE)
            assertTrue(done.finished)
            assertEquals(2, host.merges())
            val saved =
                journal.state.value.integrations
                    .single()
            assertTrue(saved.finished)
            assertEquals(done.report(), saved.restore().report())
            model.dispatch(GuideIntent.Back)
            assertTrue(model.state.value.integrations)
            assertNull(model.reopen(plan.id).guide)
        }

    @Test
    fun shutdownDuringAnActualCheckLeavesAnInterruptedAttemptWithoutReplayingIt() =
        withExplorer { scope ->
            val started = CompletableDeferred<Unit>()
            var calls = 0
            val process =
                object : ProcessExecutor by TestHost(testConfig()) {
                    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
                        calls++
                        if (calls == 1) return TestHost(testConfig()).executeRaw(config)
                        started.complete(Unit)
                        awaitCancellation()
                    }
                }
            val journal = mergeTasks()
            val runner = MergeVerifier(process, { testChecks() }) { true }
            val job = Job(scope.coroutineContext[Job])
            val first = planner(CoroutineScope(scope.coroutineContext + job), journal, runner)
            first.preview()
            first.saveChecks()
            host.allowIntegration = true
            val review = assertNotNull(first.step(GuideIntent.Review(GitAction.MERGE)).preview)
            first.dispatch(GuideIntent.Approve(review))
            started.await()
            val saved =
                journal.state.value.integrations
                    .single()
            assertTrue(saved.active)
            val snapshot =
                planJournal()
                    .apply { load() }
                    .state.value.integrations
                    .single()
            assertEquals("Check interrupted", snapshot.status)
            assertEquals(
                2,
                snapshot.receipts
                    .single()
                    .attempts.size,
            )
            job.cancelAndJoin()
            val model = history(scope)
            val guide = assertNotNull(model.reopen(snapshot.id).guide)
            assertTrue(guide.verification.failed)
            assertTrue("Unit tests · Interrupted" in guide.report())
            assertEquals(2, calls)
            assertEquals(1, host.merges())
            root.resolve("ready").writeText("ok")
            val result = model.step(VerificationIntent.Retry)
            assertEquals(
                3,
                result.verification.receipts
                    .single()
                    .passed,
            )
            assertEquals(1, host.merges())
        }

    @Test
    fun rejectsChangedCommandsDirtyTargetsAndMovedTipsWithoutReplayingMerges() =
        withExplorer { scope ->
            val plan = failedPlan()
            val changed =
                testChecks().map {
                    if (it.id ==
                        "test"
                    ) {
                        MergeCheck("test", RemoteCommand(it.label, remote.path, listOf("git", "status")))
                    } else {
                        it
                    }
                }
            val verifier = MergeVerifier(TestHost(testConfig()), { changed }) { true }
            val requests = host.requests.size
            val stale = history(scope, verifier = verifier).reopen(plan.id)
            assertTrue("configurations" in assertNotNull(stale.error))
            assertEquals(requests, host.requests.size)
            val model = history(scope)
            val file = remote.resolve("draft.txt")
            file.writeText("working")
            val dirty = model.reopen(plan.id)
            assertNull(dirty.guide)
            assertNotNull(dirty.error)
            assertTrue(file.delete())
            commitRevision("main.txt", "new", "Move target")
            val moved = model.reopen(plan.id)
            assertNull(moved.guide)
            assertTrue("worktree changed" in assertNotNull(moved.error))
            assertEquals(1, host.merges())
        }

    @Test
    fun reopeningAConflictRequiresFreshContinueOrAbortApproval() =
        withExplorer { scope ->
            val id =
                coroutineScope {
                    val model = planner(this, mergeTasks(conflict = true), planVerifier())
                    model.preview()
                    model.step(GuideIntent.Save)
                    host.allowIntegration = true
                    model.confirm(GitAction.MERGE)
                    val conflict = model.confirm(GitAction.MERGE)
                    assertNotNull(conflict.saved).id
                }
            val model = history(scope)
            val state = model.reopen(id)
            val view = assertNotNull(state.guide?.preview, state.error)
            assertNotNull(view.snapshot.paused)
            assertNull(view.review)
            assertTrue(fixtureGit("ls-files", "-u").contains("Cart.kt"))
            val aborted = model.confirm(GitAction.ABORT_INTEGRATION)
            assertEquals(1, aborted.completed)
            assertFalse(assertNotNull(aborted.saved).paused)
            assertEquals("", fixtureGit("status", "--porcelain"))
        }

    @Test
    fun staleWindowCannotRetryOrResurrectARemovedPlan() =
        withExplorer { scope ->
            val plan = failedPlan()
            val journal = planJournal()
            val first = history(scope, journal)
            val second = history(scope, journal)
            assertNotNull(first.reopen(plan.id).guide)
            assertNotNull(second.reopen(plan.id).guide)
            root.resolve("ready").writeText("ok")
            val updated = first.step(VerificationIntent.Retry)
            assertFalse(updated.verification.failed)
            assertNotNull(second.step(VerificationIntent.Retry).error)
            assertEquals(
                updated.saved,
                journal.state.value.integrations
                    .single(),
            )
            second.dispatch(GuideIntent.Back)
            second.dispatch(PlanIntent.Remove(plan.id))
            assertTrue(
                journal.state.value.integrations
                    .isEmpty(),
            )
            assertNotNull(first.confirm(GitAction.MERGE).error)
            assertTrue(
                journal.state.value.integrations
                    .isEmpty(),
            )
            assertEquals(1, host.merges())
        }

    @Test
    fun lostMergeReplyNeverReplaysTheWriteOrAssumesVerificationSucceeded() =
        withExplorer { scope ->
            val id =
                coroutineScope {
                    val model = planner(this, mergeTasks(), planVerifier())
                    model.preview()
                    model.saveChecks()
                    host.allowIntegration = true
                    host.loseReply = true
                    val result = model.confirm(GitAction.MERGE)
                    assertNotNull(result.error)
                    assertTrue(result.verification.receipts.isEmpty())
                    assertNotNull(result.saved).id
                }
            host.loseReply = false
            val journal = planJournal()
            val model = history(scope, journal)
            val plan =
                journal.state.value.integrations
                    .single()
            assertEquals("Check host", plan.status)
            assertFalse("Verified" in plan.restore().report())
            val refused = model.reopen(id)
            assertNull(refused.guide)
            assertNotNull(refused.error)
            assertEquals(1, host.merges())
        }

    @Test
    fun externallyChangedJournalBlocksTheWriteAndKeepsTheOriginalFile() =
        withExplorer { scope ->
            val journal = mergeTasks()
            val model = planner(scope, journal, planVerifier())
            model.preview()
            val file = root.resolve("tasks/history.json")
            file.writeText("modified externally")
            model.saveChecks()
            host.allowIntegration = true
            val result = model.confirm(GitAction.MERGE)
            assertNotNull(result.error)
            assertNotNull(journal.state.value.error)
            assertEquals("modified externally", file.readText())
            assertEquals(0, host.merges())
        }

    @Test
    fun planRetentionAndRemovalLeaveTasksIntact() =
        withExplorer {
            val plan = failedPlan()
            val journal = planJournal()
            journal.load()
            coroutineScope {
                for (index in 1..PLAN_LIMIT) {
                    journal.integration(this, null, plan.copy(id = "plan-$index"))
                }
            }
            val saved = planJournal().apply { load() }
            val rows = saved.state.value.integrations
            assertEquals(PLAN_LIMIT, rows.size)
            assertFalse(rows.any { it.id == plan.id })
            coroutineScope { saved.integration(this, rows.first(), null) }
            val restored = planJournal().apply { load() }.state.value
            assertEquals(PLAN_LIMIT - 1, restored.integrations.size)
            assertEquals(2, restored.records.size)
        }
}
