package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.commitSetup() {
    initGit()
    fixtureGit("config", "user.name", "Morgan Lee")
    fixtureGit("config", "user.email", "morgan@example.invalid")
    fixtureGit("config", "core.hooksPath", root.resolve("hooks").path)
    fixtureGit("config", "commit.gpgSign", "false")
    host.allowCommit = true
}

internal fun ExplorerFixture.stageText(
    path: String = "Cart.kt",
    text: String = "staged",
) {
    remote.resolve(path).writeText(text)
    fixtureGit("add", "--", path)
}

class RemoteGitCommitTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.open(): GitCommitState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        val result = step(GitCommitIntent.Open)
        assertNull(result.error)
        return assertNotNull(result.git?.commit)
    }

    @Test
    fun firstCommitUsesTheReviewedIndexAndOpensItsExactRevision() =
        withExplorer { scope ->
            commitSetup()
            stageText()
            val model = model(scope)
            val state = model.open()
            assertEquals("(initial)", state.status.head)
            assertEquals("Morgan Lee <morgan@example.invalid>", state.review.author)
            val draft = "Add cart totals\n\nInclude tax & shipping\n# Details"
            model.step(GitCommitIntent.Edit(draft))
            remote.resolve("Cart.kt").writeText("work in progress")
            val diff = model.step(GitCommitIntent.Diff("Cart.kt"))
            assertEquals(
                "staged",
                diff.git
                    ?.commit
                    ?.review
                    ?.comparison
                    ?.right,
            )
            val calls = host.requests.size
            model.step(GitCommitIntent.Submit)
            assertEquals(calls, host.requests.size)
            assertEquals(draft, model.step(ExplorerIntent.Back).git?.commitDraft)
            val result = model.step(GitCommitIntent.Submit)
            assertNull(result.error)
            val created = assertNotNull(result.git?.created)
            assertEquals(fixtureGit("rev-parse", "HEAD").trim(), created.id)
            assertEquals(draft, fixtureGit("log", "-1", "--format=%B").trim())
            assertEquals("staged", fixtureGit("show", "HEAD:Cart.kt"))
            assertEquals(" M Cart.kt\n", fixtureGit("status", "--short"))
            val log = assertNotNull(model.step(HistoryIntent.Created).git?.log)
            assertEquals(created.id, log.detail?.revision)
            assertEquals(draft, log.detail?.message)
            assertEquals("Back to Git", log.backLabel)
            assertEquals(
                "staged",
                model
                    .step(HistoryIntent.Diff("Cart.kt"))
                    .git
                    ?.log
                    ?.diff
                    ?.right,
            )
            model.step(ExplorerIntent.Back)
            assertEquals(created, model.step(ExplorerIntent.Back).git?.created)
            assertFalse(storage.exists())
        }

    @Test
    fun stagedAddEditAndDeleteExcludeUnstagedAndConcurrentWork() =
        withExplorer { scope ->
            commitSetup()
            stageText("Old.kt")
            val base = commitRevision("Cart.kt", "base", "Start")
            fixtureGit("rm", "Old.kt")
            stageText()
            stageText("café menu.kt")
            remote.resolve("Later.kt").writeText("later")
            val hooks = root.resolve("hooks").apply { mkdir() }
            hooks.resolve("pre-commit").apply {
                writeText("#!/bin/sh\nunset GIT_INDEX_FILE\ngit add -- Later.kt\n")
                check(setExecutable(true))
            }
            val model = model(scope)
            val review = model.open().review
            assertEquals(setOf("A", "M", "D"), review.files.map { it.code }.toSet())
            val diff =
                model
                    .step(GitCommitIntent.Diff("Old.kt"))
                    .git
                    ?.commit
                    ?.review
                    ?.comparison
            assertEquals("staged", diff?.left)
            assertEquals("000000", diff?.newMode)
            model.step(ExplorerIntent.Back)
            model.step(GitCommitIntent.Edit("Update cart"))
            assertNull(model.step(GitCommitIntent.Submit).error)
            assertEquals(base, fixtureGit("rev-parse", "HEAD^").trim())
            assertEquals("A  Later.kt\n", fixtureGit("status", "--short"))
            assertEquals("staged", fixtureGit("show", "HEAD:café menu.kt"))
        }

    @Test
    fun staleIndexBranchOrIdentityConsumesReviewButKeepsDraft() =
        withExplorer { scope ->
            commitSetup()
            val base = commitRevision("Cart.kt", "base", "Start")
            stageText()
            val model = model(scope)
            model.open()
            model.step(GitCommitIntent.Edit("Draft"))
            stageText(text = "different")
            val stale = model.step(GitCommitIntent.Submit)
            assertTrue(assertNotNull(stale.error).contains("changed"))
            assertNull(stale.git?.commit)
            assertEquals("Draft", model.step(GitCommitIntent.Open).git?.commitDraft)
            fixtureGit("config", "user.name", "Another Author")
            assertTrue(assertNotNull(model.step(GitCommitIntent.Submit).error).contains("changed"))
            model.step(GitCommitIntent.Open)
            fixtureGit("switch", "-c", "another")
            assertTrue(assertNotNull(model.step(GitCommitIntent.Submit).error).contains("changed"))
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
        }

    @Test
    fun explicitIdentitiesAreDisplayedAndMovedHeadInvalidatesReview() =
        withExplorer { scope ->
            commitSetup()
            fixtureGit("config", "author.name", "Taylor Chen")
            fixtureGit("config", "author.email", "taylor@example.invalid")
            val base = commitRevision("Cart.kt", "base", "Start")
            stageText()
            val model = model(scope)
            val review = model.open().review
            assertEquals("Taylor Chen <taylor@example.invalid>", review.author)
            assertEquals("Morgan Lee <morgan@example.invalid>", review.committer)
            model.step(GitCommitIntent.Edit("Update"))
            val tree = fixtureGit("rev-parse", "HEAD^{tree}").trim()
            val other = fixtureGit("commit-tree", tree, "-p", base, "-m", "Unrelated").trim()
            fixtureGit("update-ref", "HEAD", other, base)
            assertTrue(assertNotNull(model.step(GitCommitIntent.Submit).error).contains("changed"))
            assertEquals(other, fixtureGit("rev-parse", "HEAD").trim())
            model.step(GitCommitIntent.Open)
            assertNull(model.step(GitCommitIntent.Submit).error)
            assertEquals("Taylor Chen / Morgan Lee", fixtureGit("log", "-1", "--format=%an / %cn").trim())
        }

    @Test
    fun unsafeAndIncompleteReviewsAreBlocked() =
        withExplorer { scope ->
            commitSetup()
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(GitIntent.Open)

            suspend fun blocked(reason: String) {
                val result = model.step(GitCommitIntent.Open)
                assertNull(result.git?.commit)
                val error = assertNotNull(result.error)
                assertTrue(reason in error, error)
            }
            blocked("Stage changes")
            val base = commitRevision("Cart.kt", "base", "Start")
            fixtureGit("switch", "--detach")
            blocked("local branch")
            fixtureGit("switch", "main")
            stageText()
            remote.resolve(".git/MERGE_HEAD").writeText(base + "\n")
            blocked("in progress")
            remote.resolve(".git/MERGE_HEAD").delete()
            fixtureGit("config", "user.email", "invalid")
            blocked("author")
            fixtureGit("config", "user.email", "valid@example.invalid")
            stageText(".notes")
            blocked("Excluded")
            fixtureGit("rm", "--cached", ".notes")
            repeat(200) { remote.resolve("file-$it").writeText("content") }
            fixtureGit("add", "--", "file-*")
            blocked("200")
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
        }

    @Test
    fun hookRefusalDoesNotConsumeStagedEdits() =
        withExplorer { scope ->
            commitSetup()
            val base = commitRevision("Cart.kt", "base", "Start")
            stageText()
            val hooks = root.resolve("hooks").apply { mkdir() }
            hooks.resolve("commit-msg").apply {
                writeText("#!/bin/sh\necho 'private hook output' >&2\nexit 1\n")
                check(setExecutable(true))
            }
            val model = model(scope)
            model.open()
            model.step(GitCommitIntent.Edit("Subject"))
            val result = model.step(GitCommitIntent.Submit)
            val error = assertNotNull(result.error)
            assertTrue("refused" in error)
            assertFalse("private" in error)
            assertEquals("Subject", result.git?.commitDraft)
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
        }

    @Test
    fun cancelAndLostAcknowledgementNeverReplayTheWrite() =
        withExplorer { scope ->
            commitSetup()
            stageText()
            val model = model(scope)
            model.open()
            model.step(GitCommitIntent.Edit("First"))
            host.pauseCommit = true
            model.dispatch(GitCommitIntent.Submit)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(cancelled.git?.commit)
            assertEquals("", fixtureGit("branch", "--list"))
            host.pauseCommit = false
            host.loseReply = true
            model.step(GitCommitIntent.Open)
            val lost = model.step(GitCommitIntent.Submit)
            assertTrue(assertNotNull(lost.error).contains("Check Git history"))
            assertNull(lost.git?.commit)
            val count = host.requests.size
            model.step(GitCommitIntent.Submit)
            assertEquals(count, host.requests.size)
            assertEquals("First", fixtureGit("log", "-1", "--format=%s").trim())
        }

    @Test
    fun invalidMessagesAndMixedRequestsOrRepliesAreRejected() {
        val token = "b".repeat(64)
        val review = GitRequest(GitAction.PREPARE_COMMIT, commit = CommitQuery())
        val submit = GitRequest(GitAction.COMMIT, commit = CommitQuery(token, message = "Valid"))
        for (text in listOf("", " \nBody", "NUL\u0000", "é".repeat(4097))) {
            assertFalse(CommitQuery(token, message = text).valid(GitAction.COMMIT))
        }
        assertFalse(review.copy(staged = true).valid())
        assertFalse(submit.copy(sync = SyncQuery()).valid())
        assertFalse(CommitQuery(token, path = ".notes").valid(GitAction.COMMIT_DIFF))
        assertFalse(CommitQuery(message = "Valid").valid(GitAction.COMMIT))
        val head = "a".repeat(40)
        val status = GitStatus("main", head, emptyList())
        val other = HistoryCommit("b".repeat(40), "Author", "date", "Subject")
        assertFailsWith<IllegalStateException> { status.validate(review) }
        assertFailsWith<IllegalStateException> { status.copy(created = other).validate(submit) }
        assertFailsWith<IllegalStateException> { status.copy(created = other).validate(GitRequest(GitAction.STATUS)) }
    }
}
