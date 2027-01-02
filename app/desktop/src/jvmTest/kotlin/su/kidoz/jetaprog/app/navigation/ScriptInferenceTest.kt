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
    fun pythonStaticMethodsCanBeCalledThroughSelfButDoNotBecomeInstanceOverrides() {
        val path = "$root/models.py"
        val file =
            parse(
                path,
                """
                    class Base:
                        def save(self): pass
                        @staticmethod
                        def normalize(): pass
                    class Record(Base):
                        def normalize(self): pass
                        def save(self): super(Record, self).save()
                    class Form(Base):
                        def clean(self): self.normalize()
                        def other(self): super(Base, self).save()
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val (base, child) = file.declarations.map { it.symbol }.filter { it.name == "normalize" }
        assertEquals(base, graph.definition(path, file.uses.single { it.name == "normalize" }.position))
        assertTrue(graph.supers(child).isEmpty())
        assertEquals(
            "clean",
            graph
                .calls(base, true)
                .children
                .single()
                .target.name,
        )
        val calls = file.uses.filter { it.name == "save" }
        assertEquals("Base.save", graph.definition(path, calls.first().position)?.qualifiedName)
        assertNull(graph.definition(path, calls.last().position))
    }

    @Test
    fun qualifiedBasesRetainTheirModuleAndReverseEdgesAfterEdits() {
        for (ext in listOf("py", "js", "ts")) {
            val parent = "$root/base.$ext"
            val child = "$root/item.$ext"
            val base = parse(parent, if (ext == "py") "class Base: pass" else "export class Base {}")
            val source =
                if (ext == "py") {
                    "import base as lib\nclass Item(lib.Base): pass"
                } else {
                    "import * as lib from './base'\nclass Item extends lib.Base {}"
                }
            val item = parse(child, source)
            val postings = ScriptPostings()
            val local = ScriptGraph(root, mapOf(child to item))
            assertTrue(parent in local.priorityCandidates(listOf(child)))
            val graph = ScriptGraph(root, mapOf(parent to base, child to item), postings)
            val symbol = base.declarations.single().symbol
            val sub = item.declarations.single().symbol
            assertEquals(listOf(symbol), graph.supers(sub))
            assertEquals(listOf(sub), graph.implementations(symbol))
            val use = item.uses.single { it.kind == UsageKind.INHERITANCE }
            assertEquals(symbol, graph.definition(child, use.position))
            val renamed = parse(child, source.replace("lib.Base", "lib.Other"))
            postings.replace(child, item, renamed)
            val updated = ScriptGraph(root, mapOf(parent to base, child to renamed), postings)
            assertTrue(updated.implementations(symbol).isEmpty())
            assertEquals(listOf(sub), graph.implementations(symbol))
        }
    }

    @Test
    fun writesAndReadsRemainDistinctAcrossTheArchive() {
        for (ext in listOf("js", "ts", "py")) {
            val path = "$root/main.$ext"
            val source =
                if (ext == "py") {
                    "count = 0\ncount += 1\nprint(count)"
                } else {
                    "let count = 0; count++; log(count)"
                }
            val file = parse(path, source)
            val graph = ScriptGraph(root, mapOf(path to file))
            val uses = file.uses.filter { it.name == "count" }
            assertEquals(listOf(UsageKind.WRITE, UsageKind.READ), uses.map { it.kind })
            for (use in uses) assertEquals(file.declarations.single().symbol, graph.definition(path, use.position))
        }
    }

    @Test
    fun decoratedModelMethodTracksFieldWritesCapturedReceiversAndShadowing() {
        val path = "$root/models.py"
        val source =
            """
            from django.db import models
            class Invoice(models.Model):
                label = models.CharField(max_length=100)
                def total(self): pass
                @transaction.atomic
                def save(self):
                    self.label = "saved"
                    print(self.label)
                    def notify():
                        self.total()
                    def shadow(self):
                        self.total()
            """.trimIndent()
        val file = parse(path, source)
        val graph = ScriptGraph(root, mapOf(path to file))
        val field = file.declarations.single { it.symbol.name == "label" }.symbol
        val provider = DiskFileContentProvider { source }
        val result = graph.usages(field, provider, setOf(path))
        assertEquals(
            listOf(UsageKind.DEFINITION, UsageKind.WRITE, UsageKind.READ),
            result.groups
                .single()
                .usages
                .map { it.usageKind },
        )
        val calls = file.uses.filter { it.name == "total" }
        assertEquals("Invoice.total", graph.definition(path, calls.first().position)?.qualifiedName)
        assertNull(graph.definition(path, calls.last().position))
    }

    @Test
    fun methodUsagesIncludeOnlyOverridesAndCallsWithinScope() {
        val base = "$root/base.ts"
        val child = "$root/child.ts"
        val text = "export class Base { read() {} }"
        val source = "import { Base } from './base'; class Child extends Base { read() { super.read() } }"
        val files = mapOf(base to parse(base, text), child to parse(child, source))
        val graph = ScriptGraph(root, files)
        val symbol =
            files
                .getValue(base)
                .declarations
                .last()
                .symbol
        val provider = DiskFileContentProvider { if (it == base) text else source }
        val result = graph.usages(symbol, provider, setOf(child))
        assertEquals(
            listOf(UsageKind.OVERRIDE, UsageKind.CALL),
            result.groups
                .single()
                .usages
                .map { it.usageKind },
        )
        assertEquals(3, graph.usages(symbol, provider).totalCount)
        assertTrue(result.approximate)
    }

    @Test
    fun pythonLambdaReferencesKeepTheirOwnCallSiteWithoutLeakingShadowedReceivers() {
        val path = "$root/forms.py"
        val file =
            parse(
                path,
                """
                    class Form:
                        def clean(self): pass
                        def install(self):
                            register(lambda item: self.clean() if item else None)
                            register(lambda self: self.clean())
                            register(lambda: (self.clean(), (self := other)))
                            register(lambda: [self.clean() for self in items])
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val (_, clean, install) = file.declarations.map { it.symbol }
        val call = file.uses.single { it.name == "clean" }
        assertEquals(clean, graph.definition(path, call.position))
        assertTrue(graph.calls(install, false).children.isEmpty())
        val caller = graph.calls(clean, true).children.single()
        assertEquals("<lambda>", caller.target.name)
        assertEquals(call.position, caller.callSites.single().start)
    }

    @Test
    fun genericAbstractSignaturesRetainCallsAndOverrides() {
        val path = "$root/base.ts"
        val file =
            parse(
                path,
                """
                    abstract class Base<T> {
                        protected abstract load(item: T): void;
                        run(item: T) { this.load(item) }
                    }
                    class Store extends Base<string> { protected load(item: string) {} }
                """,
            )
        val graph = ScriptGraph(root, mapOf(path to file))
        val (base, child) = file.declarations.map { it.symbol }.filter { it.name == "load" }
        assertEquals("Base.load", base.qualifiedName)
        assertEquals("Store.load", child.qualifiedName)
        assertEquals(listOf(child), graph.implementations(base))
        assertEquals(
            "run",
            graph
                .calls(base, true)
                .children
                .single()
                .target.name,
        )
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
