package su.kidoz.jetaprog.app.remote

import kotlinx.coroutines.flow.first
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteManagementTest {
    private suspend fun RemoteModel.step(intent: ExplorerIntent): ExplorerState {
        dispatch(intent)
        return checkNotNull(state.first { it.explorer?.busy == null }.explorer)
    }

    private suspend fun ExplorerFixture.change(
        kind: FileOperation,
        entry: FolderEntry? = null,
        value: String = "",
        folder: String = "",
    ): List<FolderEntry> {
        host.allowChanges = true
        val change = FolderChange(kind, entry, value)
        val reply = copies.manage(target, remote.path, folder, change)
        assertTrue(reply.changed)
        return checkNotNull(reply.page).entries
    }

    private suspend fun ExplorerFixture.trash(
        folder: String = "",
        offset: Int = 0,
    ): List<FolderEntry> {
        val query = FolderQuery(folder, offset, FOLDER_PAGE_SIZE, trash = true)
        return checkNotNull(copies.browse(target, query, remote.path).page).entries
    }

    @Test
    fun createsRenamesAndMovesWithoutReadingOrOverwriting() =
        withExplorer {
            val name = "dev's notes"
            val folder = change(FileOperation.FOLDER, value = name).single()
            val file = change(FileOperation.FILE, value = "empty").last()
            assertEquals("", remote.resolve("empty").readText())
            assertFailsWith<IllegalStateException> { change(FileOperation.FILE, value = "empty") }
            assertFailsWith<IllegalStateException> { change(FileOperation.RENAME, file, name) }
            val renamed = change(FileOperation.RENAME, file, "read me.txt").last()
            change(FileOperation.MOVE, renamed, name)
            val nested = remote.resolve(name).resolve("read me.txt")
            assertTrue(nested.isFile)
            nested.writeText("one")
            nested.setExecutable(true, true)
            val current = checkNotNull(folder(name).page).entries.single()
            assertTrue(current.version.isNotEmpty())
            change(FileOperation.MOVE, current, folder = name)
            assertFalse(nested.exists())
            assertTrue(remote.resolve("read me.txt").canExecute())
            assertEquals("one", remote.resolve("read me.txt").readText())
            assertFailsWith<IllegalArgumentException> { change(FileOperation.MOVE, folder, "$name/sub") }
            assertTrue(host.reads().isEmpty())
            assertFalse(local.exists())
        }

    @Test
    fun restoresWholeFoldersAfterRestartWithoutMergingOrOverwriting() =
        withExplorer {
            val nested = remote.resolve("src").apply { mkdir() }
            nested.resolve(".hidden").writeText("preserve")
            nested.resolve("main.kt").writeText("draft")
            val file = nested.resolve("link")
            Files.createSymbolicLink(file.toPath(), root.toPath())
            val src = checkNotNull(folder().page).entries.single()
            val renamed = change(FileOperation.RENAME, src, "code").single()
            change(FileOperation.FOLDER, value = "app")
            change(FileOperation.MOVE, renamed, "app")
            val code = checkNotNull(folder("app").page).entries.single()
            assertTrue(change(FileOperation.DELETE, code, folder = "app").isEmpty())
            assertTrue(trash().isEmpty())
            val restarted = RemoteCopies(SshTransport(host), storage)
            val query = FolderQuery("app", 0, FOLDER_PAGE_SIZE, trash = true)
            val entry = checkNotNull(restarted.browse(target, query, remote.path).page).entries.single()
            change(FileOperation.FOLDER, value = "code", folder = "app")
            assertFailsWith<IllegalStateException> { change(FileOperation.RESTORE, entry, "code", "app") }
            assertEquals(entry, trash("app").single())
            change(FileOperation.RESTORE, entry, "original", "app")
            val restored = remote.resolve("app/original")
            assertEquals("preserve", restored.resolve(".hidden").readText())
            assertEquals("draft", restored.resolve("main.kt").readText())
            assertTrue(Files.isSymbolicLink(restored.resolve("link").toPath()))
            assertTrue(checkNotNull(remote.resolve("app/code").list()).isEmpty())
            assertTrue(trash("app").isEmpty())
            assertFalse(local.exists())
        }

    @Test
    fun sameNameTrashEntriesKeepDistinctVersionsAndRejectStaleRestore() =
        withExplorer {
            val path = remote.resolve("file")
            val entries = mutableListOf<FolderEntry>()
            for (value in listOf("old", "new")) {
                path.writeText(value)
                val entry = checkNotNull(folder().page).entries.single()
                change(FileOperation.DELETE, entry)
                entries.add(trash().single { it !in entries })
            }
            assertEquals(2, trash().size)
            change(FileOperation.RESTORE, entries.first(), "file")
            assertEquals("old", path.readText())
            assertFailsWith<IllegalStateException> { change(FileOperation.RESTORE, entries.first(), "another") }
            assertFailsWith<IllegalStateException> { change(FileOperation.RESTORE, entries.last(), "file") }
            change(FileOperation.RESTORE, entries.last(), "second")
            assertEquals("new", remote.resolve("second").readText())
            assertEquals("old", path.readText())
        }

    @Test
    fun rejectsInvalidPathsRedirectedFoldersAndChangedSources() =
        withExplorer {
            val file = remote.resolve("source").apply { writeText("one") }
            val entry = checkNotNull(folder().page).entries.single()
            val count = host.requests.size
            for (bad in listOf("/absolute", "..", "a/b", "build", ".hidden", "NUL", "a.key", "a\\b", "trailing.")) {
                assertFailsWith<IllegalArgumentException> { change(FileOperation.FILE, value = bad) }
                assertFailsWith<IllegalArgumentException> { change(FileOperation.RENAME, entry, bad) }
            }
            assertFailsWith<IllegalArgumentException> { change(FileOperation.MOVE, entry, "../outside") }
            assertFailsWith<IllegalArgumentException> { change(FileOperation.RESTORE, entry.copy(slot = ".."), "x") }
            assertEquals(count, host.requests.size)
            val outside = root.resolve("outside").apply { mkdir() }
            Files.createSymbolicLink(remote.resolve("redirect").toPath(), outside.toPath())
            assertFailsWith<IllegalStateException> { change(FileOperation.MOVE, entry, "redirect") }
            assertFailsWith<IllegalStateException> { change(FileOperation.FILE, value = "new", folder = "redirect") }
            file.writeText("different version")
            assertFailsWith<IllegalStateException> { change(FileOperation.DELETE, entry) }
            assertFailsWith<IllegalStateException> { change(FileOperation.RENAME, entry, "renamed") }
            assertEquals("different version", file.readText())
            val other = remote.resolve("nested").apply { mkdir() }
            Files.createSymbolicLink(other.resolve(".jetaprog-trash").toPath(), outside.toPath())
            assertFailsWith<IllegalStateException> { trash("nested") }
            assertTrue(checkNotNull(outside.list()).isEmpty())
        }

    @Test
    fun requiresConfirmationAndDropsOnlyAffectedSelectionsWithoutTouchingLocalEdits() =
        withExplorer { scope ->
            host.allowChanges = true
            val sub = remote.resolve("src").apply { mkdir() }
            val file = sub.resolve("file").apply { writeText("one") }
            remote.resolve("other").writeText("two")
            copies.download(copies.selection(target, remote.path, listOf("src/file"))) { false }
            val localFile = local.resolve("src/file").apply { writeText("local edit") }
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ExplorerIntent.Pick("other", true))
            model.step(ExplorerIntent.Enter("src"))
            model.step(ExplorerIntent.Pick("src/file", true))
            model.step(ExplorerIntent.Preview("file"))
            model.step(ExplorerIntent.Back)
            model.step(ExplorerIntent.Up)
            val count = host.requests.size
            model.step(ManagementIntent.Select("src"))
            model.step(ManagementIntent.Apply)
            model.step(ManagementIntent.Choose(FileOperation.DELETE))
            model.step(ExplorerIntent.Back)
            assertEquals(count, host.requests.size)
            assertTrue(file.exists())
            model.step(ManagementIntent.Choose(FileOperation.DELETE))
            val result = model.step(ManagementIntent.Apply)
            assertNull(result.error)
            assertEquals(setOf("other"), result.selected.keys)
            assertTrue(result.previews.isEmpty())
            assertFalse(file.exists())
            assertEquals("local edit", localFile.readText())
            assertTrue(reloaded.isEmpty())
        }

    @Test
    fun trashPagesAreOrderedAndSkipInvalidEntries() =
        withExplorer {
            val bin = remote.resolve(".jetaprog-trash").apply { mkdir() }
            val permissions =
                java.nio.file.attribute.PosixFilePermissions
                    .fromString("rwx------")
            Files.setPosixFilePermissions(bin.toPath(), permissions)
            repeat(FOLDER_PAGE_SIZE + 1) {
                val slot = bin.resolve("${1700000000000L + it}-" + "0".repeat(32))
                slot.mkdir()
                Files.setPosixFilePermissions(slot.toPath(), permissions)
                slot.resolve("same.txt").writeText("$it")
            }
            bin.resolve("other").writeText("untouched")
            val page = trash()
            assertEquals(FOLDER_PAGE_SIZE, page.size)
            val last = trash(offset = FOLDER_PAGE_SIZE).single()
            assertTrue(last.slot < page.last().slot)
            change(FileOperation.RESTORE, last, "oldest.txt")
            assertEquals("0", remote.resolve("oldest.txt").readText())
            assertEquals("untouched", bin.resolve("other").readText())
            assertTrue(host.reads().isEmpty())
        }

    @Test
    fun unconfirmedDeleteCanBeRecoveredWithoutAutomaticRetry() =
        withExplorer { scope ->
            host.allowChanges = true
            val file = remote.resolve("file").apply { writeText("draft") }
            val model = model(scope)
            model.step(ExplorerIntent.Open)
            model.step(ManagementIntent.Select("file"))
            model.step(ManagementIntent.Choose(FileOperation.DELETE))
            host.loseReply = true
            val count = host.requests.size
            val result = model.step(ManagementIntent.Apply)
            assertTrue(result.error.orEmpty().contains("Change unconfirmed"))
            assertNull(result.management)
            assertEquals(count + 1, host.requests.size)
            assertFalse(file.exists())
            host.loseReply = false
            model.step(ExplorerIntent.Refresh)
            val deleted = model.step(ManagementIntent.Trash()).management?.trash
            model.step(ManagementIntent.Recover(checkNotNull(deleted).entries.single().slot))
            assertNull(model.step(ManagementIntent.Apply).error)
            assertEquals("draft", file.readText())
        }
}
