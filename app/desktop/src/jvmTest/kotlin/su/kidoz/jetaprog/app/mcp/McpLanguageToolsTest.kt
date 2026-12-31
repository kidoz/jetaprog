package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.MarkedString
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.protocol.LspHover
import su.kidoz.jetaprog.lsp.protocol.MarkupContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.language.SignatureInformation
import su.kidoz.jetaprog.plugins.support.LanguageRegistry
import su.kidoz.jetaprog.plugins.support.LanguageServerManager
import su.kidoz.jetaprog.plugins.support.LspLanguageServer
import su.kidoz.jetaprog.plugins.support.LspServerConfig
import su.kidoz.jetaprog.settings.SettingsService
import su.kidoz.jetaprog.settings.model.AllSettings
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpLanguageToolsTest {
    private val root = Files.createTempDirectory("mcp-language").toRealPath().toFile()
    private val file = root.resolve("main.cpp").apply { writeText("😀box\r\n") }
    private val uri = fileUri(file.path)
    private val session = mockk<ProjectSession>()
    private var current: ProjectSession? = session
    private val manager = mockk<LanguageServerManager>()
    private val settings = mockk<SettingsService>()
    private val registry = LanguageRegistry(manager, settings)
    private var editor: String? = null
    private val server = newProjectMcpServer(0)
    private val target = NavigationTarget("box", "box", NavigationSymbolKind.CLASS, file.path, TextPosition(0, 2))

    init {
        every { settings.getCurrentSettings() } returns AllSettings.DEFAULT
        every { session.projectPath } returns root.path
        every { session.languageRegistry } returns registry
        every { session.editorViewModel.state } returns MutableStateFlow(EditorState())
        every { session.editorViewModel.openDocumentContent(file.path) } answers { editor }
        registerIdeTools(server, JvmFileSystem(), { current }, compact = { true })
    }

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private suspend fun call(
        name: String = "get_hover",
        column: Int = 3,
        path: String = file.name,
        cursor: String? = null,
    ) = server.tools.execute(
        name,
        buildJsonObject {
            put("path", path)
            if (name != "document_symbols") {
                put("line", 1)
                put("column", column)
            }
            cursor?.let { put("cursor", it) }
        },
    )

    private fun ToolResult.data(): JsonObject = assertNotNull(assertIs<ToolResult.Success>(this).structuredContent)

    @Test
    fun nativeQueriesValidateCoordinatesAndBoundUntrustedDocumentation() =
        runBlocking {
            var requests = 0
            registry.registerHoverProvider("cpp", { document, position ->
                requests++
                assertEquals(file.readText(), document.getText())
                assertEquals(TextPosition(0, 2), position)
                val text = "List<Box> [open](command:doSomething) /private/secret " + "🌲".repeat(COMPACT_BYTES)
                Hover(listOf(MarkedString.Markdown(text)))
            })
            for (invalid in listOf(0, 2, 7, Int.MAX_VALUE)) assertIs<ToolResult.Error>(call(column = invalid))
            assertIs<ToolResult.Error>(call(path = "../other.cpp"))
            assertEquals(0, requests)
            val data = call().data()
            val text = data.getValue("text").jsonPrimitive.content
            assertContains(text, "List<Box>")
            assertFalse("command:" in text || "/private/" in text || '�' in text)
            assertTrue(text.encodeToByteArray().size <= COMPACT_BYTES)
            assertEquals("true", data["clipped"].toString())
            assertEquals("disk", data.getValue("source").jsonPrimitive.content)
            assertFalse("range" in data)
            registry.registerSignatureHelpProvider("cpp", { _, _, _ ->
                SignatureHelp(List(50) { SignatureInformation("box$it(List<Box>)") }, activeSignature = 1)
            })
            val help = call("signature_help").data()
            assertEquals(COMPACT_ROWS, help.getValue("signatures").jsonArray.size)
            assertEquals("1", help["activeSignature"].toString())
            assertEquals("true", help["clipped"].toString())
            assertFalse("activeParameter" in help)
        }

    @Test
    fun outlineKeepsChildrenAndRejectsAnOldCursorAndExternalLocations() =
        runBlocking {
            val members = (1..COMPACT_ROWS).map { StructureItem(target.copy(name = "child$it")) }
            coEvery { session.navigationService.getFileStructure(file.path) } returns
                listOf(StructureItem(target, children = members))
            val data = call("document_symbols").data()
            val rows = data.getValue("locations").jsonArray
            assertEquals(COMPACT_ROWS, rows.size)
            assertEquals("0", rows.first().jsonObject["depth"].toString())
            assertEquals("1", rows.last().jsonObject["depth"].toString())
            val cursor = data.getValue("nextCursor").jsonPrimitive.content
            assertContains(call("document_symbols", cursor = cursor).data().toString(), "child20")
            file.appendText("// edited")
            assertIs<ToolResult.Error>(call("document_symbols", cursor = cursor))
            val outside = target.copy(filePath = root.parentFile.resolve("outside.cpp").path)
            coEvery { session.navigationService.getTypeDefinition(file.path, target.position) } returns outside
            assertIs<ToolResult.Error>(call("go_to_type_definition"))
            coEvery { session.navigationService.getFileStructure(file.path) } returns listOf(StructureItem(outside))
            assertIs<ToolResult.Error>(call("document_symbols"))
            Unit
        }

    @Test
    fun dropsAnswersAfterEditsOrProjectSwitchAndPropagatesCancellation() =
        runBlocking {
            var onRequest: () -> Unit = { file.appendText("changed") }
            registry.registerHoverProvider("cpp", { _, _ ->
                onRequest()
                Hover(listOf(MarkedString.Markdown("old")))
            })
            assertIs<ToolResult.Error>(call())
            onRequest = { current = null }
            assertIs<ToolResult.Error>(call())
            current = session
            onRequest = { throw CancellationException("stopped") }
            assertFailsWith<CancellationException> { call() }
            Unit
        }

    @Test
    fun serverMustOwnTheExactSentRevisionThroughTheWholeRequest() =
        runBlocking {
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            val config = LspServerConfig("test", "cpp", emptyList(), documentScope = root.path)
            coEvery { manager.startServer(config, any()) } returns LspLanguageServer(config, client)
            val registration = registry.registerLspServer(config, fileUri(root.path))
            val original = file.readText()
            editor = original
            registry.notifyDocumentOpened(uri, "cpp", original)
            registry.routeDocuments("cpp", mapOf(uri to "another-root"))
            assertIs<ToolResult.Error>(call())
            registry.routeDocuments("cpp", mapOf(uri to root.path))
            editor = original + "x"
            assertIs<ToolResult.Error>(call())
            coVerify(exactly = 0) { client.hover(any()) }
            editor = original
            var during: suspend () -> Unit = {}
            coEvery { client.hover(any()) } coAnswers {
                during()
                LspHover(MarkupContent("plaintext", "hover"))
            }
            assertEquals(
                "hover",
                call()
                    .data()
                    .getValue("text")
                    .jsonPrimitive.content,
            )
            during = {
                registry.notifyDocumentChanged(uri, "cpp", original + "x")
                registry.notifyDocumentChanged(uri, "cpp", original)
            }
            assertIs<ToolResult.Error>(call())
            during = {
                registry.notifyDocumentClosed(uri, "cpp")
                registry.notifyDocumentOpened(uri, "cpp", original)
            }
            assertIs<ToolResult.Error>(call())
            during = { registration.dispose() }
            assertIs<ToolResult.Error>(call())
            Unit
        }
}
