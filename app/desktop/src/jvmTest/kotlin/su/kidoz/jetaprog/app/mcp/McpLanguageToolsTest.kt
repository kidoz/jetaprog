package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.StructureItem
import su.kidoz.jetaprog.editor.navigation.UsageGroup
import su.kidoz.jetaprog.editor.navigation.UsageInfo
import su.kidoz.jetaprog.editor.navigation.UsageKind
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.lsp.client.LspClient
import su.kidoz.jetaprog.lsp.protocol.CompletionOptions
import su.kidoz.jetaprog.lsp.protocol.LspCommand
import su.kidoz.jetaprog.lsp.protocol.LspCompletionItem
import su.kidoz.jetaprog.lsp.protocol.LspCompletionList
import su.kidoz.jetaprog.lsp.protocol.LspDocumentHighlight
import su.kidoz.jetaprog.lsp.protocol.LspHover
import su.kidoz.jetaprog.lsp.protocol.LspLocation
import su.kidoz.jetaprog.lsp.protocol.LspPosition
import su.kidoz.jetaprog.lsp.protocol.LspRange
import su.kidoz.jetaprog.lsp.protocol.LspSymbolInformation
import su.kidoz.jetaprog.lsp.protocol.LspSymbolKind
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.lsp.protocol.MarkupContent
import su.kidoz.jetaprog.lsp.protocol.ServerCapabilities
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.api.language.CompletionItem
import su.kidoz.jetaprog.plugins.api.language.CompletionList
import su.kidoz.jetaprog.plugins.api.language.Hover
import su.kidoz.jetaprog.plugins.api.language.SignatureHelp
import su.kidoz.jetaprog.plugins.api.language.SignatureInformation
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.InlayHint
import su.kidoz.jetaprog.plugins.api.services.TextEdit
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
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { it !in disabled }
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
        depth: Int? = null,
        direction: String? = null,
    ) = server.tools.execute(
        name,
        buildJsonObject {
            put("path", path)
            if (name !in setOf("document_symbols", "lsp_status", "format_document", "inlay_hints")) {
                put("line", 1)
                put("column", column)
            }
            cursor?.let { put("cursor", it) }
            depth?.let { put("depth", it) }
            direction?.let { put("direction", it) }
        },
    )

    private fun ToolResult.data(): JsonObject = assertNotNull(assertIs<ToolResult.Success>(this).structuredContent)

    @Test
    fun outgoingCallsExpandOnlyWhenRequested() =
        runBlocking {
            val child = target.copy(name = "step", position = TextPosition(0, 3))
            val leaf = target.copy(name = "end", position = TextPosition(0, 4))
            coEvery { session.navigationService.getCallHierarchy(file.path, target.position, false) } returns
                HierarchyNode(target, listOf(HierarchyNode(child, canExpand = true)))
            coEvery { session.navigationService.getCallHierarchy(file.path, child.position, false) } returns
                HierarchyNode(child, listOf(HierarchyNode(leaf)))
            val direct = call("call_hierarchy", direction = "outgoing").data()
            assertEquals(2, direct.getValue("locations").jsonArray.size)
            val graph = call("call_hierarchy", depth = 2, direction = "outgoing").data()
            val last =
                graph
                    .getValue("locations")
                    .jsonArray
                    .last()
                    .jsonObject
            assertEquals(JsonPrimitive("end"), last["name"])
            assertEquals(JsonPrimitive("outgoing"), last["relation"])
            assertEquals(JsonPrimitive(false), graph["truncated"])
        }

    @Test
    fun transitiveCallersKeepPathConfidenceAndStopAtWorkspaceBoundaries() =
        runBlocking {
            val caller = target.copy(name = "caller", position = TextPosition(0, 3))
            val outside = target.copy(filePath = root.parentFile.resolve("outside.kt").path)
            val children = listOf(HierarchyNode(caller, approximate = true), HierarchyNode(outside))
            coEvery { session.navigationService.getCallHierarchy(file.path, target.position, true) } returns
                HierarchyNode(target, children)
            coEvery { session.navigationService.getCallHierarchy(file.path, caller.position, true) } returns
                HierarchyNode(caller, listOf(HierarchyNode(target)))
            assertIs<ToolResult.Error>(call("call_hierarchy", depth = 7))
            val graph = call("call_hierarchy", depth = 3).data()
            val rows = graph.getValue("locations").jsonArray
            assertEquals(3, rows.size)
            val cycle = rows.last().jsonObject
            assertEquals(JsonPrimitive(2), cycle["depth"])
            assertEquals(JsonPrimitive("caller"), cycle.getValue("parent").jsonObject["name"])
            assertEquals(JsonPrimitive(true), cycle["approximate"])
            assertEquals(JsonPrimitive(true), graph["truncated"])
            val navigation = session.navigationService
            coVerify(exactly = 1) { navigation.getCallHierarchy(file.path, target.position, true) }
            coVerify(exactly = 0) { navigation.getCallHierarchy(outside.filePath, any(), any()) }
        }

    @Test
    fun symbolContextOverlapsIndependentQueriesAndChecksTheSourceAgain() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val other = CompletableDeferred<Unit>()
            disabled = setOf("find_references", "find_implementations", "call_hierarchy")
            coEvery { session.navigationService.getDefinition(file.path, target.position) } coAnswers {
                started.complete(Unit)
                other.await()
                target
            }
            registry.registerHoverProvider("cpp", { _, _ ->
                other.complete(Unit)
                started.await()
                Hover(listOf(MarkedString.Markdown("shared")))
            })
            val data = withTimeout(5000) { call("symbol_context").data() }
            assertEquals("shared", data.sourceString("hover"))
            coEvery { session.navigationService.getDefinition(file.path, target.position) } coAnswers {
                file.appendText("// changed")
                target
            }
            assertIs<ToolResult.Error>(call("symbol_context"))
            Unit
        }

    @Test
    fun insightsDistinguishApproximateTestsAndHonorPermissions() =
        runBlocking {
            val point = target.position
            val usage = mockk<UsageInfo>()
            val test = root.resolve("BoxTest.cpp").apply { writeText("box();") }
            every { usage.usageKind } returns UsageKind.WRITE
            every { usage.target } returns target.copy(filePath = test.path)
            val group = UsageGroup(test.path, test.name, listOf(usage))
            coEvery { session.navigationService.findUsages(file.path, point, any()) } returns
                FindUsagesResult(target, listOf(group), 1, approximate = true)
            coEvery { session.navigationService.getDefinition(file.path, point) } returns target
            disabled = setOf("call_hierarchy", "find_implementations", "get_hover")
            val row =
                call("find_references")
                    .data()
                    .getValue("locations")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("write", row.sourceString("relation"))
            assertEquals(JsonPrimitive(true), row["approximate"])
            for (name in insightTools.keys) {
                val report = call(name).data()
                assertEquals(
                    "BoxTest.cpp",
                    report
                        .getValue("tests")
                        .jsonArray
                        .single()
                        .jsonPrimitive.content,
                )
                assertEquals(JsonPrimitive(true), report["partial"])
                assertEquals(name == "symbol_context", "go_to_definition" in report)
                assertEquals(name != "related_tests", "find_references" in report)
                assertTrue(report.toString().length < 1024)
            }
            disabled = disabled + "find_references"
            assertIs<ToolResult.Error>(call("related_tests"))
            disabled = setOf("read_file")
            assertIs<ToolResult.Error>(call("impact_analysis"))
            Unit
        }

    @Test
    fun automaticContextFollowsEnabledNavigationAndReadsOnlyOneLinePerFile() =
        runBlocking<Unit> {
            val header = root.resolve("box.h").apply { writeText("private details\nclass box {};\nother contents") }
            every { session.editorViewModel.openDocumentContent(header.path) } returns null
            val point = TextPosition(0, 2)
            coEvery { session.navigationService.getDefinition(file.path, point) } returns
                NavigationTarget("box", "box", NavigationSymbolKind.CLASS, header.path, TextPosition(1, 6))
            registry.registerHoverProvider("cpp", { _, _ -> Hover(listOf(MarkedString.Markdown("box type"))) })
            val input =
                buildJsonObject {
                    put("path", file.name)
                    put("line", 1)
                    put("column", 3)
                    put("auto", true)
                }
            disabled = setOf("find_references")
            val result = server.tools.execute(LANGUAGE_BATCH, input).data()
            val excerpt =
                result
                    .getValue("context")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("class box {};", excerpt.sourceString("text"))
            assertEquals("box type", result.sourceString("hover"))
            assertEquals("box.h", excerpt.sourceString("path"))
            assertFalse("private details" in result.toString())
            assertTrue(result.toString().encodeToByteArray().size < 1024)
            val stale = JsonObject(input + ("expectedSha256" to JsonPrimitive("stale")))
            assertIs<ToolResult.Error>(server.tools.execute(LANGUAGE_BATCH, stale))
            disabled = disabled + "go_to_definition"
            assertTrue(
                server.tools
                    .execute(LANGUAGE_BATCH, input)
                    .data()
                    .getValue("context")
                    .jsonArray
                    .isEmpty(),
            )
            disabled = disabled + "read_file"
            assertIs<ToolResult.Error>(server.tools.execute(LANGUAGE_BATCH, input))
        }

    @Test
    fun repeatedHighlightsReuseOnlyTheSameRevision() =
        runBlocking {
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            every { client.serverCapabilities } returns ServerCapabilities(documentHighlightProvider = true)
            val config = LspServerConfig("test", "cpp", emptyList())
            coEvery { manager.startServer(config, any()) } returns LspLanguageServer(config, client)
            registry.registerLspServer(config, fileUri(root.path))
            val original = file.readText()
            editor = original
            registry.notifyDocumentOpened(uri, "cpp", original)
            val range = LspRange(LspPosition(0, 2), LspPosition(0, 5))
            coEvery { client.documentHighlight(any()) } returns listOf(LspDocumentHighlight(range))
            val first = call("document_highlights").data()
            assertEquals(first, call("document_highlights").data())
            coVerify(exactly = 1) { client.documentHighlight(any()) }
            registry.notifyDocumentChanged(uri, "cpp", original + "x")
            registry.notifyDocumentChanged(uri, "cpp", original)
            assertEquals(first, call("document_highlights").data())
            registry.notifyDocumentClosed(uri, "cpp")
            registry.notifyDocumentOpened(uri, "cpp", original)
            assertEquals(first, call("document_highlights").data())
            coVerify(exactly = 3) { client.documentHighlight(any()) }
        }

    @Test
    fun queryBudgetCancelsProviderAndRecordsFailureWithoutArguments() =
        runBlocking {
            var cancelled = false
            registry.registerHoverProvider("cpp", { _, _ ->
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    cancelled = true
                }
            })
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("line", 1)
                    put("column", 3)
                    put("timeoutMs", 200)
                }
            val result = server.tools.execute("get_hover", args)
            assertContains(assertIs<ToolResult.Error>(result).message, "timed out")
            assertTrue(cancelled)
            val stats = server.tools.execute("lsp_health", buildJsonObject { put("tool", "get_hover") }).data()
            assertEquals("1", stats["calls"].toString())
            assertEquals("1", stats["failures"].toString())
            assertTrue(stats.getValue("maxMs").toString().toLong() > 0)
            assertFalse(file.name in stats.toString())
        }

    @Test
    fun lazyCompletionResolvesOnlyForTheOwningSnapshotAndNeverRunsCommands() =
        runBlocking {
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            every { client.serverCapabilities } returns
                ServerCapabilities(completionProvider = CompletionOptions(resolveProvider = true))
            val config = LspServerConfig("test", "cpp", emptyList())
            coEvery { manager.startServer(config, any()) } returns LspLanguageServer(config, client)
            registry.registerLspServer(config, fileUri(root.path))
            editor = file.readText()
            registry.notifyDocumentOpened(uri, "cpp", file.readText())
            val item = LspCompletionItem("boxes", data = JsonPrimitive("opaque"))
            val command = LspCommand("run", "server.command")
            val hidden = item.copy(label = "command", command = command)
            coEvery { client.completion(any()) } returns LspCompletionList(false, listOf(item, hidden))
            val row =
                call("get_completions", 6)
                    .data()
                    .getValue("items")
                    .jsonArray
                    .single()
                    .jsonObject
            assertFalse("opaque" in row.toString())
            coVerify(exactly = 0) { client.resolveCompletionItem(any()) }
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("line", 1)
                    put("column", 6)
                    put("completionId", row.sourceString("completionId"))
                }
            val start = LspPosition(0, 0)
            val resolved =
                item.copy(
                    documentation = MarkupContent("plaintext", "resolved documentation"),
                    additionalTextEdits = listOf(LspTextEdit(LspRange(start, start), "import types\r\n")),
                )
            coEvery { client.resolveCompletionItem(item) } returns resolved
            val data = server.tools.execute("resolve_completion", args).data()
            assertEquals("resolved documentation", data.sourceString("documentation"))
            assertEquals(2, data.getValue("edits").jsonArray.size)
            assertFalse("opaque" in data.toString())
            coEvery { client.resolveCompletionItem(item) } returns resolved.copy(command = command)
            assertIs<ToolResult.Error>(server.tools.execute("resolve_completion", args))
            coEvery { client.resolveCompletionItem(item) } returns null
            assertIs<ToolResult.Error>(server.tools.execute("apply_completion", args))
            assertEquals(editor, file.readText())
        }

    @Test
    fun recoveryRequiresTrustOpenDocumentsAndALiveRegistrationAndLimitsRetries() =
        runTest {
            var trusted = false
            val recovering = LanguageRegistry(manager, settings, this) { trusted }
            val config = LspServerConfig("test", "cpp", emptyList())
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns false
            val callbacks = mutableListOf<() -> Unit>()
            every { client.onDisconnect(capture(callbacks)) } returns Unit
            var currentServer = LspLanguageServer(config, client)
            every { manager.getServer(config.name) } answers { currentServer }
            coEvery { manager.startServer(config, any()) } answers {
                currentServer = LspLanguageServer(config, client)
                currentServer
            }
            coEvery { manager.stopServer(config.name) } returns Unit
            val owner = recovering.registerLspServer(config, fileUri(root.path))
            recovering.notifyDocumentOpened(uri, "cpp", file.readText())
            callbacks.last().invoke()
            delay(600)
            trusted = true
            callbacks.last().invoke()
            recovering.notifyDocumentClosed(uri, "cpp")
            delay(600)
            coVerify(exactly = 0) { manager.stopServer(any()) }
            recovering.notifyDocumentOpened(uri, "cpp", file.readText())
            callbacks.last().invoke()
            delay(600)
            assertEquals(2, callbacks.size)
            callbacks.last().invoke()
            delay(600)
            assertEquals(1, recovering.serverHealth().single().automaticRestarts)
            callbacks.last().invoke()
            owner.dispose()
            delay(600)
            assertTrue(recovering.serverHealth().isEmpty())
            coVerify(exactly = 1) { manager.stopServer(any()) }
        }

    @Test
    fun healthTracksFailuresAndRestartDoesNotResurrectReleasedProviders() =
        runBlocking {
            val config = LspServerConfig("test", "cpp", listOf("private-command"))
            coEvery { manager.startServer(config, any()) } throws IllegalStateException("private-details")
            assertFailsWith<IllegalStateException> { registry.registerLspServer(config, fileUri(root.path)) }
            val failed =
                call("lsp_health")
                    .data()
                    .getValue("servers")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("initialization_failed", failed.sourceString("state"))
            assertContains(failed.toString(), "runtime")
            assertFalse("private" in failed.toString() || "serverId" in failed)
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            every { client.requestTimeouts } returns 3
            coEvery { manager.startServer(config, any()) } answers { LspLanguageServer(config, client) }
            coEvery { manager.stopServer(config.name) } returns Unit
            val owner = registry.registerLspServer(config, fileUri(root.path))
            val active = registry.serverHealth().single()
            assertEquals(3, active.timeouts)
            val id = assertNotNull(active.serverId)
            assertFailsWith<IllegalStateException> { registry.restartServer(id) { false } }
            coVerify(exactly = 0) { manager.stopServer(any()) }
            val replacement = registry.restartServer(id) { true }
            assertTrue(replacement != id)
            assertFailsWith<IllegalStateException> { registry.restartServer(id) { true } }
            owner.dispose()
            assertTrue(registry.serverHealth().isEmpty())
            assertFalse(registry.hasLspServer("cpp"))
            assertFailsWith<IllegalStateException> { registry.restartServer(replacement) { true } }
            coVerify(exactly = 1) { manager.stopServer(any()) }
            Unit
        }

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
    fun serverReportIsPassiveAndFiltersRoutingAndPrivateSettings() =
        runBlocking {
            val empty = call("lsp_status").data()
            assertEquals("cpp", empty.getValue("language").jsonPrimitive.content)
            assertEquals("[]", empty["servers"].toString())
            coVerify(exactly = 0) { manager.startServer(any(), any()) }
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            every { client.serverCapabilities } returns
                ServerCapabilities(hoverProvider = true, codeActionProvider = false, typeDefinitionProvider = true)
            val config = LspServerConfig("test", "cpp", listOf("private-command"), documentScope = root.path)
            coEvery { manager.startServer(config, any()) } returns LspLanguageServer(config, client)
            registry.registerLspServer(config, fileUri(root.path))
            assertEquals("[]", call("lsp_status").data()["servers"].toString())
            val report = server.tools.execute("lsp_status", buildJsonObject {}).data()
            assertContains(report.toString(), "textDocument/typeDefinition")
            assertFalse("private-command" in report.toString() || "textDocument/codeAction" in report.toString())
            registry.routeDocuments("cpp", mapOf(uri to root.path))
            editor = file.readText()
            registry.notifyDocumentOpened(uri, "cpp", file.readText())

            suspend fun synced() =
                call("lsp_status")
                    .data()
                    .getValue("servers")
                    .jsonArray
                    .single()
                    .jsonObject["synchronized"]
            assertEquals("true", synced().toString())
            editor = "newer"
            assertEquals("false", synced().toString())
            assertIs<ToolResult.Error>(call("lsp_status", path = "../outside"))
            Unit
        }

    @Test
    fun closedFileQueriesDoNotReachAnUnsynchronizedServer() =
        runBlocking {
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            every { client.serverCapabilities } returns ServerCapabilities(inlayHintProvider = true)
            val config = LspServerConfig("test", "cpp", emptyList())
            coEvery { manager.startServer(config, any()) } returns LspLanguageServer(config, client)
            registry.registerLspServer(config, fileUri(root.path))
            for (name in listOf("get_completions", "code_actions", "format_document", "inlay_hints")) {
                assertEquals("0", call(name).data()["total"].toString())
            }
            coVerify(exactly = 0) {
                client.completion(any())
                client.codeActions(any())
                client.formatting(any())
                client.inlayHint(any())
            }
        }

    @Test
    fun suggestionsPageWithoutResolvingCommandsOrMovingTheCaret() =
        runBlocking {
            registry.registerCompletionProvider("cpp", { _, _, _ ->
                CompletionList(List(30) { CompletionItem("box$it", detail = "command:secret") }, true)
            })
            assertIs<ToolResult.Error>(call("get_completions", column = 2))
            val data = call("get_completions").data()
            assertEquals(COMPACT_ROWS, data.getValue("items").jsonArray.size)
            assertEquals("true", data["isIncomplete"].toString())
            assertFalse("secret" in data.toString())
            val cursor = data.getValue("nextCursor").jsonPrimitive.content
            assertContains(call("get_completions", cursor = cursor).data().toString(), "box29")
            assertIs<ToolResult.Error>(call("get_completions", column = 4, cursor = cursor))
            var resolved = false
            registry.registerCodeActionProvider("cpp", { _, range, _ ->
                assertEquals(TextPosition(0, 2), range.start)
                assertEquals(TextPosition(0, 5), range.end)
                listOf(
                    CodeAction("Extract box", isPreferred = true, resolveEdit = {
                        resolved = true
                        null
                    }),
                )
            })

            suspend fun selection(end: Int) =
                server.tools.execute(
                    "code_actions",
                    buildJsonObject {
                        put("path", file.name)
                        put("line", 1)
                        put("column", 3)
                        put("endLine", 1)
                        put("endColumn", end)
                    },
                )
            for (end in listOf(1, 2, 7)) assertIs<ToolResult.Error>(selection(end))
            val actions = selection(6).data().getValue("actions").jsonArray
            assertContains(actions.single().toString(), "Extract box")
            assertEquals("true", actions.single().jsonObject["isPreferred"].toString())
            assertFalse(resolved)
        }

    @Test
    fun hintRangesAreOneBasedAndRejectInvalidServerPositions() =
        runBlocking {
            registry.registerInlayHintProvider("cpp") { _, _ ->
                listOf(
                    InlayHint(TextPosition(0, 1), "split"),
                    InlayHint(TextPosition(0, 2), "value:", 2),
                    InlayHint(TextPosition(1, 0), "next"),
                    InlayHint(TextPosition(0, 6), "long"),
                )
            }

            suspend fun hints(end: Int) =
                server.tools.execute(
                    "inlay_hints",
                    buildJsonObject {
                        put("path", file.name)
                        put("endLine", end)
                    },
                )
            val hint =
                hints(1)
                    .data()
                    .getValue("hints")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("3", hint["column"].toString())
            assertEquals("parameter", hint.getValue("kind").jsonPrimitive.content)
            assertEquals("2", hints(2).data()["total"].toString())
            assertIs<ToolResult.Error>(hints(3))
            Unit
        }

    @Test
    fun formattingReturnsExactReviewableLineEditsAndRejectsBadRanges() =
        runBlocking {
            val original = file.readText()

            fun edit(
                start: Int,
                end: Int,
                replacement: String,
            ) = TextEdit(TextRange(TextPosition(0, start), TextPosition(0, end)), replacement)
            var edits = listOf(edit(5, 5, "!"), edit(2, 5, "Box"))
            registry.registerFormattingProvider("cpp", { _, _ -> edits })
            val preview = call("format_document").data()
            val patch = buildJsonObject { put("edits", preview.getValue("edits")) }.filePatch(original)
            assertEquals("😀Box!\r\n", patch.content)
            assertEquals(sourceSha256(patch.content), preview.getValue("proposedSha256").jsonPrimitive.content)
            for (invalid in listOf(edit(1, 2, "x"), edit(5, 6, "x"), edit(3, 5, "x"))) {
                edits = listOf(edit(2, 4, "a"), invalid)
                assertIs<ToolResult.Error>(call("format_document"))
            }
            edits = listOf(edit(2, 5, "🌲".repeat(COMPACT_BYTES)))
            val first = call("format_document").data()
            val cursor = first.getValue("nextCursor").jsonPrimitive.content
            assertContains(first.toString(), "continued")
            assertIs<ToolResult.Success>(call("format_document", cursor = cursor))
            edits = emptyList()
            assertIs<ToolResult.Error>(call("format_document", cursor = cursor))
            assertEquals(original, file.readText())
        }

    @Test
    fun workspaceSearchRejectsExternalAndMalformedUris() =
        runBlocking {
            val client = mockk<LspClient>(relaxed = true)
            every { client.isInitialized } returns true
            val config = LspServerConfig("test", "cpp", emptyList())
            coEvery { manager.startServer(config, any()) } returns LspLanguageServer(config, client)
            registry.registerLspServer(config, fileUri(root.path))
            val range = LspRange(LspPosition(0, 2), LspPosition(0, 5))
            coEvery { client.workspaceSymbols(any()) } returns
                listOf(uri, "file:///outside", "file:///bad%xx", "jar:private").map {
                    LspSymbolInformation("box", LspSymbolKind.Class, location = LspLocation(it, range))
                }

            suspend fun search(query: String) =
                server.tools.execute("workspace_symbols", buildJsonObject { put("query", query) })
            assertIs<ToolResult.Error>(search("  "))
            val data = search("box").data()
            assertEquals("3", data["skippedFiles"].toString())
            val row =
                data
                    .getValue("locations")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("3", row["column"].toString())
            assertEquals(file.name, row.getValue("path").jsonPrimitive.content)
            assertFalse(root.path in data.toString())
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
