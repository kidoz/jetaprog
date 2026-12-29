package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Real external language server on an isolated project, with no model or network access required. */
class McpSemanticLiveTest {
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
