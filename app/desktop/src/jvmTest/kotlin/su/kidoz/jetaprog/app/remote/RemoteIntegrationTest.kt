package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.integrationFixture(
    diverge: Boolean = true,
    conflict: Boolean = false,
): IntegrationTarget {
    commitSetup()
    val base = commitRevision("Cart.kt", "base\n", "Start")
    fixtureGit("switch", "-c", "discounts")
    val oid = commitRevision("Cart.kt", "discount\n", "Apply discounts")
    fixtureGit("switch", "main")
    val head =
        if (diverge) {
            commitRevision(if (conflict) "Cart.kt" else "Order.kt", "delivery\n", "Add delivery")
        } else {
            base
        }
    return IntegrationTarget("refs/heads/main", head, "refs/heads/discounts", oid)
}

class RemoteIntegrationTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.view(intent: ExplorerIntent): IntegrationState {
        val result = step(intent)
        return assertNotNull(result.git?.integration, result.error)
    }

    private suspend fun RemoteModel.open() {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
    }

    private suspend fun RemoteModel.compare(ref: String = "refs/heads/discounts"): BranchComparison {
        open()
        val branches = step(BranchIntent.Open)
        assertNotNull(branches.git?.branches, branches.error)
        return assertNotNull(view(IntegrationIntent.Compare(ref)).snapshot.comparison)
    }

    private suspend fun RemoteModel.confirm(action: GitAction): ExplorerState {
        assertEquals(action, view(IntegrationIntent.Review(action)).review)
        return step(IntegrationIntent.Confirm)
    }

    @Test
    fun compareRemoteTrackingTipThenFastForwardOnlyAfterReview() =
        withExplorer { scope ->
            val point = integrationFixture(diverge = false)
            val tracking = "refs/remotes/origin/discounts"
            fixtureGit("update-ref", tracking, point.oid)
            val model = model(scope)
            model.open()
            assertNotNull(model.step(IntegrationIntent.Open).git?.branches)
            val comparison = assertNotNull(model.view(IntegrationIntent.Compare(tracking)).snapshot.comparison)
            assertEquals(point.copy(ref = tracking), comparison.target)
            assertEquals(point.head, comparison.base)
            assertEquals(0, comparison.ahead)
            assertEquals("Apply discounts", comparison.incoming.single().subject)
            assertNull(model.view(IntegrationIntent.Review(GitAction.REBASE)).review)
            model.view(IntegrationIntent.Confirm)
            model.view(IntegrationIntent.Review(GitAction.MERGE))
            model.view(ExplorerIntent.Back)
            assertNotNull(model.step(ExplorerIntent.Back).git?.branches)
            assertEquals("base\n", remote.resolve("Cart.kt").readText())
            model.view(IntegrationIntent.Compare(tracking))
            host.allowIntegration = true
            val result = model.confirm(GitAction.MERGE)
            assertNull(result.error)
            assertEquals(point.oid, result.git?.status?.head)
            assertEquals("discount\n", remote.resolve("Cart.kt").readText())
            assertNotNull(result.page)
            assertFalse(local.resolve("Cart.kt").exists())
            model.step(BranchIntent.Open)
            val same = model.view(IntegrationIntent.Compare(point.ref))
            assertFalse(same.permits(GitAction.MERGE))
            assertFalse(same.permits(GitAction.REBASE))
        }

    @Test
    fun mergeDivergentBranchesPreservesBothParents() =
        withExplorer { scope ->
            val point = integrationFixture()
            val model = model(scope)
            val preview = model.compare()
            assertEquals("Add delivery", preview.outgoing.single().subject)
            assertEquals(1, preview.behind)
            assertEquals(0, preview.predictedConflicts ?: 0)
            host.allowIntegration = true
            fixtureGit("config", "branch.main.mergeOptions", "--squash")
            val result = model.confirm(GitAction.MERGE)
            assertNull(result.error)
            assertEquals(point.head + " " + point.oid, fixtureGit("show", "-s", "--format=%P", "HEAD").trim())
            assertEquals("", fixtureGit("status", "--porcelain"))
            assertTrue(assertNotNull(result.git?.status).entries.isEmpty())
        }

    @Test
    fun rebaseReplaysCurrentCommitsWithoutMovingOtherBranches() =
        withExplorer { scope ->
            val point = integrationFixture()
            fixtureGit("branch", "keep", point.head)
            fixtureGit("config", "rebase.updateRefs", "true")
            val model = model(scope)
            model.compare()
            host.allowIntegration = true
            val result = model.confirm(GitAction.REBASE)
            assertNull(result.error)
            assertEquals("main", result.git?.status?.branch)
            assertEquals(point.head, fixtureGit("rev-parse", "keep").trim())
            assertEquals(point.oid, fixtureGit("rev-parse", "HEAD^").trim())
            assertEquals("Add delivery", fixtureGit("log", "-1", "--format=%s").trim())
            assertEquals("discount\n", remote.resolve("Cart.kt").readText())
            assertEquals("delivery\n", remote.resolve("Order.kt").readText())
        }

    @Test
    fun resolveAndContinueBothOperationsFromStatus() {
        for (action in listOf(GitAction.MERGE, GitAction.REBASE)) {
            withExplorer { scope ->
                val point = integrationFixture(conflict = true)
                val model = model(scope)
                val comparison = model.compare()
                assertEquals(1, comparison.predictedConflicts ?: 1)
                host.allowIntegration = true
                host.allowResolution = true
                val result = model.confirm(action)
                val paused = assertNotNull(result.git?.integration, result.error)
                assertEquals(action, paused.snapshot.paused?.operation)
                assertFalse(paused.permits(GitAction.CONTINUE_INTEGRATION))
                assertNull(model.view(IntegrationIntent.Review(GitAction.CONTINUE_INTEGRATION)).review)
                val status = model.step(IntegrationIntent.Changes)
                assertEquals(
                    GitEntry("Cart.kt", "UU"),
                    status.git
                        ?.status
                        ?.entries
                        ?.single(),
                )
                model.step(ConflictIntent.Open("Cart.kt"))
                model.step(ConflictIntent.Take(ConflictChoice.THEIRS))
                model.step(ConflictIntent.Review)
                assertNull(model.step(ConflictIntent.Stage).error)
                val ready = model.view(IntegrationIntent.Open)
                assertEquals(0, ready.snapshot.paused?.conflicts)
                val finished = model.confirm(GitAction.CONTINUE_INTEGRATION)
                assertNull(finished.error)
                assertEquals("main", finished.git?.status?.branch)
                val parent = if (action == GitAction.MERGE) "HEAD^2" else "HEAD^"
                assertEquals(point.oid, fixtureGit("rev-parse", parent).trim())
                assertEquals("", fixtureGit("status", "--porcelain"))
            }
        }
    }

    @Test
    fun abortRequiresReviewAndRestoresOriginalBranchForBothOperations() {
        for (rebase in listOf(false, true)) {
            withExplorer { scope ->
                mergeFixture(rebase = rebase)
                val model = model(scope)
                model.open()
                val paused = assertNotNull(model.view(IntegrationIntent.Open).snapshot.paused)
                model.view(IntegrationIntent.Review(GitAction.ABORT_INTEGRATION))
                model.view(ExplorerIntent.Back)
                assertTrue(fixtureGit("ls-files", "-u").isNotBlank())
                host.allowIntegration = true
                val result = model.confirm(GitAction.ABORT_INTEGRATION)
                assertNull(result.error)
                assertEquals(paused.original, result.git?.status?.head)
                assertEquals(paused.branch, result.git?.status?.branch)
                assertEquals("", fixtureGit("status", "--porcelain"))
            }
        }
    }

    @Test
    fun abortRejectsEditsAfterReviewAndContinueRejectsRestaging() =
        withExplorer { scope ->
            mergeFixture()
            val model = model(scope)
            model.open()
            model.view(IntegrationIntent.Open)
            host.allowIntegration = true
            remote.resolve("Cart.kt").writeText("edited\n")
            assertNotNull(model.confirm(GitAction.ABORT_INTEGRATION).error)
            assertEquals("edited\n", remote.resolve("Cart.kt").readText())
            fixtureGit("add", "Cart.kt")
            model.view(IntegrationIntent.Open)
            stageText("Cart.kt", "new resolution")
            assertNotNull(model.confirm(GitAction.CONTINUE_INTEGRATION).error)
            assertTrue(remote.resolve(".git/MERGE_HEAD").exists())
            assertEquals("new resolution", fixtureGit("show", ":Cart.kt"))
        }

    @Test
    fun dirtyOrMovedBranchesCannotConsumePreview() {
        for (change in listOf("head", "ref", "untracked", "staged")) {
            withExplorer { scope ->
                val point = integrationFixture()
                val model = model(scope)
                model.compare()
                when (change) {
                    "head" -> commitRevision("Extra.kt", "extra", "Concurrent commit")
                    "ref" -> fixtureGit("update-ref", point.ref, point.head)
                    "untracked" -> remote.resolve(".hidden").writeText("keep")
                    "staged" -> stageText("Cart.kt", "keep")
                }
                val head = fixtureGit("rev-parse", "HEAD")
                host.allowIntegration = true
                val result = model.confirm(GitAction.MERGE)
                assertNotNull(result.error)
                assertNull(result.git?.integration)
                assertEquals(head, fixtureGit("rev-parse", "HEAD"))
                assertFalse(remote.resolve(".git/MERGE_HEAD").exists())
            }
        }
    }

    @Test
    fun ignoredContentInTheWayOfRebaseIsPreserved() =
        withExplorer { scope ->
            val point = integrationFixture()
            fixtureGit("switch", "discounts")
            commitRevision("notes", "incoming", "Add notes")
            fixtureGit("switch", "main")
            remote.resolve(".git/info/exclude").appendText("\nnotes/\n")
            val ignored = remote.resolve("notes").apply { mkdir() }.resolve("draft")
            ignored.writeText("keep")
            val model = model(scope)
            model.compare()
            host.allowIntegration = true
            val result = model.confirm(GitAction.REBASE)
            assertTrue(assertNotNull(result.error).contains("ignored"))
            assertEquals("keep", ignored.readText())
            assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
        }

    @Test
    fun mergeCommitsAndCustomRebaseStepsRequireManualHandling() =
        withExplorer { scope ->
            val point = integrationFixture()
            fixtureGit("switch", "-c", "extra")
            commitRevision("Extra.kt", "extra", "Concurrent commit")
            fixtureGit("switch", "main")
            fixtureGit("merge", "--no-ff", "--no-edit", "extra")
            val model = model(scope)
            val comparison = model.compare()
            assertTrue(comparison.merges)
            assertEquals(point.oid, comparison.target.oid)
            assertNull(model.view(IntegrationIntent.Review(GitAction.REBASE)).review)
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Back)
            remote.resolve(".git/rebase-apply").mkdir()
            val result = model.step(IntegrationIntent.Open)
            assertNotNull(result.error)
            assertNull(result.git?.integration)
        }

    @Test
    fun rebaseCanPauseAgainWhileReplayingASecondCommit() =
        withExplorer { scope ->
            integrationFixture(conflict = true)
            commitRevision("Cart.kt", "second\n", "Second update")
            val model = model(scope)
            model.compare()
            host.allowIntegration = true
            assertNotNull(model.confirm(GitAction.REBASE).git?.integration)
            stageText("Cart.kt", "manual\n")
            model.step(ExplorerIntent.Back)
            model.view(IntegrationIntent.Open)
            val next = model.confirm(GitAction.CONTINUE_INTEGRATION)
            assertNull(next.error)
            val paused = assertNotNull(next.git?.integration).snapshot.paused
            assertEquals(1, paused?.conflicts)
            assertNull(model.confirm(GitAction.ABORT_INTEGRATION).error)
            assertEquals("second\n", remote.resolve("Cart.kt").readText())
        }

    @Test
    fun interruptedAndLostRepliesAreNeverReplayed() =
        withExplorer { scope ->
            val point = integrationFixture(diverge = false)
            val model = model(scope)
            model.compare()
            host.allowIntegration = true
            host.pauseIntegration = true
            model.view(IntegrationIntent.Review(GitAction.MERGE))
            model.dispatch(IntegrationIntent.Confirm)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertNull(cancelled.git?.integration)
            assertTrue(assertNotNull(cancelled.error).contains("Interrupted"))
            assertEquals(point.head, fixtureGit("rev-parse", "HEAD").trim())
            host.pauseIntegration = false
            host.loseReply = true
            val retry = model(scope)
            retry.compare()
            val lost = retry.confirm(GitAction.MERGE)
            assertTrue(assertNotNull(lost.error).contains("Git status"))
            assertEquals(point.oid, fixtureGit("rev-parse", "HEAD").trim())
            val calls = host.requests.size
            retry.step(IntegrationIntent.Confirm)
            assertEquals(calls, host.requests.size)
        }

    @Test
    fun malformedMixedOrUnpinnedRequestsAndResponsesAreRejected() {
        val head = "c".repeat(40)
        val point = IntegrationTarget("refs/heads/main", head, "refs/heads/topic", "a".repeat(40))
        val query = GitRequest(GitAction.MERGE, token = "b".repeat(64), target = point)
        assertTrue(query.valid())
        assertFalse(query.copy(token = "").valid())
        assertFalse(query.copy(target = point.copy(ref = "--help")).valid())
        assertFalse(query.copy(target = point.copy(ref = point.current)).valid())
        assertFalse(query.copy(action = GitAction.CONTINUE_INTEGRATION).valid())
        assertFalse(query.copy(action = GitAction.STATUS).valid())
        assertFalse(query.copy(path = "Cart.kt").valid())
        val status = GitStatus("main", head, emptyList(), integration = IntegrationSnapshot(GitAction.REBASE))
        assertFailsWith<IllegalStateException> { status.validate(query) }
        assertFailsWith<IllegalStateException> { status.copy(integration = null).validate(query) }
    }
}
