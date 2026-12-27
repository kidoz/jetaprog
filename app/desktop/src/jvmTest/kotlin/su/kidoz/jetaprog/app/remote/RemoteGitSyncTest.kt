package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** All Git network operations in these tests use a private local bare repository. */
internal fun ExplorerFixture.syncFixture(): String {
    initGit()
    val base = commitRevision("Cart.kt", "base", "Start")
    val origin = root.resolve("upstream.git")
    fixtureGit("init", "--bare", "-q", "-b", "main", origin.path)
    fixtureGit("remote", "add", "origin", origin.path)
    fixtureGit("push", "-qu", "origin", "main")
    fixtureGit("clone", "-q", origin.path, root.resolve("peer").path)
    host.allowGitSync = true
    return base
}

internal fun ExplorerFixture.peerCommit(
    subject: String,
    path: String = "Order.kt",
): String {
    val peer = root.resolve("peer")
    peer.resolve(path).writeText(subject)
    fixtureGit("-C", peer.path, "add", "--", path)
    fixtureGit("-C", peer.path, "commit", "-qm", subject, "--author=Taylor Chen <taylor@example.invalid>")
    fixtureGit("-C", peer.path, "push", "-q", "origin", "main")
    return upstreamHead()
}

internal fun ExplorerFixture.upstreamHead(): String =
    fixtureGit("-C", root.resolve("upstream.git").path, "rev-parse", "refs/heads/main").trim()

class RemoteGitSyncTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.sync(intent: ExplorerIntent): GitSyncState {
        val explorer = step(intent)
        assertNull(explorer.error)
        return assertNotNull(explorer.git?.sync)
    }

    private suspend fun RemoteModel.open(): GitSyncState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return sync(GitSyncIntent.Open)
    }

    @Test
    fun onlyExplicitFetchUpdatesTheCurrentTrackingRefAndPullRefreshesTheFolder() =
        withExplorer { scope ->
            val base = syncFixture()
            val latest = peerCommit("Add order")
            fixtureGit("-C", root.resolve("peer").path, "push", "-q", "origin", "main:other")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("Cart.kt", true))
            model.step(GitIntent.Open)
            val cached = model.sync(GitSyncIntent.Open)
            assertEquals(base, cached.preview.tip)
            assertNull(cached.preview.operation)
            assertEquals(cached, model.sync(GitSyncIntent.Confirm))
            assertEquals(2, host.requests.size)
            val fetched = model.sync(GitSyncIntent.Fetch)
            assertEquals(GitAction.PULL, fetched.preview.operation)
            assertEquals("origin/main", fetched.preview.upstream)
            assertEquals(latest, fetched.preview.tip)
            assertEquals(
                "Add order",
                fetched.preview.commits
                    .single()
                    .subject,
            )
            assertEquals(
                "Taylor Chen",
                fetched.preview.commits
                    .single()
                    .author,
            )
            assertEquals("", fixtureGit("branch", "-r", "--list", "origin/other"))
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
            assertFalse(remote.resolve("Order.kt").exists())
            model.step(GitSyncIntent.Confirm)
            assertTrue(model.sync(GitSyncIntent.Review).reviewing)
            assertEquals(fetched, model.sync(ExplorerIntent.Back))
            assertEquals(3, host.requests.size)
            model.step(GitSyncIntent.Review)
            val pulled = model.step(GitSyncIntent.Confirm)
            assertNull(pulled.error)
            assertEquals(latest, fixtureGit("rev-parse", "HEAD").trim())
            assertEquals("Add order", remote.resolve("Order.kt").readText())
            assertTrue(assertNotNull(pulled.page).entries.any { it.name == "Order.kt" })
            assertTrue(pulled.selected.isEmpty())
            assertNull(
                pulled.git
                    ?.sync
                    ?.preview
                    ?.operation,
            )
            assertFalse(storage.exists())
        }

    @Test
    fun pushPublishesOnlyReviewedCommitsToTheConfiguredBranch() =
        withExplorer { scope ->
            val base = syncFixture()
            fixtureGit("switch", "-qc", "feature/cart")
            fixtureGit("branch", "--set-upstream-to=origin/main")
            val latest = commitRevision("Cart.kt", "saved", "Save π cart")
            fixtureGit("tag", "-a", "v1", "-m", "Tag")
            fixtureGit("config", "push.followTags", "true")
            val file = remote.resolve("Cart.kt").apply { writeText("draft") }
            val model = model(scope)
            val preview = model.open().preview
            assertEquals(GitAction.PUSH, preview.operation)
            assertEquals("Save π cart", preview.commits.single().subject)
            assertTrue(model.sync(GitSyncIntent.Review).reviewing)
            assertEquals(base, upstreamHead())
            val synced = model.sync(GitSyncIntent.Confirm)
            assertNull(synced.preview.operation)
            assertEquals(latest, upstreamHead())
            assertEquals("saved", fixtureGit("-C", root.resolve("upstream.git").path, "show", "main:Cart.kt"))
            assertEquals("", fixtureGit("-C", root.resolve("upstream.git").path, "tag"))
            assertEquals("draft", file.readText())
            assertEquals("feature/cart", fixtureGit("branch", "--show-current").trim())
            assertFalse(storage.exists())
        }

    @Test
    fun divergentHistoriesCanBeBrowsedButNeitherDirectionCanWrite() =
        withExplorer { scope ->
            syncFixture()
            val theirs = peerCommit("Incoming")
            val ours = commitRevision("Cart.kt", "cart", "Outgoing")
            val model = model(scope)
            model.open()
            val state = model.sync(GitSyncIntent.Fetch)
            assertTrue(state.preview.diverged)
            assertEquals(
                theirs,
                state.preview.commits
                    .single()
                    .id,
            )
            val other = model.sync(GitSyncIntent.Direction(true))
            assertEquals(
                ours,
                other.preview.commits
                    .single()
                    .id,
            )
            assertNull(other.preview.operation)
            val count = host.requests.size
            model.step(GitSyncIntent.Review)
            model.step(GitSyncIntent.Confirm)
            assertEquals(count, host.requests.size)
            for (action in listOf(GitAction.PULL, GitAction.PUSH)) {
                val query = GitRequest(action, sync = SyncQuery(other.preview.token))
                assertFailsWith<IllegalStateException> { copies.git(target, remote.path, query) }
            }
            assertEquals(ours, fixtureGit("rev-parse", "HEAD").trim())
            assertEquals(theirs, upstreamHead())
        }

    @Test
    fun dirtyOrUntrackedFilesPreventPullAndPreserveHostEdits() =
        withExplorer { scope ->
            val base = syncFixture()
            peerCommit("Update", "Cart.kt")
            val model = model(scope)
            model.open()
            model.sync(GitSyncIntent.Fetch)
            val hidden = remote.resolve(".notes").apply { writeText("private") }
            model.step(GitSyncIntent.Review)
            assertTrue(assertNotNull(model.step(GitSyncIntent.Confirm).error).contains("untracked"))
            assertEquals("private", hidden.readText())
            assertTrue(hidden.delete())
            val file = remote.resolve("Cart.kt").apply { writeText("staged") }
            fixtureGit("add", "Cart.kt")
            file.writeText("working")
            model.sync(GitSyncIntent.Open)
            model.step(GitSyncIntent.Review)
            assertTrue(assertNotNull(model.step(GitSyncIntent.Confirm).error).contains("staged"))
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
            assertEquals("staged", fixtureGit("show", ":Cart.kt"))
            assertEquals("working", file.readText())
        }

    @Test
    fun advancingUpstreamAfterReviewRejectsPullAndPush() =
        withExplorer { scope ->
            val base = syncFixture()
            commitRevision("Cart.kt", "local", "Local")
            val model = model(scope)
            model.open()
            model.step(GitSyncIntent.Review)
            val other = peerCommit("Incoming")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Confirm).error).contains("Upstream changed"))
            assertEquals(other, upstreamHead())
            fixtureGit("switch", "-qc", "review", base)
            fixtureGit("branch", "--set-upstream-to=origin/main")
            model.sync(GitSyncIntent.Open)
            model.sync(GitSyncIntent.Fetch)
            model.step(GitSyncIntent.Review)
            peerCommit("Update")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Confirm).error).contains("Upstream changed"))
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
        }

    @Test
    fun changingHeadOrRemoteInvalidatesPushAndDoesNotExposeUrls() =
        withExplorer { scope ->
            val base = syncFixture()
            commitRevision("Cart.kt", "saved", "Reviewed")
            val model = model(scope)
            model.open()
            model.step(GitSyncIntent.Review)
            commitRevision("Cart.kt", "new", "Later")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Confirm).error).contains("upstream changed"))
            model.sync(GitSyncIntent.Open)
            model.step(GitSyncIntent.Review)
            val replacement = root.resolve("other.git").path
            fixtureGit("remote", "set-url", "origin", replacement)
            val rejected = assertNotNull(model.step(GitSyncIntent.Confirm).error)
            assertTrue(rejected.contains("upstream changed"))
            assertFalse(replacement in rejected)
            assertEquals(base, upstreamHead())
        }

    @Test
    fun previewPagesRemainPinnedDuringReview() =
        withExplorer { scope ->
            syncFixture()
            val commits = (1..21).map { commitRevision("Cart.kt", "v$it", "Change $it") }
            val model = model(scope)
            val opened = model.open()
            assertEquals(21, opened.preview.outgoing)
            assertEquals(commits.reversed().take(20), opened.preview.commits.map { it.id })
            model.step(GitSyncIntent.Review)
            val second = model.sync(GitSyncIntent.Page(true))
            assertTrue(second.reviewing)
            assertEquals(
                commits.first(),
                second.preview.commits
                    .single()
                    .id,
            )
            commitRevision("Cart.kt", "v22", "One more")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Page(false)).error).contains("upstream changed"))
            assertTrue(assertNotNull(model.step(GitSyncIntent.Confirm).error).contains("upstream changed"))
        }

    @Test
    fun missingTrackingRefCanBeFetchedButNoUpstreamOrDetachedHeadIsRejected() =
        withExplorer { scope ->
            val base = syncFixture()
            fixtureGit("update-ref", "-d", "refs/remotes/origin/main")
            val model = model(scope)
            assertEquals("", model.open().preview.tip)
            assertEquals(base, model.sync(GitSyncIntent.Fetch).preview.tip)
            model.step(ExplorerIntent.Back)
            fixtureGit("branch", "--unset-upstream")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Open).error).contains("Set a remote upstream"))
            fixtureGit("switch", "--detach")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Open).error).contains("Check out a branch"))
        }

    @Test
    fun multiplePushDestinationsAndMirrorRemotesAreRefused() =
        withExplorer { scope ->
            syncFixture()
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(GitIntent.Open)
            fixtureGit("config", "remote.origin.mirror", "true")
            assertTrue(assertNotNull(model.step(GitSyncIntent.Open).error).contains("Mirror"))
            fixtureGit("config", "remote.origin.mirror", "false")
            fixtureGit("remote", "set-url", "--add", "--push", "origin", root.resolve("extra.git").path)
            assertTrue(assertNotNull(model.step(GitSyncIntent.Open).error).contains("one matching"))
        }

    @Test
    fun cancelledAndUnconfirmedPushAreNeverReplayed() =
        withExplorer { scope ->
            val base = syncFixture()
            val head = commitRevision("Cart.kt", "change", "Push me")
            val model = model(scope)
            model.open()
            model.step(GitSyncIntent.Review)
            host.pauseGitSync = true
            model.dispatch(GitSyncIntent.Confirm)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(cancelled.git?.sync)
            assertEquals(base, upstreamHead())
            host.pauseGitSync = false
            host.loseReply = true
            model.sync(GitSyncIntent.Open)
            model.step(GitSyncIntent.Review)
            val lost = model.step(GitSyncIntent.Confirm)
            assertTrue(assertNotNull(lost.error).contains("Reopen Sync"))
            assertNull(lost.git?.sync)
            val count = host.requests.size
            model.step(GitSyncIntent.Confirm)
            assertEquals(count, host.requests.size)
            assertEquals(head, upstreamHead())
        }

    @Test
    fun pullPreservesIgnoredFilesThatWouldBeOverwritten() =
        withExplorer { scope ->
            val base = syncFixture()
            peerCommit("Tracked file")
            remote.resolve(".git/info/exclude").appendText("\nOrder.kt\n")
            val ignored = remote.resolve("Order.kt").apply { writeText("keep") }
            val model = model(scope)
            model.open()
            model.sync(GitSyncIntent.Fetch)
            model.step(GitSyncIntent.Review)
            val result = model.step(GitSyncIntent.Confirm)
            assertTrue(assertNotNull(result.error).contains("Fast-forward refused"))
            assertEquals("keep", ignored.readText())
            assertEquals(base, fixtureGit("rev-parse", "HEAD").trim())
        }

    @Test
    fun pushRespectsHostSideRejectionAndConsumesTheReview() =
        withExplorer { scope ->
            val base = syncFixture()
            commitRevision("Cart.kt", "pending", "Pending")
            val hooks = root.resolve("hooks").apply { mkdir() }
            val hook = hooks.resolve("pre-push").apply { writeText("#!/bin/sh\nexit 1\n") }
            assertTrue(hook.setExecutable(true))
            fixtureGit("config", "core.hooksPath", hooks.path)
            val model = model(scope)
            model.open()
            model.step(GitSyncIntent.Review)
            val result = model.step(GitSyncIntent.Confirm)
            assertTrue(assertNotNull(result.error).contains("Push refused"))
            assertNull(result.git?.sync)
            assertEquals(base, upstreamHead())
        }

    @Test
    fun malformedRequestsAndResponsesAreRejected() {
        val token = "b".repeat(64)
        val head = "c".repeat(40)
        val query = GitRequest(GitAction.SYNC, sync = SyncQuery())
        val push = GitRequest(GitAction.PUSH, sync = SyncQuery(token))
        assertTrue(query.valid())
        assertTrue(push.valid())
        assertFalse(push.copy(sync = SyncQuery()).valid())
        assertFalse(push.copy(sync = SyncQuery("invalid")).valid())
        assertFalse(push.copy(path = "file").valid())
        assertFalse(push.copy(action = GitAction.STATUS).valid())
        assertFalse(query.copy(sync = SyncQuery(token, -20, true)).valid())
        val sync = SyncPreview("origin/main", head, token, 0, 0, false, 0, emptyList(), GitAction.SYNC)
        val status = GitStatus("main", head, emptyList(), sync = sync)
        status.validate(query)
        assertFailsWith<IllegalStateException> { status.validate(push) }
        assertFailsWith<IllegalStateException> { status.copy(sync = sync.copy(incoming = 1)).validate(query) }
        assertFailsWith<IllegalStateException> { status.copy(sync = sync.copy(upstream = "bad")).validate(query) }
        assertFailsWith<IllegalStateException> { status.copy(sync = null).validate(query) }
    }
}
