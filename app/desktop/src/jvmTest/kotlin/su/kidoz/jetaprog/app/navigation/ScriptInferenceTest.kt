package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.UsageKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptInferenceTest {
    private val root = "/project"

    private fun parse(
        path: String,
        code: String,
    ): ScriptFile {
        val file = assertNotNull(ScriptExtractor(path.endsWith(".py")).parse(path, code.trimIndent()))
        val record = ScriptRecordWriter()
        assertTrue(record.encode(file))
        return ScriptRecordReader(record.toByteArray(), ScriptNames()).decode(path).also { assertEquals(file, it) }
    }

    @Test
    fun pythonDiamondFollowsC3ForReceiversSuperAndInheritedFactories() {
        val path = "$root/main.py"
        val file =
            parse(
                path,
                """
                    class Base(object):
                        def load(self): pass
                        @classmethod
                        def create(cls): return cls()
                    class Left(Base): pass
                    class Right(Base):
                        def load(self): pass
                    class Both(Left, Right):
                        def run(self): super().load()
                    class Factory:
                        @staticmethod
                        def make(): return Both()
                    item = Both.create()
                    item.load()
                    Both.create().load()
                    Factory.make().load()
                    Both().load()
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val expected = file.declarations.single { it.symbol.qualifiedName == "Right.load" }.symbol
        val sites = file.uses.filter { it.name == "load" }
        assertEquals(5, sites.size)
        for (site in sites) assertEquals(expected, graph.definition(path, site.position), site.toString())
        assertEquals(
            listOf("Left", "Right"),
            graph.supers(file.declarations.single { it.symbol.name == "Both" }.symbol).map { it.name },
        )
        assertEquals(5, graph.calls(expected, true).children.sumOf { it.callSites.size })
    }

    @Test
    fun twoInheritedPathsReportOneOverriddenMethod() {
        val path = "$root/main.py"
        val file =
            parse(
                path,
                """
                    class Base:
                        def run(self): pass
                    class Left(Base): pass
                    class Right(Base): pass
                    class Child(Left, Right):
                        def run(self): pass
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val (base, child) = file.declarations.map { it.symbol }.filter { it.name == "run" }
        assertEquals(listOf(base), graph.supers(child))
        assertEquals(listOf(child), graph.implementations(base))
    }

    @Test
    fun unknownDecoratorsAndInvalidLinearizationsHaveNoInferredTarget() {
        val path = "$root/main.py"
        val file =
            parse(
                path,
                """
                    class A:
                        def load(self): pass
                    class B: pass
                    class X(A, B): pass
                    class Y(B, A): pass
                    class Conflict(X, Y): pass
                    class Cycle(Cycle, A): pass
                    class Unknown(Lost, A): pass
                    class Dynamic(mixin(), A): pass
                    class Factory:
                        @replace
                        def make(cls): return A()
                    Conflict().load()
                    Cycle().load()
                    Unknown().load()
                    Dynamic().load()
                    Factory.make().load()
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val sites = file.uses.filter { it.name == "load" }
        assertEquals(5, sites.size)
        for (site in sites) assertNull(graph.definition(path, site.position))
    }

    @Test
    fun aliasDefinitionsStayLexicalAndOnlyInvocationsCountAsCalls() {
        for (ext in listOf("py", "js", "ts")) {
            val path = "$root/main.$ext"
            val code =
                if (ext == "py") {
                    """
                        class Item:
                            def load(self): pass
                        def run():
                            Alias = Item
                            item = Alias()
                            copy = item
                            callback = getattr(copy, 'load')
                            saved = callback
                            saved()
                            callback()
                    """
                } else {
                    """
                        class Item { load() {} }
                        function run() {
                            const Alias = Item
                            const item = new Alias()
                            const copy = item
                            const callback = copy['load']
                            const saved = callback
                            saved()
                            callback()
                        }
                    """
                }
            val file = parse(path, code)
            val graph = ScriptGraph(root, mapOf(path to file))

            fun symbol(name: String) = file.declarations.single { it.symbol.name == name }.symbol
            val read = file.uses.single { it.name == "load" }
            assertEquals(UsageKind.READ, read.kind)
            assertEquals(symbol("load"), graph.definition(path, read.position))
            val calls = file.uses.filter { it.kind == UsageKind.CALL && it.name in setOf("saved", "callback") }
            for (call in calls) {
                assertEquals(symbol(call.name), graph.definition(path, call.position))
                val hierarchy = assertNotNull(graph.calls(path, call.position, callers = true))
                assertEquals("load", hierarchy.target.name)
                assertEquals(
                    2,
                    hierarchy.children
                        .single()
                        .callSites.size,
                )
            }
            val incoming = graph.calls(symbol("load"), true).children.single()
            assertEquals("run", incoming.target.name)
            assertEquals(2, incoming.callSites.size)
            assertEquals(calls.map { it.position }, incoming.callSites.map { it.start })
            val outgoing = graph.calls(symbol("run"), false).children.single { it.target.name == "load" }
            assertEquals(incoming.callSites, outgoing.callSites)
        }
    }

    @Test
    fun droppedMemberReadsDoNotShiftLaterAliasesAndCyclesTerminate() {
        val path = "$root/main.js"
        val file =
            parse(
                path,
                """
                    class Item { load() {} }
                    const item = new Item()
                    item.load = other
                    const bad = item.load
                    const clean = new Item()
                    const good = clean.load
                    const a = b, b = a
                    let changed = clean.load
                    changed = other
                    function run() { bad(); good(); changed(); a() }
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val load = file.declarations.single { it.symbol.name == "load" }.symbol
        val use = file.uses.single { it.name == "good" }
        assertEquals(
            use.position,
            graph
                .calls(load, true)
                .children
                .single()
                .callSites
                .single()
                .start,
        )
    }

    @Test
    fun missingAndLiveBindingsSurviveOnlyUnrelatedEdits() =
        runTest {
            val links = NavigationLinks(this, { error("Live bindings must stay in memory") })
            val path = "$root/main.js"
            val library = "$root/source.js"
            val main =
                parse(path, "import { run } from './source'\nconst callback = run\nfunction use() { callback() }")
            val source = parse(library, "export function run() {}")
            val postings = ScriptPostings()
            val query = LinkQuery(path, "use", 1, 17)
            val edits = mutableMapOf(path to main)

            fun graph() = ScriptGraph(root, edits.toMap(), postings, links)
            val first = graph()
            val position = TextPosition(1, 17)
            assertNull(first.definition(path, position))
            assertEquals(emptyList(), postings.binding(0, query))
            postings.replace("$root/other.js", null, main)
            assertEquals(emptyList(), postings.binding(1, query))
            postings.replace(library, null, source)
            edits[library] = source
            assertNull(postings.binding(2, query))
            val second = graph()
            val target = source.declarations.single().symbol
            assertEquals(target, second.definition(path, position))
            assertEquals(listOf(target), postings.binding(2, query))
            assertNull(links.lookup(query))
            assertEquals(
                "use",
                second
                    .calls(target, true)
                    .children
                    .single()
                    .target.name,
            )
            postings.replace(library, source, null)
            edits.remove(library)
            assertEquals(target, second.definition(path, position))
            assertNull(postings.binding(3, query))
            assertNull(graph().definition(path, position))
            assertNull(first.definition(path, position))
        }
}
