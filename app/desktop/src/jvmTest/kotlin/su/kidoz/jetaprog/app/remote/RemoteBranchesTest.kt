package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.branchFixture(): String {
    initGit()
    val base = commitRevision("Cart.kt", "base", "Start")
    fixtureGit("branch", "release")
    commitRevision("New.kt", "new", "Add file")
    fixtureGit("remote", "add", "origin", "https://example.invalid/shop")
    fixtureGit("update-ref", "refs/remotes/origin/main", base)
    fixtureGit("update-ref", "refs/remotes/origin/topic", base)
    fixtureGit("branch", "--set-upstream-to=origin/main", "main")
    fixtureGit("symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/main")
    return base
}

class RemoteBranchesTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.branches(intent: ExplorerIntent): BranchState {
        val explorer = step(intent)
        assertNull(explorer.error)
        return assertNotNull(explorer.git?.branches)
    }

    private suspend fun RemoteModel.start(): BranchState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return branches(BranchIntent.Open)
    }

    @Test
    fun listReportsUpstreamWithoutFetchingAndFilterIsLocal() =
        withExplorer { scope ->
            branchFixture()
            val model = model(scope)
            val state = model.start()
            assertEquals("refs/heads/main", state.list.current)
            assertEquals(4, state.list.refs.size)
            val main = state.list.refs.single { it.ref == state.list.current }
            assertEquals("refs/remotes/origin/main", main.upstream)
            assertEquals("ahead 1", main.tracking)
            assertEquals(2, state.list.refs.count { it.remote })
            model.step(BranchIntent.Choose(main.ref))
            model.step(BranchIntent.Choose("refs/heads/unknown"))
            model.step(BranchIntent.Confirm)
            assertEquals("topic", model.branches(BranchIntent.Filter("topic")).filter)
            assertEquals(2, host.requests.size)
            fixtureGit("update-ref", "-d", main.upstream)
            val refreshed = model.branches(BranchIntent.Refresh)
            assertEquals(
                "gone",
                refreshed.list.refs
                    .single { it.ref == main.ref }
                    .tracking,
            )
            assertEquals("topic", refreshed.filter)
            assertFalse(storage.exists())
        }

    @Test
    fun createFromHeadDoesNotSwitchOrIncludeUncommittedEdits() =
        withExplorer { scope ->
            branchFixture()
            val file = remote.resolve("Cart.kt")
            file.writeText("staged")
            fixtureGit("add", "Cart.kt")
            file.writeText("unstaged")
            val model = model(scope)
            val original = model.start()
            model.step(BranchIntent.New)
            for (name in listOf("", "main", "-switch", "../x", "HEAD", "@{-1}", "test.lock", "name\nother")) {
                assertNotNull(model.branches(BranchIntent.Name(name)).problem)
                model.step(BranchIntent.Confirm)
            }
            assertEquals(2, host.requests.size)
            val name = "feature/π's-cart"
            assertNull(model.branches(BranchIntent.Name(name)).problem)
            host.allowBranchChange = true
            val after = model.branches(BranchIntent.Confirm)
            assertEquals(original.list.current, after.list.current)
            assertEquals(original.status.head, fixtureGit("rev-parse", name).trim())
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
            assertEquals("unstaged", file.readText())
            assertFalse(storage.exists())
        }

    @Test
    fun createTrackingBranchThenSwitchReloadsRootAndInvalidatesSelections() =
        withExplorer { scope ->
            val base = branchFixture()
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("New.kt", true))
            model.step(GitIntent.Open)
            model.step(BranchIntent.Open)
            val track = model.branches(BranchIntent.Choose("refs/remotes/origin/topic"))
            assertEquals("topic", track.name)
            host.allowBranchChange = true
            val created = model.branches(BranchIntent.Confirm)
            assertEquals("refs/heads/main", created.list.current)
            assertEquals("origin/topic", fixtureGit("rev-parse", "--abbrev-ref", "topic@{u}").trim())
            val review = model.step(BranchIntent.Choose("refs/heads/topic"))
            assertTrue("New.kt" in review.selected)
            assertTrue(remote.resolve("New.kt").exists())
            val result = model.step(BranchIntent.Confirm)
            assertNull(result.error)
            assertEquals(
                base,
                result.git
                    ?.branches
                    ?.status
                    ?.head,
            )
            assertEquals("topic", fixtureGit("branch", "--show-current").trim())
            assertFalse(remote.resolve("New.kt").exists())
            assertEquals(listOf("Cart.kt"), result.page?.entries?.map { it.name })
            assertTrue(result.selected.isEmpty())
            assertNull(result.gitSnapshot)
            assertNull(model.step(ExplorerIntent.Back).git?.status)
            assertNull(model.step(ExplorerIntent.Back).git)
            assertFalse(storage.exists())
        }

    @Test
    fun dirtyTrackedStagedHiddenAndUntrackedPathsPreventSwitching() =
        withExplorer { scope ->
            branchFixture()
            host.allowBranchChange = true
            val model = model(scope)
            model.start()

            suspend fun refused() {
                model.step(BranchIntent.Choose("refs/heads/release"))
                val state = model.step(BranchIntent.Confirm)
                assertTrue(assertNotNull(state.error).contains("untracked"), state.error)
                assertEquals("main", fixtureGit("branch", "--show-current").trim())
                model.branches(BranchIntent.Open)
            }
            val hidden = remote.resolve(".notes")
            hidden.writeText("private")
            refused()
            assertEquals("private", hidden.readText())
            fixtureGit("add", ".notes")
            refused()
            assertEquals("private", fixtureGit("show", ":.notes"))
            fixtureGit("commit", "-qm", "Notes")
            model.branches(BranchIntent.Refresh)
            hidden.writeText("working")
            refused()
            assertEquals("working", hidden.readText())
            hidden.writeText("private")
            remote.resolve("Cart.kt").writeText("changed")
            refused()
            assertEquals("changed", remote.resolve("Cart.kt").readText())
        }

    @Test
    fun ignoredCollisionAndHiddenIndexFlagsLeaveFilesUntouched() =
        withExplorer { scope ->
            initGit()
            commitRevision(".gitignore", "local\n", "Ignore local")
            remote.resolve("local").writeText("tracked")
            fixtureGit("add", "-f", "local")
            fixtureGit("commit", "-qm", "Track local")
            fixtureGit("branch", "other")
            fixtureGit("rm", "-q", "local")
            fixtureGit("commit", "-qm", "Untrack local")
            val file = remote.resolve("local").apply { writeText("keep") }
            host.allowBranchChange = true
            val model = model(scope)
            model.start()
            model.step(BranchIntent.Choose("refs/heads/other"))
            assertTrue(assertNotNull(model.step(BranchIntent.Confirm).error).contains("Git refused"))
            assertEquals("keep", file.readText())
            fixtureGit("update-index", "--assume-unchanged", ".gitignore")
            model.step(BranchIntent.Open)
            model.step(BranchIntent.Choose("refs/heads/other"))
            assertTrue(assertNotNull(model.step(BranchIntent.Confirm).error).contains("hidden"))
            assertEquals("main", fixtureGit("branch", "--show-current").trim())
        }

    @Test
    fun movingHeadOrTargetOrChangingCurrentBranchAtSameCommitRequiresNewReview() =
        withExplorer { scope ->
            branchFixture()
            val model = model(scope)
            model.start()
            host.allowBranchChange = true
            model.step(BranchIntent.Choose("refs/heads/release"))
            fixtureGit("branch", "-f", "release", "HEAD")
            assertTrue(assertNotNull(model.step(BranchIntent.Confirm).error).contains("selected branch changed"))
            model.step(BranchIntent.Open)
            model.step(BranchIntent.Choose("refs/heads/release"))
            fixtureGit("switch", "-qc", "alternate")
            assertTrue(assertNotNull(model.step(BranchIntent.Confirm).error).contains("HEAD changed"))
            model.step(BranchIntent.Open)
            model.step(BranchIntent.New)
            model.step(BranchIntent.Name("late"))
            commitRevision("Cart.kt", "moved", "Advance")
            assertTrue(assertNotNull(model.step(BranchIntent.Confirm).error).contains("HEAD changed"))
            assertEquals("", fixtureGit("branch", "--list", "late"))
            assertEquals("alternate", fixtureGit("branch", "--show-current").trim())
        }

    @Test
    fun browsingPreservesTheCurrentStatusAndBackReloadsAfterARefusedSwitch() =
        withExplorer { scope ->
            branchFixture()
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(GitIntent.Open)
            val status = assertNotNull(model.step(GitIntent.Refresh).git?.status)
            model.branches(BranchIntent.Open)
            assertEquals(status, model.step(ExplorerIntent.Back).git?.status)
            model.branches(BranchIntent.Open)
            model.step(BranchIntent.Choose("refs/heads/release"))
            remote.resolve("draft.txt").writeText("draft")
            host.allowBranchChange = true
            assertNotNull(model.step(BranchIntent.Confirm).error)
            val folder = model.step(ExplorerIntent.Back)
            assertNull(folder.git)
            assertTrue(assertNotNull(folder.page).entries.any { it.name == "draft.txt" })
        }

    @Test
    fun branchesInOtherWorktreesAreUnavailable() =
        withExplorer { scope ->
            branchFixture()
            fixtureGit("worktree", "add", "-q", root.resolve("linked").path, "release")
            val model = model(scope)
            val opened = model.start()
            assertTrue(
                opened.list.refs
                    .single { it.name == "release" }
                    .busy,
            )
            assertEquals(opened, model.branches(BranchIntent.Choose("refs/heads/release")))
            model.step(BranchIntent.Confirm)
            assertEquals(2, host.requests.size)
        }

    @Test
    fun unbornAndDetachedHeadCannotLoseAnUnreferencedCommit() =
        withExplorer { scope ->
            initGit()
            val model = model(scope)
            val empty = model.start()
            assertEquals("(initial)", empty.status.head)
            assertEquals(empty, model.branches(BranchIntent.New))
            commitRevision("one", "one", "First")
            fixtureGit("switch", "--detach")
            val detached = commitRevision("one", "two", "Detached")
            assertEquals("", model.branches(BranchIntent.Refresh).list.current)
            host.allowBranchChange = true
            model.step(BranchIntent.Choose("refs/heads/main"))
            assertTrue(assertNotNull(model.step(BranchIntent.Confirm).error).contains("detached commit"))
            model.step(BranchIntent.Open)
            model.step(BranchIntent.New)
            model.step(BranchIntent.Name("keep"))
            model.branches(BranchIntent.Confirm)
            model.step(BranchIntent.Choose("refs/heads/main"))
            assertEquals("main", model.branches(BranchIntent.Confirm).status.branch)
            assertEquals(detached, fixtureGit("rev-parse", "keep").trim())
        }

    @Test
    fun cancellationAndLostRepliesNeverReplayWrites() =
        withExplorer { scope ->
            branchFixture()
            val model = model(scope)
            model.start()
            host.allowBranchChange = true
            host.pauseBranchChange = true
            model.step(BranchIntent.Choose("refs/heads/release"))
            model.dispatch(BranchIntent.Confirm)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(cancelled.git?.branches)
            assertEquals("main", fixtureGit("branch", "--show-current").trim())
            host.pauseBranchChange = false
            host.loseReply = true
            model.step(BranchIntent.Open)
            model.step(BranchIntent.Choose("refs/heads/release"))
            val lost = model.step(BranchIntent.Confirm)
            assertTrue(assertNotNull(lost.error).contains("Reopen Branches"))
            assertNull(lost.page)
            assertNull(lost.git?.branches)
            val count = host.requests.size
            model.step(BranchIntent.Confirm)
            assertEquals(count, host.requests.size)
            assertEquals("release", model.branches(BranchIntent.Open).status.branch)
            model.step(ExplorerIntent.Back)
            val root = model.step(ExplorerIntent.Back)
            assertNull(root.git)
            assertEquals(listOf("Cart.kt"), root.page?.entries?.map { it.name })
        }

    @Test
    fun malformedRequestsAndUnconfirmedRepliesAreRejected() {
        val head = "b".repeat(40)
        val change = BranchChange("refs/heads/main", head, "next", "refs/heads/next", head)
        val request = GitRequest(GitAction.SWITCH_BRANCH, branchChange = change)
        assertTrue(request.valid())
        assertFalse(request.copy(branchChange = null).valid())
        assertFalse(request.copy(action = GitAction.BRANCHES).valid())
        assertFalse(request.copy(path = "file").valid())
        assertFalse(request.copy(branchChange = change.copy(source = "refs/remotes/origin/next")).valid())
        assertFalse(request.copy(branchChange = change.copy(head = "HEAD")).valid())
        assertFalse(request.copy(branchChange = change.copy(name = "-f")).valid())
        val ref = BranchRef("refs/heads/next", head)
        val list = BranchList(ref.ref, listOf(ref))
        val response = GitStatus("next", head, emptyList(), branches = list)
        assertFailsWith<IllegalStateException> { response.validate(request) }
        val done = list.copy(completed = GitAction.SWITCH_BRANCH)
        response.copy(branches = done).validate(request)
        assertFailsWith<IllegalStateException> {
            response.copy(branches = done.copy(refs = listOf(ref, ref))).validate(request)
        }
        assertFailsWith<IllegalStateException> { response.validate(GitRequest(GitAction.STATUS)) }
    }
}
