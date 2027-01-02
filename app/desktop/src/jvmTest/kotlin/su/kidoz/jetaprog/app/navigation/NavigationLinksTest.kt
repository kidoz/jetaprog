package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinCrossFileDefinition
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinReference
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationLinksTest {
    private val root = createTempDirectory().toFile()
    private val archive = root.resolve("navigation.bin")
    private val source = root.resolve("client.ts").path
    private val barrel = root.resolve("bridge.ts").path
    private val library = root.resolve("library.ts").path
    private val code = "import { Base, run } from './bridge'\nexport class Child extends Base { work(){ run() } }"
    private val exports = "export { Base, run } from './library'"
    private val definitions = "export function run() {}\nexport class Base { work(){} }"
    private val position = TextPosition(1, code.substringAfter('\n').indexOf("run"))
    private val cache = ScriptCache { root.resolve("syntax.zip") }

    @AfterTest
    fun cleanup() {
        cache.close()
        root.deleteRecursively()
    }

    private fun ScriptIndex.add(
        path: String,
        text: String,
        live: Boolean = false,
    ) {
        val (key, data) =
            extract(
                path,
                IndexSource.Text(text),
                live,
                ScriptExtractor(File(path).extension in pythonSyntax.extensions),
            )
        publish(path, key, assertNotNull(data))
    }

    private suspend fun project(
        scope: CoroutineScope,
        links: NavigationLinks,
    ): ScriptIndex {
        links.prepare()
        return ScriptIndex(scope, cache, links).apply {
            add(library, definitions)
            add(barrel, exports)
            add(source, code)
        }
    }

    @Test
    fun reopenRestoresCrossFileCallsAndHierarchyAndTracksMissingCandidates() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            val index = project(backgroundScope, links)

            fun checkGraph(snapshot: ScriptGraph) {
                val run = assertNotNull(snapshot.definition(source, position))
                assertEquals(library, run.filePath)
                val call = snapshot.calls(run, true).children.single()
                assertEquals("work", call.target.name)
                assertEquals(position, call.callSites.single().start)
                val method =
                    assertNotNull(
                        snapshot.definition(source, TextPosition(1, code.substringAfter('\n').indexOf("work"))),
                    )
                assertEquals(library, snapshot.supers(method).single().filePath)
                val base = assertNotNull(snapshot.definition(library, TextPosition(1, 14)))
                assertEquals(source, snapshot.implementations(base).single().filePath)
            }
            checkGraph(index.snapshot(root.path))
            links.flush()
            index.clear()
            val reopened = NavigationLinks(backgroundScope, { archive })
            val next = project(backgroundScope, reopened)
            val old = next.snapshot(root.path)
            checkGraph(old)
            assertEquals(
                barrel,
                old
                    .modules(library, true)
                    ?.children
                    ?.single()
                    ?.target
                    ?.filePath,
            )
            assertTrue(reopened.hits >= 4)
            val hits = reopened.hits
            next.add(root.resolve("unrelated.ts").path, "export function run() {}")
            checkGraph(next.snapshot(root.path))
            assertTrue(reopened.hits >= hits + 4)
            val ambiguous = root.resolve("library.js").path
            next.add(ambiguous, definitions)
            assertTrue(
                next
                    .snapshot(root.path)
                    .modules(library, true)
                    ?.children
                    ?.isEmpty() == true,
            )
            assertEquals(
                barrel,
                old
                    .modules(library, true)
                    ?.children
                    ?.single()
                    ?.target
                    ?.filePath,
            )
            assertNull(next.snapshot(root.path).definition(source, position))
            checkGraph(old)
            next.remove(ambiguous)
            assertEquals(
                barrel,
                next
                    .snapshot(root.path)
                    .modules(library, true)
                    ?.children
                    ?.single()
                    ?.target
                    ?.filePath,
            )
            checkGraph(next.snapshot(root.path))
            next.add(library, definitions.replace("run", "sun"))
            assertNull(next.snapshot(root.path).definition(source, position))
            next.remove(barrel)
            assertNull(next.snapshot(root.path).definition(source, position))
            next.invalidateCache()
            assertFalse(archive.exists())
        }

    @Test
    fun anUnsavedAncestorCannotPublishEdgesAndADiskChangeCannotReuseThem() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            val index = project(backgroundScope, links)
            index.add(library, "// unsaved\n" + definitions, true)
            assertEquals(1, index.snapshot(root.path).definition(source, position)?.line)
            links.flush()
            assertFalse(archive.exists())
            index.add(library, definitions)
            assertEquals(0, index.snapshot(root.path).definition(source, position)?.line)
            links.flush()
            index.clear()
            val disk = NavigationLinks(backgroundScope, { archive })
            val changed = ScriptIndex(backgroundScope, cache, disk)
            changed.add(library, definitions.replace("run", "sun"))
            changed.add(source, code)
            changed.add(barrel, exports)
            disk.prepare()
            assertNull(changed.snapshot(root.path).definition(source, position))
            assertEquals(0, disk.hits)
            archive.writeText("interrupted")
            disk.clear()
            disk.prepare()
            assertNull(disk.lookup(LinkQuery(source, "use", position.line, position.column)))
        }

    @Test
    fun aliasConfigurationInvalidatesSavedTargetsAndModuleEdges() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            val index = project(backgroundScope, links)
            val another = root.resolve("another.ts").path
            index.add(another, definitions)
            index.add(source, code.replace("./bridge", "@lib"))

            fun configure(name: String) {
                root.resolve("tsconfig.json").writeText(
                    """{"compilerOptions":{"paths":{"@lib":["./$name"]}}}""",
                )
                index.settingsChanged()
            }

            fun checkTarget(expected: String) {
                val graph = index.snapshot(root.path)
                assertEquals(expected, graph.definition(source, position)?.filePath)
                assertEquals(
                    expected,
                    graph
                        .modules(source, false)
                        ?.children
                        ?.single()
                        ?.target
                        ?.filePath,
                )
            }

            configure("library")
            checkTarget(library)
            links.flush()
            links.clear()
            links.prepare()
            configure("another")
            checkTarget(another)
            assertEquals(0, links.hits)
        }

    @Test
    fun savedLiteralCallTracksTheIntermediateFactoryAfterReopen() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            val index = ScriptIndex(backgroundScope, cache, links)
            val client = "import { make } from './bridge'\nconst item = make()\nitem['work']()"
            val factory = "import { Base, More } from './library'\nexport function make() { return new Base() }"
            val types = "export class Base { work(){} }\nexport class More { work(){} }"
            index.add(library, types)
            index.add(barrel, factory)
            index.add(source, client)

            fun target() = index.snapshot(root.path).definition(source, TextPosition(2, 6))?.line

            links.prepare()
            assertEquals(0, target())
            links.flush()
            links.clear()
            links.prepare()
            assertEquals(0, target())
            assertEquals(1, links.hits)
            index.add(barrel, factory.replace("new Base", "new More"), live = true)
            assertEquals(1, target())
            index.add(barrel, factory)
            assertEquals(0, target())
            index.add(barrel, factory.replace("new Base", "new More"))
            assertEquals(1, target())
        }

    @Test
    fun savedCallbackFollowsEditedExportWithoutChangingAnOlderSnapshot() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            val index = ScriptIndex(backgroundScope, cache, links)
            val client = "import { action } from './bridge'\nfunction use() { action() }"
            val bridge = "import { first, second } from './library'\nexport const action = first"
            index.add(library, "export function first() {}\nexport function second() {}")
            index.add(barrel, bridge)
            index.add(source, client)
            links.prepare()

            fun called(snapshot: ScriptGraph): String {
                val caller = assertNotNull(snapshot.definition(source, TextPosition(1, 10)))
                return snapshot
                    .calls(caller, false)
                    .children
                    .single()
                    .target.name
            }
            val original = index.snapshot(root.path)
            assertEquals("first", called(original))
            links.flush()
            links.clear()
            links.prepare()
            assertEquals("first", called(original))
            assertTrue(links.hits > 0)
            index.add(barrel, bridge.replace("= first", "= second"), live = true)
            assertEquals("second", called(index.snapshot(root.path)))
            assertEquals("first", called(original))
            index.add(barrel, bridge)
            assertEquals("first", called(index.snapshot(root.path)))
        }

    @Test
    fun newPythonStubShadowsTheImplementationAfterAQuery() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            links.prepare()
            val index = ScriptIndex(backgroundScope, cache, links)
            val main = root.resolve("main.py").path
            val lib = root.resolve("lib.py").path
            val stub = lib + "i"
            index.add(main, "from lib import run\nrun()")
            index.add(lib, "def run(): pass")

            fun target() = index.snapshot(root.path).definition(main, TextPosition(1, 1))?.filePath
            assertEquals(lib, target())
            index.add(stub, "def run(): ...")
            assertEquals(stub, target())
            index.remove(stub)
            assertEquals(lib, target())
        }

    @Test
    fun boundedArchiveKeepsRecentQueriesAndRejectsChangedBytes() =
        runTest {
            val links = NavigationLinks(backgroundScope, { archive })
            links.prepare()

            fun query(offset: Int) = LinkQuery(source, "use", offset)

            fun add(offset: Int) {
                links.remember(LinkRecord(query(offset), "root", mapOf(source to "a"), listOf(LinkTarget(source, 1))))
            }
            repeat(4096, ::add)
            assertNotNull(links.lookup(query(0)))
            add(4096)
            assertNull(links.lookup(query(1)))
            links.flush()
            assertTrue(archive.length() in 1..4L * 1024 * 1024)
            links.clear()
            links.prepare()
            add(4097)
            assertNull(links.lookup(query(2)))
            assertNotNull(links.lookup(query(0)))
            val bytes = archive.readBytes()
            bytes[bytes.lastIndex - 1] = 0
            archive.writeBytes(bytes)
            links.clear()
            links.prepare()
            assertNull(links.lookup(query(0)))
        }

    @Test
    fun compilerDefinitionSurvivesReopenOnlyWithTheSameOrderedCandidates() =
        runTest {
            val file = root.resolve("Use.kt").apply { writeText("fun use() = run()") }
            val run = root.resolve("Run.kt").apply { writeText("fun run() {}") }
            val other = root.resolve("Other.kt").apply { writeText("fun run(x: Int) {}") }
            val lib = root.resolve("dep.jar").apply { writeText("aaa") }
            val context = listOf(run.path, other.path)
            val links = NavigationLinks(backgroundScope, { archive })
            val first = KotlinLinks(links) { listOf(lib.path) }
            val answer = KotlinCrossFileDefinition(run.path, 4, 7)
            val source = file.readText()
            assertEquals(answer, first.definition(file.path, source, 12, context) { answer })
            links.flush()
            val reopened = KotlinLinks(NavigationLinks(backgroundScope, { archive })) { listOf(lib.path) }
            assertEquals(answer, reopened.definition(file.path, source, 12, context) { error("compiler invoked") })
            assertNull(reopened.definition(file.path, source, 12, context.reversed()) { null })
            assertNull(reopened.definition(file.path, source + " ", 12, context) { null })
            other.writeText("fun sun(x: Int) {}")
            assertNull(reopened.definition(file.path, source, 12, context) { null })
            other.writeText("fun run(x: Int) {}")
            lib.writeText("bbb")
            assertNull(reopened.definition(file.path, source, 12, context) { null })
        }

    @Test
    fun kotlinReferencesNeedSavedSourcesAndIdenticalClasspathContents() =
        runTest {
            val file = root.resolve("Main.kt").apply { writeText("fun run() {}") }
            val lib = root.resolve("dep.jar").apply { writeText("aaa") }
            val expected = listOf(KotlinReference(null, 4, 7, true))
            val links = NavigationLinks(backgroundScope, { archive })
            val kotlin = KotlinLinks(links) { listOf(lib.path) }
            assertEquals(expected, kotlin.references(file.path, file.readText(), 4, emptyList()) { expected })
            links.flush()
            val other = KotlinLinks(NavigationLinks(backgroundScope, { archive })) { listOf(lib.path) }
            assertEquals(
                expected,
                other.references(file.path, file.readText(), 4, emptyList()) {
                    error("compiler invoked")
                },
            )
            assertNull(other.references(file.path, "fun sun() {}", 4, emptyList()) { null })
            lib.writeText("bbb")
            assertNull(other.references(file.path, file.readText(), 4, emptyList()) { null })
        }
}
