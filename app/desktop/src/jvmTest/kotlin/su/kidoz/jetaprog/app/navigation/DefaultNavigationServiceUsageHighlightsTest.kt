package su.kidoz.jetaprog.app.navigation

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlightKind
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.server.EmbeddedLspServer
import su.kidoz.jetaprog.lsp.server.EmbeddedServerRegistry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Highlight Usages in File could only ask the embedded language servers, so it found
 * nothing in the languages an external server (gopls, jdtls, ...) takes care of.
 */
class DefaultNavigationServiceUsageHighlightsTest {
    private val embeddedServer = mockk<EmbeddedLspServer>()
    private val embeddedRegistry = mockk<EmbeddedServerRegistry>()
    private val fileSystem = mockk<FileSystem>(relaxed = true)
    private val file = "/w/main.go"
    private val caret = TextPosition(1, 1)

    @BeforeTest
    fun setUp() {
        coEvery { embeddedRegistry.getServer("go") } returns embeddedServer
        coEvery { embeddedServer.documentHighlight(any()) } returns emptyList()
    }

    @Test
    fun theEmbeddedServersHighlightsAreKeptWithTheirKind() =
        runTest {
            coEvery { embeddedServer.documentHighlight(any()) } returns
                listOf(highlight(3, LspDocumentHighlightKind.Write))

            val highlights = service().getUsageHighlights(file, caret)

            assertEquals(3, highlights.single().startLine)
            assertEquals(7, highlights.single().endColumn)
            assertEquals(UsageKind.WRITE, highlights.single().kind)
        }

    @Test
    fun fileUsagesKeepProviderAccessKindsWithoutRequestingProjectReferences() =
        runTest {
            val write = highlight(2, LspDocumentHighlightKind.Write)
            coEvery { embeddedServer.documentHighlight(any()) } returns
                listOf(write, write, highlight(4, LspDocumentHighlightKind.Read))
            val result = checkNotNull(service().findUsages(file, caret, SearchScope.FILE))
            assertEquals(2, result.totalCount)
            assertEquals(
                listOf(UsageKind.WRITE, UsageKind.READ),
                result.groups
                    .single()
                    .usages
                    .map { it.usageKind },
            )
            coVerify(exactly = 0) { embeddedServer.references(any()) }
        }

    @Test
    fun externalServersAnswerWhenTheEmbeddedServerHasNothing() =
        runTest {
            val registry = mockk<LanguageRegistry>()
            coEvery { registry.provideDocumentHighlights("go", "file:///w/main.go", caret) } returns
                listOf(highlight(5, LspDocumentHighlightKind.Read))

            val highlights = service(registry = registry).getUsageHighlights(file, caret)

            assertEquals(5, highlights.single().startLine)
            assertEquals(UsageKind.READ, highlights.single().kind)
        }

    @Test
    fun externalServersAreNotAskedOnceTheEmbeddedServerAnswered() =
        runTest {
            val registry = mockk<LanguageRegistry>()
            coEvery { embeddedServer.documentHighlight(any()) } returns listOf(highlight(3, null))

            val highlights = service(registry = registry).getUsageHighlights(file, caret)

            assertEquals(3, highlights.single().startLine)
            coVerify(exactly = 0) { registry.provideDocumentHighlights(any(), any(), any()) }
        }

    private fun service(registry: LanguageRegistry? = null) =
        DefaultNavigationService(
            lspClient = null,
            fileSystem = fileSystem,
            embeddedServerRegistry = embeddedRegistry,
            workspacePath = "/w",
            languageRegistryProvider = { registry },
            liveContent = { "package main" },
        )

    private fun highlight(
        line: Int,
        kind: LspDocumentHighlightKind?,
    ) = LspDocumentHighlight(range = LspRange(LspPosition(line, 2), LspPosition(line, 7)), kind = kind)
}
