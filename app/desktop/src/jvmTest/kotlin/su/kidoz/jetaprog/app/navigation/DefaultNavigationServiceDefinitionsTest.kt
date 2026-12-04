package su.kidoz.jetaprog.app.navigation

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.server.EmbeddedLspServer
import su.kidoz.jetaprog.lsp.server.EmbeddedServerRegistry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.api.language.Location
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Go to Declaration used to keep only the first location a language server reported,
 * so an ambiguous reference silently jumped to an arbitrary declaration.
 */
class DefaultNavigationServiceDefinitionsTest {
    private val embeddedServer = mockk<EmbeddedLspServer>()
    private val embeddedRegistry = mockk<EmbeddedServerRegistry>()
    private val fileSystem = mockk<FileSystem>(relaxed = true)
    private val file = "/w/main.go"
    private val caret = TextPosition(1, 1)

    @BeforeTest
    fun setUp() {
        coEvery { embeddedRegistry.getServer("go") } returns embeddedServer
        coEvery { embeddedServer.definition(any()) } returns emptyList()
    }

    @Test
    fun everyLocationAnEmbeddedServerReportsIsOfferedAndTheFirstIsTheDefinition() =
        runTest {
            coEvery { embeddedServer.definition(any()) } returns listOf(location("/w/A.go", 3), location("/w/B.go", 8))

            val targets = service().getDefinitions(file, caret)

            assertEquals(listOf("/w/A.go", "/w/B.go"), targets.map { it.filePath })
            assertEquals(3, service().getDefinition(file, caret)?.position?.line)
        }

    @Test
    fun everyLocationTheRegistryReportsIsOffered() =
        runTest {
            val registry = mockk<LanguageRegistry>()
            coEvery { registry.provideDefinition(any(), any()) } returns
                listOf(
                    Location(uri = "file:///w/A.go", range = lineRange(3)),
                    Location(uri = "file:///w/B.go", range = lineRange(8)),
                )

            val targets = service(registry = registry).getDefinitions(file, caret)

            assertEquals(listOf("/w/A.go", "/w/B.go"), targets.map { it.filePath })
        }

    @Test
    fun externalClientLocationsAreKeptWhenNothingCloserAnswers() =
        runTest {
            val client = mockk<LspClient>()
            coEvery { client.definition(any()) } returns listOf(location("/w/A.go", 3), location("/w/B.go", 8))

            val targets = service(lspClient = client).getDefinitions(file, caret)

            assertEquals(listOf("/w/A.go", "/w/B.go"), targets.map { it.filePath })
        }

    @Test
    fun nothingFoundIsAnEmptyListAndNull() =
        runTest {
            val service = service()

            assertNull(service.getDefinition(file, caret))
            assertTrue(service.getDefinitions(file, caret).isEmpty())
        }

    private fun service(
        lspClient: LspClient? = null,
        registry: LanguageRegistry? = null,
    ) = DefaultNavigationService(
        lspClient = lspClient,
        fileSystem = fileSystem,
        embeddedServerRegistry = embeddedRegistry,
        workspacePath = "/w",
        languageRegistryProvider = { registry },
        // The registry path reads the document first; supply it instead of a file.
        liveContent = { "package main" },
    )

    private fun location(
        path: String,
        line: Int,
    ) = LspLocation(uri = "file://$path", range = LspRange(LspPosition(line, 0), LspPosition(line, 4)))

    private fun lineRange(line: Int) = TextRange(TextPosition(line, 0), TextPosition(line, 4))
}
