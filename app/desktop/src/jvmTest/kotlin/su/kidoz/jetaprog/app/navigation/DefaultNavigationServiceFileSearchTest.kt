package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.search.ProjectTextSearcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * Go to File used a hardcoded extension list that left out whole languages; it now
 * offers every extension a language definition claims.
 */
class DefaultNavigationServiceFileSearchTest {
    private val root = Files.createTempDirectory("jetaprog-file-search").toFile()

    @Test
    fun fileInventoryReusesOneWalkUntilMembershipChangesOrPressureReleasesIt() =
        runTest {
            var lists = 0
            val disk = JvmFileSystem()
            val counting =
                object : FileSystem by disk {
                    override suspend fun listDirectory(path: String): Result<List<FileEntry>> {
                        lists++
                        return disk.listDirectory(path)
                    }
                }
            val index = ProjectSearchIndex(counting, root.path)
            val service =
                DefaultNavigationService(null, counting, workspacePath = root.path, projectFiles = index::files)
            val file = root.resolve("A.java").apply { writeText("class A {}") }
            assertEquals(1, service.searchFiles("A.java").size)
            index.invalidate(file.path, membershipChanged = false)
            assertEquals(1, service.searchFiles("java").size)
            assertEquals(1, lists)
            val new = root.resolve("B.java").apply { writeText("class B {}") }
            index.invalidate(new.path, membershipChanged = true)
            assertEquals(2, service.searchFiles("java").size)
            assertEquals(2, lists)
            assertTrue(index.releaseIfIdle(Duration.ZERO))
            assertEquals(2, service.searchFiles("java").size)
            assertEquals(3, lists)
        }

    @Test
    fun watcherEventsDiscardNegativeFiltersEvenWithIdenticalFileMetadata() =
        runTest {
            val disk = JvmFileSystem()
            val index = ProjectSearchIndex(disk, root.path)
            val search = ProjectTextSearcher(disk, index = index.text)
            val dir = root.resolve("src").apply { mkdir() }
            val file = dir.resolve("A.java").apply { writeText("class Before {}") }
            val stamp = file.lastModified()
            val query = TextSearchQuery("Target")
            val events =
                listOf(
                    FileSystemEvent(FileSystemEventType.MODIFIED, file.path, false),
                    FileSystemEvent(FileSystemEventType.DELETED, dir.path, true),
                    FileSystemEvent(FileSystemEventType.RESCAN, root.path, true),
                )
            for (event in events) {
                file.writeText("class Before {}")
                assertTrue(file.setLastModified(stamp))
                index.clear()
                assertTrue(search.search(root.path, query).isEmpty())
                file.writeText("class Target {}")
                assertTrue(file.setLastModified(stamp))
                index.onEvent(event)
                assertEquals(file.path, search.search(root.path, query).single().filePath)
            }
        }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun filesOfEveryKnownLanguageAreFound() =
        runTest {
            listOf(
                "Orders.cs",
                "orders.sql",
                "orders.html",
                "orders.css",
                "CMakeLists.txt",
                "orders.cc",
                "orders.mts",
                "orders.zzz",
            ).forEach { File(root, it).writeText("") }
            val service =
                DefaultNavigationService(
                    lspClient = null,
                    fileSystem = JvmFileSystem(),
                    workspacePath = root.absolutePath,
                )

            val found = service.searchFiles("orders", SearchScope.PROJECT, limit = 20).map { it.target.name }.toSet()

            assertEquals(
                setOf("Orders.cs", "orders.sql", "orders.html", "orders.css", "orders.cc", "orders.mts"),
                found,
            )
        }
}
