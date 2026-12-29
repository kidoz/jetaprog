package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.UsageKind
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptIndexTest {
    private fun parse(
        path: String,
        text: String,
    ): ScriptFile = assertNotNull(ScriptExtractor(path.endsWith(".py")).parse(path, text))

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
                val (diskKey, data) = store.extract("main.py", text, true, ScriptExtractor(true))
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
