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
    fun modelRelationsAndSingleRowQueriesNeedDjangoEvidence() {
        val path = root.resolve("models.py").path
        val file =
            parse(
                path,
                """
                from django.db import models
                class User(models.Model):
                    def display(self): pass
                class Invoice(models.Model):
                    user = models.ForeignKey("User", on_delete=models.CASCADE)
                    def label(self):
                        return self.user.display()
                def load(invoice: Invoice):
                    invoice.user.display()
                    item = User.objects.filter(active=True).order_by("id").first()
                    item.display()
                    User.objects.get(pk=1).display()
                    User.objects.filter(active=True).display()
                    User.objects.values("id").first().display()
                class Unrelated:
                    def display(self): pass
                class Custom(models.Model):
                    objects = CustomManager()
                    def display(self): pass
                Custom.objects.get().display()
                Unrelated.objects.get().display()
                def replaced(invoice: Invoice):
                    invoice.user = other
                    invoice.user.display()
                """.trimIndent(),
            )
        val graph = ScriptGraph(root.path, mapOf(path to file))
        val method = file.declarations.first { it.symbol.name == "display" }.symbol
        val sites = file.uses.filter { it.name == "display" }
        // Unsupported queryset chains have no receiver record. Check their actual source positions too.
        assertEquals(6, sites.size)
        assertNull(graph.definition(path, TextPosition(12, 38)))
        assertNull(graph.definition(path, TextPosition(13, 39)))
        for (site in sites.take(4)) assertEquals(method, graph.definition(path, site.position), site.toString())
        for (site in sites.drop(4)) assertNull(graph.definition(path, site.position), site.toString())
        assertEquals(4, graph.calls(method, true).children.sumOf { it.callSites.size })
    }

    @Test
    fun frameworkRegistrationUsesAreReferencesAndNotCalls() {
        val path = root.resolve("routes.py").path
        val file =
            parse(
                path,
                """
                class Account: pass
                class ProfileSerializer:
                    class Meta:
                        model = Account
                @receiver(post_save, sender=Account)
                def refresh(sender, **kwargs): pass
                post_save.connect(refresh, sender=Account)
                urlpatterns = [path("refresh/", refresh)]
                """.trimIndent(),
            )
        val graph = ScriptGraph(root.path, mapOf(path to file))
        val uses = file.uses.filter { it.name in setOf("Account", "refresh") }
        assertEquals(5, uses.size)
        for (site in uses) {
            assertEquals(UsageKind.READ, site.kind)
            assertEquals(site.name, graph.definition(path, site.position)?.name)
        }
    }

    @Test
    fun arrowThisAndNestedClassesRespectCallbackBoundaries() {
        val path = root.resolve("use.ts").path
        val file =
            parse(
                path,
                """
                class Host {
                    run() {}
                    setup() {
                        register(() => this.run())
                        register(function () { this.run() })
                    }
                }
                register(() => {
                    class Local {
                        run() {}
                        start() { this.run() }
                    }
                })
                new Local().run()
                """.trimIndent(),
            )
        val graph = ScriptGraph(root.path, mapOf(path to file))
        val methods = file.declarations.filter { it.symbol.name == "run" }
        val sites = file.uses.filter { it.name == "run" }
        assertEquals(3, sites.size)
        assertEquals(methods.first().symbol, graph.definition(path, sites.first().position))
        assertEquals(
            "<arrow>",
            graph
                .calls(methods.first().symbol, true)
                .children
                .single()
                .target.name,
        )
        assertEquals(methods.last().symbol, graph.definition(path, sites[1].position))
        assertNull(graph.definition(path, sites.last().position))
    }

    @Test
    fun namedImportsTraverseOnlyUnambiguousStarBarrels() {
        val path = root.resolve("main.ts").path
        val source = root.resolve("api.ts").path
        val barrel = root.resolve("index.ts").path
        val file = parse(path, "import { run } from './index'; run()")
        val api = parse(source, "export function run() {}")
        val call = file.uses.last { it.name == "run" }

        fun definition(exports: String) =
            ScriptGraph(
                root.path,
                mapOf(path to file, source to api, barrel to parse(barrel, exports)),
            ).definition(path, call.position)
        assertEquals(source, definition("export * from './api'")?.filePath)
        assertNull(definition("export * from './api'; export * from './other'"))
        assertNull(definition("export * from './index'"))
    }

    @Test
    fun commonJsPrototypeMethodIsOwnedByTheConstructor() {
        val path = root.resolve("client.js").path
        val source = root.resolve("queue.js").path
        val file = parse(path, "const {Queue} = require('./queue'); const q = new Queue(); q['flush'](); q.local")
        val api =
            parse(
                source,
                "function Queue() { const local = 1 }\n" +
                    "Queue.prototype.flush = function () {}\nmodule.exports = {Queue}",
            )
        val graph = ScriptGraph(root.path, mapOf(path to file, source to api))
        val target = assertNotNull(graph.definition(path, file.uses.single { it.name == "flush" }.position))
        assertEquals(source, target.filePath)
        assertEquals("Queue.flush", target.qualifiedName)
        assertNull(graph.definition(path, file.uses.single { it.name == "local" }.position))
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
            val references = graph.usages(target, provider)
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
