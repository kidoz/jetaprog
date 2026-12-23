package su.kidoz.jetaprog.editor.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeTrue
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end test for [ProjectTextSearcher] over a real temporary directory,
 * verifying traversal, matching and exclusion of build directories.
 */
class ProjectTextSearcherIntegrationTest {
    private val root: File = Files.createTempDirectory("jetaprog-search-it").toFile()
    private val searcher = ProjectTextSearcher(JvmFileSystem())

    @Test
    fun indexedAndPlainSearchAgreeAcrossPoliciesAndQueryModes() =
        runTest {
            write("src/main/kotlin/a/build/A.kt", "HELLO hello\r\nhelloworld\n🙂hello")
            write("src/jvmTest/java/build/B.java", "hello\nhello")
            write("build/generated.kt", "hello")
            write("node_modules/src/main/kotlin/build/Fake.kt", "hello")
            write("src/Other.kt", "Kelvin\nİndex\nΜῆνιν")
            write("dist/file.txt", "hello")
            val indexed = ProjectTextSearcher(JvmFileSystem(), index = ProjectTextIndex())
            val queries =
                listOf(
                    TextSearchQuery("hello"),
                    TextSearchQuery("HELLO", caseSensitive = true),
                    TextSearchQuery("hello", wholeWord = true),
                    TextSearchQuery("el"),
                    TextSearchQuery("he.*o", regex = true),
                    TextSearchQuery("kelvin"),
                    TextSearchQuery("index"),
                    TextSearchQuery("Μῆνιν"),
                    TextSearchQuery("missing"),
                )
            for (cap in listOf(1, 1000)) {
                for (query in queries) {
                    assertEquals(searcher.search(root.path, query, cap), indexed.search(root.path, query, cap))
                }
            }
            val paths = indexed.search(root.path, queries.first()).map { File(it.filePath).name }.toSet()
            assertEquals(setOf("A.kt", "B.java", "file.txt"), paths)
            val preview = ProjectTextReplacer(JvmFileSystem()).preview(root.path, queries.first(), "hi") { it }
            assertEquals(paths, preview.files.map { File(it.path).name }.toSet())
        }

    @Test
    fun repeatedMissesSkipReadsAndInvalidationRejectsLatePublication() =
        runTest {
            write("Main.kt", "oldName")
            val file = root.resolve("Main.kt")
            val before = Files.getLastModifiedTime(file.toPath())
            val fs = JvmFileSystem()
            val started = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            var reads = 0
            val counting =
                object : FileSystem by fs {
                    override suspend fun readText(
                        path: String,
                        charset: String,
                    ): Result<String> {
                        val result = fs.readText(path, charset)
                        reads++
                        started.complete(Unit)
                        resume.await()
                        return result
                    }
                }
            val index = ProjectTextIndex()
            val indexed = ProjectTextSearcher(counting, index = index)
            val query = TextSearchQuery("newName")
            val older = async { indexed.search(root.path, query) }
            started.await()
            file.writeText("newName")
            Files.setLastModifiedTime(file.toPath(), before)
            index.invalidate(file.path)
            resume.complete(Unit)
            older.await()
            assertEquals(1, indexed.search(root.path, query).size)
            val absent = TextSearchQuery("absent")
            assertTrue(indexed.search(root.path, absent).isEmpty())
            assertEquals(2, reads)
            index.clear()
            indexed.search(root.path, absent)
            assertEquals(3, reads)
            val uncached = ProjectTextSearcher(counting, index = ProjectTextIndex(byteBudget = 0))
            repeat(2) { uncached.search(root.path, absent) }
            assertEquals(5, reads)
        }

    @Test
    fun fileDiscoveryIsIndependentOfOccurrenceCountAndReportsIncompleteCoverage() =
        runTest {
            write("many.kt", "target()\n".repeat(501))
            write("other.kt", "target()")
            write("notes.txt", "target()")
            val q = TextSearchQuery("target", caseSensitive = true, wholeWord = true)
            val hits = searcher.matchingFiles(root.path, q, 25) { it.endsWith(".kt") }
            assertTrue(hits.complete)
            assertEquals(2, hits.paths.size)
            assertFalse(searcher.matchingFiles(root.path, q, 2) { true }.complete)
            val limited = ProjectTextSearcher(JvmFileSystem(), maxFileSizeBytes = 10)
            assertFalse(limited.matchingFiles(root.path, q, 25) { it.endsWith(".kt") }.complete)
        }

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
