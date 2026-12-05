package su.kidoz.jetaprog.settings.window

import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowStateStoreTest {
    @Test
    fun missingFileLoadsNothing() {
        assertNull(newStore().load())
    }

    @Test
    fun savedBoundsSurviveANewStore() =
        runTest {
            val directory = newDirectory()
            val bounds = WindowBounds(x = -1440, y = 40, width = 1280, height = 720, maximized = true)

            assertTrue(WindowStateStore(directory.resolve(STORE_FILE)).save(bounds).isSuccess)

            assertEquals(bounds, WindowStateStore(directory.resolve(STORE_FILE)).load())
        }

    @Test
    fun savingCreatesTheConfigDirectoryAndLeavesNoTemporaryFile() =
        runTest {
            val file = newDirectory().resolve("config").resolve(STORE_FILE)

            assertTrue(WindowStateStore(file).save(WindowBounds(0, 0, 800, 600)).isSuccess)

            assertEquals(listOf(STORE_FILE), file.parentFile?.list()?.toList())
        }

    @Test
    fun storingTheLoadedBoundsAgainDoesNotWrite() =
        runTest {
            val file = newDirectory().resolve(STORE_FILE)
            val bounds = WindowBounds(10, 20, 800, 600)
            WindowStateStore(file).save(bounds)
            val store = WindowStateStore(file)
            store.load()
            assertTrue(file.delete())

            assertTrue(store.save(bounds).isSuccess)
            assertFalse(file.exists())

            assertTrue(store.save(bounds.copy(maximized = true)).isSuccess)
            assertEquals(bounds.copy(maximized = true), WindowStateStore(file).load())
        }

    @Test
    fun unreadableFileLoadsNothingAndIsReplacedByTheNextSave() =
        runTest {
            val file = newDirectory().resolve(STORE_FILE)
            file.writeText("{ not json")
            val bounds = WindowBounds(0, 0, 1024, 768)
            val store = WindowStateStore(file)

            assertNull(store.load())
            store.save(bounds)

            assertEquals(bounds, WindowStateStore(file).load())
        }

    @Test
    fun unknownFieldsAreIgnored() {
        val file = newDirectory().resolve(STORE_FILE)
        file.writeText(
            """{"x":1,"y":2,"width":3,"height":4,"maximized":true,"displayScale":2}""",
        )

        assertEquals(WindowBounds(1, 2, 3, 4, maximized = true), WindowStateStore(file).load())
    }

    private fun newStore(): WindowStateStore = WindowStateStore(newDirectory().resolve(STORE_FILE))

    private fun newDirectory(): File = Files.createTempDirectory("jetaprog-window-state").toFile()

    private companion object {
        const val STORE_FILE = "window-state.json"
    }
}
