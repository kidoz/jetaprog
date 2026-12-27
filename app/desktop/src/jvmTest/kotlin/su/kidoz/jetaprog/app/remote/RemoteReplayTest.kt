package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteReplayTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.history(intent: ExplorerIntent): HistoryState {
        val result = step(intent)
        return assertNotNull(result.git?.log, result.error)
    }

    private suspend fun RemoteModel.open(ref: String? = null): HistoryState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        if (ref == null) return history(HistoryIntent.Open)
        step(BranchIntent.Open)
        step(IntegrationIntent.Compare(ref))
        return history(IntegrationIntent.Incoming)
    }

    private suspend fun RemoteModel.preview(
        id: String,
        ref: String? = null,
    ): HistoryState {
        open(ref)
        val state = history(HistoryIntent.Inspect(id))
        assertEquals(id, state.replay?.revision)
        return history(HistoryIntent.ReviewReplay).also { assertTrue(it.reviewing) }
    }

    private suspend fun RemoteModel.finish(action: GitAction): ExplorerState {
        val reviewed = step(IntegrationIntent.Review(action))
        assertEquals(action, reviewed.git?.integration?.review)
        return step(IntegrationIntent.Confirm)
    }

    @Test
    fun cherryPicksOnlyTheSelectedIncomingCommitFromTrackingBranch() =
        withExplorer { scope ->
            val point = integrationFixture()
            fixtureGit("switch", "discounts")
            val tip = commitRevision("Extra.kt", "unselected", "Another change")
            fixtureGit("switch", "main")
            val tracking = "refs/remotes/origin/discounts"
            fixtureGit("update-ref", tracking, tip)
            val model = model(scope)
            val log = model.open(tracking)
            assertEquals(2, log.commits.size)
            assertEquals(tracking, log.query.source?.ref)
            assertNotNull(model.step(ExplorerIntent.Back).git?.integration)
            model.history(IntegrationIntent.Incoming)
            model.history(HistoryIntent.Filter("", "Apply discounts"))
            val filtered = model.history(HistoryIntent.Search)
            assertEquals(point.oid, filtered.commits.single().id)
            model.history(HistoryIntent.Inspect(point.oid))
            assertFalse(model.history(IntegrationIntent.Confirm).reviewing)
            val review = model.history(HistoryIntent.ReviewReplay)
            assertEquals(GitAction.CHERRY_PICK, review.replay?.action)
            val diff = assertNotNull(model.history(HistoryIntent.Diff("Cart.kt")).diff)
            assertEquals("base\n", diff.left)
            assertEquals("discount\n", diff.right)
            assertNotNull(model.history(IntegrationIntent.Confirm).diff)
            assertTrue(model.history(ExplorerIntent.Back).reviewing)
            assertFalse(model.history(ExplorerIntent.Back).reviewing)
            assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
            model.history(HistoryIntent.ReviewReplay)
            host.allowIntegration = true
            val result = model.step(IntegrationIntent.Confirm)
            assertNull(result.error)
            assertEquals("main", result.git?.status?.branch)
            assertEquals(point.head, fixtureGit("rev-parse", "HEAD^").trim())
            assertEquals(tip, fixtureGit("rev-parse", tracking).trim())
            assertEquals("Apply discounts", fixtureGit("log", "-1", "--format=%s").trim())
            assertEquals("discount\n", remote.resolve("Cart.kt").readText())
            assertFalse(remote.resolve("Extra.kt").exists())
            assertFalse(local.resolve("Cart.kt").exists())
            assertNotNull(result.page)
        }

    @Test
    fun revertPreviewsInverseOfEarlierCommitAndKeepsSubsequentWork() =
        withExplorer { scope ->
            val point = integrationFixture()
            val latest = commitRevision("Extra.kt", "keep", "Later work")
            val model = model(scope)
            assertTrue(model.preview(point.head).reverting)
            val diff = assertNotNull(model.history(HistoryIntent.Diff("Order.kt")).diff)
            assertEquals("delivery\n", diff.left)
            assertEquals("", diff.right)
            assertEquals("000000", diff.newMode)
            model.step(ExplorerIntent.Back)
            assertTrue(remote.resolve("Order.kt").exists())
            host.allowIntegration = true
            val result = model.step(IntegrationIntent.Confirm)
            assertNull(result.error)
            assertEquals(latest, fixtureGit("rev-parse", "HEAD^").trim())
            assertTrue(fixtureGit("log", "-1", "--format=%B").contains(point.head))
            assertFalse(remote.resolve("Order.kt").exists())
            assertEquals("keep", remote.resolve("Extra.kt").readText())
            assertTrue(assertNotNull(result.git?.status).entries.isEmpty())
        }

    @Test
    fun incomingHistoryCanPageBeyondComparisonLimit() =
        withExplorer { scope ->
            val point = integrationFixture()
            fixtureGit("switch", "discounts")
            repeat(20) { commitRevision("Other.kt", "item$it", "Change $it") }
            fixtureGit("switch", "main")
            val model = model(scope)
            assertTrue(model.open(point.ref).more)
            val older = model.history(HistoryIntent.Page(true))
            assertEquals("discounts → main", older.label)
            assertEquals(point.oid, older.commits.single().id)
            assertFalse(older.more)
            model.history(HistoryIntent.Inspect(point.oid))
            assertEquals(20, model.history(ExplorerIntent.Back).query.offset)
            assertNotNull(model.step(ExplorerIntent.Back).git?.integration)
            assertNotNull(model.step(ExplorerIntent.Back).git?.branches)
        }

    @Test
    fun resumeAfterResolvingOrAbortBothOperations() {
        for (pick in listOf(true, false)) {
            for (abort in listOf(true, false)) {
                withExplorer { scope ->
                    val point = integrationFixture(conflict = true)
                    val model = model(scope)
                    if (pick) {
                        model.preview(point.oid, point.ref)
                    } else {
                        val change = commitRevision("Cart.kt", "new\n", "Latest")
                        commitRevision("Cart.kt", "later\n", "Follow-up")
                        model.preview(change)
                    }
                    val original = fixtureGit("rev-parse", "HEAD").trim()
                    host.allowIntegration = true
                    host.allowResolution = true
                    val paused = model.step(IntegrationIntent.Confirm)
                    val state = assertNotNull(paused.git?.integration, paused.error)
                    val operation = if (pick) GitAction.CHERRY_PICK else GitAction.REVERT
                    assertEquals(operation, state.snapshot.paused?.operation)
                    assertFalse(state.permits(GitAction.CONTINUE_INTEGRATION))
                    val changes = model.step(IntegrationIntent.Changes)
                    assertEquals(operation, changes.git?.status?.pendingReplay)
                    assertEquals(
                        "UU",
                        changes.git
                            ?.status
                            ?.entries
                            ?.single()
                            ?.codes,
                    )
                    if (!abort) {
                        model.step(ConflictIntent.Open("Cart.kt"))
                        model.step(ConflictIntent.Take(ConflictChoice.THEIRS))
                        model.step(ConflictIntent.Review)
                        val staged = model.step(ConflictIntent.Stage)
                        assertNull(staged.error)
                        assertEquals(operation, staged.git?.status?.pendingReplay)
                    }
                    val reconnect = model(scope)
                    reconnect.step(ExplorerIntent.Open)
                    reconnect.step(GitIntent.Open)
                    reconnect.step(GitIntent.Refresh)
                    val resumed = reconnect.step(IntegrationIntent.Open)
                    assertEquals(operation, assertNotNull(resumed.git?.integration).snapshot.paused?.operation)
                    val action = if (abort) GitAction.ABORT_INTEGRATION else GitAction.CONTINUE_INTEGRATION
                    val result = reconnect.finish(action)
                    assertNull(result.error)
                    assertNull(result.git?.status?.pendingReplay)
                    assertEquals(original, fixtureGit("rev-parse", if (abort) "HEAD" else "HEAD^").trim())
                    assertEquals("", fixtureGit("status", "--porcelain"))
                    val expected =
                        if (pick) {
                            if (abort) "delivery" else "discount"
                        } else {
                            if (abort) "later" else "delivery"
                        }
                    assertEquals(expected, remote.resolve("Cart.kt").readText().trim())
                }
            }
        }
    }

    @Test
    fun rejectsStaleTipsDirtyCheckoutsAndTamperedPreviews() {
        for (change in listOf("destination", "source", "dirty", "token")) {
            withExplorer { scope ->
                val point = integrationFixture()
                val model = model(scope)
                val review = model.preview(point.oid, point.ref)
                host.allowIntegration = true
                when (change) {
                    "destination" -> {
                        fixtureGit("switch", "-c", "different")
                    }

                    "source" -> {
                        fixtureGit("update-ref", point.ref, point.head)
                    }

                    "dirty" -> {
                        remote.resolve(".hidden").writeText("keep")
                    }

                    "token" -> {
                        val plan = assertNotNull(review.replay).copy(token = "0".repeat(64))
                        assertFailsWith<IllegalStateException> {
                            copies.git(target, remote.path, GitRequest(GitAction.CHERRY_PICK, replay = plan))
                        }
                    }
                }
                if (change != "token") {
                    val failed = model.step(IntegrationIntent.Confirm)
                    assertNotNull(failed.error)
                    assertNull(failed.git?.log)
                }
                assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
                assertEquals("base\n", remote.resolve("Cart.kt").readText())
            }
        }
    }

    @Test
    fun mergePartialEmptyAndDetachedCommitsHaveNoReplayPlan() =
        withExplorer { scope ->
            integrationFixture()
            fixtureGit("merge", "--no-edit", "discounts")
            val merge = fixtureGit("rev-parse", "HEAD").trim()
            val hidden = commitRevision(".hidden", "private", "Hidden change")
            fixtureGit("commit", "--allow-empty", "-qm", "Empty")
            val empty = fixtureGit("rev-parse", "HEAD").trim()
            val model = model(scope)
            model.open()
            for (id in listOf(merge, hidden, empty)) {
                assertNull(model.history(HistoryIntent.Inspect(id)).replay)
                assertFalse(model.history(HistoryIntent.ReviewReplay).reviewing)
                model.history(ExplorerIntent.Back)
            }
            fixtureGit("switch", "--detach", "discounts")
            val detached = model(scope)
            val tip = detached.open().commits.first()
            assertNull(detached.history(HistoryIntent.Inspect(tip.id)).replay)
        }

    @Test
    fun redundantCherryPickCanBeAbortedWithoutAnEmptyCommit() =
        withExplorer { scope ->
            val point = integrationFixture()
            val original = commitRevision("Cart.kt", "discount\n", "Already applied")
            val model = model(scope)
            model.preview(point.oid, point.ref)
            host.allowIntegration = true
            val stopped = model.step(IntegrationIntent.Confirm)
            val state = assertNotNull(stopped.git?.integration, stopped.error)
            assertEquals(0, state.snapshot.paused?.staged)
            assertFalse(state.permits(GitAction.CONTINUE_INTEGRATION))
            assertNull(model.finish(GitAction.ABORT_INTEGRATION).error)
            assertEquals(original, fixtureGit("rev-parse", "HEAD").trim())
            assertEquals("", fixtureGit("status", "--porcelain"))
        }

    @Test
    fun shallowBoundaryIsNotTreatedAsAnInitialImport() =
        withExplorer { scope ->
            val point = integrationFixture()
            remote.resolve(".git/shallow").writeText(point.head + "\n")
            val model = model(scope)
            model.open()
            assertNull(model.history(HistoryIntent.Inspect(point.head)).replay)
        }

    @Test
    fun abortDetectsWorkingConflictEditsAfterReview() =
        withExplorer { scope ->
            val point = integrationFixture(conflict = true)
            val model = model(scope)
            model.preview(point.oid, point.ref)
            host.allowIntegration = true
            model.step(IntegrationIntent.Confirm)
            model.step(IntegrationIntent.Review(GitAction.ABORT_INTEGRATION))
            remote.resolve("Cart.kt").writeText("manual edit")
            assertNotNull(model.step(IntegrationIntent.Confirm).error)
            assertEquals("manual edit", remote.resolve("Cart.kt").readText())
            assertTrue(remote.resolve(".git/CHERRY_PICK_HEAD").exists())
        }

    @Test
    fun cancelledAndUnacknowledgedWritesConsumeReview() =
        withExplorer { scope ->
            val point = integrationFixture()
            val model = model(scope)
            model.preview(point.head)
            host.allowIntegration = true
            host.pauseIntegration = true
            model.dispatch(IntegrationIntent.Confirm)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertNotNull(cancelled.error)
            assertNull(cancelled.git?.log)
            assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
            host.pauseIntegration = false
            host.loseReply = true
            val retry = model(scope)
            retry.preview(point.head)
            val lost = retry.step(IntegrationIntent.Confirm)
            assertTrue(assertNotNull(lost.error).contains("Git status"))
            assertNull(lost.git?.log)
            val count = host.requests.size
            retry.step(IntegrationIntent.Confirm)
            assertEquals(count, host.requests.size)
            assertEquals(point.head, fixtureGit("rev-parse", "HEAD^").trim())
        }

    @Test
    fun mixedQueriesAndMismatchedCommitReceiptsAreRefused() {
        val point = IntegrationTarget("refs/heads/main", "a".repeat(40), "refs/heads/feature", "b".repeat(40))
        val plan = ReplayPlan(point.current, point.head, point.oid, "c".repeat(64), point)
        val query = GitRequest(GitAction.CHERRY_PICK, replay = plan)
        assertTrue(query.valid())
        assertFalse(query.copy(action = GitAction.REVERT).valid())
        assertFalse(query.copy(action = GitAction.STATUS).valid())
        assertFalse(query.copy(target = point).valid())
        assertFalse(query.copy(replay = plan.copy(revision = "--help")).valid())
        assertFalse(query.copy(replay = plan.copy(token = "")).valid())
        assertFalse(HistoryQuery(anchor = point.head, source = point, path = "Cart.kt").valid())
        val status =
            GitStatus("main", point.head, emptyList(), integration = IntegrationSnapshot(GitAction.CHERRY_PICK))
        assertFailsWith<IllegalStateException> { status.validate(query) }
        assertFailsWith<IllegalStateException> { status.copy(head = point.oid, branch = "other").validate(query) }
    }
}
