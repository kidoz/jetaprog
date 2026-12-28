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

internal suspend fun ExplorerFixture.comparisonFixture(): TaskJournal {
    val linked = worktreeFixture()
    host.allowCommit = false
    val cart = target.copy(folder = linked.path)
    val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
    saveDashboardCopy()
    sync.download(sync.compare(cart)) { false }
    val base = fixtureGit("rev-parse", "HEAD").trim()
    commitRevision("Cart.kt", "committed", "First change")
    remote.resolve("Cart.kt").writeText("staged")
    fixtureGit("add", "Cart.kt")
    remote.resolve("Cart.kt").writeText("main result")
    remote.resolve("Only.kt").writeText("new")
    linked.resolve("Cart.kt").writeText("agent result")
    fixtureGit("-C", linked.path, "commit", "-am", "Second change")
    val journal = TaskJournal(root.resolve("tasks/history.json"))
    journal.load()
    val main = WorktreeTask("main", base, TaskPhase.COMPLETED, id = "main", startedAt = 1000, finishedAt = 9000)
    val other = main.copy(branch = "agent/cart", id = "cart")
    coroutineScope {
        journal.record(this, TaskRecord(target, remote.path, "codex-acp", main, savedText = "private task"))
        journal.record(this, TaskRecord(cart, linked.path, "claude-agent-acp", other))
    }
    return journal
}

private suspend fun ExplorerFixture.picked(
    scope: CoroutineScope,
    journal: TaskJournal,
): DashboardModel {
    val model = DashboardModel(copies, scope, journal = journal) { error("Unexpected open") }
    model.load(local.path)
    model.dispatch(JournalIntent.History(TaskFilters()))
    model.dispatch(ComparisonIntent.Open)
    model.dispatch(ComparisonIntent.Pick("main"))
    model.dispatch(ComparisonIntent.Pick("cart"))
    return model
}

private suspend fun DashboardModel.step(intent: ComparisonIntent): TaskComparison {
    dispatch(intent)
    return checkNotNull(state.first { it.comparison?.busy == false }.comparison)
}

class TaskComparisonTest {
    @Test
    fun combinesLayersAndChecksOverlapWithoutTouchingGitOrSavingPromptsInThePlan() =
        withExplorer { scope ->
            val journal = comparisonFixture()
            val before = fixtureGit("status", "--porcelain")
            val branches = fixtureGit("show-ref")
            val model = picked(scope, journal)
            assertTrue(host.requests.isEmpty())
            val comparison = model.step(ComparisonIntent.Read)
            assertNull(comparison.error)
            assertEquals(listOf("Cart.kt", "Only.kt"), comparison.paths.map { it.path })
            assertEquals(1, comparison.overlaps)
            assertEquals("Commit + Index + Worktree", comparison.results.first().layers("Cart.kt"))
            val count = host.requests.size
            val order = model.step(ComparisonIntent.Earlier("cart"))
            assertEquals(listOf("cart", "main"), order.ids)
            assertTrue(order.order().contains("1. agent/cart"))
            assertTrue(order.order().contains("Possible conflict · Cart.kt"))
            assertFalse(order.order().contains("private task"))
            assertTrue(model.step(ComparisonIntent.Filter).overlapsOnly)
            assertEquals(count, host.requests.size)
            val read = model.step(ComparisonIntent.Inspect("Cart.kt", order.ids))
            assertNull(read.error)
            val detail = assertNotNull(read.detail)
            assertEquals("Possible conflict near starting line 1", detail.finding)
            assertTrue(detail.left.startsWith("agent/cart"))
            assertTrue(detail.right.startsWith("main"))
            assertTrue(detail.needsReview)
            assertEquals(
                "agent result",
                detail.diff.editor
                    .single()
                    .text,
            )
            assertEquals(
                "main result",
                detail.diff.disk
                    .single()
                    .text,
            )
            assertTrue(model.step(ComparisonIntent.Back).overlapsOnly)
            val single = model.step(ComparisonIntent.Inspect("Only.kt", listOf("main")))
            assertTrue(assertNotNull(single.detail).left.contains("absent"))
            assertEquals(branches, fixtureGit("show-ref"))
            assertEquals(before, fixtureGit("status", "--porcelain"))
            assertTrue(
                host.requests.all {
                    it
                        .getValue("git")
                        .jsonObject
                        .getValue("action")
                        .jsonPrimitive.content in
                        setOf("HISTORY", "WORKTREES", "STATUS", "REVIEW")
                },
            )
        }

    @Test
    fun distinguishesIndependentEditsIdenticalChangesAndDeletion() =
        withExplorer { scope ->
            commitSetup()
            val base = commitRevision("Cart.kt", "first\nsecond\nthird\n", "Start")
            val linked = root.resolve("shop-agent")
            fixtureGit("worktree", "add", "-b", "agent/cart", linked.path)
            val cart = target.copy(folder = linked.path)
            val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
            saveDashboardCopy()
            sync.download(sync.compare(cart)) { false }
            val journal = TaskJournal(root.resolve("tasks/history.json"))
            journal.load()
            val task = WorktreeTask("main", base, TaskPhase.COMPLETED, id = "main")
            coroutineScope {
                journal.record(this, TaskRecord(target, remote.path, "first", task))
                val other = task.copy(branch = "agent/cart", id = "cart")
                journal.record(this, TaskRecord(cart, linked.path, "second", other))
            }
            val model = picked(scope, journal)
            val left = remote.resolve("Cart.kt")
            val right = linked.resolve("Cart.kt")
            left.writeText("one\nsecond\nthird\n")
            right.writeText("first\nsecond\nthree\n")
            val ids = model.step(ComparisonIntent.Read).ids
            val inspect = ComparisonIntent.Inspect("Cart.kt", ids)
            val independent = assertNotNull(model.step(inspect).detail)
            assertEquals("No competing text edits detected", independent.finding)
            assertFalse(independent.needsReview)
            model.step(ComparisonIntent.Back)
            right.writeText(left.readText())
            assertEquals("Identical results", model.step(inspect).detail?.finding)
            model.step(ComparisonIntent.Back)
            assertTrue(right.delete())
            model.step(ComparisonIntent.Read)
            assertEquals("Possible conflict · deletion and edit", model.step(inspect).detail?.finding)
        }

    @Test
    fun refreshRejectsChangedBranchAndDiffRejectsStaleStatus() =
        withExplorer { scope ->
            val model = picked(scope, comparisonFixture())
            val original = model.step(ComparisonIntent.Read)
            assertNull(original.error)
            remote.resolve("Late.kt").writeText("late")
            val stale = model.step(ComparisonIntent.Inspect("Cart.kt", original.ids))
            assertNull(stale.detail)
            assertTrue(assertNotNull(stale.error).contains("Checkout changed"))
            assertEquals(3, model.step(ComparisonIntent.Read).paths.size)
            fixtureGit("checkout", "-b", "replacement")
            val failed = model.step(ComparisonIntent.Read)
            assertTrue(failed.results.isEmpty())
            assertTrue(assertNotNull(failed.error).contains("Checkout changed"))
        }

    @Test
    fun rejectsDuplicateAndUnrelatedCheckoutsAndCancelsPendingReview() =
        withExplorer { scope ->
            val journal = comparisonFixture()
            val records = journal.state.value.records
            val first = records.first()
            assertFalse(first.compatibleWith(listOf(first)))
            assertFalse(first.copy(target = first.target.copy(port = "1234")).compatibleWith(records.drop(1)))
            assertFailsWith<IllegalArgumentException> { copies.compareTasks(listOf(first, first)) }
            assertTrue(host.requests.isEmpty())
            val unrelated = records.last().copy(resolved = "/other/repository")
            assertFailsWith<IllegalStateException> { copies.compareTasks(listOf(first, unrelated)) }
            val model = picked(scope, journal)
            host.pauseHistory = true
            model.dispatch(ComparisonIntent.Read)
            host.waiting.await()
            val cancelled = model.step(ComparisonIntent.Back)
            assertTrue(cancelled.results.isEmpty())
            assertNull(cancelled.error)
            host.release.complete(Unit)
            model.dispatch(ComparisonIntent.Back)
            assertNull(model.state.value.comparison)
        }

    @Test
    fun groupsThreeBranchesAndFlagsFileDirectoryCollisionsConflictsAndPartialData() {
        fun result(
            name: String,
            vararg entries: GitEntry,
        ): TaskResult {
            val endpoint = SshEndpoint("host", "/repo/$name")
            val task = WorktreeTask(name, "f".repeat(40), TaskPhase.COMPLETED)
            val status = GitStatus(name, task.base, entries.toList(), limited = name == "one")
            return TaskResult(TaskRecord(endpoint, endpoint.folder, "agent", task), status, null)
        }
        val one = result("one", GitEntry("lib", ".?"), GitEntry("README", "M."))
        val two = result("two", GitEntry("lib/file", ".?"), GitEntry("README", ".M"))
        val three = result("three", GitEntry("README", "MM"), GitEntry("pending", "UU"))
        val comparison = TaskComparison(results = listOf(one, two, three))
        assertEquals(3, comparison.overlaps)
        assertTrue(comparison.paths.first().conflict)
        assertEquals(
            3,
            comparison.paths
                .single { it.path == "README" }
                .owners.size,
        )
        assertEquals(2, comparison.paths.count { it.collision })
        assertTrue(comparison.order().contains("Partial list"))
        assertTrue(comparison.order().contains("Unresolved Git conflict"))
    }
}
