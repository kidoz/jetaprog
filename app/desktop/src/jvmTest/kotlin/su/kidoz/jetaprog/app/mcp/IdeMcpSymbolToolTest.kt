package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.navigation.IndexedSymbolLookup
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.FindUsagesResult
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Symbol hits stay project-relative and expose verified positions for navigation. */
class IdeMcpSymbolToolTest {
    @Test
    fun reportsTheOpenProjectsIndexedSymbols() =
        runTest {
            val session = mockk<ProjectSession>()
            every { session.projectPath } returns "/proj"
            coEvery { session.searchIndexedSymbols("Greeter", any()) } returns
                listOf(
                    IndexedSymbolLookup(
                        name = "Greeter",
                        kind = "CLASS",
                        filePath = "/proj/src/Greeter.java",
                        line = 2,
                    ),
                )
            val server = server(session)

            val result = server.tools.execute("search_symbol", buildJsonObject { put("query", "Greeter") })

            val success = assertIs<ToolResult.Success>(result)
            assertEquals(ToolContent.Text("Greeter CLASS src/Greeter.java:3"), success.content.single())
            assertFalse("column" in requireNotNull(success.structuredContent).toString())
        }

    @Test
    fun needsAnOpenProject() =
        runTest {
            val server = server(session = null)

            val result = server.tools.execute("search_symbol", buildJsonObject { put("query", "Greeter") })

            assertEquals(ToolResult.Error("No project is open."), result)
        }

    @Test
    fun needsAQuery() =
        runTest {
            val server = server(session = null)

            val result = server.tools.execute("search_symbol", buildJsonObject {})

            assertEquals(ToolResult.Error("Missing required parameter: query"), result)
        }

    @Test
    fun navigationConsumesVerifiedSymbolPositionsInBothCatalogs() =
        runTest {
            val root = Files.createTempDirectory("symbol-query").toRealPath().toFile()
            try {
                val file = root.resolve("Test.kt")
                val line = "/*🌲*/ fun run() {}"
                file.writeText(line)
                val column = line.indexOf("run")
                val hit = IndexedSymbolLookup("run", "FUNCTION", file.path, 0, column, "run()")
                val session = mockk<ProjectSession>()
                every { session.projectPath } returns root.path
                every { session.editorViewModel.openDocumentContent(file.path) } returns null
                coEvery { session.searchIndexedSymbols("run", 201) } returns
                    listOf(hit, hit.copy(filePath = root.parentFile.resolve("outside.kt").path))
                val position = TextPosition(0, column)
                val target = NavigationTarget("run", "run", NavigationSymbolKind.FUNCTION, file.path, position)
                coEvery { session.navigationService.findUsages(file.path, position, SearchScope.PROJECT) } returns
                    FindUsagesResult(target, emptyList(), 0)
                coEvery { session.navigationService.getCallHierarchy(file.path, position, true) } returns
                    HierarchyNode(target)
                for (compact in listOf(false, true)) {
                    val tools = server(session, compact).tools

                    suspend fun query(
                        name: String,
                        args: JsonObject,
                    ): ToolResult.Success {
                        val result =
                            if (compact) {
                                tools.execute(
                                    "inspect",
                                    buildJsonObject {
                                        put("tool", name)
                                        put("arguments", args)
                                    },
                                )
                            } else {
                                tools.execute(name, args)
                            }
                        return assertIs<ToolResult.Success>(result)
                    }
                    val result = query("search_symbol", buildJsonObject { put("query", "run") })
                    assertFalse("outside.kt" in result.toString())
                    val data = requireNotNull(result.structuredContent)
                    val location =
                        data
                            .getValue("locations")
                            .jsonArray
                            .single()
                            .jsonObject
                    assertEquals("Test.kt", location.getValue("path").jsonPrimitive.content)
                    assertEquals((column + 1).toString(), location["column"].toString())
                    assertEquals("run()", location.getValue("signature").jsonPrimitive.content)
                    val args = JsonObject(location.filterKeys { it in setOf("path", "line", "column") })
                    query("find_references", args)
                    query("call_hierarchy", args)
                }
                every { session.editorViewModel.openDocumentContent(file.path) } returns line.replace("run", "runner")
                val result = server(session).tools.execute("search_symbol", buildJsonObject { put("query", "run") })
                assertFalse("column" in assertIs<ToolResult.Success>(result).structuredContent.toString())
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun showsOverloadsAndSignalsTheSearchLimit() =
        runTest {
            val session = mockk<ProjectSession>()
            every { session.projectPath } returns "/proj"
            coEvery { session.searchIndexedSymbols("run", 201) } returns
                List(201) { IndexedSymbolLookup("run", "FUNCTION", "/proj/main.kt", it, signature = "run(T$it)") }
            val result = server(session, true).tools.execute("search_symbol", buildJsonObject { put("query", "run") })
            val data = requireNotNull(assertIs<ToolResult.Success>(result).structuredContent)
            assertEquals("true", data["truncated"].toString())
            assertTrue("nextCursor" in data)
            val hits = data.getValue("locations").jsonArray
            assertEquals(COMPACT_ROWS, hits.size)
            assertEquals(
                "run(T1)",
                hits[1]
                    .jsonObject
                    .getValue("signature")
                    .jsonPrimitive.content,
            )
        }

    private fun server(
        session: ProjectSession?,
        compact: Boolean = false,
    ): EmbeddedMcpServer {
        val mcp = EmbeddedMcpServer(McpServerConfig(enabled = false))
        registerIdeTools(
            server = mcp,
            fileSystem = JvmFileSystem(),
            compact = { compact },
            currentSession = { session },
        )
        return mcp
    }
}
