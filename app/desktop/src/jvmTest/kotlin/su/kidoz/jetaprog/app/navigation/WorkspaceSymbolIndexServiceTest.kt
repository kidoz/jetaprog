package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.JavaSymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndexer
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Saving a file under build output or a hidden directory used to add its symbols
 * to the index even though the workspace walk skips those directories.
 */
class WorkspaceSymbolIndexServiceTest {
    @Test
    fun preparedFilesAreNotReadAgainByTheInitialWalk() =
        runTest {
            val root = createTempDirectory().toRealPath().toFile()
            try {
                val file = root.resolve("A.java").apply { writeText("class Local {}") }
                root.resolve("B.java").writeText("class Other {}")
                val disk = JvmFileSystem()
                val reads = mutableListOf<String>()
                val files =
                    object : FileSystem by disk {
                        override suspend fun readText(
                            path: String,
                            charset: String,
                        ): Result<String> {
                            reads.add(path)
                            return disk.readText(path, charset)
                        }
                    }
                val index = InMemorySymbolIndex()
                val indexer = SymbolIndexer(index).apply { registerExtractor(JavaSymbolExtractor()) }
                val service = WorkspaceSymbolIndexService(indexer, files)
                val session =
                    SessionIndex(
                        backgroundScope,
                        scan = { service.indexWorkspace(root.path, publish = it) },
                        update = { service.indexProjectFile(root.path, it) },
                        clearIfIdle = { false },
                    )
                session.prepare(file.path)
                session.prepare(null)
                assertEquals(2, reads.size)
                assertEquals(2, index.fileCount)
                assertEquals(1, reads.count { it == file.path })
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun failedReadDropsStaleSymbolsAndRetriesOnDemand() =
        runTest {
            val root = createTempDirectory().toFile()
            try {
                val file = root.resolve("A.java").apply { writeText("class Before {}") }
                val disk = JvmFileSystem()
                var readable = true
                val files =
                    object : FileSystem by disk {
                        override suspend fun readText(
                            path: String,
                            charset: String,
                        ): Result<String> =
                            if (readable) disk.readText(path, charset) else Result.failure(IOException("Busy"))
                    }
                lateinit var session: SessionIndex
                val index = InMemorySymbolIndex(prepareRead = { session.prepare(it) })
                val indexer = SymbolIndexer(index).apply { registerExtractor(JavaSymbolExtractor()) }
                val service = WorkspaceSymbolIndexService(indexer, files) { session.retryOnRead(it) }
                session =
                    SessionIndex(
                        backgroundScope,
                        { service.indexWorkspace(root.path) },
                        { service.indexFile(it) },
                        index::clearIfIdle,
                    )
                assertEquals(1, index.findByName("Before").size)
                readable = false
                session.changed(file.path)
                assertTrue(index.findByName("Before").isEmpty())
                file.writeText("class After {}")
                readable = true
                assertEquals(1, index.findByName("After").size)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun staleNamesAreRemovedAcrossSizeChangesAndSubtreeReplacement() =
        runTest {
            val root = createTempDirectory().toFile()
            try {
                val pkg = root.resolve("src/main/java/a/build").apply { mkdirs() }
                val file = pkg.resolve("A.java").apply { writeText("public class Before {}") }
                val index = InMemorySymbolIndex()
                val indexer = SymbolIndexer(index).apply { registerExtractor(JavaSymbolExtractor()) }
                val service = WorkspaceSymbolIndexService(indexer)
                service.indexWorkspace(root.path)
                assertEquals(1, index.findByName("Before").size)
                file.writeText(" ".repeat(1_000_001))
                service.indexFile(file.path)
                assertTrue(index.findByName("Before").isEmpty())
                file.writeText("class After {}")
                service.indexFile(file.path)
                assertEquals(1, index.findByName("After").size)
                index.removeDirectory(pkg.path)
                assertTrue(index.findByName("After").isEmpty())
                service.indexWorkspace(root.path, pkg.path)
                assertEquals(1, index.findByName("After").size)
                assertTrue(file.delete())
                service.indexFile(file.path)
                assertEquals(0, index.symbolCount)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun excludesBuildOutputAndHiddenDirectoriesRelativeToTheRoot() {
        val root = "/Users/dev/.projects/app"

        assertTrue(WorkspaceSymbolIndexService.isExcluded(root, "$root/build/generated/Gen.java"))
        assertTrue(WorkspaceSymbolIndexService.isExcluded(root, "$root/.git/hooks/Hook.java"))
        assertTrue(WorkspaceSymbolIndexService.isExcluded(root, "$root/web/node_modules/x/index.js"))
        assertFalse(WorkspaceSymbolIndexService.isExcluded(root, "$root/src/Main.java"))
        assertFalse(WorkspaceSymbolIndexService.isExcluded(root, "$root/src/.hidden.java"))
    }
}
