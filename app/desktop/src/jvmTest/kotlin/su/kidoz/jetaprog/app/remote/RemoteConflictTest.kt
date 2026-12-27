package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.mergeFixture(
    path: String = "Cart.kt",
    diff3: Boolean = false,
    rebase: Boolean = false,
): String {
    commitSetup()
    host.allowResolution = true
    fixtureGit("config", "rerere.enabled", "false")
    fixtureGit("config", "merge.conflictStyle", if (diff3) "diff3" else "merge")
    commitRevision(path, "val total = subtotal\n", "Base")
    fixtureGit("switch", "-c", "discounts")
    commitRevision(path, "val total = subtotal - discount\n", "Discount")
    fixtureGit("switch", "main")
    val head = commitRevision(path, "val total = subtotal + shipping\n", "Shipping")
    assertFailsWith<IllegalStateException> {
        if (rebase) fixtureGit("rebase", "main", "discounts") else fixtureGit("merge", "discounts")
    }
    assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
    return head
}

class RemoteConflictTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.status(): GitStatus {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return assertNotNull(step(GitIntent.Refresh).git?.status)
    }

    private suspend fun RemoteModel.conflict(intent: ExplorerIntent): ConflictState {
        val result = step(intent)
        assertNull(result.error)
        return assertNotNull(result.git?.conflict)
    }

    private suspend fun RemoteModel.open(): ConflictState {
        status()
        return conflict(ConflictIntent.Open("Cart.kt"))
    }

    private suspend fun RemoteModel.review() {
        open()
        conflict(ConflictIntent.Take(ConflictChoice.THEIRS))
        conflict(ConflictIntent.Review)
    }

    @Test
    fun reviewThreeStagesAndStageOneFileOnlyAfterConfirmation() =
        withExplorer { scope ->
            val path = "café's cart.kt"
            val head = mergeFixture(path, diff3 = true)
            stageText("Order.kt", "unrelated")
            val file = remote.resolve(path)
            val working = "host edit\n" + file.readText()
            file.writeText(working)
            val model = model(scope)
            val status = model.status()
            assertEquals(GitEntry(path, "UU"), status.entries.first())
            val opened = model.conflict(ConflictIntent.Open(path))
            assertEquals("val total = subtotal\n", opened.file.base)
            assertEquals("val total = subtotal + shipping\n", opened.file.ours)
            assertEquals("val total = subtotal - discount\n", opened.file.theirs)
            assertEquals(working, opened.text)
            val count = host.requests.size
            model.conflict(ConflictIntent.Stage)
            model.conflict(ConflictIntent.Review)
            assertNull(model.conflict(ConflictIntent.Stage).overlay)
            assertEquals(ConflictOverlay.VERSIONS, model.conflict(ConflictIntent.Compare).overlay)
            model.conflict(ExplorerIntent.Back)
            val choice = model.conflict(ConflictIntent.Take(ConflictChoice.BOTH))
            assertEquals("host edit\n" + opened.file.ours + opened.file.theirs, choice.text)
            assertEquals(working, model.conflict(ConflictIntent.Undo).text)
            model.conflict(ConflictIntent.Take(ConflictChoice.OURS))
            val final = "host edit\nval total = subtotal + shipping - discount\n"
            model.conflict(ConflictIntent.Edit(final))
            assertEquals(ConflictOverlay.CONFIRM, model.conflict(ConflictIntent.Review).overlay)
            model.conflict(ExplorerIntent.Back)
            assertEquals(working, file.readText())
            assertEquals(count, host.requests.size)
            model.conflict(ConflictIntent.Review)
            val result = model.step(ConflictIntent.Stage)
            assertNull(result.error)
            assertNull(result.git?.conflict)
            assertNotNull(result.page)
            assertTrue(assertNotNull(result.git?.status).entries.contains(GitEntry(path, "M.")))
            assertEquals(final, file.readText())
            assertEquals(final, fixtureGit("show", ":$path"))
            assertEquals("unrelated", fixtureGit("show", ":Order.kt"))
            assertEquals("", fixtureGit("ls-files", "-u"))
            assertEquals(head, fixtureGit("rev-parse", "HEAD").trim())
            assertTrue(remote.resolve(".git/MERGE_HEAD").exists())
            assertFalse(storage.exists())
        }

    @Test
    fun largeStatusPrioritizesConflictsAndRetainsOtherUnmergedEntries() =
        withExplorer { scope ->
            commitSetup()
            host.allowResolution = true
            val paths = listOf("ZCart.kt", "ZOrder.kt")
            for (file in paths) stageText(file, "base")
            fixtureGit("commit", "-qm", "Start")
            fixtureGit("switch", "-c", "topic")
            for (file in paths) stageText(file, "topic")
            fixtureGit("commit", "-qm", "Topic")
            fixtureGit("switch", "main")
            for (file in paths) stageText(file, "main")
            fixtureGit("commit", "-qm", "Main")
            assertFailsWith<IllegalStateException> { fixtureGit("merge", "topic") }
            val other = fixtureGit("ls-files", "-u", "--", paths.last())
            repeat(201) { remote.resolve("A$it").writeText("extra") }
            val model = model(scope)
            val status = model.status()
            assertTrue(status.limited)
            assertEquals(paths, status.entries.take(2).map { it.path })
            model.conflict(ConflictIntent.Open(paths.first()))
            model.conflict(ConflictIntent.Take(ConflictChoice.THEIRS))
            model.conflict(ConflictIntent.Review)
            val result = model.step(ConflictIntent.Stage)
            assertNull(result.error)
            assertEquals(other, fixtureGit("ls-files", "-u"))
            assertEquals(GitEntry(paths.last(), "UU"), assertNotNull(result.git?.status).entries.first())
        }

    @Test
    fun acceptsIndividualBlocksInAnyOrderWithoutLosingManualEdits() =
        withExplorer { scope ->
            mergeFixture()
            val cart = remote.resolve("Cart.kt")
            val first = cart.readText()
            cart.writeText(first + "middle\n" + first + "end\n")
            val model = model(scope)
            val state = model.open()
            assertEquals(2, state.blocks.size)
            model.conflict(ConflictIntent.Select(1))
            val picked = model.conflict(ConflictIntent.Take(ConflictChoice.THEIRS))
            assertEquals(first + "middle\n" + state.file.theirs + "end\n", picked.text)
            model.conflict(ConflictIntent.ToggleEditor)
            model.conflict(ConflictIntent.Edit("intro\n" + picked.text))
            model.conflict(ConflictIntent.ToggleEditor)
            val final = model.conflict(ConflictIntent.Take(ConflictChoice.OURS))
            assertEquals("intro\n" + state.file.ours + "middle\n" + state.file.theirs + "end\n", final.text)
            model.conflict(ExplorerIntent.Back)
            assertEquals(final.text, model.conflict(ExplorerIntent.Back).text)
            model.conflict(ExplorerIntent.Back)
            assertNull(model.step(ConflictIntent.Discard).git?.conflict)
            assertEquals(state.text, cart.readText())
            assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
        }

    @Test
    fun supportsAddAddWithoutABaseAndEmptyManualResult() =
        withExplorer { scope ->
            commitSetup()
            host.allowResolution = true
            commitFixture("Readme", "start")
            fixtureGit("switch", "-c", "topic")
            commitFixture("Cart.kt", "one")
            fixtureGit("switch", "main")
            commitFixture("Cart.kt", "two")
            assertFailsWith<IllegalStateException> { fixtureGit("merge", "topic") }
            val model = model(scope)
            assertNull(model.open().file.base)
            model.conflict(ConflictIntent.ToggleEditor)
            model.conflict(ConflictIntent.Edit(""))
            model.conflict(ConflictIntent.Review)
            assertNull(model.step(ConflictIntent.Stage).error)
            assertEquals("", remote.resolve("Cart.kt").readText())
            assertEquals("", fixtureGit("show", ":Cart.kt"))
            assertEquals("", fixtureGit("ls-files", "-u"))
        }

    @Test
    fun rebaseLabelsFollowGitStageOrderAndNeverContinueTheRebase() =
        withExplorer { scope ->
            val head = mergeFixture(rebase = true)
            val model = model(scope)
            val file = model.open().file
            assertEquals("Onto branch", file.currentLabel)
            assertEquals("Replayed commit", file.incomingLabel)
            assertTrue("discount" in file.theirs)
            model.conflict(ConflictIntent.Take(ConflictChoice.THEIRS))
            model.conflict(ConflictIntent.Review)
            assertNull(model.step(ConflictIntent.Stage).error)
            assertEquals(file.theirs, fixtureGit("show", ":Cart.kt"))
            assertEquals(head, fixtureGit("rev-parse", "HEAD").trim())
            assertTrue(remote.resolve(".git/rebase-merge").exists() || remote.resolve(".git/rebase-apply").exists())
        }

    @Test
    fun modifiedWorkingFileKeepsDraftAndCannotReplayAWrite() =
        withExplorer { scope ->
            mergeFixture()
            val model = model(scope)
            model.review()
            val cart = remote.resolve("Cart.kt")
            cart.writeText("a later edit")
            val result = model.step(ConflictIntent.Stage)
            assertTrue(assertNotNull(result.error).contains("changed"))
            val draft = assertNotNull(result.git?.conflict)
            assertTrue(draft.interrupted)
            assertEquals(draft.file.theirs, draft.text)
            val count = host.requests.size
            model.step(ConflictIntent.Review)
            model.step(ConflictIntent.Stage)
            assertEquals(count, host.requests.size)
            assertEquals("a later edit", cart.readText())
            assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
            assertFalse(remote.resolve(".git/index.lock").exists())
        }

    @Test
    fun changedIndexAndExistingLockLeaveTheWorkingFileAlone() =
        withExplorer { scope ->
            mergeFixture()
            val cart = remote.resolve("Cart.kt")
            val working = cart.readText()
            val first = model(scope)
            first.review()
            val lock = remote.resolve(".git/index.lock").apply { writeText("owned by Git") }
            assertTrue(assertNotNull(first.step(ConflictIntent.Stage).error).contains("locked"))
            assertEquals("owned by Git", lock.readText())
            assertEquals(working, cart.readText())
            check(lock.delete())
            val second = model(scope)
            second.review()
            fixtureGit("add", "--", "Cart.kt")
            assertNotNull(second.step(ConflictIntent.Stage).error)
            assertEquals(working, fixtureGit("show", ":Cart.kt"))
            assertEquals(working, cart.readText())
        }

    @Test
    fun refusesUnsupportedFilesAndSymlinkSubstitution() =
        withExplorer { scope ->
            mergeFixture()
            val model = model(scope)
            model.status()
            val cart = remote.resolve("Cart.kt")
            val original = cart.readText()
            for (value in listOf("binary\u0000", "x".repeat(MAX_FILE_BYTES + 1))) {
                cart.writeText(value)
                assertNotNull(model.step(ConflictIntent.Open("Cart.kt")).error)
            }
            cart.writeText(original)
            val attrs = remote.resolve(".git/info/attributes")
            attrs.writeText("Cart.kt conflict-marker-size=5\n")
            assertNotNull(model.step(ConflictIntent.Open("Cart.kt")).error)
            attrs.delete()
            model.conflict(ConflictIntent.Open("Cart.kt"))
            model.conflict(ConflictIntent.Take(ConflictChoice.THEIRS))
            model.conflict(ConflictIntent.Review)
            val other = root.resolve("other").apply { writeText(original) }
            cart.delete()
            Files.createSymbolicLink(cart.toPath(), other.toPath())
            assertNotNull(model.step(ConflictIntent.Stage).error)
            assertEquals(original, other.readText())
            assertTrue(Files.isSymbolicLink(cart.toPath()))
            assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
        }

    @Test
    fun cancelledOrUnacknowledgedResolutionLeavesAReadOnlyDraft() =
        withExplorer { scope ->
            mergeFixture()
            val model = model(scope)
            model.review()
            host.pauseResolution = true
            model.dispatch(ConflictIntent.Stage)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertTrue(assertNotNull(cancelled.git?.conflict).interrupted)
            assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
            host.pauseResolution = false
            host.loseReply = true
            val retry = model(scope)
            retry.review()
            val lost = retry.step(ConflictIntent.Stage)
            assertTrue(assertNotNull(lost.error).contains("Git status"))
            assertTrue(assertNotNull(lost.git?.conflict).interrupted)
            val calls = host.requests.size
            retry.step(ConflictIntent.Stage)
            assertEquals(calls, host.requests.size)
            assertEquals("", fixtureGit("ls-files", "-u"))
            assertEquals("val total = subtotal - discount\n", fixtureGit("show", ":Cart.kt"))
        }

    @Test
    fun invalidRequestsPartialMarkersAndMixedRepliesAreRejected() {
        val token = "b".repeat(64)
        val head = "c".repeat(40)
        val request = GitRequest(GitAction.RESOLVE, "file", token = token, resolution = "valid")
        assertTrue(request.valid())
        for (text in listOf("<<<<<<< HEAD", "=======\r\n", "||||||| base", ">>>>>>> topic", "bad\u0000")) {
            assertFalse(request.copy(resolution = text).valid())
        }
        assertFalse(request.copy(token = "").valid())
        assertFalse(request.copy(path = ".git/config").valid())
        assertFalse(request.copy(commit = CommitQuery()).valid())
        assertFalse(request.copy(action = GitAction.STATUS).valid())
        val result = GitStatus("main", head, emptyList(), resolvedPath = "wrong")
        assertFailsWith<IllegalStateException> { result.validate(request) }
        assertFailsWith<IllegalStateException> { result.validate(GitRequest(GitAction.STATUS)) }
    }
}
