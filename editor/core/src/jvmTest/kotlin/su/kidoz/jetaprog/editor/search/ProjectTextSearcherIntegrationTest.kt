package su.kidoz.jetaprog.editor.search

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * End-to-end test for [ProjectTextSearcher] over a real temporary directory,
 * verifying traversal, matching and exclusion of build directories.
 */
class ProjectTextSearcherIntegrationTest {
    private val root: File = Files.createTempDirectory("jetaprog-search-it").toFile()
    private val searcher = ProjectTextSearcher(JvmFileSystem())

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun write(
        relativePath: String,
        content: String,
    ) {
        val file = File(root, relativePath)
        file.parentFile.mkdirs()
        file.writeText(content)
    }

    @Test
    fun findsMatchesAndSkipsExcludedDirectories() =
        runTest {
            write("src/a.kt", "fun target() = 1\n")
            write("src/sub/b.kt", "// nothing here\nval target = 2\n")
            write("build/generated.kt", "fun target() = 3\n")

            val results = searcher.search(root.absolutePath, TextSearchQuery("target"))
            val paths = results.map { it.filePath }

            assertTrue(paths.any { it.endsWith("a.kt") }, "expected a match in src/a.kt: $paths")
            assertTrue(paths.any { it.endsWith("b.kt") }, "expected a match in src/sub/b.kt: $paths")
            assertTrue(paths.none { it.contains("/build/") }, "build/ should be excluded: $paths")
        }

    @Test
    fun remainingBudgetAppliesWithinTheNextFile() =
        runTest {
            write("a.txt", "hit hit\r\n")
            write("b.txt", "hit hit\r\n")
            val query = TextSearchQuery("hit")
            val results = searcher.search(root.absolutePath, query, maxResults = 3)
            assertEquals(listOf(2, 1), results.map { it.matches.size })
            assertEquals(listOf(0, 4, 0), results.flatMap { it.matches }.map { it.startColumn })
            assertTrue(results.flatMap { it.matches }.all { it.lineText == "hit hit" })
            assertTrue(searcher.search(root.absolutePath, query, maxResults = 0).isEmpty())
        }

    @Test
    fun doesNotReadASymlinkOutsideTheWorkspace() =
        runTest {
            write("src/inside.kt", "fun target() = 1\n")
            val outside = Files.createTempDirectory("jetaprog-search-outside").toFile()
            try {
                File(outside, "secret.kt").writeText("fun target() = 9\n")
                val link = File(root, "src/escape")
                val linked =
                    runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.isSuccess
                assumeTrue(linked, "Symbolic links are unavailable on this platform")

                val paths = searcher.search(root.absolutePath, TextSearchQuery("target")).map { it.filePath }

                assertTrue(paths.any { it.endsWith("inside.kt") }, "expected the in-workspace match: $paths")
                assertTrue(paths.none { it.endsWith("secret.kt") }, "symlink target should be skipped: $paths")
            } finally {
                outside.deleteRecursively()
            }
        }
}
