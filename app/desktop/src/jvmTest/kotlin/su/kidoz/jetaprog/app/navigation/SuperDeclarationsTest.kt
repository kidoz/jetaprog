package su.kidoz.jetaprog.app.navigation

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.DocumentSymbolParams
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyIncomingCall
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyItem
import su.kidoz.jetaprog.lsp.protocol.LspCallHierarchyOutgoingCall
import su.kidoz.jetaprog.lsp.protocol.LspDocumentSymbol
import su.kidoz.jetaprog.lsp.protocol.LspLocation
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
    fun implementationOnlyProviderKeepsTheRelationAndRemovesSelfAndDuplicates() =
        runTest {
            val declaration = LspLocation("file://$file", range(1))
            val concrete = LspLocation("file:///w/concrete.go", range(8))
            coEvery { server.prepareTypeHierarchy(any()) } returns emptyList()
            coEvery { server.definition(any()) } returns listOf(declaration)
            coEvery { server.implementation(any()) } returns listOf(declaration, concrete, concrete)
            val node = checkNotNull(service.getTypeHierarchy(file, TextPosition(1, 0))).children.single()
            assertTrue(node.isImplementation)
            assertEquals(8, node.target.position.line)
        }

    @Test
    fun csharpOverloadUsesTheImplementationLocationInsteadOfTheFirstMatchingName() =
        runTest {
            val path = "/w/main.cs"
            val owner = type("Child", path, 1)
            val base = type("Base", "/w/base.cs", 5)
            coEvery { registry.getServer(any()) } returns server
            coEvery { server.prepareTypeHierarchy(any()) } returns listOf(owner)
            coEvery { server.typeHierarchySupertypes(any()) } returns listOf(base)
            coEvery { server.documentSymbol(any()) } coAnswers {
                if (firstArg<DocumentSymbolParams>().textDocument.uri.endsWith("main.cs")) {
                    listOf(outline(owner, method("Read", 2)))
                } else {
                    listOf(outline(base, method("Read", 6), method("Read", 9)))
                }
            }
            coEvery { server.implementation(any()) } returns listOf(LspLocation("file://$path", range(4)))
            coEvery { server.implementation(match { it.position.line == 9 }) } returns
                listOf(LspLocation("file://$path", range(2)))
            assertEquals(9, service.getSuperSymbol(path, TextPosition(2, 1))?.position?.line)
            coEvery { server.implementation(any()) } coAnswers {
                kotlinx.coroutines.delay(1000)
                emptyList()
            }
            val choices = service.getSuperSymbols(path, TextPosition(2, 1))
            assertEquals(listOf(6, 9), choices.map { it.position.line })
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

    @Test
    fun choosingAnOverloadKeepsOpaqueProviderStateAndBothCallSites() =
        runTest {
            fun call(
                name: String,
                line: Int,
            ) = LspCallHierarchyItem(
                name,
                LspSymbolKind.Function,
                uri = "file://$file",
                range = range(line),
                selectionRange = range(line),
                data = JsonPrimitive(line),
            )
            val first = call("Read", 1)
            val second = call("Read", 4)
            val caller = call("Twice", 8)
            coEvery { server.prepareCallHierarchy(any()) } returns listOf(first, second)
            coEvery { server.callHierarchyIncomingCalls(match { it.item == second }) } returns
                listOf(
                    LspCallHierarchyIncomingCall(caller, listOf(range(9))),
                    LspCallHierarchyIncomingCall(caller, listOf(range(10))),
                )
            coEvery { server.callHierarchyOutgoingCalls(match { it.item == caller }) } returns
                listOf(LspCallHierarchyOutgoingCall(second, listOf(range(9), range(10))))
            val choices = checkNotNull(service.getCallHierarchy(file, TextPosition(1, 0)))
            assertTrue(choices.chooseRoot)
            val result =
                checkNotNull(
                    choices.children
                        .last()
                        .expand
                        ?.invoke(true),
                )
            val node = result.children.single()
            assertEquals(listOf(9, 10), node.callSites.map { it.start.line })
            assertEquals(
                2,
                node.expand
                    ?.invoke(false)
                    ?.children
                    ?.single()
                    ?.callSites
                    ?.size,
            )
            coVerify(exactly = 1) { server.prepareCallHierarchy(any()) }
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
