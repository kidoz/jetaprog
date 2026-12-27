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

class RemoteReplaceTest {
    private val query = SearchQuery("", "old", true, true, false, true, "")

    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun RemoteModel.start(request: SearchQuery = query): ExplorerState {
        step(ExplorerIntent.Open)
        step(SearchIntent.Open)
        step(SearchIntent.Configure(request))
        step(SearchIntent.Run)
        return step(ReplaceIntent.Open)
    }

    private suspend fun RemoteModel.review(text: String = "new"): ExplorerState {
        step(ReplaceIntent.Type(text))
        return step(ReplaceIntent.Preview)
    }

    private suspend fun RemoteModel.applyChanges(): ExplorerState {
        assertTrue(checkNotNull(step(ReplaceIntent.Confirm).replacing).confirming)
        return step(ReplaceIntent.Apply)
    }

    @Test
    fun onlySelectedRangesChangeAndTheLocalCopyIsUntouched() =
        withExplorer { scope ->
            val file = remote.resolve("a.txt").apply { writeText("😀 OLD older\r\nold!\r\n") }
            val other = remote.resolve("b.txt").apply { writeText("old") }
            local.mkdirs()
            val working = local.resolve(file.name).apply { writeText("local changes") }
            dirty.add(file.name)
            val model = model(scope)
            model.start()
            model.step(ReplaceIntent.All(false))
            assertTrue(checkNotNull(model.review().replacing).changes.isEmpty())
            model.step(ReplaceIntent.Pick(file.name, true))
            model.step(ReplaceIntent.Pick("unknown", true))
            val replacement = "$1\\old"
            val expected = "😀 $replacement older\r\n$replacement!\r\n"
            val change = checkNotNull(model.review(replacement).replacing).changes.single()
            assertEquals(2, change.count)
            assertEquals(expected, change.text)
            assertEquals(listOf(file.name), host.reads())
            model.step(ReplaceIntent.Apply)
            assertEquals(0, host.uploads)
            host.allowUpload = true
            val result = model.applyChanges()
            assertEquals(1, result.replacing?.result?.verified)
            assertEquals(setOf(file.name), result.search?.outdated)
            val entry = checkNotNull(result.page).entries.single { it.name == file.name }
            assertEquals(expected.encodeToByteArray().size, entry.bytes)
            assertFalse(change.original.version == entry.version)
            assertEquals(expected, file.readText())
            assertEquals("old", other.readText())
            assertEquals("local changes", working.readText())
            assertTrue(reloaded.isEmpty())
            model.step(ExplorerIntent.Back)
            assertNull(model.step(ReplaceIntent.Open).replacing)
            assertEquals(1, host.uploads)
        }

    @Test
    fun filenamesAndPartialResultsCannotStartReplace() =
        withExplorer { scope ->
            remote.resolve("old.txt").writeText("old ".repeat(201))
            assertNull(model(scope).start(query.copy(contents = false)).replacing)
            val partial = model(scope).start()
            assertTrue(checkNotNull(partial.search?.results).limited)
            assertNull(partial.replacing)
            assertTrue(host.reads().isEmpty())
            assertFalse(storage.exists())
        }

    @Test
    fun changedBetweenSearchAndPreviewBlocksTheReview() =
        withExplorer { scope ->
            val file = remote.resolve("a.txt").apply { writeText("old") }
            val model = model(scope)
            model.start()
            file.writeText("old updated")
            assertTrue(assertNotNull(model.review().error).contains("changed"))
            assertFalse(checkNotNull(model.step(ReplaceIntent.Confirm).replacing).confirming)
            assertEquals(0, host.uploads)
            assertFalse(storage.exists())
        }

    @Test
    fun changedAfterPreviewAbortsBeforeFirstWrite() =
        withExplorer { scope ->
            val first = remote.resolve("a.txt").apply { writeText("old") }
            val second = remote.resolve("b.txt").apply { writeText("old") }
            val model = model(scope)
            model.start()
            model.review()
            second.writeText("concurrent")
            val result = model.applyChanges()
            assertTrue(assertNotNull(result.error).contains("b.txt changed"))
            assertNull(result.replacing)
            assertEquals(0, host.uploads)
            assertEquals("old", first.readText())
            assertFalse(storage.exists())
        }

    @Test
    fun failedBackupPreventsEveryUpload() =
        withExplorer { scope ->
            val file = remote.resolve("a.txt").apply { writeText("old") }
            val model = model(scope)
            model.start()
            model.review()
            val home = storage.resolve(target.id).apply { mkdirs() }
            Files.createSymbolicLink(home.resolve("remote-replacements.json").toPath(), file.toPath())
            assertTrue(assertNotNull(model.applyChanges().error).contains("backup failed"))
            assertEquals(0, host.uploads)
            assertEquals("old", file.readText())
        }

    @Test
    fun lostAcknowledgementStopsAndNeverReplaysTheBatch() =
        withExplorer { scope ->
            val first = remote.resolve("a.txt").apply { writeText("old") }
            val last = remote.resolve("b.txt").apply { writeText("old") }
            val model = model(scope)
            model.start()
            model.review()
            host.allowUpload = true
            host.loseReply = true
            assertEquals(
                0,
                model
                    .applyChanges()
                    .replacing
                    ?.result
                    ?.verified,
            )
            model.step(ReplaceIntent.Apply)
            assertEquals(1, host.uploads)
            assertEquals("new", first.readText())
            assertEquals("old", last.readText())
            assertEquals("old", copies.editHistory(target, remote.path, first.name).single().original)
        }

    @Test
    fun sameTextWithNewIdentityDuringUploadStopsAtConflict() =
        withExplorer { scope ->
            val files = List(3) { remote.resolve("$it.txt").apply { writeText("old") } }
            val model = model(scope)
            model.start()
            model.review()
            host.allowUpload = true
            host.beforeUpload = {
                if (it == 2) {
                    val previous = remote.resolve("previous")
                    check(files[1].renameTo(previous))
                    files[1].writeText("old")
                }
            }
            assertEquals(
                1,
                model
                    .applyChanges()
                    .replacing
                    ?.result
                    ?.verified,
            )
            assertEquals(2, host.uploads)
            assertEquals(listOf("new", "old", "old"), files.map { it.readText() })
        }

    @Test
    fun cancellingDuringUploadKeepsBackupAndRequiresAnotherSearch() =
        withExplorer { scope ->
            val file = remote.resolve("a.txt").apply { writeText("old") }
            val model = model(scope)
            model.start()
            model.review()
            host.allowUpload = true
            host.beforeUpload = {
                host.waiting.complete(Unit)
                host.release.await()
            }
            model.step(ReplaceIntent.Confirm)
            model.dispatch(ReplaceIntent.Apply)
            host.waiting.await()
            val cancelled = model.step(ExplorerIntent.Cancel)
            assertNull(cancelled.replacing)
            assertTrue(assertNotNull(cancelled.error).contains("interrupted"))
            assertNull(model.step(ReplaceIntent.Open).replacing)
            assertEquals("old", file.readText())
            assertEquals("new", copies.editHistory(target, remote.path, file.name).single().text)
        }

    @Test
    fun deletionBacksUpEveryOriginalBeyondFiveAndCanRestoreAfterRestart() =
        withExplorer { scope ->
            val files = List(6) { remote.resolve("$it.txt").apply { writeText("old $it") } }
            val model = model(scope)
            model.start()
            model.review("")
            host.allowUpload = true
            assertEquals(
                6,
                model
                    .applyChanges()
                    .replacing
                    ?.result
                    ?.verified,
            )
            val restart = RemoteCopies(SshTransport(host), storage)
            files.forEachIndexed { index, file ->
                assertEquals(" $index", file.readText())
                val entry = restart.editHistory(target, remote.path, file.name).single()
                assertTrue(entry.replacement)
                assertEquals("old $index", entry.original)
                assertEquals(" $index", entry.text)
            }
            val next = model(scope)
            next.step(ExplorerIntent.Open)
            next.step(ExplorerIntent.Preview(files.first().name))
            val entry = checkNotNull(next.step(RemoteEditIntent.History).history).single()
            next.step(RemoteEditIntent.Restore(entry, true))
            next.step(RemoteEditIntent.Review)
            assertEquals(" 0", files.first().readText())
            next.step(RemoteEditIntent.Save)
            assertEquals("old 0", files.first().readText())
            assertEquals(2, restart.editHistory(target, remote.path, files.first().name).size)
            assertFalse(local.exists())
        }

    @Test
    fun rejectsInvalidTextOverlapsAndOversizedOutputAndSkipsUnchangedFiles() {
        val file = RemoteText("a.txt", "old", version = "1")
        val hit = SearchHit(file.path, "1", 1, 1, 0, "", "old", "")
        for (invalid in listOf("x".repeat(1025), "\u0000", "\n", "\uD800")) {
            assertNotNull(invalid.replacementProblem())
        }
        assertNull(file.replaced(listOf(hit), "old"))
        assertFailsWith<IllegalStateException> { file.replaced(listOf(hit, hit), "new") }
        val full = file.copy(text = file.text.padEnd(MAX_FILE_BYTES))
        assertFailsWith<IllegalStateException> { full.replaced(listOf(hit), "longer") }
    }
}
