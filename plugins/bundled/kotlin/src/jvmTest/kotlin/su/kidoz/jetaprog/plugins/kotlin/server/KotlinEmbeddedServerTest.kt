package su.kidoz.jetaprog.plugins.kotlin.server

import kotlinx.coroutines.runBlocking
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.lsp.protocol.DidOpenTextDocumentParams
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspSymbolKind
import su.kidoz.jetaprog.lsp.protocol.TextDocumentIdentifier
import su.kidoz.jetaprog.lsp.protocol.TextDocumentItem
import su.kidoz.jetaprog.lsp.protocol.TextDocumentPositionParams
import su.kidoz.jetaprog.lsp.protocol.WorkspaceSymbolParams
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzer
import su.kidoz.jetaprog.plugins.kotlin.analysis.LazyKotlinSemanticAnalyzer
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KotlinEmbeddedServerTest {
    private lateinit var projectDir: File
    private lateinit var symbolIndex: KotlinSymbolIndex
    private lateinit var server: KotlinEmbeddedServer

    @BeforeTest
    fun setUp() {
        projectDir = createTempDirectory("kotlin-server-test").toFile()
        File(projectDir, "Greeter.kt").writeText(
            """
            package sample

            class Greeter {
                fun greet(name: String): String = "Hello, ${'$'}name"
            }
            """.trimIndent(),
        )
        File(projectDir, "Main.kt").writeText(
            """
            package sample

            fun main() {
                val greeter = Greeter()
                println(greeter.greet("world"))
            }
            """.trimIndent(),
        )
        symbolIndex = KotlinSymbolIndex()
        server = KotlinEmbeddedServer(symbolIndex)
    }

    @AfterTest
    fun tearDown() {
        projectDir.deleteRecursively()
    }

    private fun uriOf(fileName: String): String = fileUri(File(projectDir, fileName).absolutePath)

    @Test
    fun `definition resolves reference across files`() =
        runBlocking {
            symbolIndex.indexDirectory(projectDir.absolutePath)

            // Cursor on "Greeter" in `val greeter = Greeter()` (line 3, column 19)
            val locations =
                server.definition(
                    TextDocumentPositionParams(
                        textDocument = TextDocumentIdentifier(uriOf("Main.kt")),
                        position = LspPosition(3, 19),
                    ),
                )

            assertEquals(1, locations.size)
            assertEquals(uriOf("Greeter.kt"), locations.first().uri)
            assertEquals(
                2,
                locations
                    .first()
                    .range.start.line,
            )
        }

    @Test
    fun `documentSymbol returns hierarchical outline and self-indexes`() =
        runBlocking {
            // No explicit indexing: the server should index the file on demand.
            val symbols =
                server.documentSymbol(
                    DocumentSymbolParams(textDocument = TextDocumentIdentifier(uriOf("Greeter.kt"))),
                )

            val greeter = symbols.single { it.name == "Greeter" }
            assertEquals(LspSymbolKind.Class, greeter.kind)
            val childNames = greeter.children.orEmpty().map { it.name }
            assertTrue("greet" in childNames, "expected greet nested under Greeter, got $childNames")
        }

    @Test
    fun `workspaceSymbol returns indexed declarations with kinds and containers`() =
        runBlocking {
            symbolIndex.indexDirectory(projectDir.absolutePath)

            val symbols = server.workspaceSymbol(WorkspaceSymbolParams("greet"))

            val greeter = symbols.single { it.name == "Greeter" }
            assertEquals(LspSymbolKind.Class, greeter.kind)
            assertEquals(uriOf("Greeter.kt"), greeter.location.uri)

            val greet = symbols.single { it.name == "greet" }
            assertEquals(LspSymbolKind.Function, greet.kind)
            assertEquals("Greeter", greet.containerName)
        }

    @Test
    fun `workspaceSymbol ignores a blank query`() =
        runBlocking {
            symbolIndex.indexDirectory(projectDir.absolutePath)

            assertTrue(server.workspaceSymbol(WorkspaceSymbolParams("  ")).isEmpty())
        }

    @Test
    fun `hover returns declaration preview with qualified name`() =
        runBlocking {
            symbolIndex.indexDirectory(projectDir.absolutePath)

            // Cursor on the "Greeter" class name declaration (line 2, column 6)
            val hover =
                server.hover(
                    TextDocumentPositionParams(
                        textDocument = TextDocumentIdentifier(uriOf("Greeter.kt")),
                        position = LspPosition(2, 6),
                    ),
                )

            assertNotNull(hover, "expected hover for Greeter")
            assertTrue("sample.Greeter" in hover.contents.value, "expected fqName in hover: ${hover.contents.value}")
            assertTrue("class Greeter" in hover.contents.value, "expected declaration in hover")
        }

    @Test
    fun `documentHighlight marks all identifier occurrences in the file`() =
        runBlocking {
            symbolIndex.indexDirectory(projectDir.absolutePath)

            // Cursor on "greeter" in `val greeter = Greeter()` (line 3, column 8)
            val highlights =
                server.documentHighlight(
                    TextDocumentPositionParams(
                        textDocument = TextDocumentIdentifier(uriOf("Main.kt")),
                        position = LspPosition(3, 8),
                    ),
                )

            // `greeter` appears on line 3 (declaration) and line 4 (call receiver);
            // the whole-word match must not include "Greeter".
            assertEquals(listOf(3, 4), highlights.map { it.range.start.line })
        }

    @Test
    fun `local definition becomes available after classpath import without reopening the file`() =
        runBlocking {
            val stdlibPath =
                File(
                    Unit::class.java.protectionDomain.codeSource.location
                        .toURI(),
                ).absolutePath
            var classpath = emptyList<String>()
            val analyzer = LazyKotlinSemanticAnalyzer { classpath }
            val semanticServer = KotlinEmbeddedServer(symbolIndex, analyzer)
            try {
                val uri = uriOf("Calc.kt")
                semanticServer.didOpen(
                    DidOpenTextDocumentParams(
                        textDocument =
                            TextDocumentItem(
                                uri = uri,
                                languageId = "kotlin",
                                version = 1,
                                text = "fun compute(): Int {\n    val answer = 41\n    return answer + 1\n}\n",
                            ),
                    ),
                )

                // Cursor on "answer" in `return answer + 1` — a local the index cannot resolve.
                val request =
                    TextDocumentPositionParams(
                        textDocument = TextDocumentIdentifier(uri),
                        position = LspPosition(2, 11),
                    )
                assertTrue(semanticServer.definition(request).isEmpty())
                assertFalse(analyzer.isInitialized)
                classpath = listOf(stdlibPath)
                val locations = semanticServer.definition(request)
                assertTrue(analyzer.isInitialized)
                assertEquals(1, locations.size)
                assertEquals(uri, locations.first().uri)
                assertEquals(LspPosition(1, 8), locations.first().range.start)
                analyzer.clearCaches()
                assertEquals(locations, semanticServer.definition(request))
            } finally {
                analyzer.dispose()
            }
        }

    @Test
    fun `semantic analyzer disambiguates same-named methods across files`() =
        runBlocking {
            File(projectDir, "Alpha.kt").writeText(
                "package sample\n\nclass Alpha {\n    fun ping(): Int = 1\n}\n",
            )
            File(projectDir, "Beta.kt").writeText(
                "\uFEFFpackage sample\r\n\r\nclass Beta {\r\n    fun ping(): Int = 2\r\n}\r\n",
            )
            symbolIndex.indexDirectory(projectDir.absolutePath)

            val stdlibPath =
                File(
                    Unit::class.java.protectionDomain.codeSource.location
                        .toURI(),
                ).absolutePath
            val analyzer = KotlinSemanticAnalyzer(classpathProvider = { listOf(stdlibPath) })
            val semanticServer = KotlinEmbeddedServer(symbolIndex, analyzer)
            try {
                val uri = uriOf("Use.kt")
                semanticServer.didOpen(
                    DidOpenTextDocumentParams(
                        textDocument =
                            TextDocumentItem(
                                uri = uri,
                                languageId = "kotlin",
                                version = 1,
                                text =
                                    "package sample\r\n\r\nfun use(): Int {\r\n" +
                                        "    val b = Beta()\r\n    return b.ping()\r\n}\r\n",
                            ),
                    ),
                )

                // Cursor on "ping" in `b.ping()` — both Alpha and Beta declare ping();
                // only binding resolution can pick Beta's.
                val locations =
                    semanticServer.definition(
                        TextDocumentPositionParams(
                            textDocument = TextDocumentIdentifier(uri),
                            position = LspPosition(4, 13),
                        ),
                    )

                assertEquals(1, locations.size)
                assertEquals(uriOf("Beta.kt"), locations.first().uri)
                assertEquals(LspPosition(3, 8), locations.single().range.start)
                assertEquals(LspPosition(3, 12), locations.single().range.end)
            } finally {
                analyzer.dispose()
            }
        }

    @Test
    fun `didOpen keeps unsaved content for lookups`() =
        runBlocking {
            symbolIndex.indexDirectory(projectDir.absolutePath)
            val uri = uriOf("Main.kt")

            server.didOpen(
                DidOpenTextDocumentParams(
                    textDocument =
                        TextDocumentItem(
                            uri = uri,
                            languageId = "kotlin",
                            version = 1,
                            text = "fun other() {}\nval x = Greeter()",
                        ),
                ),
            )

            // Definition resolved against the in-memory content, not the file on disk.
            val locations =
                server.definition(
                    TextDocumentPositionParams(
                        textDocument = TextDocumentIdentifier(uri),
                        position = LspPosition(1, 10),
                    ),
                )

            assertEquals(1, locations.size)
            assertEquals(uriOf("Greeter.kt"), locations.first().uri)
        }

    /**
     * Smart completion reads an assignment target's declared type from the line its
     * definition lands on: a hover here describes only indexed symbols.
     */
    @Test
    fun `definition leads from an assignment target to its declaration`() =
        runBlocking {
            val stdlibPath =
                File(
                    Unit::class.java.protectionDomain.codeSource.location
                        .toURI(),
                ).absolutePath
            val analyzer = KotlinSemanticAnalyzer(classpathProvider = { listOf(stdlibPath) })
            val semanticServer = KotlinEmbeddedServer(symbolIndex, analyzer)
            try {
                val uri = uriOf("Order.kt")
                val text =
                    "class Order(val id: String) {\n" +
                        "    var total: Int = 0\n" +
                        "    fun add(amount: Int): Int {\n" +
                        "        val count: Int = 1\n" +
                        "        total = amount\n" +
                        "        return count + id.length\n" +
                        "    }\n" +
                        "}\n"
                semanticServer.didOpen(
                    DidOpenTextDocumentParams(
                        textDocument = TextDocumentItem(uri, "kotlin", 1, text),
                    ),
                )

                // Each use, and the name of the declaration it should lead to
                val targets =
                    listOf(
                        LspPosition(4, 8) to LspPosition(1, 8), // property `total`
                        LspPosition(4, 16) to LspPosition(2, 12), // parameter `amount`
                        LspPosition(5, 16) to LspPosition(3, 12), // local `count`
                        LspPosition(5, 24) to LspPosition(0, 16), // constructor property `id`
                    )
                for ((use, declaration) in targets) {
                    val locations =
                        semanticServer.definition(
                            TextDocumentPositionParams(TextDocumentIdentifier(uri), use),
                        )

                    assertEquals(1, locations.size, "definition at ${use.line}:${use.character}")
                    assertEquals(uri, locations.first().uri)
                    assertEquals(
                        declaration,
                        locations.first().range.start,
                        "definition at ${use.line}:${use.character}",
                    )
                }
            } finally {
                analyzer.dispose()
            }
        }

    /**
     * Smart completion reads a call argument's expected type off the declaration its
     * callee's definition lands on. The index alone resolves a call by name, so this
     * holds without a classpath as well as with the semantic analyzer.
     */
    @Test
    fun `definition leads from a call to the callee's declaration`() =
        runBlocking {
            val stdlibPath =
                File(
                    Unit::class.java.protectionDomain.codeSource.location
                        .toURI(),
                ).absolutePath
            val analyzer = KotlinSemanticAnalyzer(classpathProvider = { listOf(stdlibPath) })
            val servers =
                listOf(
                    "with the semantic analyzer" to KotlinEmbeddedServer(symbolIndex, analyzer),
                    "with the index alone" to KotlinEmbeddedServer(symbolIndex),
                )
            try {
                val uri = uriOf("Calls.kt")
                val text =
                    "class Renderer {\n" +
                        "    fun render(title: String, count: Int) {\n" +
                        "        render(\"x\", count)\n" +
                        "    }\n" +
                        "}\n" +
                        "\n" +
                        "fun pad(text: String, width: Int): String = text\n" +
                        "\n" +
                        "val padded = pad(\"a\", 1)\n" +
                        "val r = Renderer()\n"
                File(projectDir, "Calls.kt").writeText(text)
                symbolIndex.indexDirectory(projectDir.absolutePath)

                // Each callee at its call site, and the declaration name it should lead to
                val calls =
                    listOf(
                        LspPosition(2, 8) to LspPosition(1, 8), // method `render`
                        LspPosition(8, 13) to LspPosition(6, 4), // top-level function `pad`
                        LspPosition(9, 8) to LspPosition(0, 6), // constructor call `Renderer()`
                    )
                for ((how, server) in servers) {
                    server.didOpen(
                        DidOpenTextDocumentParams(
                            textDocument = TextDocumentItem(uri, "kotlin", 1, text),
                        ),
                    )
                    for ((call, declaration) in calls) {
                        val locations =
                            server.definition(
                                TextDocumentPositionParams(TextDocumentIdentifier(uri), call),
                            )

                        assertEquals(1, locations.size, "$how: definition at ${call.line}:${call.character}")
                        assertEquals(uri, locations.first().uri)
                        assertEquals(
                            declaration,
                            locations.first().range.start,
                            "$how: definition at ${call.line}:${call.character}",
                        )
                    }
                }
            } finally {
                analyzer.dispose()
            }
        }
}
