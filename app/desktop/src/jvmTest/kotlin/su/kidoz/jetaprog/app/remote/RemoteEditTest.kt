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

class RemoteEditTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.edit(text: String) {
        step(ExplorerIntent.Open)
        step(ExplorerIntent.Preview("file"))
        step(RemoteEditIntent.Start)
        step(RemoteEditIntent.Type(text))
    }

    @Test
    fun onlyExplicitReviewedSaveTouchesRemoteAndSyncBaseStaysUnchanged() =
        withExplorer { scope ->
            host.allowUpload = true
            val base = "line\r\n".repeat(12000) + "tail"
            val text = base + "!"
            val file =
                remote.resolve("file").apply {
                    writeText(base)
                    setExecutable(true, true)
                }
            val saved = copies.download(copies.selection(target, remote.path, listOf("file"))) { false }.single()
            saved.writeText("local changes")
            dirty.add("file")
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("file", true))
            model.step(ExplorerIntent.Preview("file"))
            assertEquals(base, model.step(RemoteEditIntent.Start).edit?.text)
            model.step(RemoteEditIntent.Type(text))
            model.step(RemoteEditIntent.Save)
            model.step(ExplorerIntent.Root)
            assertEquals(
                base,
                model
                    .step(RemoteEditIntent.Review)
                    .edit
                    ?.latest
                    ?.text,
            )
            assertEquals(0, host.uploads)
            assertEquals(base, file.readText())
            val result = model.step(RemoteEditIntent.Save)
            assertNull(result.error)
            assertEquals(text, result.preview?.text)
            assertEquals(text.length, result.selected["file"])
            assertEquals(text.digest(), result.previews["file"])
            assertEquals(text, file.readText())
            assertTrue(file.canExecute())
            assertEquals("local changes", saved.readText())
            assertTrue(reloaded.isEmpty())
            assertEquals(1, host.uploads)
            assertTrue(host.reads().all { it == "file" })
            val plan = copies.selection(target, remote.path, listOf("file"))
            assertEquals(SyncDirection.CONFLICT, plan.changes.single().direction)
            assertEquals(base.digest(), plan.changes.single().base)
            assertNull(copies.overview().single().summary)
        }

    @Test
    fun concurrentChangesNeedFreshReviewEvenAfterAcknowledgement() =
        withExplorer { scope ->
            host.allowUpload = true
            val file = remote.resolve("file").apply { writeText("one") }
            val model = model(scope)
            model.edit("my draft")
            file.writeText("two")
            assertEquals(
                "two",
                model
                    .step(RemoteEditIntent.Review)
                    .edit
                    ?.latest
                    ?.text,
            )
            model.step(RemoteEditIntent.Save)
            assertEquals(0, host.uploads)
            assertEquals("my draft", model.step(RemoteEditIntent.AcceptLatest).edit?.text)
            model.step(RemoteEditIntent.Review)
            file.writeText("three")
            val stale = model.step(RemoteEditIntent.Save)
            assertNotNull(stale.error)
            assertNull(stale.edit?.latest)
            assertEquals("my draft", stale.edit?.text)
            assertEquals("three", file.readText())
            model.step(RemoteEditIntent.Save)
            assertEquals(1, host.uploads)
            assertEquals(
                "three",
                model
                    .step(RemoteEditIntent.Review)
                    .edit
                    ?.latest
                    ?.text,
            )
            model.step(RemoteEditIntent.AcceptLatest)
            model.step(RemoteEditIntent.Type("three + my draft"))
            model.step(RemoteEditIntent.Review)
            assertNull(model.step(RemoteEditIntent.Save).error)
            assertEquals("three + my draft", file.readText())
            assertFalse(local.exists())
        }

    @Test
    fun lostReplyPreservesBothVersionsAcrossRestartWithoutReplayingWrites() =
        withExplorer { scope ->
            host.allowUpload = true
            host.loseReply = true
            val file = remote.resolve("file").apply { writeText("before") }
            val first = model(scope)
            first.edit("after")
            first.step(RemoteEditIntent.Review)
            val uncertain = first.step(RemoteEditIntent.Save)
            assertTrue(uncertain.error.orEmpty().contains("Save unconfirmed"))
            assertEquals("after", uncertain.edit?.text)
            assertEquals("after", file.readText())
            assertNull(first.step(RemoteEditIntent.Review).edit)
            assertEquals(1, host.uploads)
            host.loseReply = false
            val restarted = RemoteCopies(SshTransport(host), storage)
            val entry = restarted.editHistory(target, remote.path, "file").single()
            assertEquals("before", entry.original)
            assertEquals("after", entry.text)
            assertTrue(entry.saving)
            val next = model(scope)
            next.step(ExplorerIntent.Open)
            next.step(ExplorerIntent.Preview("file"))
            val reads = host.requests.size
            next.step(RemoteEditIntent.History)
            next.step(RemoteEditIntent.Restore(entry, true))
            assertEquals(reads, host.requests.size)
            assertEquals("after", file.readText())
            next.step(RemoteEditIntent.Review)
            next.step(RemoteEditIntent.Save)
            assertEquals("before", file.readText())
            assertEquals(2, host.uploads)
        }

    @Test
    fun keepDraftAndDiscardAreLocalAndHistoryIsBounded() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("base") }
            val model = model(scope)
            model.edit("first")
            assertTrue(model.step(ExplorerIntent.Back).edit!!.discarding)
            model.step(RemoteEditIntent.Keep)
            assertFalse(storage.exists())
            model.step(ExplorerIntent.Back)
            val reads = host.requests.size
            model.step(RemoteEditIntent.Keep)
            assertTrue(target in model.state.value.saved)
            val entry = model.step(RemoteEditIntent.History).history!!.single()
            assertFalse(entry.saving)
            assertEquals("first", model.step(RemoteEditIntent.Restore(entry, false)).edit?.text)
            model.step(ExplorerIntent.Back)
            assertNull(model.step(RemoteEditIntent.Discard).edit)
            repeat(6) {
                model.step(RemoteEditIntent.Start)
                model.step(RemoteEditIntent.Type("draft $it"))
                model.step(RemoteEditIntent.Keep)
            }
            val drafts = checkNotNull(model.step(RemoteEditIntent.History).history)
            assertEquals((5 downTo 1).map { "draft $it" }, drafts.map { it.text })
            assertTrue(copies.editHistory(target, remote.path, "other").isEmpty())
            assertEquals(reads, host.requests.size)
            assertEquals("base", file.readText())
            assertFalse(local.exists())
        }

    @Test
    fun invalidContentOrBackupFailureNeverReachesHost() =
        withExplorer { scope ->
            val file = remote.resolve("file").apply { writeText("base") }
            val model = model(scope)
            model.edit("initial")
            val count = host.requests.size
            for (bad in listOf("a\u0000", "\uD800", "é".repeat(MAX_FILE_BYTES / 2 + 1))) {
                model.step(RemoteEditIntent.Type(bad))
                model.step(RemoteEditIntent.Review)
                model.step(RemoteEditIntent.Save)
                assertFalse(storage.exists())
            }
            assertEquals(count, host.requests.size)
            model.step(RemoteEditIntent.Type(""))
            model.step(RemoteEditIntent.Review)
            val outside = root.resolve("outside").apply { writeText("untouched") }
            val home = local.parentFile.apply { mkdirs() }
            Files.createSymbolicLink(home.resolve("remote-edits.json").toPath(), outside.toPath())
            val result = model.step(RemoteEditIntent.Save)
            assertTrue(result.error.orEmpty().contains("Local backup failed"))
            assertEquals("", result.edit?.text)
            assertEquals("untouched", outside.readText())
            assertEquals("base", file.readText())
            assertEquals(0, host.uploads)
        }

    @Test
    fun cannotReplaceRemovedOrRedirectedFolder() =
        withExplorer {
            host.allowUpload = true
            val parent = remote.resolve("src").apply { mkdir() }
            parent.resolve("file").writeText("base")
            val original = copies.preview(target, remote.path, "src/file")
            val outside = root.resolve("elsewhere")
            assertTrue(parent.renameTo(outside))
            assertFailsWith<IllegalStateException> { copies.saveRemote(target, remote.path, original, "other") }
            assertFalse(parent.exists())
            Files.createSymbolicLink(parent.toPath(), outside.toPath())
            assertFailsWith<IllegalStateException> { copies.saveRemote(target, remote.path, original, "other") }
            assertEquals("base", outside.resolve("file").readText())
        }
}
