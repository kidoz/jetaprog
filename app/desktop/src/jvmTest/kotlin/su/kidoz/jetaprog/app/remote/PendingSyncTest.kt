package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drop an outgoing upload or only its response, leaving all other SSH requests intact. */
internal class InterruptedHost(
    private val host: TestHost,
) : ProcessExecutor by host {
    var dropResponse = false
    var blockVerify = false
    var uploads = 0

    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
        if (blockVerify && config.standardInput?.contains("\"verify\":{\"") == true) {
            return Result.failure(IOException("interrupted verification"))
        }
        if (config.standardInput?.contains("\"upload\":{") != true) return host.executeRaw(config)
        uploads++
        if (dropResponse) check(host.executeRaw(config).getOrThrow().isSuccess)
        return Result.failure(IOException("interrupted upload"))
    }
}

class PendingSyncTest {
    private class Fixture(
        root: File,
        val host: TestHost,
    ) {
        val remote = root.resolve("shop").apply { mkdir() }.resolve("Cart.kt")
        val target = SshEndpoint("fixture", remote.parent)
        val cache = root.resolve("cache")
        val interrupted = InterruptedHost(host)
        val broken = RemoteCopies(SshTransport(interrupted), cache)
        val local = broken.directory(target).resolve(remote.name)

        fun reopen(): RemoteCopies = RemoteCopies(SshTransport(host), cache)

        suspend fun setup(conflict: Boolean = false): RemotePlan {
            remote.writeText("base")
            broken.download(broken.compare(target)) { false }
            local.writeText("local")
            if (conflict) remote.writeText("remote")
            return broken.compare(target)
        }

        suspend fun interrupt(): PendingSync {
            val plan = setup()
            assertFailsWith<IllegalStateException> { broken.upload(plan, plan.changes.single()) { false } }
            return broken.pending(target).single()
        }
    }

    private fun fixture(block: suspend Fixture.() -> Unit) {
        val host = TestHost(testConfig())
        val root = createTempDirectory("pending-ssh").toFile().canonicalFile
        try {
            runBlocking { Fixture(root, host).block() }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun retriesInterruptedMergeFromReopenedWorkspace() =
        fixture {
            val plan = setup(true)
            assertFailsWith<IllegalStateException> { broken.merge(plan, plan.changes.single(), "combined") { false } }
            assertEquals("combined", local.readText())
            val reopened = reopen()
            assertEquals(1, reopened.overview().single().pending)
            val item = reopened.pending(target).single()
            assertNull(item.draft)
            assertFalse(reopened.retry(target, item) { false })
            assertEquals("combined", remote.readText())
            assertEquals(
                "local",
                reopened
                    .recovery(target)
                    .single()
                    .backup.local,
            )
            assertEquals(0, reopened.overview().single().pending)
            assertTrue(reopened.compare(target).changes.isEmpty())
            assertFailsWith<IllegalStateException> { reopened.retry(target, item) { false } }
        }

    @Test
    fun lostAcknowledgementNeverUploadsTwice() =
        fixture {
            interrupted.dropResponse = true
            val item = interrupt()
            assertEquals("local", remote.readText())
            assertTrue(broken.retry(target, item) { false })
            assertEquals(1, interrupted.uploads)
            assertTrue(broken.pending(target).isEmpty())
            remote.writeText("another")
            assertEquals(
                SyncDirection.PULL,
                broken
                    .compare(target)
                    .changes
                    .single()
                    .direction,
            )
        }

    @Test
    fun driftDirtyBuffersLinksAndDiscardNeverOverwriteFiles() =
        fixture {
            val item = interrupt()
            val copies = reopen()
            assertFailsWith<IllegalStateException> { copies.retry(target, item) { true } }
            local.writeText("new")
            assertFailsWith<IllegalStateException> { copies.retry(target, item) { false } }
            local.writeText("local")
            remote.writeText("other")
            assertFailsWith<IllegalStateException> { copies.retry(target, item) { false } }
            assertEquals("other", remote.readText())
            val outside = cache.resolve("elsewhere").apply { writeText("local") }
            local.delete()
            Files.createSymbolicLink(local.toPath(), outside.toPath())
            assertFailsWith<IllegalStateException> { copies.retry(target, item) { false } }
            assertEquals(item, copies.pending(target).single())
            copies.discard(target, item)
            assertTrue(copies.pending(target).isEmpty())
            assertEquals("other", remote.readText())
            assertEquals("local", outside.readText())
        }

    @Test
    fun draftsPreserveChoicesAndManualEditsButNeverConfirmation() =
        fixture {
            val plan = setup(true)
            val review = broken.review(plan, plan.changes.single())
            val choices = MergeDraft(listOf(MergeSide.LOCAL), 0, null, true)
            val first = broken.saveDraft(plan, review, choices, null)
            val reopened = reopen()
            val restored = reopened.review(plan, plan.changes.single())
            assertEquals(first, restored.pending)
            val content = choices.copy(result = "new\r\nresult")
            val latest = reopened.saveDraft(plan, restored, content, first)
            assertFailsWith<IllegalStateException> { broken.saveDraft(plan, review, choices, first) }
            assertFailsWith<IllegalStateException> { broken.discard(target, first) }
            assertFailsWith<IllegalStateException> {
                broken.merge(plan, review.change, "old", expectedDraft = first) { false }
            }
            val model = MergeModel(mergePlan(review), reopen().pending(target).single().draft)
            assertEquals(MergeState(choices.choices, 0, content.result), model.state.value)
            assertEquals("local", local.readText())
            assertEquals("remote", remote.readText())
            remote.writeText("drift")
            val changed = reopened.compare(target)
            assertNull(reopened.review(changed, changed.changes.single()).pending)
            assertEquals(latest, reopened.pending(target).single())
            reopened.discard(target, latest)
            assertTrue(reopen().pending(target).isEmpty())
        }

    @Test
    fun interruptedFirstDownloadKeepsSelectionAndSkipsCompletedFiles() =
        fixture {
            remote.writeText("cart")
            val tax = remote.resolveSibling("Tax.kt").apply { writeText("rate") }
            remote.resolveSibling("Skip.kt").writeText("skip")
            val selected = setOf(remote.name, tax.name)
            val plan = broken.compare(target)
            interrupted.blockVerify = true
            assertFailsWith<IllegalStateException> { broken.download(plan, selected) { false } }
            val reopened = reopen()
            assertEquals(1, reopened.overview().single().pending)
            val item = reopened.pending(target).single()
            assertTrue(item.downloading)
            assertEquals(selected, item.incoming.map { it.path }.toSet())
            local.parentFile.mkdirs()
            local.writeText("cart")
            tax.writeText("changed")
            assertFailsWith<IllegalStateException> { reopened.retryDownload(target, item) { false } }
            tax.writeText("rate")
            assertFailsWith<IllegalStateException> { reopened.retryDownload(target, item) { it.name == tax.name } }
            assertFalse(local.resolveSibling(tax.name).exists())
            val result = reopened.retryDownload(target, item) { false }
            assertEquals(listOf(local.resolveSibling(tax.name)), result)
            assertEquals("rate", result.single().readText())
            assertFalse(local.resolveSibling("Skip.kt").exists())
            assertTrue(reopened.pending(target).isEmpty())
        }

    @Test
    fun creatingNewFileProtectsAnUnexpectedDestination() =
        fixture {
            setup()
            val newFile = local.resolveSibling("New.kt").apply { writeText("new") }
            val plan = broken.compare(target)
            val change = plan.changes.single { it.path == newFile.name }
            assertFailsWith<IllegalStateException> { broken.upload(plan, change) { false } }
            val entry = broken.pending(target).single()
            val destination = remote.resolveSibling(newFile.name)
            destination.writeText("someone else")
            assertFailsWith<IllegalStateException> { reopen().retry(target, entry) { false } }
            assertEquals("someone else", destination.readText())
            destination.delete()
            assertFalse(reopen().retry(target, entry) { false })
            assertEquals("new", destination.readText())
        }
}
