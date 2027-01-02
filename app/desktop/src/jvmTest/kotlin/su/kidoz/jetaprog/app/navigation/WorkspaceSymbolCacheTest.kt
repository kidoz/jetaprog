package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.editor.navigation.index.CSharpSymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorRegistry
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndexer
import su.kidoz.jetaprog.editor.navigation.index.csharpSymbols
import su.kidoz.jetaprog.editor.navigation.index.goSymbols
import su.kidoz.jetaprog.editor.navigation.index.sqlSymbols
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceSymbolCacheTest {
    private val root = createTempDirectory().toFile()
    private val project = root.resolve("work").apply { mkdir() }
    private val archive = root.resolve("syntax.zip")
    private val cache = ScriptCache { archive }
    private val index = InMemorySymbolIndex()
    private val registry =
        SymbolExtractorRegistry().apply {
            register(csharpSymbols)
            register(goSymbols)
            register(sqlSymbols)
            register(webSyntax)
        }
    private val failed = mutableListOf<String>()
    private val service =
        WorkspaceSymbolIndexService(SymbolIndexer(index, registry), onReadFailure = { failed.add(it) })

    @AfterTest
    fun cleanup() {
        service.scripts?.clear()
        cache.close()
        root.deleteRecursively()
    }

    @Test
    fun mixedArchiveRestoresOnlySavedDeclarationsAndHandlesSameLengthChanges() =
        runBlocking {
            val cs = project.resolve("Item.cs")
            val saved = "namespace Shop;\n// café 😀\npublic class Item {\n public int Cost { get; set; }\n}"
            cs.writeText(saved)
            project.resolve("items.go").writeText("package stock\ntype Product struct {}")
            project.resolve("items.sql").writeText("create table products (id integer)")
            val ts = project.resolve("items.ts").apply { writeText("export class Client {}") }
            val empty = project.resolve("blank.cs").apply { writeText("// no declarations") }
            val first = ScriptIndex(this, cache)
            service.scripts = first
            first.scanning(true)
            service.indexWorkspace(project.path)
            val expected = index.getIndexedFiles().associateWith { index.getFileSymbols(it) }
            assertEquals(4, expected.size)
            assertTrue(first.snapshot(project.path).contains(ts.path))
            assertFalse(first.snapshot(project.path).contains(cs.path))
            service.indexFile(cs.path, "public class Live {}")
            assertEquals(1, index.findByName("Live").size)
            first.scanning(false)
            withTimeout(10000) { while (!archive.exists()) delay(50) }
            first.clear()
            assertTrue(index.clearIfIdle())
            val key = "symbols-v2-csharp-" + cache.key(cs.path, saved)
            ZipFile(archive).use { assertEquals(5, it.size()) }
            assertEquals(expected[cs.path], cache.loadSymbols(key, cs.path, "csharp"))
            assertNull(cache.loadSymbols(key, cs.path, "go"))
            assertNull(cache.loadSymbols(key, "moved.cs", "csharp"))
            val blankKey = "symbols-v2-csharp-" + cache.key(empty.path, empty.readText())
            assertEquals(emptyList(), cache.loadSymbols(blankKey, empty.path, "csharp"))
            val second = ScriptIndex(this, cache)
            service.scripts = second
            second.scanning(true)
            service.indexWorkspace(project.path)
            second.scanning(false)
            assertEquals(expected, index.getIndexedFiles().associateWith { index.getFileSymbols(it) })
            assertTrue(index.findByName("Live").isEmpty())
            val stamp = cs.lastModified()
            cs.writeText(saved.replace("Item", "Book"))
            assertTrue(cs.setLastModified(stamp))
            service.indexFile(cs.path)
            assertTrue(index.findByName("Item").isEmpty())
            assertEquals(1, index.findByName("Book").size)
            val updatedKey = "symbols-v2-csharp-" + cache.key(cs.path, cs.readText())
            withTimeout(10000) {
                while (ZipFile(archive).use { it.getEntry(updatedKey) == null }) delay(50)
            }
            assertNull(cache.loadSymbols(key, cs.path, "csharp"))
            assertEquals(index.getFileSymbols(cs.path), cache.loadSymbols(updatedKey, cs.path, "csharp"))
            cs.writeBytes(byteArrayOf(0xc3.toByte(), 0x28))
            service.indexFile(cs.path)
            assertEquals(listOf(cs.path), failed)
            assertTrue(index.findByName("Book").isEmpty())
            second.invalidateCache()
            assertFalse(archive.exists())
        }

    @Test
    fun localCSharpNavigationDoesNotOpenTheWorkspaceArchive() =
        runTest {
            val file = project.resolve("Item.cs").apply { writeText("public class Item {}") }
            service.scripts = ScriptIndex(backgroundScope, ScriptCache { error("Opened workspace archive") })
            service.indexFile(file.path)
            assertTrue(failed.isEmpty())
            assertEquals(1, index.findByName("Item").size)
        }

    @Test
    fun oversizedEntriesReparseWithoutTriggeringAnotherSave() =
        runTest {
            val path = project.resolve("Long.cs").path
            val content = "public class " + "A".repeat(66000)
            val extractor = CSharpSymbolExtractor()
            val key = "symbols-v2-csharp-" + cache.key(path, content)
            val symbols = extractor.extractSymbols(content, path)
            assertEquals(1, symbols.size)
            cache.save(emptyMap(), listOf(SymbolRecord(key, symbols)))
            assertNull(cache.loadSymbols(key, path, "csharp"))
            assertTrue(cache.omitted(key))
            val scripts = ScriptIndex(backgroundScope, cache) { error("Unchanged oversized entry triggered a save") }
            service.scripts = scripts
            scripts.scanning(true)
            val record = scripts.extractSymbols(path, IndexSource.Text(content), extractor)
            assertEquals(symbols, record.symbols)
            scripts.publishSymbols(path, record)
            scripts.scanning(false)
            assertTrue(backgroundScope.coroutineContext[kotlinx.coroutines.Job]!!.children.none())
        }

    @Test
    fun rejectsMalformedCountsAndTrailingData() {
        val reader = ScriptRecordReader(byteArrayOf(127, -1, -1, -1), ScriptNames())
        assertFailsWith<IllegalArgumentException> { reader.decodeSymbols("bad.cs", "csharp") }
        val writer = ScriptRecordWriter()
        assertTrue(writer.encode(SymbolRecord("key", emptyList())))
        val bytes = writer.toByteArray() + 1.toByte()
        assertFailsWith<IllegalArgumentException> {
            ScriptRecordReader(bytes, ScriptNames()).decodeSymbols("bad.cs", "csharp")
        }
    }
}
