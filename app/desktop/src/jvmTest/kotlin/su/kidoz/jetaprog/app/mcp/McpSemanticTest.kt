package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.app.refactoring.KotlinRenameService
import su.kidoz.jetaprog.app.refactoring.RenameOccurrence
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.HierarchyNode
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.plugins.kotlin.KotlinSymbolIndex
import su.kidoz.jetaprog.plugins.kotlin.analysis.KotlinSemanticAnalyzer
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpSemanticTest {
    private val session = mockk<ProjectSession>()
    private val files = JvmFileSystem()
    private val server = newProjectMcpServer(0)
    private var allow: (String) -> Boolean = { error("Unexpected approval") }

    private fun project(test: suspend (File) -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("mcp-semantic").toRealPath().toFile()
            try {
                every { session.projectPath } returns root.path
                every { session.reindexFile(any()) } returns Unit
                every { session.editorViewModel.state } returns MutableStateFlow(EditorState())
                every { session.editorViewModel.openDocumentContent(any()) } returns null
                coEvery { session.editorViewModel.commitReviewedFiles(any(), any()) } coAnswers {
                    secondArg<suspend () -> Unit>().invoke()
                }
                registerIdeTools(server, files, { session }, approve = { action, message ->
                    assertEquals(McpSensitiveAction.REVIEW, action)
                    allow(message)
                })
                test(root)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun navigationRetainsDirectionFiltersExternalLocationsAndPages() =
        project { root ->
            val source = root.resolve("A.kt")
            val at = TextPosition(2, 3)
            val symbol = NavigationTarget("A", "A", NavigationSymbolKind.CLASS, source.path, at)
            val children = (1..201).map { HierarchyNode(symbol.copy(name = "child$it")) }
            val parent = HierarchyNode(symbol.copy(name = "Base"), isSupertype = true)
            val external = symbol.copy(filePath = root.parentFile.resolve("outside.kt").path)
            coEvery { session.navigationService.getImplementations(source.path, at) } returns listOf(symbol, external)
            coEvery { session.navigationService.getCallHierarchy(source.path, at, false) } returns
                HierarchyNode(symbol, children)
            coEvery { session.navigationService.getTypeHierarchy(source.path, at) } returns
                HierarchyNode(symbol, listOf(parent, children.first()))

            suspend fun call(
                tool: String,
                cursor: String? = null,
            ) = server.tools.execute(
                tool,
                buildJsonObject {
                    put("path", "A.kt")
                    put("line", 3)
                    put("column", 4)
                    if (tool == "call_hierarchy") put("direction", "outgoing")
                    cursor?.let { put("cursor", it) }
                },
            )
            val hits = assertIs<ToolResult.Success>(call("find_implementations"))
            assertContains(hits.toString(), "A.kt:3:4")
            assertFalse(hits.toString().contains("outside.kt"))
            val calls = assertIs<ToolResult.Success>(call("call_hierarchy"))
            assertContains(calls.toString(), "outgoing A.kt:3:4")
            val cursor = assertNotNull(calls.structuredContent).getValue("nextCursor").jsonPrimitive.content
            assertContains(call("call_hierarchy", cursor).toString(), "child201")
            assertIs<ToolResult.Error>(call("type_hierarchy", cursor))
            val types = call("type_hierarchy").toString()
            assertContains(types, "supertype A.kt")
            assertContains(types, "\"relation\":\"supertype\"")
            assertContains(types, "subtype A.kt")
        }

    @Test
    fun kotlinRenameRequiresAReviewedUnchangedSemanticPlan() =
        project { root ->
            val lib =
                File(
                    Unit::class.java.protectionDomain.codeSource.location
                        .toURI(),
                ).absolutePath
            val analyzer = KotlinSemanticAnalyzer(classpathProvider = { listOf(lib) })
            try {
                val service = KotlinRenameService(files, KotlinSymbolIndex(), analyzer, root.path)
                every { session.renameService } returns service
                val decl = root.resolve("Beta.kt")
                val use = root.resolve("Use.kt")
                decl.writeText("package sample\nclass Beta { fun ping() = 1 }")
                use.writeText("package sample\nfun use(b: Beta) = b.ping()\n// ping")

                suspend fun rename(id: String? = null) =
                    server.tools.execute(
                        "rename_symbol",
                        buildJsonObject {
                            put("path", decl.name)
                            put("line", 2)
                            put("column", 18)
                            put("newName", "pong")
                            if (id != null) {
                                put("previewId", id)
                                put("action", "apply")
                            }
                        },
                    )
                val preview = assertIs<ToolResult.Success>(rename())
                val data = assertNotNull(preview.structuredContent)
                assertEquals("2", data.getValue("files").jsonPrimitive.content)
                val id = data.getValue("previewId").jsonPrimitive.content
                assertContains(use.readText(), "b.ping()")
                assertIs<ToolResult.Error>(rename("wrong"))
                allow = { false }
                assertIs<ToolResult.Error>(rename(id))
                allow = { message ->
                    assertContains(message, "Beta.kt")
                    assertContains(message, "Use.kt")
                    use.appendText("\n// changed")
                    true
                }
                assertIs<ToolResult.Error>(rename(id))
                assertContains(decl.readText(), "fun ping()")
                val fresh = assertNotNull(assertIs<ToolResult.Success>(rename()).structuredContent)
                allow = { true }
                assertIs<ToolResult.Success>(rename(fresh.getValue("previewId").jsonPrimitive.content))
                assertContains(decl.readText(), "fun pong()")
                assertContains(use.readText(), "b.pong()\n// ping")
            } finally {
                analyzer.dispose()
            }
        }

    @Test
    fun conflictOnSecondTargetRestoresOnlyUnchangedWrites() =
        project { root ->
            val a = root.resolve("a").apply { writeText("old") }
            val b = root.resolve("b").apply { writeText("old") }
            val changes = listOf(a, b).map { ReviewedFileChange(it.path, "old", "new") }
            var conflict = false
            val racing =
                object : FileSystem by files {
                    override suspend fun writeReviewedText(
                        path: String,
                        content: String,
                        expected: String?,
                        canCommit: () -> Boolean,
                    ): Result<Boolean> {
                        if (path == b.path) {
                            assertEquals("new", a.readText())
                            b.writeText("external")
                            conflict = true
                        }
                        return files.writeReviewedText(path, content, expected, canCommit)
                    }
                }
            assertFailsWith<IllegalStateException> {
                writeReviewedFiles(racing, changes, {}) { true }
            }
            assertTrue(conflict)
            assertEquals("old", a.readText())
            assertEquals("external", b.readText())
            assertFailsWith<IllegalArgumentException> {
                rewriteIdentifiers("aaaa", listOf(RenameOccurrence(0, 2), RenameOccurrence(1, 3)), "aa", "b")
            }
            assertTrue(server.tools.list().any { it.name == "rename_symbol" })
        }
}
