package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.index.InMemorySymbolIndex
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractorRegistry
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndexer
import java.io.File
import java.lang.management.ManagementFactory
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** Run explicitly with :app:desktop:scriptIndexBenchmark. Never enforce a workstation timing in CI. */
class ScriptIndexBenchmark {
    @Test
    fun reopenMixedProject() =
        runBlocking {
            val root = createTempDirectory().toRealPath().toFile()
            val archive = root.resolve(".cache/syntax.zip")
            try {
                repeat(1000) { i ->
                    val dir = root.resolve("group${i / 100}").apply { mkdirs() }
                    dir.resolve("item$i.py").writeText(
                        "class Item$i:\n    def load(self): pass\ndef make(): return Item$i()\n" +
                            "item = make()\ngetattr(item, 'load')()\nItem$i().load()",
                    )
                    dir.resolve("item$i.js").writeText(
                        "class Item$i { load() {} }\nfunction make() { return new Item$i() }\n" +
                            "const item = make()\nitem['load']()\nnew Item$i().load()",
                    )
                }
                repeat(4) { pass -> scan(root, archive, pass) }
                editorProbe(root, archive)
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun scan(
        root: File,
        archive: File,
        pass: Int,
    ) = coroutineScope {
        val registry =
            SymbolExtractorRegistry().apply {
                register(pythonSyntax)
                register(webSyntax)
            }
        val symbols = InMemorySymbolIndex()
        val scripts = ScriptIndex(this, ScriptCache { archive })
        val service = WorkspaceSymbolIndexService(SymbolIndexer(symbols, registry)).also { it.scripts = scripts }
        val power = IndexPower()
        val session =
            SessionIndex(
                this,
                scan = { publish ->
                    scripts.scanning(true)
                    service.indexWorkspace(root.path, publish = publish)
                    scripts.scanning(false)
                },
                update = { service.indexFile(it) },
                clearIfIdle = { symbols.clearIfIdle() },
                onBattery = power::onBattery,
            )
        try {
            val battery = power.onBattery()
            val cpu = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
            val start = cpu.processCpuTime
            val elapsed = measureTime { session.prepare(null) }
            val cpuMs = (cpu.processCpuTime - start) / 1_000_000
            assertEquals(8000, symbols.symbolCount)
            val snapshot = scripts.snapshot(root.path)

            suspend fun queries(dynamic: Boolean) =
                measureTime {
                    for (i in 0 until 1000) {
                        for (ext in listOf("py", "js")) {
                            val path = root.resolve("group${i / 100}/item$i.$ext").path
                            val method = symbols.getFileSymbols(path).single { it.name == "load" }
                            val line = if (ext == "py") 5 else 4
                            val position =
                                if (dynamic) {
                                    TextPosition(line - 1, if (ext == "py") 15 else 6)
                                } else {
                                    TextPosition(line, "Item$i().".length + if (ext == "py") 0 else 4)
                                }
                            assertEquals(method, snapshot.definition(path, position))
                        }
                    }
                }
            val query = queries(false)
            val dynamic = queries(true)
            withTimeout(30_000) { while (!archive.exists()) delay(50) }
            ZipFile(archive).use { assertEquals(2000, it.size()) }
            assertTrue(archive.length() > 0)
            println(
                "SCRIPT_INDEX pass=$pass battery=$battery scan=$elapsed cpuMs=$cpuMs " +
                    "query=$query dynamic=$dynamic bytes=${archive.length()}",
            )
        } finally {
            scripts.clear()
        }
    }
}
