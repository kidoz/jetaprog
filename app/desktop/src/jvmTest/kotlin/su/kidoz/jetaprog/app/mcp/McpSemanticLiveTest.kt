package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.settings.SettingsCategory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Real external language server on an isolated project, with no model or network access required. */
class McpSemanticLiveTest {
    @Test
    fun completionReplacesOnlyThePrefixAfterReview() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-complete").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            val file = root.resolve("main.cpp")
            val source = "struct Box { int value; }; int main() { Box b; return b.va; }"
            try {
                file.writeText(source)
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val tools = app.mcpServer.tools
                session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
                val args =
                    buildJsonObject {
                        put("path", file.name)
                        put("line", 1)
                        put("column", source.indexOf("va;") + 3)
                        put("expectedSha256", sourceSha256(source))
                    }

                suspend fun data(
                    name: String,
                    input: JsonObject,
                ): JsonObject {
                    val result = tools.execute(name, input)
                    return assertNotNull(assertIs<ToolResult.Success>(result).structuredContent)
                }
                val item =
                    withTimeout(30000) {
                        var match: JsonObject? = null
                        while (match == null) {
                            delay(100)
                            val query = tools.execute("get_completions", args) as? ToolResult.Success
                            val rows =
                                query
                                    ?.structuredContent
                                    ?.get("items")
                                    ?.jsonArray
                                    .orEmpty()
                            match =
                                rows.firstOrNull { it.jsonObject.sourceString("label")?.trim() == "value" }?.jsonObject
                        }
                        match
                    }
                val input = JsonObject(args + ("completionId" to item.getValue("completionId")))
                val details = data("resolve_completion", input)
                assertContains(details.getValue("edits").toString(), "value")
                val preview = data("apply_completion", input)
                val apply =
                    buildJsonObject {
                        put("action", "apply")
                        put("previewId", preview.sourceString("previewId"))
                    }
                val result = async { data("apply_completion", apply) }
                val request =
                    withTimeout(5000) {
                        app.mcpApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertEquals(source, file.readText())
                assertEquals(preview.sourceString("diff"), request.message)
                request.allow()
                assertEquals("applied", result.await().sourceString("status"))
                assertEquals(source.replace("b.va;", "b.value;"), file.readText())
                assertEquals(file.readText(), session.editorViewModel.state.value.content)
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
            Unit
        }

    @Test
    fun languageQueriesFollowTheEditorAndLeaveClosedFilesAlone() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-language").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            val file = root.resolve("main.cpp")
            val line = "int main() { /* 😀 */ Box b; return twice(b.x); }"
            val source = "struct Box { int x; };\nint twice(int x) { return x * 2; }\n$line\nauto more=twice(42);"
            try {
                file.writeText(source)
                root.resolve("other.cpp").writeText(source)
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val tools = app.mcpServer.tools

                suspend fun query(
                    tool: String,
                    column: Int = 37,
                    path: String = file.name,
                    compact: Boolean = false,
                    hash: String? = null,
                ): ToolResult {
                    val args =
                        buildJsonObject {
                            if (tool == "workspace_symbols") {
                                put("query", "twice")
                            } else {
                                put("path", path)
                            }
                            if (tool in
                                setOf(
                                    "get_hover",
                                    "prepare_rename",
                                    "document_highlights",
                                    "signature_help",
                                    "go_to_type_definition",
                                    "get_completions",
                                    "code_actions",
                                )
                            ) {
                                put("line", if (tool == "code_actions") 4 else 3)
                                put("column", column)
                            }
                            hash?.let { put("expectedSha256", it) }
                        }
                    if (!compact) return tools.execute(tool, args)
                    return tools.execute(
                        "inspect",
                        buildJsonObject {
                            put("tool", tool)
                            put("arguments", args)
                        },
                    )
                }

                assertIs<ToolResult.Success>(query("lsp_status"))
                assertIs<ToolResult.Error>(query("get_hover"))
                assertFalse(session.languageRegistry.hasLspServer("cpp"))
                val editor = session.editorViewModel
                editor.perform(EditorIntent.OpenFile(file.path))
                withTimeout(30_000) {
                    while (!session.languageRegistry.hasLspServer("cpp")) delay(100)
                }
                val cursor = editor.state.value.cursor
                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.Show)
                settings.perform(SettingsIntent.CompactMcp(true))
                settings.perform(SettingsIntent.Apply)
                for (compact in listOf(false, true)) {
                    suspend fun data(
                        name: String,
                        column: Int = 37,
                    ) = assertNotNull(
                        assertIs<ToolResult.Success>(query(name, column, compact = compact)).structuredContent,
                    )
                    val status = data("lsp_status").getValue("servers").jsonArray
                    assertTrue(status.any { it.jsonObject["synchronized"].toString() == "true" })
                    assertContains(status.toString(), "textDocument/completion")
                    assertEquals("twice", data("prepare_rename").sourceString("oldName"))
                    val highlights = data("document_highlights").getValue("highlights").jsonArray
                    assertTrue(highlights.size >= 3)
                    val tokens = data("semantic_tokens").getValue("tokens").jsonArray
                    assertTrue(tokens.any { it.jsonObject.sourceString("type") == "function" })
                    val items = data("get_completions", line.indexOf("b.x") + 3).getValue("items").jsonArray
                    assertTrue(
                        items.any {
                            it.jsonObject
                                .getValue("label")
                                .jsonPrimitive.content == "x"
                        },
                    )
                    val actions = data("code_actions", 1).getValue("actions").jsonArray
                    assertTrue(actions.isNotEmpty())
                    assertFalse("clangd.applyTweak" in actions.toString())
                    val hints = data("inlay_hints").getValue("hints").jsonArray
                    assertTrue(hints.any { it.jsonObject["line"].toString() == "4" })
                    val matches = data("workspace_symbols").getValue("locations").jsonArray
                    assertTrue(
                        matches.any {
                            it.jsonObject
                                .getValue("name")
                                .jsonPrimitive.content == "twice"
                        },
                    )
                    val preview = data("format_document")
                    val patch = buildJsonObject { put("edits", preview.getValue("edits")) }.filePatch(source)
                    assertContains(patch.content, "auto more = twice(42);")
                    assertEquals(sourceSha256(patch.content), preview.getValue("proposedSha256").jsonPrimitive.content)
                    assertEquals(source, editor.openDocumentContent(file.path))
                    val hover = data("get_hover")
                    assertContains(hover.getValue("text").jsonPrimitive.content, "int twice(int x)")
                    assertEquals("37", hover.getValue("range").jsonObject["column"].toString())
                    assertEquals("editor", hover.getValue("source").jsonPrimitive.content)
                    assertEquals(sourceSha256(source), hover.getValue("sourceSha256").jsonPrimitive.content)
                    val help = data("signature_help", line.indexOf("b.x") + 1)
                    assertContains(help.getValue("signatures").toString(), "twice(int x)")
                    assertEquals("0", help["activeParameter"].toString())
                    val type = data("go_to_type_definition", line.indexOf("b;") + 1)
                    val target =
                        type
                            .getValue("locations")
                            .jsonArray
                            .single()
                            .jsonObject
                    assertEquals("1", target["line"].toString())
                    assertEquals("8", target["column"].toString())
                    val symbols = data("document_symbols").getValue("locations").jsonArray
                    assertTrue(
                        symbols.any {
                            it.jsonObject["depth"].toString() == "1" &&
                                it.jsonObject["name"]?.jsonPrimitive?.content == "x"
                        },
                    )
                }
                assertIs<ToolResult.Error>(query("get_hover", path = "other.cpp"))
                assertEquals(cursor, editor.state.value.cursor)
                val dirty = source.replace("twice", "scale").replace("int scale", "long scale")
                editor.perform(EditorIntent.UpdateContent(dirty))
                assertIs<ToolResult.Error>(query("get_hover", hash = sourceSha256(source)))
                val updated =
                    withTimeout(5000) {
                        var answer = query("get_hover", hash = sourceSha256(dirty))
                        while (answer is ToolResult.Error) {
                            delay(50)
                            answer = query("get_hover", hash = sourceSha256(dirty))
                        }
                        answer
                    }
                assertContains(updated.toString(), "long scale(int x)")
                assertEquals("true", assertIs<ToolResult.Success>(updated).structuredContent?.get("dirty").toString())
                val health = assertNotNull(assertIs<ToolResult.Success>(query("lsp_health")).structuredContent)
                val id =
                    health
                        .getValue("servers")
                        .jsonArray
                        .single()
                        .jsonObject
                        .sourceString("serverId")
                val restart = buildJsonObject { put("serverId", id) }
                val result = async { tools.execute(RESTART, restart) }
                val request =
                    withTimeout(5000) {
                        app.mcpApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertContains(request.message, "clangd")
                request.allow()
                val restarted = assertNotNull(assertIs<ToolResult.Success>(result.await()).structuredContent)
                assertFalse(id == restarted.sourceString("serverId"))
                assertIs<ToolResult.Error>(tools.execute(RESTART, restart))
                val after = assertIs<ToolResult.Success>(query("get_hover", hash = sourceSha256(dirty)))
                assertContains(after.toString(), "long scale(int x)")
                val process =
                    session.pluginReports
                        .first()
                        .servers
                        .single { it.name.contains("clangd") }
                val child = ProcessHandle.of(process.pid).orElseThrow()
                assertEquals(ProcessHandle.current().pid(), child.parent().orElseThrow().pid())
                assertTrue(child.destroyForcibly())
                withTimeout(20000) {
                    while (true) {
                        val server = session.languageRegistry.serverHealth("cpp").single()
                        if (server.state == "running" && server.automaticRestarts == 1) {
                            assertFalse(server.serverId == restarted.sourceString("serverId"))
                            break
                        }
                        delay(100)
                    }
                }
                val recovered = assertIs<ToolResult.Success>(query("get_hover", hash = sourceSha256(dirty)))
                assertContains(recovered.toString(), "long scale(int x)")
                assertEquals(dirty, editor.openDocumentContent(file.path))
                assertEquals(source, file.readText())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun unusedSymbolsUseOnlyCurrentCompilerFindings() =
        runBlocking<Unit> {
            val root = Files.createTempDirectory("mcp-unused").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            try {
                val file = root.resolve("main.cpp")
                root.resolve("compile_flags.txt").writeText("-Wunused-variable\n")
                file.writeText("int main() { int unused = 42; return 0; }")
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val tools = app.mcpServer.tools
                val args = buildJsonObject { put("path", file.name) }
                assertIs<ToolResult.Error>(tools.execute("find_unused_symbols", args))
                session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
                withTimeout(30000) {
                    var result = tools.execute("find_unused_symbols", args)
                    while (result is ToolResult.Error) {
                        delay(100)
                        result = tools.execute("find_unused_symbols", args)
                    }
                    val report = assertNotNull(assertIs<ToolResult.Success>(result).structuredContent)
                    assertEquals("recognized_diagnostics_only", report.sourceString("coverage"))
                    assertContains(report.getValue("findings").toString(), "unused")
                    assertEquals("1", report["total"].toString())
                    assertEquals(sourceSha256(file.readText()), report.sourceString("sourceSha256"))

                    suspend fun poll(
                        name: String,
                        since: String,
                        source: String,
                    ): JsonObject {
                        val input =
                            buildJsonObject {
                                put("path", file.name)
                                put("expectedSha256", sourceSha256(source))
                                put("since", since)
                            }
                        var answer = tools.execute(name, input)
                        while (answer is ToolResult.Error) {
                            delay(100)
                            answer = tools.execute(name, input)
                        }
                        return assertNotNull(assertIs<ToolResult.Success>(answer).structuredContent)
                    }

                    val original = file.readText()
                    val diagnostic = poll("get_file_diagnostics", "start", original)
                    val tokens = poll("semantic_tokens", "start", original)
                    val revision = assertNotNull(tokens.sourceString("revision"))
                    val batch =
                        buildJsonObject {
                            put("path", file.name)
                            put("brief", true)
                            putJsonArray("queries") {
                                addJsonObject {
                                    put("tool", "semantic_tokens")
                                    putJsonObject("arguments") { put("since", revision) }
                                }
                            }
                        }
                    val resultBatch = assertIs<ToolResult.Success>(tools.execute("language_batch", batch))
                    val stable = assertNotNull(resultBatch.structuredContent).getValue("results").jsonArray.single()
                    assertEquals("0", stable.jsonObject["total"].toString())
                    val edited = "int main() { return 0; }"
                    session.editorViewModel.perform(EditorIntent.UpdateContent(edited))
                    val base = assertNotNull(diagnostic.sourceString("revision"))
                    val cleared = poll("get_file_diagnostics", base, edited)
                    assertEquals(diagnostic["entries"], cleared["removed"])
                    assertTrue(cleared.getValue("added").jsonArray.isEmpty())
                    val update = poll("semantic_tokens", revision, edited)
                    val remaining = tokens.getValue("entries").jsonArray.toMutableList()
                    val removed = update.getValue("removed").jsonArray
                    assertTrue(removed.isNotEmpty())
                    removed.forEach { assertTrue(remaining.remove(it)) }
                    remaining.addAll(update.getValue("added").jsonArray)
                    val now = poll("semantic_tokens", "start", edited)
                    val expected = now.getValue("entries").jsonArray.sortedBy { it.toString() }
                    assertEquals(expected, remaining.sortedBy { it.toString() })
                    assertEquals(original, file.readText())
                }
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun currentDiagnosticsLeadToReviewedFixAndFormatting() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-cpp-fix").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            val file = root.resolve("main.cpp")
            val original = "int main(){ int value = 42 return value; }"
            try {
                file.writeText(original)
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                val tools = app.mcpServer.tools
                val path = buildJsonObject { put("path", file.name) }
                assertIs<ToolResult.Error>(tools.execute("get_file_diagnostics", path))
                assertFalse(session.languageRegistry.hasLspServer("cpp"))
                session.editorViewModel.perform(EditorIntent.OpenFile(file.path))

                suspend fun diagnostics(): JsonObject =
                    withTimeout(30_000) {
                        var result = tools.execute("get_file_diagnostics", path)
                        while (result is ToolResult.Error) {
                            delay(100)
                            result = tools.execute("get_file_diagnostics", path)
                        }
                        assertNotNull(assertIs<ToolResult.Success>(result).structuredContent)
                    }

                suspend fun reviewed(
                    name: String,
                    args: JsonObject,
                ) {
                    val before = file.readText()
                    val preview =
                        assertNotNull(assertIs<ToolResult.Success>(tools.execute(name, args)).structuredContent)
                    assertEquals(before, file.readText())
                    val apply =
                        buildJsonObject {
                            put("action", "apply")
                            put("previewId", preview.sourceString("previewId"))
                        }
                    val result = async { tools.execute(name, apply) }
                    val request =
                        withTimeout(5000) {
                            app.mcpApprovals.requests
                                .filterNotNull()
                                .first()
                        }
                    assertEquals(preview.sourceString("diff"), request.message)
                    request.allow()
                    val data = assertNotNull(assertIs<ToolResult.Success>(result.await()).structuredContent)
                    assertEquals("applied", data.sourceString("status"))
                    assertIs<ToolResult.Error>(tools.execute(name, apply))
                    assertEquals(file.readText(), session.editorViewModel.state.value.content)
                }

                val findings = diagnostics()
                val unused = tools.execute("find_unused_symbols", path)
                assertEquals("0", assertIs<ToolResult.Success>(unused).structuredContent?.get("total").toString())
                assertEquals(sourceSha256(original), findings.sourceString("sourceSha256"))
                val issue =
                    findings
                        .getValue("diagnostics")
                        .jsonArray
                        .first()
                        .jsonObject
                assertEquals("Error", issue.sourceString("severity"))
                assertEquals("publish", issue.sourceString("mode"))
                val position =
                    buildJsonObject {
                        put("path", file.name)
                        put("line", issue.getValue("line"))
                        put("column", issue.getValue("column"))
                    }
                val actions = assertIs<ToolResult.Success>(tools.execute("code_actions", position))
                val fix =
                    assertNotNull(actions.structuredContent)
                        .getValue("actions")
                        .jsonArray
                        .first { it.jsonObject.sourceString("actionId") != null }
                        .jsonObject
                reviewed("apply_code_action", JsonObject(position + ("actionId" to fix.getValue("actionId"))))
                assertEquals(original.replace("42 ", "42; "), file.readText())
                val clean = diagnostics()
                assertEquals("0", clean["total"].toString())
                assertEquals("true", clean["complete"].toString())
                assertEquals(sourceSha256(file.readText()), clean.sourceString("sourceSha256"))
                reviewed("apply_formatting", path)
                assertContains(file.readText(), "int main() {")
                assertEquals("0", diagnostics()["total"].toString())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }

    @Test
    fun projectNavigationAndReviewedRename() =
        runBlocking {
            val root = Files.createTempDirectory("mcp-cpp").toRealPath().toFile()
            val app = JetaProgApplication(mcpPort = 0)
            val source = root.resolve("main.cpp")
            val original =
                """
                struct Base { virtual void run() = 0; };
                struct Child : Base { void run() override {} };
                int twice(int x) { return x * 2; }
                int caller() { return twice(21); }
                // twice is unchanged
                """.trimIndent()
            try {
                source.writeText(original)
                // Only this generated fixture needs permission to start its test server.
                assertTrue(WorkspaceTrust(root.path, { true }).allow())
                app.openProject(root.path)
                val session = assertNotNull(app.session.value)
                session.editorViewModel.perform(EditorIntent.OpenFile(source.path))
                val tools = app.mcpServer.tools

                suspend fun call(
                    name: String,
                    line: Int,
                    column: Int,
                    id: String? = null,
                ): ToolResult =
                    tools.execute(
                        name,
                        buildJsonObject {
                            put("path", source.name)
                            put("line", line)
                            put("column", column)
                            if (name == "rename_symbol") put("newName", "doubleValue")
                            if (id != null) {
                                put("action", "apply")
                                put("previewId", id)
                            }
                        },
                    )
                withTimeout(30_000) {
                    while (!session.languageRegistry.hasLspServer("cpp")) delay(100)
                }
                val implementations = call("find_implementations", 1, 28)
                assertContains(implementations.toString(), "main.cpp:2:")
                val calls = call("call_hierarchy", 3, 6)
                assertContains(calls.toString(), "caller")
                val rows = assertNotNull(assertIs<ToolResult.Success>(calls).structuredContent)
                assertContains(rows.toString(), "\"callSites\":1")
                val types = call("type_hierarchy", 2, 9)
                assertContains(types.toString(), "supertype")
                assertContains(types.toString(), "Base")
                val preview = assertIs<ToolResult.Success>(call("rename_symbol", 3, 6))
                val id = assertNotNull(preview.structuredContent).getValue("previewId").jsonPrimitive.content
                assertEquals(original, source.readText())
                val result = async { call("rename_symbol", 3, 6, id) }
                val request =
                    withTimeout(5000) {
                        app.mcpApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertContains(request.message, "+ int doubleValue")
                request.allow()
                assertIs<ToolResult.Success>(result.await())
                assertTrue(source.readText().contains("return doubleValue(21)"))
                assertContains(source.readText(), "// twice is unchanged")
                assertEquals(source.readText(), session.editorViewModel.state.value.content)
                val settings = app.settingsViewModel
                settings.perform(SettingsIntent.Show)
                val panel = settings.perform(SettingsIntent.SelectCategory(SettingsCategory.TOOLS))
                val edits = assertNotNull(panel.mcpEdits)
                val edit = edits.value.single()
                assertEquals("rename_symbol", edit.tool)
                assertEquals(2, edit.parts.size)
                val callOnly = SettingsIntent.UndoMcpEdit(edit.id, setOf(1))
                assertEquals(null, settings.perform(callOnly).mcpUndoError)
                assertEquals(original.replace("int twice", "int doubleValue"), source.readText())
                assertEquals(source.readText(), session.editorViewModel.state.value.content)
                assertEquals(null, settings.perform(SettingsIntent.UndoMcpEdit(edit.id)).mcpUndoError)
                assertEquals(original, source.readText())
                assertEquals(original, session.editorViewModel.state.value.content)
                assertEquals(null, settings.perform(SettingsIntent.RedoMcpEdit(edit.id, setOf(0))).mcpRedoError)
                assertEquals(original.replace("int twice", "int doubleValue"), source.readText())
                assertEquals(null, settings.perform(SettingsIntent.RedoMcpEdit(edit.id)).mcpRedoError)
                assertContains(source.readText(), "return doubleValue(21)")
                assertEquals(source.readText(), session.editorViewModel.state.value.content)
                settings.perform(SettingsIntent.ClearMcpEdits)
                assertTrue(edits.value.isEmpty())
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
