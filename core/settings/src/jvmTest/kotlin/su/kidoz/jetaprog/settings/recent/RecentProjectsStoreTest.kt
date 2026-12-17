package su.kidoz.jetaprog.settings.recent

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecentProjectsStoreTest {
    @Test
    fun pinsSurviveReloadReopenAndHistoryEviction() =
        runTest {
            val root = Files.createTempDirectory("recent-history").toFile()
            try {
                val file = root.resolve("history.json")
                val service = RecentProjectsService(file)
                val pinned = root.resolve("pinned").apply { mkdir() }.path
                service.push(pinned, 0)
                service.setPinned(pinned, true)
                repeat(18) { service.push(root.resolve("project-$it").path, it.toLong() + 1) }
                val loaded = RecentProjectsService(file).load()
                assertEquals(pinned, loaded.first().path)
                assertTrue(loaded.first().pinned)
                assertEquals(15, loaded.count { !it.pinned })
                assertEquals("project-17", loaded[1].name)
                assertTrue(service.push(pinned, 20).single { it.path == pinned }.pinned)
                assertFalse(service.setPinned(pinned, false).first().pinned)
                assertTrue(service.remove(pinned).none { it.path == pinned })
                assertTrue(service.setPinned(pinned, true).none { it.path == pinned })
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun legacyEntrySurvivesTemporaryDisconnection() =
        runTest {
            val root = Files.createTempDirectory("recent-history").toFile()
            try {
                val file = root.resolve("history.json")
                val project = root.resolve("archive")
                val service = RecentProjectsService(file)
                service.push(project.path, 10)
                file.writeText(file.readText().replace(Regex(""",\s*"pinned": false"""), ""))
                val offline = service.load().single()
                assertFalse(offline.available)
                assertFalse(offline.pinned)
                service.setPinned(project.path, true)
                assertTrue(project.mkdir())
                val restored = service.load().single()
                assertTrue(restored.available)
                assertTrue(restored.pinned)
                assertEquals(10, restored.lastOpenedEpochMillis)
            } finally {
                root.deleteRecursively()
            }
        }
}
