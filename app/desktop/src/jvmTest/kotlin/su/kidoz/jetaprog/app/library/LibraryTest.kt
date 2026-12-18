package su.kidoz.jetaprog.app.library

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryTest {
    private fun withLibrary(block: suspend (File, LibraryStore, LibraryStore, LibraryViewModel) -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("library-test").toFile()

            fun store(key: String) =
                LibraryStore(
                    root.resolve(key).apply {
                        mkdir()
                    },
                    root.resolve("private/$key"),
                    root.resolve("all"),
                )
            val first = store("a")
            val second = store("b")
            val vm = LibraryViewModel(first)
            try {
                vm.perform(LibraryIntent.Refresh)
                block(root, first, second, vm)
            } finally {
                vm.dispose()
                root.deleteRecursively()
            }
        }

    @Test
    fun autosavesBeyondFiveNotesAndRestoresWithoutCheckoutFiles() =
        withLibrary { root, first, second, vm ->
            repeat(6) { index ->
                val item = assertNotNull(vm.perform(LibraryIntent.Create(LibraryKind.NOTE)).active)
                vm.perform(
                    LibraryIntent.Edit(item.id) { it.copy(body = "  \nRelease $index\nSteps", pinned = index == 0) },
                )
            }
            val saved = withTimeout(5000) { vm.state.first { !it.dirty && it.items.size == 6 } }
            assertEquals("Release 0", saved.results().first().name)
            assertEquals(saved.items.toSet(), first.load().toSet())
            assertTrue(second.load().isEmpty())
            assertTrue(
                root
                    .resolve("a")
                    .listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
            val result = vm.perform(LibraryIntent.Search("release 4")).results().single()
            vm.perform(LibraryIntent.Pick(result.id))
            assertTrue(vm.perform(LibraryIntent.Delete(result.id)).results().isEmpty())
            assertEquals(result, vm.perform(LibraryIntent.UndoDelete).results().single())
            assertEquals(6, first.load().size)
        }

    @Test
    fun movingLinkedNoteClearsSourceAndRefreshesOtherWindow() =
        withLibrary { _, _, second, vm ->
            val other = LibraryViewModel(second)
            try {
                vm.perform(LibraryIntent.FromSelection(Capture("private draft", "kotlin", "Main.kt", 9)))
                val original = assertNotNull(vm.perform(LibraryIntent.Create(LibraryKind.NOTE)).active)
                assertEquals("Main.kt", original.source)
                assertEquals(9, original.line)
                val shared = assertNotNull(vm.perform(LibraryIntent.Move(original.id)).active)
                assertNull(shared.source)
                assertEquals(LibraryScope.GLOBAL, shared.scope)
                withTimeout(5000) { other.state.first { shared in it.items } }
                other.perform(LibraryIntent.Pick(shared.id))
                vm.perform(LibraryIntent.Move(shared.id))
                withTimeout(5000) { other.state.first { it.items.isEmpty() && it.active == null } }
                assertTrue(second.load().isEmpty())
            } finally {
                other.dispose()
            }
        }

    @Test
    fun selectionAndExportAreLiteralAndCannotOverwriteOrEscape() =
        withLibrary { root, first, second, vm ->
            val body = "println(\"\$1\")\n\${1:name}\n" + "x".repeat(3000)
            vm.perform(LibraryIntent.FromSelection(Capture(body, "kotlin", "File.kt", 2)))
            val created = vm.perform(LibraryIntent.Create(LibraryKind.SNIPPET, LibraryScope.GLOBAL))
            val item = assertNotNull(created.active)
            vm.perform(LibraryIntent.Save)
            assertEquals(body, second.load().single().body)
            assertEquals("kotlin", item.language)
            assertNull(item.source)
            assertTrue(vm.perform(LibraryIntent.Filter(LibraryKind.SNIPPET, "java")).results().isEmpty())
            assertEquals(item, vm.perform(LibraryIntent.Filter(LibraryKind.SNIPPET, "kotlin")).results().single())
            vm.perform(LibraryIntent.Pick(item.id))
            vm.perform(LibraryIntent.Export(item.id, "copy.kt"))
            assertFails { first.export("copy.kt", "overwrite") }
            assertFails { first.export("../escaped.kt", body) }
            assertFalse(root.resolve("escaped.kt").exists())
            assertEquals(body, root.resolve("a/copy.kt").readText())
            assertEquals(item, first.load().single())
        }

    @Test
    fun concurrentEditKeepsBothVersionsAndRecoversLocally() =
        withLibrary { _, first, second, vm ->
            val item = assertNotNull(vm.perform(LibraryIntent.Create(LibraryKind.SCRATCH, LibraryScope.GLOBAL)).active)
            vm.perform(LibraryIntent.Save)
            vm.perform(LibraryIntent.Edit(item.id) { it.copy(body = "local") })
            assertTrue(second.change(item, item.copy(body = "other window")))
            val state = vm.perform(LibraryIntent.Save)
            assertEquals("local", state.active?.body)
            assertEquals(LibraryScope.PROJECT, state.active?.scope)
            assertEquals("other window", second.load().single().body)
            assertEquals(setOf("local", "other window"), first.load().map { it.body }.toSet())
        }

    @Test
    fun damagedFileDoesNotHideHealthyItems() =
        withLibrary { root, _, _, vm ->
            val saved = vm.perform(LibraryIntent.Create(LibraryKind.NOTE)).active
            vm.perform(LibraryIntent.Save)
            val broken = root.resolve("private/a/broken.json")
            broken.writeText("{")
            val state = vm.perform(LibraryIntent.Refresh)
            assertNotNull(state.error)
            assertEquals(saved, state.items.single())
            assertEquals("{", broken.readText())
        }

    @Test
    fun failedSaveAndMovePreserveDraftAndOriginal() =
        withLibrary { root, first, _, vm ->
            val dir = root.resolve("private/a")
            dir.parentFile.mkdirs()
            dir.writeText("blocked")
            val draft = assertNotNull(vm.perform(LibraryIntent.Create(LibraryKind.NOTE)).active)
            val failed = vm.perform(LibraryIntent.Save)
            assertTrue(failed.dirty)
            assertNotNull(failed.error)
            dir.delete()
            assertFalse(vm.perform(LibraryIntent.Save).dirty)
            root.resolve("all").writeText("blocked")
            assertNotNull(vm.perform(LibraryIntent.Move(draft.id)).error)
            assertTrue(dir.resolve("${draft.id}.json").exists())
            root.resolve("all").delete()
            assertEquals(draft, first.load().single())
            assertFails { first.change(null, draft.copy(id = "../${UUID.randomUUID()}")) }
        }
}
