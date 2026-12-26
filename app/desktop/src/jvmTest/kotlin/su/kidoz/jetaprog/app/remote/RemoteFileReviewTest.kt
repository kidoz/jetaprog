package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteFileReviewTest {
    private class Fixture(
        root: File,
        config: String?,
    ) {
        val remote = root.resolve("shop").apply { mkdir() }
        val host = SshEndpoint("fixture", remote.path)
        val copies = RemoteCopies(SshTransport(TestHost(config)), root.resolve("cache"))
        val local = copies.directory(host)

        suspend fun compare(): RemotePlan = copies.compare(host)

        suspend fun conflict(): RemotePlan {
            remote.resolve("code").writeText("base")
            copies.download(compare()) { false }
            remote.resolve("code").writeText("remote")
            local.resolve("code").writeText("local")
            return compare()
        }
    }

    private fun fixture(block: suspend Fixture.() -> Unit) {
        val config = testConfig()
        val root = createTempDirectory("ssh-review").toFile().canonicalFile
        try {
            runBlocking { Fixture(root, config).block() }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun downloadsOnlyCheckedFilesAndKeepsUnselectedBaselines() =
        fixture {
            remote.resolve("a").writeText("one")
            remote.resolve("b").writeText("two")
            val plan = compare()
            val first = plan.changes.first()
            val review = copies.review(plan, first)
            assertEquals(null, review.localText)
            assertEquals("one", review.remoteText)
            assertFalse(local.exists())
            assertFailsWith<IllegalArgumentException> { copies.download(plan, setOf("other")) { false } }
            remote.resolve("b").writeText("updated")
            val files = copies.download(plan, setOf("a")) { false }
            assertEquals(listOf(local.resolve("a")), files)
            assertFalse(local.resolve("b").exists())
            assertEquals(
                1,
                copies
                    .overview()
                    .single()
                    .summary
                    ?.incoming,
            )
            val remaining = compare()
            assertEquals("b", remaining.downloads.single().path)
            copies.download(remaining) { false }
            remote.resolve("a").writeText("changed")
            remote.resolve("b").writeText("changed")
            val next = compare()
            copies.download(next, emptySet()) { false }
            assertEquals("one", local.resolve("a").readText())
            copies.download(next, setOf("b")) { false }
            assertEquals("one", local.resolve("a").readText())
            assertEquals("changed", local.resolve("b").readText())
            assertEquals("a", compare().downloads.single().path)
        }

    @Test
    fun rejectsStaleRemoteBatchAndLinkedParentsBeforeAnyWrite() =
        fixture {
            remote.resolve("a").writeText("one")
            val folder = remote.resolve("nested").apply { mkdir() }
            val file = folder.resolve("b")
            file.writeText("initial")
            val plan = compare()
            file.writeText("changed")
            assertFailsWith<IllegalStateException> { copies.download(plan) { false } }
            assertFalse(local.resolve("a").exists())
            file.writeText("initial")
            val moved = remote.resolve("elsewhere")
            assertTrue(folder.renameTo(moved))
            Files.createSymbolicLink(folder.toPath(), moved.toPath())
            assertFailsWith<IllegalStateException> { copies.download(plan) { false } }
            assertFalse(local.resolve("a").exists())
        }

    @Test
    fun keepsReviewedLocalVersionAndProtectsNewRemoteEdits() =
        fixture {
            val plan = conflict()
            val change = plan.changes.single()
            assertEquals(SyncDirection.CONFLICT, change.direction)
            assertEquals(FileReview(change, "local", "remote", "base"), copies.review(plan, change))
            assertFailsWith<IllegalArgumentException> { copies.download(plan, setOf("code")) { false } }
            assertFailsWith<IllegalArgumentException> { copies.upload(plan, change) { false } }
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.LOCAL) { true } }
            remote.resolve("code").writeText("another edit")
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.LOCAL) { false } }
            assertEquals("another edit", remote.resolve("code").readText())
            val fresh = compare()
            assertTrue(copies.resolve(fresh, fresh.changes.single(), SyncSource.LOCAL) { false }.isEmpty())
            assertEquals("local", remote.resolve("code").readText())
            assertTrue(compare().changes.isEmpty())
        }

    @Test
    fun keepsReviewedRemoteVersionAndRejectsDirtyStaleOrReplacedLocalFiles() =
        fixture {
            val plan = conflict()
            val change = plan.changes.single()
            val file = local.resolve("code")
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.REMOTE) { true } }
            file.writeText("new local")
            assertFailsWith<IllegalStateException> { copies.review(plan, change) }
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.REMOTE) { false } }
            assertEquals("new local", file.readText())
            file.writeText("local")
            remote.resolve("code").writeText("new remote")
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.REMOTE) { false } }
            assertEquals("local", file.readText())
            val latest = compare()
            val updated = copies.resolve(latest, latest.changes.single(), SyncSource.REMOTE) { false }
            assertEquals(listOf(file), updated)
            assertEquals("new remote", file.readText())
            assertTrue(compare().changes.isEmpty())
        }

    @Test
    fun blocksUnsupportedDestinationsAndOutdatedCommonVersions() =
        fixture {
            val plan = conflict()
            val change = plan.changes.single()
            val localFile = local.resolve("code")
            localFile.writeBytes(byteArrayOf(0, 1))
            val unsupported = compare()
            val item = unsupported.changes.single()
            assertFalse(item.reviewable)
            assertFailsWith<IllegalArgumentException> {
                copies.resolve(unsupported, item, SyncSource.REMOTE) { false }
            }
            assertEquals(2L, localFile.length())
            localFile.writeText("intermediate")
            remote.resolve("code").writeText("intermediate")
            assertTrue(compare().changes.isEmpty())
            localFile.writeText("local")
            remote.resolve("code").writeText("remote")
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.LOCAL) { false } }
            assertFailsWith<IllegalStateException> { copies.resolve(plan, change, SyncSource.REMOTE) { false } }
            assertEquals("remote", remote.resolve("code").readText())
            assertEquals("local", localFile.readText())
        }

    @Test
    fun canRestoreEitherMissingSideButNeverPropagatesDeletionOrOverwritesExcludedFiles() =
        fixture {
            val source = remote.resolve("code").apply { writeText("original") }
            val file = copies.download(compare()) { false }.single()
            assertTrue(file.delete())
            val missing = compare()
            val change = missing.changes.single()
            assertEquals(SyncDirection.MISSING, change.direction)
            assertFailsWith<IllegalArgumentException> { copies.resolve(missing, change, SyncSource.LOCAL) { false } }
            copies.resolve(missing, change, SyncSource.REMOTE) { false }
            assertEquals("original", file.readText())
            assertTrue(source.delete())
            val gone = compare()
            val restore = gone.changes.single()
            source.writeBytes(byteArrayOf(0, 1))
            assertFailsWith<IllegalStateException> { copies.resolve(gone, restore, SyncSource.LOCAL) { false } }
            assertEquals(2L, source.length())
            assertTrue(source.delete())
            copies.resolve(gone, restore, SyncSource.LOCAL) { false }
            assertEquals("original", source.readText())
            assertTrue(compare().changes.isEmpty())
        }
}
