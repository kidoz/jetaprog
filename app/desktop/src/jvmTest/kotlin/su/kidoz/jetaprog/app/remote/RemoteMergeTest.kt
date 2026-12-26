package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.platform.process.ProcessResult
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteMergeTest {
    private fun plan(
        base: String?,
        local: String,
        remote: String,
    ): MergePlan =
        mergePlan(FileReview(RemoteChange("x", "here", "there", SyncDirection.CONFLICT), local, remote, base))

    @Test
    fun combinesAdjacentEditsPreservingLineEndingsAndFinalLine() {
        val merge = plan("a\r\nb\r\nc", "left\r\nb\r\nc", "a\r\nright\r\nc")
        assertEquals("left\r\nright\r\nc", merge.result(merge.blocks.map { it.automatic }))
        val edits = plan("a\nb\nc\n", "a\nc\n", "a\nb\nc\nd\n")
        assertEquals("a\nc\nd\n", edits.result(edits.blocks.map { it.automatic }))
        val same = plan("", "shared", "shared")
        assertEquals("shared", same.result(same.blocks.map { it.automatic }))
    }

    @Test
    fun competingInsertionsAndOverlappingDeletionsRequireChoices() {
        val merge = plan("a\nb\nc\nd", "one\na\nd", "two\na\nb\nC\nd")
        assertEquals(listOf(null, null), merge.blocks.map { it.automatic })
        assertEquals("one\na\nb\nC\nd", merge.result(listOf(MergeSide.LOCAL, MergeSide.REMOTE)))
        assertEquals("two\na\nd", merge.result(listOf(MergeSide.REMOTE, MergeSide.LOCAL)))
        assertEquals("a\nb\nc\nd", merge.result(listOf(MergeSide.BASE, MergeSide.BASE)))
    }

    @Test
    fun pickingOneSideThroughoutReconstructsTheExactSource() {
        val random = Random(42)

        fun version(): String =
            List(random.nextInt(10)) { listOf("a\n", "a\r\n", "b\n", "\n").random(random) }.joinToString("")

        repeat(300) {
            val base = version()
            val local = version()
            val remote = version()
            val merge = plan(base, local, remote)
            assertEquals(base, merge.result(merge.blocks.map { MergeSide.BASE }))
            assertEquals(local, merge.result(merge.blocks.map { MergeSide.LOCAL }))
            assertEquals(remote, merge.result(merge.blocks.map { MergeSide.REMOTE }))
        }
        val large = "x\n".repeat(50001)
        assertEquals(large, plan(large, "local", "remote").blocks.single().base)
    }

    @Test
    fun missingBaseRequiresManualChoiceAndValidationUsesBytes() {
        val model = MergeModel(plan(null, "local", "remote"))
        model.dispatch(MergeIntent.Pick(MergeSide.BASE))
        model.dispatch(MergeIntent.EditResult)
        assertNull(model.state.value.result)
        model.dispatch(MergeIntent.Pick(MergeSide.REMOTE))
        model.dispatch(MergeIntent.EditResult)
        assertEquals("remote", model.state.value.result)
        assertNull("".mergeProblem())
        assertNotNull("\u0000".mergeProblem())
        assertNotNull("\uD800".mergeProblem())
        assertNotNull("é".repeat(MAX_FILE_BYTES / 2 + 1).mergeProblem())
    }

    private class Fixture(
        root: File,
        val host: TestHost,
    ) {
        val remote = root.resolve("shop").apply { mkdir() }.resolve("Cart.kt")
        val target = SshEndpoint("fixture", remote.parent)
        val cache = root.resolve("cache")
        val copies = RemoteCopies(SshTransport(host), cache)
        val local = copies.directory(target).resolve(remote.name)

        suspend fun conflict(): RemotePlan {
            remote.writeText("base")
            copies.download(copies.compare(target)) { false }
            local.writeText("local")
            remote.writeText("remote")
            return copies.compare(target)
        }
    }

    private fun fixture(block: suspend Fixture.() -> Unit) {
        val host = TestHost(testConfig())
        val root = createTempDirectory("ssh-merge").toFile().canonicalFile
        try {
            runBlocking { Fixture(root, host).block() }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun reopensVerifiedBaseAndKeepsFiveLocalRecoveryEntries() =
        fixture {
            val plan = conflict()
            val change = plan.changes.single()
            val reopened = RemoteCopies(SshTransport(host), cache)
            assertEquals("base", reopened.review(plan, change).baseText)
            reopened.merge(plan, change, "merged") { false }
            assertEquals("merged", local.readText())
            assertEquals(local.readText(), remote.readText())
            assertTrue(reopened.compare(target).changes.isEmpty())
            val first = copies.recovery(target).single()
            assertEquals("local", first.backup.local)
            assertEquals("remote", first.backup.remote)
            assertFailsWith<IllegalStateException> { copies.restore(target, first, SyncSource.LOCAL) { true } }
            local.writeText("new")
            assertFailsWith<IllegalStateException> { copies.restore(target, first, SyncSource.LOCAL) { false } }
            assertEquals("new", local.readText())
            repeat(5) {
                val current = copies.recovery(target).first()
                copies.restore(target, current, SyncSource.LOCAL) { false }
                assertEquals(current.backup.local, local.readText())
                assertEquals("merged", remote.readText())
            }
            assertEquals(5, copies.recovery(target).size)
            assertTrue(copies.recovery(target).none { it.backup == first.backup })
            remote.writeText("another")
            val next = copies.compare(target)
            assertEquals("merged", copies.review(next, next.changes.single()).baseText)
        }

    @Test
    fun rejectsDriftAndDirtyEditorsWithoutReplacingEitherSide() =
        fixture {
            val plan = conflict()
            val change = plan.changes.single()
            assertFailsWith<IllegalArgumentException> { copies.merge(plan, change, "\u0000") { false } }
            assertFailsWith<IllegalStateException> { copies.merge(plan, change, "result") { true } }
            assertFailsWith<IllegalStateException> {
                copies.merge(plan.copy(localBytes = MAX_TOTAL_BYTES), change, "a longer result") { false }
            }
            local.writeText("new")
            assertFailsWith<IllegalStateException> { copies.merge(plan, change, "result") { false } }
            assertEquals("new", local.readText())
            local.writeText("local")
            remote.writeText("new remote")
            assertFailsWith<IllegalStateException> { copies.merge(plan, change, "result") { false } }
            assertTrue(copies.recovery(target).isEmpty())
            assertEquals("local", local.readText())
            assertEquals("new remote", remote.readText())
        }

    @Test
    fun failedUploadKeepsLocalResultOriginalsAndPreviousBase() =
        fixture {
            val plan = conflict()
            val change = plan.changes.single()
            val interrupted =
                object : ProcessExecutor by host {
                    override suspend fun executeRaw(config: ProcessConfig): Result<ProcessResult> {
                        if (config.standardInput?.contains("\"upload\":{") ==
                            true
                        ) {
                            return Result.failure(IOException("offline"))
                        }
                        return host.executeRaw(config)
                    }
                }
            val offline = RemoteCopies(SshTransport(interrupted), cache)
            var saved: File? = null
            assertFailsWith<IllegalStateException> { offline.merge(plan, change, "result", { saved = it }) { false } }
            assertEquals(local, saved)
            assertEquals("result", local.readText())
            assertEquals("remote", remote.readText())
            val retry = copies.compare(target)
            assertEquals("base", copies.review(retry, retry.changes.single()).baseText)
            val backup = offline.recovery(target).single()
            offline.restore(target, backup, SyncSource.LOCAL) { false }
            assertEquals("local", local.readText())
            val file = local.parentFile.parentFile.resolve("merge-bases.json")
            file.writeText("""{"Cart.kt":"unverified"}""")
            assertNull(copies.review(plan, change).baseText)
            file.writeText("{")
            assertNull(copies.review(plan, change).baseText)
        }
}
