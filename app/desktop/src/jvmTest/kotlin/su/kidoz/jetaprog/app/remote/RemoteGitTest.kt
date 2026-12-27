package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun ExplorerFixture.fixtureGit(vararg args: String): String {
    val command =
        listOf(
            "git",
            "-c",
            "core.hooksPath=/dev/null",
            "-c",
            "commit.gpgSign=false",
            "-c",
            "user.name=Test",
            "-c",
            "user.email=test@example.invalid",
        ) + args
    val builder = ProcessBuilder(command).directory(remote).redirectErrorStream(true)
    builder.environment().keys.removeIf { it.startsWith("GIT_") }
    val process = builder.start()
    val result = process.inputStream.bufferedReader().use { it.readText() }
    check(process.waitFor() == 0) { result }
    return result
}

internal fun ExplorerFixture.initGit() {
    assumeTrue(runCatching { fixtureGit("--version") }.isSuccess, "Needs Git")
    fixtureGit("init", "-q")
    fixtureGit("symbolic-ref", "HEAD", "refs/heads/main")
    fixtureGit("config", "core.autocrlf", "false")
}

internal fun ExplorerFixture.commitFixture(
    path: String,
    text: String,
) {
    remote.resolve(path).writeText(text)
    fixtureGit("add", "--", path)
    fixtureGit("commit", "-qm", "Initial")
}

class RemoteGitTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.openStatus(): ExplorerState {
        step(ExplorerIntent.Open)
        step(GitIntent.Open)
        return step(GitIntent.Refresh)
    }

    @Test
    fun onlyExplicitStatusReadsGitAndItNeverScansOrCopiesTheProject() =
        withExplorer { scope ->
            initGit()
            remote.resolve("file.txt").writeText("one")
            remote.resolve(".hidden").writeText("hidden")
            remote.resolve("secret.pem").writeText("excluded")
            Files.createSymbolicLink(remote.resolve("link").toPath(), remote.resolve("file.txt").toPath())
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            assertFalse(model.step(GitIntent.Open).canMonitor)
            model.step(MonitorIntent.Tick)
            model.step(GitIntent.Apply)
            assertEquals(1, host.requests.size)
            val status = assertNotNull(model.step(GitIntent.Refresh).git?.status)
            assertEquals("main · No commits yet", status.label)
            assertEquals(2, status.skipped)
            assertTrue(status.entries.any { it.path == "file.txt" && it.codes == ".?" })
            assertTrue(status.entries.none { it.path == ".hidden" || it.path == "secret.pem" })
            assertNull(
                model
                    .step(GitIntent.Review("other", false))
                    .git
                    ?.status
                    ?.diff,
            )
            assertEquals(2, host.requests.size)
            val folder = model.step(ExplorerIntent.Back)
            assertEquals(status, folder.gitSnapshot)
            assertTrue(folder.canMonitor)
            assertFalse(storage.exists())
            assertTrue(host.reads().isEmpty())
        }

    @Test
    fun initialCommitAndLiteralPathsStageAndUnstageOneFileOnly() =
        withExplorer { scope ->
            initGit()
            val path = "-a [1] '中.txt"
            val file = remote.resolve(path).apply { writeText("one\r\n") }
            remote.resolve("other.txt").writeText("other")
            fixtureGit("add", "other.txt")
            val model = model(scope)
            model.openStatus()
            val review =
                assertNotNull(
                    model
                        .step(GitIntent.Review(path, false))
                        .git
                        ?.status
                        ?.diff,
                )
            assertEquals("", review.left)
            assertEquals("one\r\n", review.right)
            assertEquals("000000", review.oldMode)
            host.allowIndexChange = true
            val staged = assertNotNull(model.step(GitIntent.Apply).git?.status)
            assertTrue(staged.entries.contains(GitEntry(path, "A.")))
            assertEquals("one\r\n", fixtureGit("show", ":$path"))
            assertEquals(
                "one\r\n",
                model
                    .step(GitIntent.Review(path, true))
                    .git
                    ?.status
                    ?.diff
                    ?.right,
            )
            val unstaged = assertNotNull(model.step(GitIntent.Apply).git?.status)
            assertTrue(unstaged.entries.contains(GitEntry(path, ".?")))
            assertEquals("other.txt\n", fixtureGit("ls-files"))
            assertEquals("one\r\n", file.readText())
            assertFalse(local.exists())
        }

    @Test
    fun partialChangesShowBothSidesAndUnstagePreservesAllWorkingFiles() =
        withExplorer { scope ->
            initGit()
            commitFixture("Cart.kt", "base")
            val file = remote.resolve("Cart.kt")
            file.writeText("staged")
            fixtureGit("add", "Cart.kt")
            file.writeText("draft")
            val model = model(scope)
            val status = assertNotNull(model.openStatus().git?.status)
            assertEquals(listOf(GitEntry("Cart.kt", "MM")), status.entries)
            val working =
                assertNotNull(
                    model
                        .step(GitIntent.Review("Cart.kt", false))
                        .git
                        ?.status
                        ?.diff,
                )
            assertEquals("staged", working.left)
            assertEquals("draft", working.right)
            model.step(ExplorerIntent.Back)
            val staged =
                assertNotNull(
                    model
                        .step(GitIntent.Review("Cart.kt", true))
                        .git
                        ?.status
                        ?.diff,
                )
            assertEquals("base", staged.left)
            assertEquals("staged", staged.right)
            host.allowIndexChange = true
            model.step(GitIntent.Apply)
            assertEquals("base", fixtureGit("show", ":Cart.kt"))
            assertEquals("draft", file.readText())
            assertEquals(status.head, fixtureGit("rev-parse", "HEAD").trim())
            assertFalse(storage.exists())
        }

    @Test
    fun deletedFileInDetachedHeadRoundTripsWithoutRecreatingIt() =
        withExplorer { scope ->
            initGit()
            commitFixture("deleted", "base")
            fixtureGit("checkout", "-q", "--detach")
            val file = remote.resolve("deleted")
            assertTrue(file.delete())
            val model = model(scope)
            assertTrue(assertNotNull(model.openStatus().git?.status).label.startsWith("Detached HEAD"))
            val diff =
                assertNotNull(
                    model
                        .step(GitIntent.Review("deleted", false))
                        .git
                        ?.status
                        ?.diff,
                )
            assertEquals("base", diff.left)
            assertEquals("000000", diff.newMode)
            host.allowIndexChange = true
            assertEquals(
                "D.",
                model
                    .step(GitIntent.Apply)
                    .git
                    ?.status
                    ?.entries
                    ?.single()
                    ?.codes,
            )
            model.step(GitIntent.Review("deleted", true))
            assertEquals(
                ".D",
                model
                    .step(GitIntent.Apply)
                    .git
                    ?.status
                    ?.entries
                    ?.single()
                    ?.codes,
            )
            assertFalse(file.exists())
        }

    @Test
    fun staleFileBranchAndIndexAllInvalidateTheReview() =
        withExplorer { scope ->
            initGit()
            commitFixture("file", "base")
            val file = remote.resolve("file").apply { writeText("edited") }
            val model = model(scope)
            model.openStatus()
            host.allowIndexChange = true
            for (change in listOf("file", "branch", "index")) {
                assertNotNull(
                    model
                        .step(GitIntent.Review("file", false))
                        .git
                        ?.status
                        ?.diff,
                )
                when (change) {
                    "file" -> {
                        file.writeText("changed")
                    }

                    "branch" -> {
                        fixtureGit("checkout", "-qb", "next")
                    }

                    "index" -> {
                        file.writeText("elsewhere")
                        fixtureGit("add", "file")
                        file.writeText("changed")
                    }
                }
                val rejected = model.step(GitIntent.Apply)
                assertNotNull(rejected.error)
                assertNull(rejected.git?.status)
                assertEquals(if (change == "index") "elsewhere" else "base", fixtureGit("show", ":file"))
                val requests = host.requests.size
                model.step(GitIntent.Apply)
                assertEquals(requests, host.requests.size)
                model.step(GitIntent.Refresh)
            }
        }

    @Test
    fun lostReplyRequiresFreshStatusAndCannotReplayTheWrite() =
        withExplorer { scope ->
            initGit()
            remote.resolve("file").writeText("new")
            val model = model(scope)
            model.openStatus()
            model.step(GitIntent.Review("file", false))
            host.allowIndexChange = true
            host.loseReply = true
            val interrupted = model.step(GitIntent.Apply)
            assertTrue(assertNotNull(interrupted.error).contains("Refresh Git status"))
            assertNull(interrupted.git?.status)
            val count = host.requests.size
            model.step(GitIntent.Apply)
            assertEquals(count, host.requests.size)
            assertEquals("new", fixtureGit("show", ":file"))
            assertEquals(
                "A.",
                model
                    .step(GitIntent.Refresh)
                    .git
                    ?.status
                    ?.entries
                    ?.single()
                    ?.codes,
            )
        }

    @Test
    fun binaryOversizedAndLinkedPathsCannotBeReviewedOrStaged() =
        withExplorer { scope ->
            initGit()
            val bytes = remote.resolve("binary").apply { writeBytes(byteArrayOf(1, 0, 2)) }
            remote.resolve("huge").writeText("x".repeat(MAX_FILE_BYTES + 1))
            Files.createSymbolicLink(remote.resolve("link").toPath(), bytes.toPath())
            val model = model(scope)
            model.openStatus()
            for (path in listOf("binary", "huge", "link")) {
                val result = model.step(GitIntent.Review(path, false))
                assertNull(result.git?.status?.diff)
                assertNotNull(result.error)
                model.step(GitIntent.Apply)
            }
            assertEquals("", fixtureGit("ls-files"))
        }

    @Test
    fun cancellationClearsReviewWithoutTouchingTheIndex() =
        withExplorer { scope ->
            initGit()
            remote.resolve("new.txt").writeText("one")
            val model = model(scope)
            model.openStatus()
            model.step(GitIntent.Review("new.txt", false))
            host.allowIndexChange = true
            host.pauseIndexChange = true
            model.dispatch(GitIntent.Apply)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(cancelled.git?.status)
            model.step(GitIntent.Apply)
            assertEquals("", fixtureGit("ls-files"))
        }

    @Test
    fun conflictsAreVisibleButNeverOfferAnIndexOperation() =
        withExplorer { scope ->
            initGit()
            commitFixture("file", "base")
            fixtureGit("checkout", "-qb", "topic")
            commitFixture("file", "topic")
            fixtureGit("checkout", "-q", "main")
            commitFixture("file", "main")
            assertFailsWith<IllegalStateException> { fixtureGit("merge", "topic") }
            val model = model(scope)
            val status = assertNotNull(model.openStatus().git?.status)
            assertEquals(listOf(GitEntry("file", "UU")), status.entries)
            val requests = host.requests.size
            for (staged in listOf(true, false)) model.step(GitIntent.Review("file", staged))
            model.step(GitIntent.Apply)
            assertEquals(requests, host.requests.size)
            assertTrue(fixtureGit("ls-files", "-u").isNotEmpty())
        }

    @Test
    fun statusCapsLargeListsAndValidationRejectsUnexpectedPathsAndResponses() =
        withExplorer { scope ->
            initGit()
            repeat(201) { remote.resolve("file-$it").writeText("one") }
            val status = assertNotNull(model(scope).openStatus().git?.status)
            assertTrue(status.limited)
            assertEquals(200, status.entries.size)
            val request = GitRequest(GitAction.STATUS)
            assertFailsWith<IllegalStateException> {
                status.copy(entries = listOf(GitEntry("../outside", "M."))).validate(request)
            }
            assertFailsWith<IllegalStateException> { status.copy(applied = true).validate(request) }
            assertFailsWith<IllegalStateException> { status.validate(GitRequest(GitAction.REVIEW, "file-1")) }
        }

    @Test
    fun nonRepositoryCanReturnToBrowseAndTransportRejectsInvalidRequests() =
        withExplorer { scope ->
            val model = model(scope)
            assertNotNull(model.openStatus().error)
            assertNull(model.step(ExplorerIntent.Back).git)
            val transport = SshTransport(host)
            for (path in listOf("../file", ".git/config", "/file", "key.pem")) {
                assertFailsWith<IllegalArgumentException> {
                    transport.exchange(target, resolved = remote.path, git = GitRequest(GitAction.REVIEW, path))
                }
            }
            assertFailsWith<IllegalArgumentException> {
                transport.exchange(target, resolved = remote.path, git = GitRequest(GitAction.APPLY, "file"))
            }
            assertFailsWith<IllegalArgumentException> { transport.exchange(target, git = GitRequest(GitAction.STATUS)) }
            assertFalse(storage.exists())
        }
}
