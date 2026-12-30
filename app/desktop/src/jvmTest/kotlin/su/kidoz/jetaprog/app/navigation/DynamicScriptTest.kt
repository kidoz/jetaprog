package su.kidoz.jetaprog.app.navigation

import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.UsageKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DynamicScriptTest {
    private val root = File("/project")

    private fun parse(
        path: String,
        source: String,
    ): ScriptFile {
        val file = assertNotNull(ScriptExtractor(path.endsWith(".py")).parse(path, source))
        val record = ScriptRecordWriter()
        assertTrue(record.encode(file))
        val restored = ScriptRecordReader(record.toByteArray(), ScriptNames()).decode(path)
        assertEquals(file, restored)
        return restored
    }

    @Test
    fun literalLookupsDistinguishCallsFromReferencesAndComputedKeys() {
        for ((extension, source) in listOf(
            "py" to """
                class Item:
                    def load(self): pass
                def use(item: Item, key):
                    getattr(item, 'load')()
                    callback = getattr(item, "load")
                    getattr(item, key)()
                    getattr(item, f'{key}')()
                    getattr(item, 'load', None)()
            """,
            "js" to """
                class Item { load() {} }
                function use(key) {
                    const item = new Item()
                    item['load']()
                    const callback = item["load"]
                    item[key]()
                    item['lo' + 'ad']()
                }
            """,
        )) {
            val path = root.resolve("main.$extension").path
            val code = source.trimIndent().replace("\n", "\r\n")
            val file = parse(path, code)
            val graph = ScriptGraph(root.path, mapOf(path to file))
            val method = file.declarations.single { it.symbol.name == "load" }.symbol
            val sites = file.uses.filter { it.name == "load" }
            assertEquals(listOf(UsageKind.CALL, UsageKind.READ), sites.map { it.kind }, extension)
            for (use in sites) {
                val line = code.lines()[use.position.line]
                assertEquals(line.indexOf("load"), use.position.column)
                assertEquals(method, graph.definition(path, use.position))
            }
            val caller = graph.calls(method, true).children.single()
            assertEquals("use", caller.target.name)
            assertEquals(sites.first().position, caller.callSites.single().start)
            val owner = file.declarations.single { it.symbol.name == "use" }.symbol
            assertEquals(
                caller.callSites,
                graph
                    .calls(owner, false)
                    .children
                    .single { it.target.name == "load" }
                    .callSites,
            )
        }
    }

    @Test
    fun localNavigationDiscoversTheFactoryResultAndItsParentAcrossImports() {
        for (ext in listOf("py", "js", "ts")) {
            val python = ext == "py"

            fun path(name: String) = root.resolve("$name.$ext").path

            fun imported(
                name: String,
                module: String,
            ) = if (python) "from $module import $name" else "import { $name } from './$module'"
            val base = if (python) "class Base:\n    def load(self): pass" else "export class Base { load() {} }"
            val child = if (python) "class Child(Base): pass" else "export class Child extends Base {}"
            val factory = if (python) "def make(): return Child()" else "export function make() { return new Child() }"
            val assignment = if (python) "item = make()" else "const item = make()"
            val files = mutableMapOf<String, ScriptFile>()
            val main = path("main")
            val dynamic = if (python) "getattr(item, \"load\")" else "item[\"load\"]"
            val prefix = if (python) "" else "const "
            val client =
                imported("make", "factory") + "\n$assignment\nitem.load()\n$dynamic()\n${prefix}callback = $dynamic"
            files[main] = parse(main, client)
            val position = TextPosition(2, 5)
            for ((module, source) in listOf(
                "factory" to imported("Child", "child") + "\n$factory",
                "child" to imported("Base", "base") + "\n$child",
                "base" to base,
            )) {
                val snapshot = ScriptGraph(root.path, files.toMap())
                assertTrue(path(module) in snapshot.dependencies(main, position), "$ext $module")
                files[path(module)] = parse(path(module), source)
            }
            val graph = ScriptGraph(root.path, files)
            val target = assertNotNull(graph.definition(main, position))
            assertEquals(path("base"), target.filePath)
            val positions = (2..4).map { TextPosition(it, client.lines()[it].indexOf("load")) }
            for (site in positions) assertEquals(target, graph.definition(main, site))
            val calls =
                graph
                    .calls(target, true)
                    .children
                    .single()
                    .callSites
            assertEquals(positions.take(2), calls.map { it.start })
            val provider = DiskFileContentProvider { if (it == main) client else base }
            val references = graph.usages(target, provider) { true }
            assertEquals(4, references.totalCount)
            val clientHits = references.groups.single { it.filePath == main }
            assertEquals(positions, clientHits.usages.map { it.target.position })
        }
    }

    @Test
    fun factoryLookupUsesTheDeclarationScopeAndRejectsAsyncArrows() {
        val path = "main.js"
        val code =
            """
            class Item { load() {} }
            const create = () => new Item()
            const other = function () { return new Item() }
            const later = async () => new Item()
            const item = create()
            function use(create) { item.load() }
            other()["load"]()
            later().load()
            Item().load()
            """.trimIndent()
        val file = parse(path, code)
        val graph = ScriptGraph(".", mapOf(path to file))
        val method = file.declarations.single { it.symbol.name == "load" }.symbol
        val matches = file.uses.filter { it.name == "load" }.map { graph.definition(path, it.position) }
        assertEquals(listOf(method, method, null, null), matches)
    }

    @Test
    fun replacingOneMethodKeepsOtherMembersAndUnrelatedReceiversNavigable() {
        for ((path, code) in listOf(
            "main.py" to """
                class Item:
                    def load(self): pass
                    def save(self): pass
                item = Item()
                other = Item()
                item.load = replacement
                getattr(item, 'load')()
                item.save()
                other.load()
                def local():
                    from tools import fetch as getattr
                    getattr(other, 'load')()
            """,
            "main.js" to """
                class Item { load() {} save() {} }
                const item = new Item()
                const other = new Item()
                item['load'] = replacement
                item.load()
                item['save']()
                other['load']()
            """,
        )) {
            val source = code.trimIndent()
            val file = parse(path, source)
            val graph = ScriptGraph(".", mapOf(path to file))
            for (name in listOf("load", "save")) {
                val method = file.declarations.single { it.symbol.name == name }.symbol
                val call =
                    graph
                        .calls(method, true)
                        .children
                        .single()
                        .callSites
                        .single()
                val line = source.lines()[call.start.line]
                assertTrue(line.startsWith(if (name == "load") "other" else "item"), line)
            }
        }
    }

    @Test
    fun shadowedGetattrReassignedObjectsAndAsyncFactoriesDoNotInventCalls() {
        for ((path, code) in listOf(
            "main.py" to """
                class Item:
                    def load(self): pass
                def use(getattr, item: Item):
                    getattr(item, 'load')()
                async def later(): return Item()
                pending = later()
                pending.load()
            """,
            "main.js" to """
                class Item { load() {} }
                let item = new Item()
                item = unknown()
                item.load()
                item["load"]()
                async function later() { return new Item() }
                const pending = later()
                pending.load()
            """,
        )) {
            val source = code.trimIndent()
            val file = parse(path, source)
            val graph = ScriptGraph(".", mapOf(path to file))
            val method = file.declarations.single { it.symbol.name == "load" }.symbol
            assertTrue(graph.calls(method, true).children.isEmpty(), path)
            source.lines().forEachIndexed { index, line ->
                if ("load" in line && index != method.line) {
                    assertNull(graph.definition(path, TextPosition(index, line.indexOf("load"))), line)
                }
            }
        }
    }
}
