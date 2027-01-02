package su.kidoz.jetaprog.editor.navigation.index

import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.UsageKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The index-backed fallbacks used to be decorative: Go to File matched symbol
 * names, Go to Definition only resolved with the caret already on a declaration,
 * and Find Usages listed same-named declarations instead of occurrences.
 */
class IndexedNavigationFallbackTest {
    private val greeter =
        """
        public class Greeter {
            public String greet(String name) { return "hi " + name; }
        }
        """.trimIndent()

    private val main =
        """
        public class Main {
            public void run() { new Greeter().greet("x"); }
        }
        """.trimIndent()

    private val files = mapOf("/w/Greeter.java" to greeter, "/w/Main.java" to main)

    private val contentProvider =
        object : FileContentProvider {
            override fun getOffset(
                filePath: String,
                position: TextPosition,
            ): Int? {
                val lines = files[filePath]?.split('\n') ?: return null
                return lines.take(position.line).sumOf { it.length + 1 } + position.column
            }

            override fun getPosition(
                filePath: String,
                offset: Int,
            ): TextPosition? = null

            override fun getContent(filePath: String): String? = files[filePath]
        }

    private fun service(): IndexedNavigationService {
        val index = InMemorySymbolIndex()
        val indexer = SymbolIndexer(index).apply { registerExtractor(JavaSymbolExtractor()) }
        files.forEach { (path, content) -> indexer.indexFile(path, content) }
        return IndexedNavigationService(symbolIndex = index, fileContentProvider = contentProvider)
    }

    @Test
    fun csharpFallbackOffersAllPartialDeclarationsAndExcludesTheSite() =
        runTest {
            val sources =
                mapOf(
                    "/w/Main.cs" to "class Main { Greeter value; }",
                    "/w/Part1.cs" to "public partial class Greeter {}",
                    "/w/Part2.cs" to "public partial class Greeter {}",
                    "/w/web.ts" to "class Greeter {}",
                )
            val provider =
                object : FileContentProvider by contentProvider {
                    override fun getContent(filePath: String): String? = sources[filePath]

                    override fun getOffset(
                        filePath: String,
                        position: TextPosition,
                    ): Int = position.column
                }
            val index = InMemorySymbolIndex()
            val indexer =
                SymbolIndexer(index).apply {
                    registerExtractor(CSharpSymbolExtractor())
                    registerExtractor(TypeScriptSymbolExtractor())
                }
            sources.forEach { (path, text) -> indexer.indexFile(path, text) }
            val service = IndexedNavigationService(index, fileContentProvider = provider)
            val point = TextPosition(0, 14)
            val answers = service.getDefinitions("/w/Main.cs", point)
            assertEquals(listOf("/w/Part1.cs", "/w/Part2.cs"), answers.map { it.filePath })
            assertEquals(listOf(true, true), answers.map { it.approximate })
            assertEquals(null, service.getDefinition("/w/Main.cs", point))
            val hits = assertNotNull(service.findUsages("/w/Main.cs", point))
            assertEquals(3, hits.totalCount)
        }

    @Test
    fun goToFileMatchesFileNames() =
        runTest {
            val results = service().searchFiles("Greet", limit = 10)

            assertEquals(listOf("/w/Greeter.java"), results.map { it.target.filePath })
        }

    @Test
    fun goToDefinitionResolvesAUseByName() =
        runTest {
            val column = main.split('\n')[1].indexOf("greet(")

            val target = service().getDefinition("/w/Main.java", TextPosition(1, column))

            assertNotNull(target)
            assertEquals("greet", target.name)
            assertEquals("/w/Greeter.java", target.filePath)
        }

    @Test
    fun getDefinitionsOffersTheFallbackTarget() =
        runTest {
            val column = main.split('\n')[1].indexOf("greet(")

            val targets = service().getDefinitions("/w/Main.java", TextPosition(1, column))

            assertEquals("greet", targets.single().name)
        }

    @Test
    fun findUsagesListsOccurrencesAcrossIndexedFiles() =
        runTest {
            val column = greeter.split('\n')[1].indexOf("greet(")

            val result = service().findUsages("/w/Greeter.java", TextPosition(1, column))

            assertNotNull(result)
            assertEquals(2, result.totalCount)
            val byFile = result.groups.associate { it.filePath to it.usages.single().usageKind }
            assertEquals(UsageKind.DEFINITION, byFile["/w/Greeter.java"])
            assertEquals(UsageKind.UNKNOWN, byFile["/w/Main.java"])
        }

    @Test
    fun anExactMatchLateInAFileAndClassesBeyondTheFirstPageAreReachable() =
        runTest {
            val path = "/w/Main.java"
            val index = InMemorySymbolIndex()
            val functions = List(80) { IndexedSymbol("Read$it", "Read$it", NavigationSymbolKind.FUNCTION, path, it) }
            val exact = IndexedSymbol("Read", "Read", NavigationSymbolKind.FUNCTION, path, 90)
            val type = IndexedSymbol("ReaderFactory", "ReaderFactory", NavigationSymbolKind.CLASS, path, 100)
            index.indexFile(path, functions + exact + type)
            assertEquals(exact, index.findByPattern("Read", limit = 1).single().symbol)
            assertEquals(
                type.name,
                IndexedNavigationService(index)
                    .searchClasses("Read", limit = 1)
                    .single()
                    .target.name,
            )
            val initials = index.findByPattern("RF").single()
            assertEquals(listOf(IndexRange(0, 1), IndexRange(6, 7)), initials.matchRanges)
        }

    @Test
    fun fileUsagesRespectIdentifierBoundariesIndentationAndTheResultCap() =
        runTest {
            val line = "    greetø greet_more greet greet()"
            val provider =
                object : FileContentProvider by contentProvider {
                    override fun getContent(filePath: String): String = (line + "\r\n").repeat(300)
                }
            val nav = IndexedNavigationService(InMemorySymbolIndex(), fileContentProvider = provider)
            val column = line.lastIndexOf("greet")
            val result = assertNotNull(nav.findUsages("/w/Main.java", TextPosition(1, column), SearchScope.FILE))
            val usages = result.groups.single().usages
            assertEquals(500, usages.size)
            assertEquals(TextPosition(249, column), usages.last().target.position)
            for (hit in usages) {
                assertEquals("greet", hit.contextLine.substring(hit.columnRange.toIntRange()))
            }
            val singleFile =
                service().findUsages(
                    "/w/Main.java",
                    TextPosition(1, main.lines()[1].indexOf("greet")),
                    SearchScope.FILE,
                )
            assertEquals(1, singleFile?.totalCount)
        }

    @Test
    fun boundedPagesMatchACompleteStableSortAcrossFiles() =
        runTest {
            val index = InMemorySymbolIndex()
            val symbols =
                List(420) { i ->
                    val path = "/w/Source" + i / 42 + ".kt"
                    val name = listOf("ReadBuffer", "Reader", "FileReader", "RecordBatch", "read", "readBytes")[i % 6]
                    IndexedSymbol(name, name, NavigationSymbolKind.FUNCTION, path, i)
                }
            symbols.groupBy { it.filePath }.forEach { (path, file) -> index.indexFile(path, file) }
            for (query in listOf("Re", "read", "RB", "rdb", "fr", "missing")) {
                val matcher = PatternMatcher(query)
                val ranked =
                    symbols
                        .mapNotNull { symbol ->
                            val match = matcher.match(symbol.name) ?: return@mapNotNull null
                            IndexedSymbolMatch(symbol, match.score, match.ranges)
                        }.sorted()
                for (limit in listOf(0, 1, 30, 71, 420)) {
                    assertEquals(ranked.take(limit), index.findByPattern(query, limit = limit))
                }
            }
        }
}
