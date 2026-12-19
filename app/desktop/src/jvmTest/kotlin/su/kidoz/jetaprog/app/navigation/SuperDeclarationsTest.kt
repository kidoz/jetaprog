package su.kidoz.jetaprog.app.navigation

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbol
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSymbolKind
import su.kidoz.jetaprog.lsp.protocol.LspTypeHierarchyItem
import su.kidoz.jetaprog.lsp.server.EmbeddedLspServer
import su.kidoz.jetaprog.lsp.server.EmbeddedServerRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuperDeclarationsTest {
    private val server = mockk<EmbeddedLspServer>()
    private val registry = mockk<EmbeddedServerRegistry>()
    private val file = "/w/main.go"
    private val parent = type("Parent", "/w/base.go", 5)
    private val child = type("Child", file, 1)
    private val service =
        DefaultNavigationService(
            lspClient = null,
            fileSystem = mockk(relaxed = true),
            embeddedServerRegistry = registry,
            workspacePath = "/w",
        )

    init {
        coEvery { registry.getServer("go") } returns server
        coEvery { server.prepareTypeHierarchy(any()) } returns listOf(child)
        coEvery { server.typeHierarchySupertypes(any()) } returns listOf(parent, parent)
        coEvery { server.documentSymbol(any()) } coAnswers {
            if (firstArg<DocumentSymbolParams>().textDocument.uri.endsWith("main.go")) {
                listOf(outline(child, method("Read", 2), method("Write", 3)))
            } else {
                listOf(
                    outline(type("Other", "/w/base.go", 1), method("Write", 2)),
                    outline(parent, method("Read", 6), method("Read", 9)),
                )
            }
        }
    }

    @Test
    fun classJumpsToDirectParentWithoutRequestingSubtypes() =
        runTest {
            val result = service.getSuperSymbol(file, TextPosition(1, 2))
            assertEquals("Parent", result?.name)
            assertTrue(result?.filePath.orEmpty().endsWith("base.go"))
            coVerify(exactly = 0) { server.typeHierarchySubtypes(any()) }
        }

    @Test
    fun methodQueriesItsOwnerAndPreservesOverloadsWithoutChoosingArbitrarily() =
        runTest {
            val caret = TextPosition(2, 1)
            assertEquals(listOf(6, 9), service.getSuperSymbols(file, caret).map { it.position.line })
            coVerify { server.prepareTypeHierarchy(match { it.position == LspPosition(1, 0) }) }
            assertNull(service.getSuperSymbol(file, caret))
        }

    @Test
    fun methodInUnrelatedTypeDoesNotCountAsASuperDeclaration() =
        runTest {
            assertTrue(service.getSuperSymbols(file, TextPosition(3, 1)).isEmpty())
        }

    private fun outline(
        item: LspTypeHierarchyItem,
        vararg children: LspDocumentSymbol,
    ) = LspDocumentSymbol(
        item.name,
        kind = item.kind,
        range = item.range,
        selectionRange = item.selectionRange,
        children = children.toList(),
    )

    private fun type(
        name: String,
        path: String,
        line: Int,
    ) = LspTypeHierarchyItem(
        name,
        kind = LspSymbolKind.Class,
        uri = "file://$path",
        range = range(line),
        selectionRange = range(line),
    )

    private fun method(
        name: String,
        line: Int,
    ) = LspDocumentSymbol(name, kind = LspSymbolKind.Method, range = range(line), selectionRange = range(line))

    private fun range(line: Int) = LspRange(LspPosition(line, 0), LspPosition(line, 4))
}
