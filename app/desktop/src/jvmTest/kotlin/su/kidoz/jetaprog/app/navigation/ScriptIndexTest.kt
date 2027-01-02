package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.UsageKind
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScriptIndexTest {
    private fun parse(
        path: String,
        text: String,
    ): ScriptFile = assertNotNull(ScriptExtractor(path.endsWith(".py")).parse(path, text))

    @Test
    fun rejectsMalformedCountsAndSkipsOversizedRecordsWithoutLosingNeighbors() =
        runTest {
            val root = createTempDirectory().toFile()
            val file = root.resolve("index.zip")
            val cache = ScriptCache { file }
            try {
                ZipOutputStream(file.outputStream()).use {
                    it.putNextEntry(ZipEntry("bad"))
                    it.write(byteArrayOf(127, -1, -1, -1))
                    it.closeEntry()
                }
                assertNull(cache.load("bad", "module.py"))
                cache.close()
                val parsed = parse("module.py", "def Aa(): pass\ndef BB(): Aa()\nBB()")
                val large = parsed.copy(uses = List(25_000) { parsed.uses.first() })
                val oversized = parsed.copy(uses = List(110_000) { parsed.uses.first() })
                val longName = parsed.copy(uses = listOf(parsed.uses.first().copy(name = "a".repeat(66_000))))
                cache
                    .save(
                        linkedMapOf("large" to large, "oversized" to oversized, "long" to longName, "small" to parsed),
                    )
                assertEquals(large, cache.load("large", "module.py"))
                assertNull(cache.load("oversized", "module.py"))
                assertNull(cache.load("long", "module.py"))
                // Aa and BB have identical JVM hash codes.
                assertEquals(parsed, cache.load("small", "module.py"))
            } finally {
                cache.close()
                root.deleteRecursively()
            }
        }

    @Test
    fun reopenedRecordsSharePathsAndNamesWithoutChangingSyntax() =
        runTest {
            val root = createTempDirectory().toFile()
            val cache = ScriptCache { root.resolve("index.zip") }
            try {
                val path = root.resolve("prices.ts").path
                val source =
                    """
                    import { Tax as VAT } from './tax'
                    const rates = require('./rates')
                    export default class Price extends VAT {
                        static make(tax: VAT) { return tax.lookup() }
                        lookup() { return this.amount }
                    }
                    function factory() { return new Price() }
                    const café = new Price()
                    café.lookup()
                    factory().lookup()
                    """.trimIndent()
                val original = parse(path, source)
                val key = cache.key(path, source)
                cache.save(mapOf(key to original))
                val loaded = assertNotNull(cache.load(key, path))
                assertEquals(original, loaded)
                loaded.declarations.forEach { assertSame(path, it.symbol.filePath) }
                val calls = loaded.uses.filter { it.name == "lookup" }
                assertEquals(3, calls.size)
                assertSame(calls.first().name, calls.last().name)
            } finally {
                cache.close()
                root.deleteRecursively()
            }
        }

    @Test
    fun factoriesWithAmbiguousOrAsynchronousResultsDoNotInheritTheReturnedType() {
        for ((path, code) in listOf(
            "main.py" to
                """
                class A:
                    def run(self): pass
                def factory(): return A()
                def ambiguous(x):
                    if x: return A()
                    return None
                async def later(): return A()
                factory().run()
                ambiguous(True).run()
                later().run()
                """.trimIndent(),
            "main.ts" to
                """
                class A { run() {} }
                function factory() { return new A() }
                function ambiguous(x) { if (x) return new A(); return null }
                async function later() { return new A() }
                factory().run()
                ambiguous(true).run()
                later().run()
                """.trimIndent(),
        )) {
            val file = parse(path, code)
            val index = ScriptGraph(".", mapOf(path to file))
            val calls = file.uses.filter { it.name == "run" }.map { index.definition(path, it.position) }
            assertEquals(listOf(file.declarations[1].symbol, null, null), calls)
        }
    }

    @Test
    fun pythonNamedReexportsAndParameterShadowingHaveSeparateTargets() {
        val root = File("/w")
        val main = root.resolve("main.py").path
        val bridge = root.resolve("bridge.py").path
        val lib = root.resolve("lib.py").path
        val code = "from bridge import alias\nalias()\ndef f(alias): alias()"
        val files =
            mapOf(
                main to parse(main, code),
                bridge to parse(bridge, "from lib import run as alias"),
                lib to parse(lib, "def run(): pass"),
            )
        val graph = ScriptGraph(root.path, files)
        assertEquals(lib, graph.definition(main, TextPosition(1, 1))?.filePath)
        val local = assertNotNull(graph.definition(main, TextPosition(2, 15)))
        assertEquals(NavigationSymbolKind.PARAMETER, local.kind)
        assertEquals(6, local.column)
        assertEquals(local, graph.definition(main, TextPosition(2, 7)))
        assertEquals(
            1,
            graph
                .calls(
                    files
                        .getValue(lib)
                        .declarations
                        .single()
                        .symbol,
                    true,
                ).children.size,
        )
    }

    @Test
    fun anonymousBaseFieldsStayOutOfTheOuterScope() {
        val body = "const Store = class extends class { hidden = 1 } { count = 2; read() { return this.count } }"
        val file = parse("example.ts", body)
        assertEquals(listOf("Store", "count", "read"), file.declarations.map { it.symbol.name })
        assertEquals("Store", file.declarations[1].symbol.containerName)
        assertEquals(
            NavigationSymbolKind.CLASS,
            file.declarations
                .first()
                .symbol.kind,
        )
    }

    @Test
    fun rootAliasesStayInsideTheProjectAndRebindWithoutReparsing() =
        runTest {
            val root = createTempDirectory().toFile()
            val store = ScriptIndex(backgroundScope, ScriptCache { root.resolve("unused.zip") })
            try {
                val config = root.resolve("tsconfig.json")
                val path = root.resolve("app.ts").path
                val main = "import { run } from '@lib/tools'\nrun()"
                store.publish(path, null, parse(path, main))
                for (folder in listOf("first", "second")) {
                    val module = root.resolve(folder).resolve("tools.ts").path
                    store.publish(module, null, parse(module, "export function run() {}"))
                }
                for (folder in listOf("first", "second", "../outside")) {
                    config.writeText("""{"compilerOptions":{"paths":{"@lib/*":["$folder/*"],},}}""")
                    store.settingsChanged()
                    val graph = store.snapshot(root.path)
                    val target = graph.definition(path, TextPosition(1, 1))
                    if (folder.startsWith(".")) {
                        assertNull(target)
                        assertTrue(graph.dependencies(path, TextPosition(1, 1)).isEmpty())
                    } else {
                        assertEquals(root.resolve(folder).resolve("tools.ts").path, target?.filePath)
                    }
                }
            } finally {
                store.clear()
                root.deleteRecursively()
            }
        }

    @Test
    fun incrementalParsingMatchesFreshTreesAfterUnicodeAndMultilineEdits() {
        ScriptParsers(underPressure = { false }).use { parsers ->
            for (ext in listOf("js", "ts", "tsx", "py")) {
                val path = "source.$ext"
                val source = if (ext == "py") "def f(): return '😀'" else "function f() { return '😀' }"
                val extractor = ScriptExtractor(ext == "py")
                val revisions =
                    listOf(source, source.replace("😀", "😎"), "\r\n$source", "", source, "$source\n$source")
                for (text in revisions) {
                    assertEquals(parse(path, text), extractor.parse(path, text, parsers, true))
                }
            }
            assertEquals(20, parsers.incrementalParses)
        }
    }

    @Test
    fun parserResumesCachingAfterMemoryPressureSubsides() {
        var pressure = true
        ScriptParsers(underPressure = { percent ->
            assertEquals(75, percent)
            pressure
        }).use { parsers ->
            val extractor = ScriptExtractor(false)

            fun edit(value: Int) {
                val source = "const number = $value"
                assertEquals(parse("a.ts", source), extractor.parse("a.ts", source, parsers, true))
            }
            edit(1)
            edit(2)
            pressure = false
            edit(3)
            assertEquals(0, parsers.incrementalParses)
            edit(4)
            assertEquals(1, parsers.incrementalParses)
        }
    }

    @Test
    fun typedReceiversAndConstructorsFollowInheritedMethodsAcrossAnIntermediateClass() {
        for ((path, code) in listOf(
            "main.py" to
                """
                class Base:
                    def load(self): pass
                class Middle(Base): pass
                class Child(Middle):
                    def load(self): pass
                def use(obj: Middle):
                    obj.load()
                other = Child()
                other.load()
                class Unrelated:
                    @staticmethod
                    def load(): pass
                """.trimIndent(),
            "main.ts" to
                """
                class Base<T> { load() {} }
                class Middle extends Base<string> {}
                class Child extends Middle { override load() {} }
                function use(obj: Middle) { obj.load() }
                const other = new Child()
                other.load()
                """.trimIndent(),
        )) {
            val file = parse(path, code)
            val graph = ScriptGraph(".", mapOf(path to file))
            val (base, child) = file.declarations.filter { it.symbol.name == "load" }.map { it.symbol }
            assertEquals(listOf(base), graph.supers(child))
            val calls = file.uses.filter { it.name == "load" }
            assertEquals(listOf(base, child), calls.map { graph.definition(path, it.position) })
            assertEquals(
                "use",
                graph
                    .calls(base, true)
                    .children
                    .single()
                    .target.name,
            )
            if (path.endsWith(".py")) assertTrue(file.declarations.last().static)
        }
    }

    @Test
    fun explicitBarrelAndCommonJsBindingsResolveInBothDirectionsAndBreakCycles() {
        val root = File("/w")
        val main = root.resolve("main.js").path
        val bridge = root.resolve("bridge.js").path
        val lib = root.resolve("lib.js").path
        val entry = parse(main, "import { run as doIt } from './bridge.js'\nfunction caller() { doIt() }")
        val file = parse(lib, "export function work() {}")
        val forward = parse(bridge, "export { work as run } from './lib.js'")
        val graph = ScriptGraph(root.path, mapOf(main to entry, bridge to forward, lib to file))
        assertEquals(
            bridge,
            graph
                .modules(main, false)
                ?.children
                ?.single()
                ?.target
                ?.filePath,
        )
        assertEquals(
            bridge,
            graph
                .modules(lib, true)
                ?.children
                ?.single()
                ?.target
                ?.filePath,
        )
        val symbol = file.declarations.single().symbol
        val pos = TextPosition(1, 21)
        assertEquals(symbol, graph.definition(main, pos))
        assertEquals(
            "caller",
            graph
                .calls(symbol, true)
                .children
                .single()
                .target.name,
        )
        val cycle = parse(bridge, "export { run } from './bridge.js'")
        assertNull(ScriptGraph(root.path, mapOf(main to entry, bridge to cycle)).definition(main, pos))
        val common = parse(lib, "function work() {}\nmodule.exports = {run: work}")
        for (code in listOf(
            "const { run: go } = require('./lib')\ngo()",
            "const tools = require('./lib')\ntools.run()",
        )) {
            val index = ScriptGraph(root.path, mapOf(main to parse(main, code), lib to common))
            assertEquals(
                common.declarations.single().symbol,
                index.definition(main, TextPosition(1, code.lines()[1].indexOf('(') - 1)),
            )
        }
    }

    @Test
    fun syntaxPreservesOffsetsAndIgnoresTextInCommentsAndStrings() {
        for (ext in listOf("js", "ts", "tsx", "jsx", "mjs", "cjs")) {
            val text =
                "// 😀\r\nexport default class Store { load() {} }\r\n" +
                    "export const save = (x) => x\r\nconst twice = value => value * 2\r\n" +
                    "export async function fetchData() {}\r\n/*\r\nfunction ghost() {}\r\n*/"
            val file = parse("main.$ext", text)
            assertEquals(
                listOf("Store", "load", "save", "twice", "fetchData"),
                file.declarations.map { it.symbol.name },
            )
            for ((symbol) in file.declarations) {
                assertEquals(text.indexOf(symbol.name), symbol.offset)
                assertEquals(text.lines()[symbol.line].indexOf(symbol.name), symbol.column)
            }
            assertEquals(NavigationSymbolKind.FUNCTION, file.declarations[3].symbol.kind)
        }
        val py =
            parse("main.py", "class Store:\n    def load(self): pass\nasync def fetch_data(): pass\ns = 'def ghost():'")
        assertEquals(listOf("Store", "load", "fetch_data", "s"), py.declarations.map { it.symbol.name })
        assertEquals("Store", py.declarations[1].symbol.containerName)
    }

    @Test
    fun importedAliasKeepsBothCallsButExcludesShadowedParameterAndComments() {
        for (python in listOf(true, false)) {
            val ext = if (python) "py" else "js"
            val target = if (python) "def run(): pass" else "export function run() {}"
            val source =
                if (python) {
                    "from b import run as go\ndef twice(): go(); go()\ndef other(go): go()\n# go()"
                } else {
                    "import { run as go } from './b.js'\nfunction twice() { go(); go() }\nfunction other(go) { go() }\n// go()"
                }
            val main = File("/w/main.$ext").path
            val b = File("/w/b.$ext").path
            val a = File("/w/a.$ext").path
            val files = mapOf(main to parse(main, source), a to parse(a, target), b to parse(b, target))
            val graph = ScriptGraph("/w", files)
            val call = TextPosition(1, source.lines()[1].indexOf("go"))
            val run = assertNotNull(graph.definition(main, call))
            assertEquals(b, run.filePath)
            val caller = graph.calls(run, true).children.single()
            assertEquals("twice", caller.target.name)
            assertEquals(2, caller.callSites.size)
            val twice =
                files
                    .getValue(main)
                    .declarations
                    .first()
                    .symbol
            assertEquals(
                2,
                graph
                    .calls(twice, false)
                    .children
                    .single()
                    .callSites.size,
            )
            assertNull(ScriptGraph("/w", files - b).definition(main, call))
            assertEquals(3, files.getValue(main).uses.count { it.kind == UsageKind.CALL })
        }
    }

    @Test
    fun namespaceMembersResolveOnlyWhenTheReceiverIsInScope() {
        for ((ext, code) in listOf(
            "py" to "import b as mod\nmod.run()\ndef f(mod): mod.run()",
            "ts" to "import * as mod from './b'\nmod.run()\nfunction f(mod) { mod.run() }",
        )) {
            val path = File("/w/main.$ext").path
            val target = File("/w/b.$ext").path
            val source = parse(path, code)
            val module = parse(target, if (ext == "py") "def run(): pass" else "export function run() {}")
            val local = ScriptGraph("/w", mapOf(path to source))
            val call = TextPosition(1, 5)
            assertTrue(target in local.dependencies(path, call))
            val graph = ScriptGraph("/w", mapOf(path to source, target to module))
            assertEquals(target, graph.definition(path, call)?.filePath)
            assertNull(graph.definition(path, TextPosition(2, code.lines()[2].indexOf("run"))))
        }
    }

    @Test
    fun hierarchyKeepsOwnersAndIgnoresUnrelatedMethods() {
        for ((path, source) in listOf(
            "/w/main.py" to
                "class Base:\n def load(self): pass\nclass Child(Base):\n def load(self): pass\nclass Other:\n def load(self): pass",
            "/w/main.js" to "class Base { load() {} } class Child extends Base { load() {} } class Other { load() {} }",
            "/w/main.ts" to
                "class Base { load() {} } class Child extends Base { override load() {} } class Other { load() {} }",
        )) {
            val file = parse(path, source)
            val graph = ScriptGraph("/w", mapOf(path to file))
            val (base, load, child, override) = file.declarations.map { it.symbol }
            assertEquals(listOf(base), graph.supers(child))
            assertEquals(listOf(load), graph.supers(override))
            assertEquals(listOf(override), graph.implementations(load))
            assertEquals(
                "Child",
                graph
                    .hierarchy(base)
                    .children
                    .single()
                    .target.name,
            )
        }
    }

    @Test
    fun directInterfacesAndPythonSuperCallsRetainTheirRoles() {
        val path = "/w/main.ts"
        val file = parse(path, "interface Service { load(): void } class Store implements Service { load() {} }")
        val graph = ScriptGraph("/w", mapOf(path to file))
        val (service, load, store, implementation) = file.declarations.map { it.symbol }
        val use = file.uses.single { it.kind == UsageKind.IMPLEMENTATION }
        assertEquals(service, graph.definition(path, use.position))
        assertEquals(listOf(store), graph.implementations(service))
        assertTrue(
            graph
                .hierarchy(service)
                .children
                .single()
                .isImplementation,
        )
        assertTrue(
            graph
                .hierarchy(store)
                .children
                .single()
                .isSupertype,
        )
        assertEquals(listOf(load), graph.supers(implementation))
        val py = "/w/main.py"
        val code = "class Base:\n def run(self): pass\nclass Child(Base):\n def run(self): super().run()"
        val parsed = parse(py, code)
        val index = ScriptGraph("/w", mapOf(py to parsed))
        assertEquals(UsageKind.INHERITANCE, parsed.uses.single { it.name == "Base" }.kind)
        assertEquals(parsed.declarations[1].symbol, index.definition(py, TextPosition(3, 25)))
    }

    @Test
    fun cacheRequiresExactContentAndPathAndRecoversFromCorruption() =
        runTest {
            val root = createTempDirectory().toFile()
            try {
                val file = root.resolve("cache.zip")
                val cache = ScriptCache { file }
                val text = "def run(): pass"
                val key = cache.key("main.py", text)
                val parsed = parse("main.py", text)
                cache.save(mapOf(key to parsed))
                assertEquals(parsed, cache.load(key, "main.py"))
                assertNull(cache.load(key, "different.py"))
                assertNull(cache.load(cache.key("main.py", "def new(): pass"), "main.py"))
                cache.close()
                file.writeText("interrupted")
                assertNull(cache.load(key, "main.py"))
                val store = ScriptIndex(backgroundScope, cache)
                val (diskKey, data) = store.extract("main.py", IndexSource.Text(text), true, ScriptExtractor(true))
                assertNull(diskKey)
                store.publish("main.py", diskKey, data)
                assertTrue(store.snapshot(".").contains("main.py"))
                store.remove("main.py")
                assertFalse(store.snapshot(".").contains("main.py"))
            } finally {
                root.deleteRecursively()
            }
        }
}
