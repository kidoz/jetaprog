package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.worktreeFixture(): File {
    commitSetup()
    commitRevision("Cart.kt", "base", "Start")
    val linked = root.resolve("shop-agent")
    fixtureGit("worktree", "add", "-b", "agent/cart", linked.path)
    return linked
}

class RemoteWorktreesTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.view(intent: ExplorerIntent): WorktreeState {
        val result = step(intent)
        return assertNotNull(result.git?.worktrees, result.error)
    }

    private suspend fun RemoteModel.open(): WorktreeState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return view(WorktreeIntent.Open)
    }

    private suspend fun RemoteModel.review(
        folder: String,
        branch: String,
    ): WorktreeChange {
        view(WorktreeIntent.New)
        view(WorktreeIntent.Folder(folder))
        view(WorktreeIntent.Branch(branch))
        return assertNotNull(view(WorktreeIntent.Review).review)
    }

    @Test
    fun createsSiblingFromCommittedTipOnlyAfterExplicitReview() =
        withExplorer { scope ->
            commitSetup()
            val head = commitRevision("Cart.kt", "base", "Start")
            remote.resolve("Cart.kt").writeText("unsaved on host")
            val model = model(scope)
            val state = model.open()
            assertEquals(1, state.list.active.changes)
            assertFalse(state.watching)
            val name = "agent's copy"
            val change = model.review(name, "agent/cart")
            assertEquals(head, change.start)
            val linked = root.resolve(name)
            assertEquals(linked.path, change.path)
            assertFalse(linked.exists())
            assertTrue(model.view(ExplorerIntent.Back).creating)
            model.view(WorktreeIntent.Confirm)
            assertFalse(linked.exists())
            model.view(WorktreeIntent.Review)
            host.allowWorktree = true
            val list = model.view(WorktreeIntent.Confirm).list
            assertEquals(2, list.entries.size)
            assertEquals("agent/cart", list.entries.single { !it.main }.branch)
            assertEquals("base", linked.resolve("Cart.kt").readText())
            assertEquals("unsaved on host", remote.resolve("Cart.kt").readText())
            assertEquals(target, model.state.value.target)
            assertEquals(head, fixtureGit("rev-parse", "agent/cart").trim())
            assertEquals("main", fixtureGit("branch", "--show-current").trim())
            assertTrue(host.reads().isEmpty())
        }

    @Test
    fun switchReplacesTheEndpointAndIsolatesAgentCommandsCopiesAndSelections() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            linked.resolve("OnlyHere.kt").writeText("new")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("Cart.kt", true))
            model.step(GitIntent.Open)
            model.view(WorktreeIntent.Open)
            val result = model.step(WorktreeIntent.Switch(linked.path))
            assertNull(result.error)
            assertNull(result.git)
            assertEquals(linked.path, result.resolved)
            assertTrue(result.selected.isEmpty())
            assertTrue(assertNotNull(result.page).entries.any { it.name == "OnlyHere.kt" })
            val next = model.state.value.target
            assertEquals(target.copy(folder = linked.path), next)
            assertNotEquals(target.id, next.id)
            assertNotEquals(local, copies.directory(next))
            assertTrue(next.agentCommand("agent").last().contains(linked.path.quoted()))
            assertTrue(next.terminal().arguments.contains(linked.path.quoted()))
            assertNull(model.state.value.plan)
            model.step(GitIntent.Open)
            val list = model.view(WorktreeIntent.Open).list
            assertEquals(linked.path, list.active.path)
            assertFalse(list.active.removable(list.current))
            model.step(WorktreeIntent.Switch(remote.path))
            assertEquals(target, model.state.value.target)
            assertEquals("main", fixtureGit("branch", "--show-current").trim())
        }

    @Test
    fun cleanRemovalKeepsBranchAndCanReuseItAtItsOwnTip() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val prior = fixtureGit("rev-parse", "agent/cart").trim()
            commitRevision("Cart.kt", "new", "Main update")
            val model = model(scope)
            model.open()
            assertNull(model.view(WorktreeIntent.Remove(remote.path)).review)
            model.view(WorktreeIntent.Remove(linked.path))
            model.view(ExplorerIntent.Back)
            assertTrue(linked.isDirectory)
            model.view(WorktreeIntent.Remove(linked.path))
            host.allowWorktree = true
            val clean = model.view(WorktreeIntent.Confirm).list
            assertEquals(1, clean.entries.size)
            assertFalse(linked.exists())
            assertEquals(prior, clean.branches["agent/cart"])
            val change = model.review(linked.name, "agent/cart")
            assertEquals(prior, change.start)
            model.view(WorktreeIntent.Confirm)
            assertEquals("base", linked.resolve("Cart.kt").readText())
            assertEquals("new", remote.resolve("Cart.kt").readText())
        }

    @Test
    fun pollingRequiresOptInAndPausesDuringRemovalReview() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val model = model(scope)
            model.open()
            val requests = host.requests.size
            model.view(WorktreeIntent.Tick)
            assertEquals(requests, host.requests.size)
            model.view(WorktreeIntent.Watch(true))
            val file = linked.resolve("Cart.kt")
            file.writeText("agent edit")
            model.dispatch(WorktreeIntent.Tick)
            val changed =
                model.state.first { state ->
                    state.explorer
                        ?.git
                        ?.worktrees
                        ?.list
                        ?.entries
                        ?.any { it.path == linked.path && it.changes == 1 } == true
                }
            assertEquals(target, changed.target)
            assertNull(model.view(WorktreeIntent.Remove(linked.path)).review)
            file.writeText("base")
            model.view(WorktreeIntent.Refresh)
            val review = model.view(WorktreeIntent.Remove(linked.path))
            val count = host.requests.size
            assertEquals(review, model.view(WorktreeIntent.Tick))
            assertEquals(count, host.requests.size)
            assertTrue(model.view(ExplorerIntent.Back).watching)
            assertFalse(model.view(WorktreeIntent.Watch(false)).watching)
        }

    @Test
    fun staleRemovalRefusesChangesMadeAfterReview() {
        for (scenario in listOf("modified", "untracked", "ignored", "locked", "staged", "hidden", "operation")) {
            withExplorer { scope ->
                val linked = worktreeFixture()
                remote.resolve(".git/info/exclude").appendText("\nignored.log\n")
                val file = linked.resolve("Cart.kt")
                val model = model(scope)
                model.open()
                assertNotNull(model.view(WorktreeIntent.Remove(linked.path)).review)
                when (scenario) {
                    "modified" -> {
                        file.writeText("keep")
                    }

                    "untracked" -> {
                        linked.resolve(".notes").writeText("keep")
                    }

                    "ignored" -> {
                        linked.resolve("ignored.log").writeText("keep")
                    }

                    "locked" -> {
                        fixtureGit("worktree", "lock", linked.path)
                    }

                    "staged" -> {
                        file.writeText("keep")
                        fixtureGit("-C", linked.path, "add", "Cart.kt")
                    }

                    "hidden" -> {
                        fixtureGit("-C", linked.path, "update-index", "--assume-unchanged", "Cart.kt")
                    }

                    "operation" -> {
                        val admin = fixtureGit("-C", linked.path, "rev-parse", "--absolute-git-dir").trim()
                        File(admin, "rebase-merge").mkdir()
                    }
                }
                host.allowWorktree = true
                val result = model.step(WorktreeIntent.Confirm)
                assertNotNull(result.error, scenario)
                assertNull(result.git?.worktrees)
                assertTrue(linked.isDirectory, scenario)
                assertFalse(
                    model
                        .view(WorktreeIntent.Open)
                        .list.entries
                        .last()
                        .removable(remote.path),
                    scenario,
                )
            }
        }
    }

    @Test
    fun openProjectAndPendingTransfersBlockRemovalBeforeSending() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val next = target.copy(folder = linked.path)
            val folder = copies.directory(next)
            val model = RemoteModel(copies, scope, { false }, inUse = { it == folder }) { _, _ -> }
            model.dispatch(RemoteIntent.Edit(target))
            model.open()
            model.view(WorktreeIntent.Remove(linked.path))
            val count = host.requests.size
            assertTrue(assertNotNull(model.step(WorktreeIntent.Confirm).error).contains("Close"))
            assertEquals(count, host.requests.size)
            val change = RemoteChange("Cart.kt", "local", "remote", SyncDirection.PUSH)
            PendingStore(storage.resolve(next.id)).put(linked.path, change, "local")
            val pending = model(scope)
            pending.open()
            pending.view(WorktreeIntent.Remove(linked.path))
            assertTrue(assertNotNull(pending.step(WorktreeIntent.Confirm).error).contains("pending sync"))
            assertTrue(linked.isDirectory)
        }

    @Test
    fun refusesMissingDetachedAndRedirectedRegistrations() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val model = model(scope)
            fixtureGit("-C", linked.path, "switch", "--detach")
            val detached =
                model
                    .open()
                    .list.entries
                    .last()
            assertTrue(detached.available)
            assertFalse(detached.removable(remote.path))
            val moved = root.resolve("moved")
            Files.move(linked.toPath(), moved.toPath())
            val missing =
                model
                    .view(WorktreeIntent.Refresh)
                    .list.entries
                    .last()
            assertFalse(missing.available)
            assertFalse(missing.removable(remote.path))
            Files.createSymbolicLink(linked.toPath(), moved.toPath())
            val redirected =
                model
                    .view(WorktreeIntent.Refresh)
                    .list.entries
                    .last()
            assertFalse(redirected.available)
            model.view(WorktreeIntent.Switch(linked.path))
            assertEquals(target, model.state.value.target)
            Files.delete(linked.toPath())
        }

    @Test
    fun refusesInvalidNamesOccupiedFoldersAndMovedHeads() =
        withExplorer { scope ->
            worktreeFixture()
            val model = model(scope)
            model.open()
            model.view(WorktreeIntent.New)
            model.view(WorktreeIntent.Branch("agent/new"))
            for (name in listOf("", "../escape", "/absolute", ".git", "a/b", "shop-agent")) {
                assertNotNull(model.view(WorktreeIntent.Folder(name)).problem)
                assertNull(model.view(WorktreeIntent.Review).review)
            }
            model.view(WorktreeIntent.Folder("occupied"))
            for (branch in listOf("HEAD", "--force", "agent/cart", "a..b", "main")) {
                assertNotNull(model.view(WorktreeIntent.Branch(branch)).problem)
            }
            model.view(WorktreeIntent.Branch("agent/new"))
            model.view(WorktreeIntent.Review)
            val occupied = root.resolve("occupied").apply { mkdir() }
            host.allowWorktree = true
            assertNotNull(model.step(WorktreeIntent.Confirm).error)
            assertTrue(occupied.listFiles().orEmpty().isEmpty())
            model.view(WorktreeIntent.Open)
            model.review("other", "agent/new")
            commitRevision("Cart.kt", "changed", "Moved")
            assertNotNull(model.step(WorktreeIntent.Confirm).error)
            assertFalse(root.resolve("other").exists())
            assertTrue(fixtureGit("branch", "--list", "agent/new").isEmpty())
        }

    @Test
    fun cancelledOrLostRepliesCannotReplayAWrite() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val model = model(scope)
            model.open()
            model.view(WorktreeIntent.Remove(linked.path))
            host.allowWorktree = true
            host.pauseWorktree = true
            model.dispatch(WorktreeIntent.Confirm)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(cancelled.git?.worktrees)
            assertTrue(linked.exists())
            host.pauseWorktree = false
            host.loseReply = true
            model.view(WorktreeIntent.Open)
            model.view(WorktreeIntent.Remove(linked.path))
            assertTrue(assertNotNull(model.step(WorktreeIntent.Confirm).error).contains("Reopen Worktrees"))
            assertFalse(linked.exists())
            val count = host.requests.size
            model.step(WorktreeIntent.Confirm)
            assertEquals(count, host.requests.size)
            assertEquals(
                1,
                model
                    .view(WorktreeIntent.Open)
                    .list.entries.size,
            )
        }

    @Test
    fun parallelEditsDoNotBlockSwitchingButAReassignedCheckoutDoes() =
        withExplorer { scope ->
            val linked = worktreeFixture()
            val model = model(scope)
            model.open()
            fixtureGit("-C", linked.path, "switch", "-c", "different")
            val stale = model.step(WorktreeIntent.Switch(linked.path))
            assertNotNull(stale.error)
            assertEquals(target, model.state.value.target)
            model.view(WorktreeIntent.Refresh)
            remote.resolve("Cart.kt").writeText("main edit")
            linked.resolve("Cart.kt").writeText("agent edit")
            assertNull(model.step(WorktreeIntent.Switch(linked.path)).error)
            val agent = model.state.value.target
            assertEquals(linked.path, agent.folder)
            val sync = RemoteCopies(SshTransport(TestHost(testConfig())), storage)
            sync.download(sync.compare(target)) { false }
            sync.download(sync.compare(agent)) { false }
            assertEquals("main edit", sync.directory(target).resolve("Cart.kt").readText())
            assertEquals("agent edit", sync.directory(agent).resolve("Cart.kt").readText())
            assertEquals(setOf(target, agent), sync.saved().toSet())
        }

    @Test
    fun hostRefusesEvenFreshRemovalRequestsForProtectedCheckouts() =
        withExplorer {
            val linked = worktreeFixture()
            remote.resolve(".git/info/exclude").appendText("\nsecret.log\n")
            val ignored = linked.resolve("secret.log").apply { writeText("keep") }
            host.allowWorktree = true
            val status = copies.git(target, remote.path, GitRequest(GitAction.WORKTREES))
            val list = assertNotNull(status.worktrees)
            assertTrue(list.entries.last().ignored)
            for (row in list.entries) {
                val change = WorktreeChange(row.path, row.branch, row.head, list.token)
                val request = GitRequest(GitAction.REMOVE_WORKTREE, worktree = change)
                assertFailsWith<IllegalStateException> { copies.git(target, remote.path, request) }
            }
            assertEquals("keep", ignored.readText())
            assertTrue(remote.isDirectory)
            assertTrue(linked.isDirectory)
        }

    @Test
    fun mixedRequestsAndUnconfirmedReceiptsAreRefused() {
        val head = "b".repeat(40)
        val change = WorktreeChange("/tmp/cart", "cart", head, "c".repeat(64))
        val query = GitRequest(GitAction.ADD_WORKTREE, worktree = change)
        assertTrue(query.valid())
        assertFalse(query.copy(action = GitAction.STATUS).valid())
        assertFalse(query.copy(staged = true).valid())
        assertFalse(query.copy(worktree = change.copy(path = "/tmp/../other")).valid())
        assertFalse(query.copy(worktree = change.copy(start = "--help")).valid())
        val main = WorktreeEntry("/tmp/main", head, "refs/heads/main", true, false, false, true, 0, false, "Main")
        val list = WorktreeList(main.path, listOf(main), mapOf("main" to head), change.token, query.action)
        val status = GitStatus("main", head, emptyList(), worktrees = list)
        assertFailsWith<IllegalStateException> { status.validate(query) }
        assertFailsWith<IllegalStateException> { status.validate(GitRequest(GitAction.STATUS)) }
    }
}
