package su.kidoz.jetaprog.app.terminal

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerminalFileLinksTest {
    private val name = "DEV-3479-payment-methods.md"
    private val path = "Integration.Application/$name"

    @Test
    fun codexHeaderIsOneRangeAcrossAnsiRuns() {
        val rows = rows("• \u001b[1mAdded\u001b[9G\u001b[22mIntegration.\u001b[32mApplication/$name (+1 -0)")
        val start = rows[0].plainText.indexOf(path)
        val range = start until start + path.length
        for (index in rows[0].plainText.indices) {
            val hit = rows.fileAt(0, index)
            if (index !in range) {
                assertNull(hit)
            } else {
                assertEquals(path, assertNotNull(hit).path)
                assertFalse(hit.search)
                assertEquals(range, hit.spans.single().range)
            }
        }
    }

    @Test
    fun codexExplicitCursorBreakAndAutomaticWrapKeepTheWholeTarget() {
        val text = "• Added Integration.Application/DEV-3479-\u001b[2;1Hpayment-methods.md (+1 -0)"
        val rows = rows(text, 48)
        assertEquals(path, rows.fileAt(0, 9)?.path)
        assertEquals(path, rows.fileAt(1, 0)?.path)
        val filtered = TerminalRowFilter("payment").apply(rows.source)
        assertEquals(path, filtered.fileAt(0, 0)?.path)
        val wrapped = rows(path, 20)
        assertEquals(path, wrapped.fileAt(2, 0)?.path)
        assertEquals(3, wrapped.fileAt(0, 2)?.spans?.size)
        val separate = rows("• Added src/one-\r\nunrelated\r\ntwo.md (+1 -0)")
        assertEquals("two.md", separate.fileAt(2, 0)?.path)
    }

    @Test
    fun locationsQuotesAndUntrustedText() {
        val hit = assertNotNull(rows("at (D:\\Code\\Main.kt:42:7).").fileAt(0, 7))
        assertEquals("D:\\Code\\Main.kt", hit.path)
        assertEquals(TextPosition(41, 6), hit.position)
        assertEquals(TextPosition(3, 0), rows("file.kt:4,").fileAt(0, 1)?.position)
        assertEquals("src/a b.txt", rows("see \"src/a b.txt\".").fileAt(0, 9)?.path)
        assertEquals(path, rows("`$path`").fileAt(0, 4)?.path)
        assertTrue(assertNotNull(rows(name).fileAt(0, 0)).search)
        for (token in listOf("https://example.com/a.md", "data:test/a.md", "src/a.kt:0", "a.md:4294967296", "Added")) {
            assertNull(rows(token).fileAt(0, 1), token)
        }
    }

    @Test
    fun explicitLinksOverrideVisibleTextEvenAcrossStyleChanges() {
        val url = "file:///src/target.kt"
        val rows = rows("\u001b]8;;$url\u0007other\u001b[32m.md\u001b]8;;\u0007")
        val link = assertNotNull(rows.fileAt(0, 6))
        assertEquals(url, link.path)
        assertEquals(0..7, link.spans.single().range)
        assertNull(rows("\u001b]8;;https://example.com\u0007$path").fileAt(0, 3))
    }

    @Test
    fun historicalDirectorySurvivesCdResizeAndScrollback() {
        val emulator = TerminalEmulator(80, 5)
        emulator.accept("\u001b]9;9;/one\u0007./one.kt\r\n\u001b]633;P;Cwd=/two\u0007./two.kt")
        emulator.resize(100, 5)
        val rows = TerminalRows(emulator.accept("\r\n".repeat(10)).styledLines)
        assertEquals("/one", rows.fileAt(0, 0)?.directory)
        assertEquals("/two", rows.fileAt(1, 0)?.directory)
    }

    @Test
    fun newlyAddedFilesAndDuplicatesRequireExactMatches() =
        project { root, resolver ->
            val file = root.resolve(path)
            Files.createDirectories(file.parent)
            Files.createFile(file)
            val hit = assertNotNull(rows(name).fileAt(0, 1))
            Files.createFile(root.resolve("old-$name"))
            assertEquals(listOf(file), resolver.resolve(hit).paths)
            val duplicate = Files.createFile(root.resolve(name))
            assertEquals(setOf(file, duplicate), resolver.resolve(hit).paths.toSet())
            assertEquals(listOf(duplicate), resolver.resolve(hit, duplicate).paths)
            Files.delete(file)
            assertTrue(resolver.resolve(hit, file).paths.isEmpty())
            assertTrue(resolver.resolve(assertNotNull(rows(path).fileAt(0, 1))).paths.isEmpty())
        }

    @Test
    fun basesAreDeduplicatedAndConflictsPreserved() =
        project { root, resolver ->
            val first = Files.createFile(root.resolve(name))
            val cwd = Files.createDirectory(root.resolve("sub"))
            val second = Files.createFile(cwd.resolve(name))
            val hit = assertNotNull(rows("./$name").fileAt(0, 1))
            assertEquals(listOf(first), resolver.resolve(hit).paths)
            assertEquals(listOf(second, first), resolver.resolve(hit.copy(directory = cwd.toUri().toString())).paths)
            assertEquals(listOf(first), resolver.resolve(hit.copy(path = first.toString())).paths)
            assertTrue(resolver.resolve(hit.copy(directory = "file://elsewhere/tmp")).paths.isEmpty())
        }

    @Test
    fun localUrisAndProjectBoundaries() =
        project { root, resolver ->
            val target = Files.createFile(root.resolve("a b.md"))
            val hit = assertNotNull(rows("./file.md").fileAt(0, 1))
            assertEquals(listOf(target), resolver.resolve(hit.copy(path = target.toUri().toString())).paths)
            val outside = Files.createFile(root.parent.resolve("outside.md"))
            val invalid =
                listOf(
                    "../outside.md",
                    outside.toString(),
                    "file://remote" + target.toUri().rawPath,
                    "file:////server/share",
                    "\\\\server\\share\\a.md",
                    "file:///bad%00path",
                    "./",
                )
            for (candidate in invalid) {
                assertTrue(resolver.resolve(hit.copy(path = candidate)).paths.isEmpty(), candidate)
            }
            if (java.io.File.separatorChar == '/') {
                Files.createSymbolicLink(root.resolve("escape.md"), outside)
                assertTrue(resolver.resolve(hit.copy(path = "./escape.md")).paths.isEmpty())
            }
        }

    private fun rows(
        text: String,
        columns: Int = 164,
    ) = TerminalRows(TerminalEmulator(columns, 10).accept(text).styledLines)

    private fun project(block: suspend (Path, TerminalFileResolver) -> Unit) =
        runTest {
            val temp = Files.createTempDirectory("terminal-links").toRealPath()
            try {
                val root = Files.createDirectory(temp.resolve("workspace"))
                block(root, TerminalFileResolver(root.toString(), root.toString(), true))
            } finally {
                temp.toFile().deleteRecursively()
            }
        }
}
