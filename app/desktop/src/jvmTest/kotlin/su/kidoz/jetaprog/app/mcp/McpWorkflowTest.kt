package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.build.gradle.state.BuildResult
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.EditorTab
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class McpWorkflowTest {
    private val session = mockk<ProjectSession>()
    private val editor = MutableStateFlow(EditorState())
    private var reviewed = emptySet<String>()
    private var disabled = emptySet<String>()
    private val server = newProjectMcpServer(0) { it !in disabled }
    private var onApprove: (McpSensitiveAction, String) -> Unit = { _, _ -> }

    private fun project(test: suspend (java.io.File) -> Unit) =
        runTest {
            val root = Files.createTempDirectory("mcp-workflow").toRealPath().toFile()
            try {
                every { session.projectPath } returns root.path
                every { session.editorViewModel.state } returns editor
                registerIdeTools(server, JvmFileSystem(), { session }, requireReview = { it in reviewed }, approve = {
                    action,
                    message,
                    ->
                    onApprove(action, message)
                    true
                })
                assertEquals(
                    mcpEntries - mcpDatabaseTools - databaseContext,
                    server.tools
                        .list()
                        .map { it.name }
                        .toSet() + server.resources.list().map { it.uri },
                )
                test(root.resolve("Main.kt"))
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun call(
        name: String,
        args: JsonObject = buildJsonObject {},
    ) = server.tools.execute(name, args)

    private fun ToolResult.data() = requireNotNull(assertIs<ToolResult.Success>(this).structuredContent)

    private fun ToolResult.text() = (assertIs<ToolResult.Success>(this).content.single() as ToolContent.Text).text

    private suspend fun write(hash: String? = null) =
        call(
            "write_file",
            buildJsonObject {
                put("path", "Main.kt")
                put("content", "new")
                hash?.let { put("expectedSha256", it) }
            },
        )

    @Test
    fun rejectsStaleDiskAndDirtyEditorAfterApproval() =
        project { file ->
            file.writeText("old")
            val read = call("read_file", buildJsonObject { put("path", "Main.kt") })
            val hash =
                read
                    .data()
                    .getValue("sourceSha256")
                    .jsonPrimitive.content
            assertEquals(sourceSha256("old"), hash)
            assertIs<ToolResult.Error>(write("stale"))
            onApprove = { action, message ->
                assertEquals(McpSensitiveAction.REVIEW, action)
                assertContains(message, "- old")
                assertContains(message, "+ new")
                file.writeText("terminal")
            }
            assertIs<ToolResult.Error>(write())
            assertEquals("terminal", file.readText())
            onApprove = { _, _ ->
                val tab = EditorTab(DocumentUri.file(file.path), file.name, isDirty = true)
                editor.value = EditorState(tabs = listOf(tab))
            }
            assertIs<ToolResult.Error>(write(sourceSha256("terminal")))
            assertEquals("terminal", file.readText())
            editor.value = EditorState()
            onApprove = { _, _ -> }
            assertIs<ToolResult.Success>(write(sourceSha256("terminal")))
            assertEquals("new", file.readText())
            assertIs<ToolResult.Error>(write(hash))
        }

    @Test
    fun requiredReviewAppliesToVersionedWritesAndPermissionCanBeRevoked() =
        project { file ->
            file.writeText("old")
            reviewed = setOf("write_file")
            onApprove = { action, _ ->
                assertEquals(McpSensitiveAction.REVIEW, action)
                disabled = setOf("write_file")
            }
            assertIs<ToolResult.Error>(write(sourceSha256("old")))
            assertEquals("old", file.readText())
        }

    @Test
    fun creationNeverReplacesAFileAppearingDuringReview() =
        project { file ->
            onApprove = { _, _ -> file.writeText("other") }
            assertIs<ToolResult.Error>(write("missing"))
            assertEquals("other", file.readText())
            onApprove = { _, _ -> error("Should reject before approval") }
            assertIs<ToolResult.Error>(write("missing"))
        }

    @Test
    fun filtersBothDiscoveryAndExecution() =
        project {
            disabled = mcpActions + mcpResources
            assertFalse(server.tools.list().any { it.name in mcpActions })
            assertTrue(server.resources.list().isEmpty())
            assertTrue(server.resources.read("jetaprog://editor/active").isFailure)
            assertIs<ToolResult.Error>(write())
            assertIs<ToolResult.Error>(call("debug"))
        }

    @Test
    fun filePagesPreserveMultibyteTextAndIdentifyEditorContent() =
        project { file ->
            val text = "a".repeat(PREVIEW_BYTES - 1) + "🌲end"
            file.writeText(text)
            val first = call("read_file", buildJsonObject { put("path", file.name) }).data()
            val cursor = first.getValue("nextCursor").jsonPrimitive.content
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("cursor", cursor)
                }
            val rest = call("read_file", args).data()
            assertEquals(
                text,
                first.getValue("text").jsonPrimitive.content + rest.getValue("text").jsonPrimitive.content,
            )
            file.writeText("modified")
            assertIs<ToolResult.Error>(call("read_file", args))
            every { session.editorViewModel.openDocumentContent(file.path) } returns "open\nbuffer"
            val editorRead =
                call(
                    "read_file",
                    buildJsonObject {
                        put("path", file.name)
                        put("source", "editor")
                        put("startLine", 2)
                    },
                )
            val blocks = assertIs<ToolResult.Success>(editorRead).content
            assertEquals("buffer", (blocks.first() as ToolContent.Text).text)
            assertContains((blocks.last() as ToolContent.Text).text, sourceSha256("open\nbuffer"))
            assertEquals(
                "editor",
                editorRead
                    .data()
                    .getValue("source")
                    .jsonPrimitive.content,
            )
        }

    @Test
    fun searchResumesOnceAndRejectsChangedSource() =
        project { file ->
            file.writeText((1..201).joinToString("\n") { "match $it" })

            suspend fun search(cursor: String? = null) =
                call(
                    "search_text",
                    buildJsonObject {
                        put("query", "match")
                        cursor?.let { put("cursor", it) }
                    },
                )
            val page = search().data()
            assertEquals(
                200,
                page
                    .getValue("text")
                    .jsonPrimitive.content
                    .lines()
                    .size,
            )
            val cursor = page.getValue("nextCursor").jsonPrimitive.content
            assertEquals("Main.kt:201:match 201", search(cursor).text())
            file.appendText("\nunrelated")
            assertIs<ToolResult.Error>(search(cursor))
            file.writeText("match " + "四".repeat(PREVIEW_BYTES))
            val clipped = search().data()
            assertEquals("true", clipped.getValue("clipped").jsonPrimitive.content)
            assertTrue(
                clipped
                    .getValue("text")
                    .jsonPrimitive.content
                    .encodeToByteArray()
                    .size <= PREVIEW_BYTES,
            )
        }

    @Test
    fun explicitPositionDoesNotRequireActiveEditorAndBuildIdsCannotAlias() =
        project { file ->
            val target = NavigationTarget("use", "use", NavigationSymbolKind.FUNCTION, file.path, TextPosition(2, 4))
            coEvery { session.navigationService.getDefinition(file.path, TextPosition(1, 0)) } returns target
            val args =
                buildJsonObject {
                    put("path", file.name)
                    put("line", 2)
                    put("column", 1)
                }
            assertContains(call("go_to_definition", args).text(), "Main.kt:3:5")
            val state = GradleState(runId = "second", lastBuildResult = BuildResult(false, 1, "test", 42))
            every { session.currentBuild() } returns state
            every { session.gradle.history } returns McpBuildHistory()
            assertIs<ToolResult.Error>(call("build_status", buildJsonObject { put("runId", "first") }))
            assertContains(call("build_status", buildJsonObject { put("runId", "second") }).text(), "failed")
        }
}
