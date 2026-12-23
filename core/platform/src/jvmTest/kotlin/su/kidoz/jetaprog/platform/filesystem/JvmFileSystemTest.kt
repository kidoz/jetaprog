package su.kidoz.jetaprog.platform.filesystem

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmFileSystemTest {
    private val fileSystem = JvmFileSystem()

    @Test
    fun cancellationDuringReviewedWriteEscapesAndCleansUp() =
        runTest {
            val root = Files.createTempDirectory("cancelled-save")
            try {
                val path = root.resolve("source")
                Files.writeString(path, "old")
                kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> {
                    fileSystem.writeReviewedText(path.toString(), "new", "old") {
                        throw kotlinx.coroutines.CancellationException("cancelled")
                    }
                }
                assertEquals("old", Files.readString(path))
                assertEquals(listOf("source"), entryNames(root))
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun writeTextReplacesExistingFileAndCleansTemporarySibling() =
        runTest {
            val root = Files.createTempDirectory("jvm-file-system-write")
            try {
                val target = root.resolve("document.txt")
                Files.writeString(target, "original")
                val content = "first\r\nsecond\r\n"

                fileSystem.writeText(target.toString(), content).getOrThrow()

                assertEquals(content, Files.readString(target))
                assertEquals(listOf("document.txt"), entryNames(root))
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun writeTextCreatesParentsAndCleansTemporarySibling() =
        runTest {
            val root = Files.createTempDirectory("jvm-file-system-parents")
            try {
                val target = root.resolve("nested/docs/document.txt")

                fileSystem.writeText(target.toString(), "new content").getOrThrow()

                assertEquals("new content", Files.readString(target))
                assertEquals(listOf("document.txt"), entryNames(target.parent))
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun writeTextFailurePreservesOriginalFileAndCleansTemporarySibling() =
        runTest {
            val root = Files.createTempDirectory("jvm-file-system-failure")
            try {
                val target = root.resolve("document.txt")
                Files.writeString(target, "original")

                val result = fileSystem.writeText(target.toString(), "replacement", "not-a-charset")

                assertTrue(result.isFailure)
                assertEquals("original", Files.readString(target))
                assertEquals(listOf("document.txt"), entryNames(root))
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun failedReplacementCleansTemporarySiblingAndPreservesTarget() =
        runTest {
            val root = Files.createTempDirectory("jvm-file-system-replacement-failure")
            try {
                val target = Files.createDirectory(root.resolve("document.txt"))
                val original = target.resolve("keep.txt")
                Files.writeString(original, "original")

                val result = fileSystem.writeText(target.toString(), "replacement")

                assertTrue(result.isFailure)
                assertEquals("original", Files.readString(original))
                assertEquals(listOf("document.txt"), entryNames(root))
                assertEquals(listOf("keep.txt"), entryNames(target))
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    @Test
    fun reviewedDeleteRechecksPermissionAndRequiresExactRegularFile() =
        runTest {
            val root = Files.createTempDirectory("reviewed-delete")
            try {
                val path = root.resolve("new.txt")
                val content = "new\r\n"

                suspend fun delete(
                    target: Path,
                    allowed: () -> Boolean = { true },
                ) = fileSystem.deleteReviewedText(target.toString(), content, allowed).getOrThrow()

                assertEquals(false, delete(root))
                assertEquals(false, delete(path))
                Files.writeString(path, "old\r\n")
                assertEquals(false, delete(path))
                Files.writeString(path, content)
                var checks = 0
                assertEquals(false, delete(path) { ++checks == 1 })
                assertEquals(content, Files.readString(path))
                val link = root.resolve("link")
                if (runCatching { Files.createSymbolicLink(link, path) }.isSuccess) {
                    assertEquals(false, delete(link))
                    assertTrue(Files.isSymbolicLink(link))
                }
                assertTrue(delete(path))
                assertTrue(Files.notExists(path))
            } finally {
                root.toFile().deleteRecursively()
            }
        }

    private fun entryNames(directory: Path): List<String> =
        Files.list(directory).use { paths ->
            paths.map { it.fileName.toString() }.sorted().toList()
        }
}
