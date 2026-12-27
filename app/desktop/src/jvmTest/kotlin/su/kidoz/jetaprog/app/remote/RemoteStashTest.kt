package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.stashSetup(): String {
    commitSetup()
    host.allowStash = true
    return commitRevision("Cart.kt", "base", "Start")
}

internal fun ExplorerFixture.saveStash(label: String): String {
    remote.resolve("Cart.kt").writeText(label)
    fixtureGit("stash", "push", "-qm", label)
    return fixtureGit("rev-parse", "refs/stash").trim()
}

class RemoteStashTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.stash(intent: ExplorerIntent): StashState {
        val result = step(intent)
        assertNull(result.error)
        return assertNotNull(result.git?.stash)
    }

    private suspend fun RemoteModel.open(): StashState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return stash(StashIntent.Open)
    }

    @Test
    fun reviewCreateAndApplyRestoreStagingWithoutTouchingUntrackedFiles() =
        withExplorer { scope ->
            val base = stashSetup()
            stageText()
            val cart = remote.resolve("Cart.kt").apply { writeText("working") }
            val extra = remote.resolve("Notes").apply { writeText("private") }
            val model = model(scope)
            assertTrue(
                model
                    .open()
                    .list.entries
                    .isEmpty(),
            )
            val files = assertNotNull(model.stash(StashIntent.Inspect()).review).files
            assertEquals(listOf(StashPart.STAGED, StashPart.WORKING), files.map { it.part })
            model.stash(StashIntent.Edit("Cart totals"))
            val staged = assertNotNull(model.stash(StashIntent.Diff(files.first())).review?.comparison)
            assertEquals("base", staged.left)
            assertEquals("staged", staged.right)
            model.stash(StashIntent.Confirm)
            assertEquals("Cart totals", model.stash(ExplorerIntent.Back).message)
            assertEquals("working", cart.readText())
            val saved =
                model
                    .stash(StashIntent.Confirm)
                    .list.entries
                    .single()
            assertTrue(saved.subject.contains("Cart totals"))
            assertEquals("base", cart.readText())
            assertEquals("private", extra.readText())
            val detail = model.stash(StashIntent.Inspect(0))
            assertEquals(saved, detail.selected)
            val working = assertNotNull(model.stash(StashIntent.Diff(files.last())).review?.comparison)
            assertEquals("staged", working.left)
            assertEquals("working", working.right)
            model.stash(ExplorerIntent.Back)
            val count = host.requests.size
            model.stash(StashIntent.Confirm)
            model.stash(StashIntent.Review(GitAction.STASH_APPLY))
            model.stash(ExplorerIntent.Back)
            assertEquals(count, host.requests.size)
            assertEquals("base", cart.readText())
            model.stash(StashIntent.Review(GitAction.STASH_APPLY))
            val applied = model.stash(StashIntent.Confirm)
            assertEquals(saved, applied.list.entries.single())
            assertEquals("working", cart.readText())
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
            assertEquals("private", extra.readText())
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
            assertFalse(storage.exists())
        }

    @Test
    fun popRestoresOnlyTheSelectedOlderStashAndReloadsTheFolder() =
        withExplorer { scope ->
            stashSetup()
            stageText("Order.kt", "order")
            val old = saveStash("old")
            val latest = saveStash("latest")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("Cart.kt", true))
            model.step(GitIntent.Open)
            model.stash(StashIntent.Open)
            assertEquals(old, model.stash(StashIntent.Inspect(1)).selected?.id)
            model.stash(StashIntent.Review(GitAction.STASH_POP))
            val result = model.step(StashIntent.Confirm)
            assertNull(result.error)
            assertTrue(result.selected.isEmpty())
            assertTrue(assertNotNull(result.page).entries.any { it.name == "Order.kt" })
            assertEquals("old", remote.resolve("Cart.kt").readText())
            assertEquals("order", fixtureGit("show", ":Order.kt"))
            assertEquals(latest, fixtureGit("stash", "list", "--format=%H").trim())
        }

    @Test
    fun dropRequiresExplicitReviewAndPreservesDirtyFilesAndOtherEntries() =
        withExplorer { scope ->
            stashSetup()
            val older = saveStash("first")
            saveStash("second")
            val newer = saveStash("third")
            stageText()
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect(1))
            val calls = host.requests.size
            model.stash(StashIntent.Review(GitAction.STASH_DROP))
            model.stash(ExplorerIntent.Back)
            model.stash(StashIntent.Confirm)
            assertEquals(calls, host.requests.size)
            model.stash(StashIntent.Review(GitAction.STASH_DROP))
            val remaining = model.stash(StashIntent.Confirm).list.entries
            assertEquals(listOf(newer, older), remaining.map { it.id })
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
            assertEquals("staged", remote.resolve("Cart.kt").readText())
        }

    @Test
    fun movingStackAndChangedWorkingTextInvalidateConfirmation() =
        withExplorer { scope ->
            stashSetup()
            val first = saveStash("first")
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect(0))
            model.stash(StashIntent.Review(GitAction.STASH_DROP))
            val second = saveStash("second")
            val rejected = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(rejected.error).contains("changed"))
            assertNull(rejected.git?.stash)
            model.stash(StashIntent.Open)
            remote.resolve("Cart.kt").writeText("one")
            model.stash(StashIntent.Inspect())
            remote.resolve("Cart.kt").writeText("two")
            val stale = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(stale.error).contains("changed"))
            assertEquals("two", remote.resolve("Cart.kt").readText())
            assertEquals(listOf(second, first), fixtureGit("stash", "list", "--format=%H").trim().lines())
        }

    @Test
    fun hostCreatedUntrackedFilesCanBeReviewedButNeverOverwriteAnIgnoredFile() =
        withExplorer { scope ->
            stashSetup()
            val file = remote.resolve("scratch.txt").apply { writeText("saved") }
            fixtureGit("stash", "push", "-qu", "-m", "Untracked")
            val model = model(scope)
            model.open()
            val review = assertNotNull(model.stash(StashIntent.Inspect(0)).review)
            val change = review.files.single()
            assertEquals(StashPart.UNTRACKED, change.part)
            val diff = assertNotNull(model.stash(StashIntent.Diff(change)).review?.comparison)
            assertEquals("saved", diff.right)
            model.stash(ExplorerIntent.Back)
            remote.resolve(".git/info/exclude").appendText("\nscratch.txt\n")
            file.writeText("keep")
            model.stash(StashIntent.Review(GitAction.STASH_POP))
            val failure = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(failure.error).contains("conflicting"))
            assertEquals("keep", file.readText())
            assertTrue(fixtureGit("stash", "list").contains("Untracked"))
        }

    @Test
    fun failedPopKeepsTheStashAndRequiresAFreshReview() =
        withExplorer { scope ->
            stashSetup()
            val saved = saveStash("stashed")
            commitRevision("Cart.kt", "divergent", "Concurrent change")
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect(0))
            model.stash(StashIntent.Review(GitAction.STASH_POP))
            val failed = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(failed.error).contains("conflicts"))
            assertNull(failed.git?.stash)
            assertNull(failed.page)
            assertEquals(saved, fixtureGit("rev-parse", "refs/stash").trim())
            assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
            assertNotNull(model.step(ExplorerIntent.Back).page)
        }

    @Test
    fun dirtyTrackedFilesBlockRestoreAndRecreatedDeletionBlocksCreation() =
        withExplorer { scope ->
            stashSetup()
            saveStash("stashed")
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect(0))
            model.stash(StashIntent.Review(GitAction.STASH_APPLY))
            stageText()
            assertTrue(assertNotNull(model.step(StashIntent.Confirm).error).contains("tracked changes"))
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
            fixtureGit("rm", "--cached", "-f", "Cart.kt")
            model.stash(StashIntent.Open)
            val blocked = model.step(StashIntent.Inspect())
            assertTrue(assertNotNull(blocked.error).contains("replacement"))
            assertEquals("staged", remote.resolve("Cart.kt").readText())
        }

    @Test
    fun blocksEmptyExcludedAndOversizedReviewsWithoutWriting() =
        withExplorer { scope ->
            stashSetup()
            host.allowStash = false
            val model = model(scope)
            model.open()
            assertTrue(assertNotNull(model.step(StashIntent.Inspect()).error).contains("No tracked changes"))
            stageText(".notes")
            assertTrue(assertNotNull(model.step(StashIntent.Inspect()).error).contains("Excluded"))
            fixtureGit("rm", "--cached", ".notes")
            repeat(201) { remote.resolve("file-$it").writeText("content") }
            fixtureGit("add", "--", "file-*")
            assertTrue(assertNotNull(model.step(StashIntent.Inspect()).error).contains("200"))
            assertEquals("", fixtureGit("stash", "list"))
        }

    @Test
    fun replacingADeletedParentWithAnUntrackedFileBlocksStashPush() =
        withExplorer { scope ->
            stashSetup()
            val parent = remote.resolve("nested").apply { mkdir() }
            commitRevision("nested/Order.kt", "order", "Add order")
            check(parent.resolve("Order.kt").delete())
            check(parent.delete())
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect())
            parent.writeText("untracked replacement")
            val result = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(result.error).contains("blocks the stash"))
            assertEquals("untracked replacement", parent.readText())
            assertEquals("", fixtureGit("stash", "list"))
        }

    @Test
    fun customFiltersAndHiddenIndexEntriesBlockCreation() =
        withExplorer { scope ->
            stashSetup()
            host.allowStash = false
            remote.resolve("Cart.kt").writeText("preserve")
            val model = model(scope)
            model.open()
            val attributes = remote.resolve(".git/info/attributes")
            attributes.writeText("Cart.kt filter=custom")
            assertTrue(assertNotNull(model.step(StashIntent.Inspect()).error).contains("custom filters"))
            attributes.delete()
            fixtureGit("update-index", "--assume-unchanged", "Cart.kt")
            assertTrue(assertNotNull(model.step(StashIntent.Inspect()).error).contains("hidden"))
            assertEquals("preserve", remote.resolve("Cart.kt").readText())
            assertEquals("", fixtureGit("stash", "list"))
        }

    @Test
    fun switchedBranchAtSameHeadCannotConsumeReviewedStash() =
        withExplorer { scope ->
            stashSetup()
            val saved = saveStash("stashed")
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect(0))
            model.stash(StashIntent.Review(GitAction.STASH_POP))
            fixtureGit("switch", "-c", "other")
            val failure = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(failure.error).contains("changed"))
            assertEquals("base", remote.resolve("Cart.kt").readText())
            assertEquals(saved, fixtureGit("rev-parse", "refs/stash").trim())
        }

    @Test
    fun cancelledAndUnconfirmedDropAreNotReplayed() =
        withExplorer { scope ->
            stashSetup()
            val first = saveStash("first")
            saveStash("second")
            val model = model(scope)
            model.open()
            model.stash(StashIntent.Inspect(0))
            model.stash(StashIntent.Review(GitAction.STASH_DROP))
            host.pauseStash = true
            model.dispatch(StashIntent.Confirm)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(cancelled.git?.stash)
            host.pauseStash = false
            host.loseReply = true
            model.stash(StashIntent.Open)
            model.stash(StashIntent.Inspect(0))
            model.stash(StashIntent.Review(GitAction.STASH_DROP))
            val lost = model.step(StashIntent.Confirm)
            assertTrue(assertNotNull(lost.error).contains("Check Stashes"))
            assertNull(lost.git?.stash)
            val calls = host.requests.size
            model.step(StashIntent.Confirm)
            assertEquals(calls, host.requests.size)
            assertEquals(first, fixtureGit("stash", "list", "--format=%H").trim())
        }

    @Test
    fun invalidRequestsAndUnrelatedRepliesAreRejected() {
        val token = "b".repeat(64)
        val head = "c".repeat(40)
        val selected = StashQuery(token, 0, head)
        val drop = GitRequest(GitAction.STASH_DROP, stash = selected)
        assertTrue(drop.valid())
        assertFalse(drop.copy(staged = true).valid())
        assertFalse(drop.copy(commit = CommitQuery()).valid())
        assertFalse(drop.copy(stash = selected.copy(position = -1)).valid())
        assertFalse(StashQuery(token).valid(GitAction.STASH_POP))
        assertFalse(StashQuery(token, message = "a\nb").valid(GitAction.STASH_CREATE))
        assertFalse(selected.copy(path = ".notes", part = StashPart.STAGED).valid(GitAction.STASH_DIFF))
        val snapshot = StashSnapshot(emptyList(), token, GitAction.STASH_LIST)
        val status = GitStatus("main", head, emptyList(), stash = snapshot)
        assertFailsWith<IllegalStateException> { status.validate(drop) }
        assertFailsWith<IllegalStateException> { status.validate(GitRequest(GitAction.STATUS)) }
    }
}
