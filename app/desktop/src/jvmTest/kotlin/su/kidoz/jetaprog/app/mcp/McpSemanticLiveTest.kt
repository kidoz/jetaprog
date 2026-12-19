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
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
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
            } finally {
                app.shutdown()
                root.deleteRecursively()
            }
        }
}
