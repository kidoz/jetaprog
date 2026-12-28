package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal suspend fun ExplorerFixture.mergeTasks(
    conflict: Boolean = false,
    diverge: Boolean = true,
): TaskJournal {
    val cart = worktreeFixture()
    val base = fixtureGit("rev-parse", "HEAD").trim()
    val tax = root.resolve("shop-tax")
    fixtureGit("worktree", "add", "-b", "agent/tax", tax.path)
    if (diverge) commitRevision("Main.kt", "target", "Update target")
    cart.resolve("Cart.kt").writeText("cart")
    fixtureGit("-C", cart.path, "commit", "-am", "Update cart")
    tax.resolve(if (conflict) "Cart.kt" else "Tax.kt").writeText("tax")
    fixtureGit("-C", tax.path, "add", ".")
    fixtureGit("-C", tax.path, "commit", "-m", "Update tax")
    val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
    val journal = TaskJournal(root.resolve("tasks/history.json"))
    journal.load()
    saveDashboardCopy()
    for ((id, directory) in listOf("cart" to cart, "tax" to tax)) {
        val endpoint = target.copy(folder = directory.path)
        sync.download(sync.compare(endpoint)) { false }
        val task = WorktreeTask("agent/$id", base, TaskPhase.COMPLETED, id = id, startedAt = 1000, finishedAt = 9000)
        coroutineScope { journal.record(this, TaskRecord(endpoint, directory.path, "codex-acp", task)) }
    }
    return journal
}

internal suspend fun DashboardModel.step(intent: GuideIntent): GuidedMerge {
    dispatch(intent)
    return checkNotNull(state.first { it.guide?.busy == false }.guide)
}

internal suspend fun DashboardModel.preview(branch: String = "main"): GuidedMerge {
    val choices = step(GuideIntent.Open)
    assertNull(choices.error)
    return step(GuideIntent.Select(choices.targets.single { it.branch == branch }))
}

internal suspend fun DashboardModel.confirm(action: GitAction): GuidedMerge {
    val view = assertNotNull(step(GuideIntent.Review(action)).preview)
    assertEquals(action, view.review)
    return step(GuideIntent.Approve(view))
}

internal suspend fun ExplorerFixture.planner(
    scope: CoroutineScope,
    journal: TaskJournal,
    verifier: MergeVerifier? = null,
    busy: (Set<String>) -> Boolean = { false },
): DashboardModel {
    val model =
        DashboardModel(copies, scope, journal = journal, agentBusy = busy, verifier = verifier) {
            error("Unexpected open")
        }
    model.load(local.path)
    model.dispatch(JournalIntent.History(TaskFilters()))
    model.dispatch(ComparisonIntent.Open)
    model.dispatch(ComparisonIntent.Pick("cart"))
    model.dispatch(ComparisonIntent.Pick("tax"))
    model.dispatch(ComparisonIntent.Read)
    val result = checkNotNull(model.state.first { it.comparison?.busy == false }.comparison)
    assertNull(result.error)
    return model
}

internal fun ExplorerHost.merges() =
    requests.count {
        it["git"]
            ?.jsonObject
            ?.get("action")
            ?.jsonPrimitive
            ?.content == "MERGE"
    }

class GuidedMergeTest {
    @Test
    fun simulatesTheSelectedOrderWithoutWritingThenApprovesExactlyOneStepAtATime() =
        withExplorer { scope ->
            val model = planner(scope, mergeTasks())
            model.dispatch(ComparisonIntent.Earlier("tax"))
            val refs = fixtureGit("show-ref")
            val objects = fixtureGit("count-objects")
            val preview = model.preview()
            assertNull(preview.error)
            assertEquals(listOf("agent/tax", "agent/cart"), preview.sources.map { it.branch })
            assertEquals(
                listOf(MergeKind.MERGE, MergeKind.MERGE),
                preview.preview
                    ?.snapshot
                    ?.forecast
                    ?.map { it.kind },
            )
            assertEquals(refs, fixtureGit("show-ref"))
            assertEquals(objects, fixtureGit("count-objects"))
            assertEquals("", fixtureGit("status", "--porcelain"))
            assertEquals(0, host.merges())
            val discarded = assertNotNull(model.step(GuideIntent.Review(GitAction.MERGE)).preview)
            model.step(GuideIntent.Back)
            val reviewed = assertNotNull(model.step(GuideIntent.Review(GitAction.MERGE)).preview)
            model.step(GuideIntent.Approve(discarded))
            assertEquals(0, host.merges())
            host.allowIntegration = true
            host.pauseIntegration = true
            model.dispatch(GuideIntent.Approve(reviewed))
            host.waiting.await()
            model.dispatch(GuideIntent.Back)
            model.dispatch(GuideIntent.Approve(reviewed))
            assertTrue(checkNotNull(model.state.value.guide).writing)
            host.release.complete(Unit)
            val next = checkNotNull(model.state.first { it.guide?.busy == false }.guide)
            assertNull(next.error)
            assertEquals(1, next.completed)
            assertEquals(1, host.merges())
            assertEquals("tax", remote.resolve("Tax.kt").readText())
            assertEquals("base", remote.resolve("Cart.kt").readText())
            assertEquals(
                fixtureGit("rev-parse", "HEAD").trim(),
                next.preview
                    ?.snapshot
                    ?.comparison
                    ?.target
                    ?.head,
            )
            assertNull(next.preview?.review)
            model.step(GuideIntent.Approve(reviewed))
            assertEquals(1, host.merges())
            val done = model.confirm(GitAction.MERGE)
            assertNull(done.error)
            assertTrue(done.finished)
            assertEquals("cart", remote.resolve("Cart.kt").readText())
            assertEquals("base", local.resolve("Cart.kt").readText())
            assertTrue(model.step(GuideIntent.Refresh).finished)
            assertEquals(2, host.merges())
            model.dispatch(GuideIntent.Back)
            assertTrue(checkNotNull(model.state.value.comparison).results.isEmpty())
        }

    @Test
    fun predictsLaterCollisionAndContinuesOnlyAfterRealGitResolution() =
        withExplorer { scope ->
            val tasks = mergeTasks(conflict = true)
            val model = planner(scope, tasks)
            val preview = model.preview()
            assertNull(preview.error)
            val forecast = assertNotNull(preview.preview).snapshot.forecast
            assertEquals(MergeKind.MERGE, forecast.first().kind)
            assertEquals(MergeForecast(MergeKind.CONFLICT, 1, listOf("Cart.kt")), forecast.last())
            host.allowIntegration = true
            val second = model.confirm(GitAction.MERGE)
            assertEquals(
                1,
                second.preview
                    ?.snapshot
                    ?.comparison
                    ?.predictedConflicts,
            )
            val paused = model.confirm(GitAction.MERGE)
            assertEquals(
                1,
                paused.preview
                    ?.snapshot
                    ?.paused
                    ?.conflicts,
            )
            assertEquals(1, paused.completed)
            assertNull(model.step(GuideIntent.Review(GitAction.CONTINUE_INTEGRATION)).preview?.review)
            assertTrue(fixtureGit("ls-files", "-u").contains("Cart.kt"))
            val reopened = planner(scope, tasks)
            val restored = reopened.preview()
            assertNull(restored.error)
            assertEquals(1, restored.completed)
            assertNotNull(restored.preview?.snapshot?.paused)
            remote.resolve("Cart.kt").writeText("combined")
            fixtureGit("add", "Cart.kt")
            assertEquals(
                0,
                reopened
                    .step(GuideIntent.Refresh)
                    .preview
                    ?.snapshot
                    ?.paused
                    ?.conflicts,
            )
            val done = reopened.confirm(GitAction.CONTINUE_INTEGRATION)
            assertNull(done.error)
            assertTrue(done.finished)
            assertEquals("combined", fixtureGit("show", "HEAD:Cart.kt"))
            assertEquals("", fixtureGit("status", "--porcelain"))
        }

    @Test
    fun abortReturnsToTheLastApprovedTipAndLeavesPriorMergesIntact() =
        withExplorer { scope ->
            val model = planner(scope, mergeTasks(conflict = true, diverge = false))
            assertEquals(
                MergeKind.FAST_FORWARD,
                model
                    .preview()
                    .preview
                    ?.snapshot
                    ?.forecast
                    ?.first()
                    ?.kind,
            )
            host.allowIntegration = true
            val tip = model.confirm(GitAction.MERGE).target?.head
            assertNotNull(
                model
                    .confirm(GitAction.MERGE)
                    .preview
                    ?.snapshot
                    ?.paused,
            )
            val aborted = model.confirm(GitAction.ABORT_INTEGRATION)
            assertNull(aborted.error)
            assertNull(aborted.preview)
            assertEquals(1, aborted.completed)
            assertEquals(tip, fixtureGit("rev-parse", "HEAD").trim())
            assertEquals("cart", remote.resolve("Cart.kt").readText())
            assertEquals(1, model.step(GuideIntent.Refresh).completed)
            assertEquals(2, host.merges())
        }

    @Test
    fun staleTipsActiveAgentsAndDirtyWorktreesPreventWrites() =
        withExplorer { scope ->
            var busy = true
            val model = planner(scope, mergeTasks()) { busy && local.path in it }
            assertTrue(assertNotNull(model.preview().error).contains("active agents"))
            busy = false
            val dirty = remote.resolve("Draft.kt")
            dirty.writeText("keep")
            assertNotNull(model.step(GuideIntent.Refresh).error)
            assertTrue(dirty.delete())
            assertNull(model.step(GuideIntent.Refresh).error)
            busy = true
            assertNotNull(model.confirm(GitAction.MERGE).error)
            busy = false
            val cart = root.resolve("shop-agent")
            cart.resolve("Cart.kt").writeText("changed")
            assertTrue(assertNotNull(model.step(GuideIntent.Refresh).error).contains("stash"))
            cart.resolve("Cart.kt").writeText("cart")
            assertNull(model.step(GuideIntent.Refresh).error)
            cart.resolve("Cart.kt").writeText("changed")
            fixtureGit("-C", cart.path, "commit", "-am", "Move source")
            assertNotNull(model.confirm(GitAction.MERGE).error)
            assertEquals(0, host.merges())
            assertEquals("base", remote.resolve("Cart.kt").readText())
        }

    @Test
    fun aFailedNextPreviewRetainsTheConfirmedMerge() =
        withExplorer { scope ->
            var block = true
            val model = planner(scope, mergeTasks()) { block && host.merges() > 0 }
            assertNull(model.preview().error)
            host.allowIntegration = true
            val stopped = model.confirm(GitAction.MERGE)
            assertEquals(1, stopped.completed)
            assertEquals("Merged agent/cart into main.", stopped.message)
            assertTrue(assertNotNull(stopped.error).contains("Next preview stopped"))
            assertNull(stopped.preview)
            assertEquals(fixtureGit("rev-parse", "HEAD").trim(), stopped.target?.head)
            block = false
            val checked = model.step(GuideIntent.Refresh)
            assertNull(checked.error)
            assertEquals("agent/tax", checked.current?.branch)
            assertEquals(1, host.merges())
        }

    @Test
    fun aLostReplyRequiresRecheckingTheHostAndDoesNotReplay() =
        withExplorer { scope ->
            val model = planner(scope, mergeTasks())
            assertNull(model.preview().error)
            host.allowIntegration = true
            host.loseReply = true
            val uncertain = model.confirm(GitAction.MERGE)
            assertNotNull(uncertain.error)
            assertNull(uncertain.preview)
            host.loseReply = false
            val checked = model.step(GuideIntent.Refresh)
            assertNull(checked.error)
            assertEquals(1, checked.completed)
            assertEquals("agent/tax", checked.current?.branch)
            assertNull(checked.preview?.review)
            assertEquals(1, host.merges())
        }

    @Test
    fun choosingATaskBranchSkipsItAndValidatesThePinnedRequest() =
        withExplorer { scope ->
            val model = planner(scope, mergeTasks())
            val preview = model.preview("agent/tax")
            assertNull(preview.error)
            assertEquals("agent/cart", preview.sources.single().branch)
            val point =
                assertNotNull(
                    preview.preview
                        ?.snapshot
                        ?.comparison
                        ?.target,
                )
            val query = GitRequest(GitAction.INTEGRATION, target = point, order = listOf(point))
            assertTrue(query.valid())
            assertFalse(query.copy(order = listOf(point, point)).valid())
            assertFalse(query.copy(order = listOf(point.copy(head = "b".repeat(40)))).valid())
            assertFalse(query.copy(action = GitAction.MERGE, token = "c".repeat(64)).valid())
            assertFailsWith<IllegalStateException> {
                preview.preview.snapshot
                    .copy(forecast = emptyList())
                    .validate(query, point.branch, point.head)
            }
            assertFailsWith<IllegalStateException> { MergeForecast(MergeKind.CONFLICT, 1, listOf("../bad")).validate() }
        }
}
