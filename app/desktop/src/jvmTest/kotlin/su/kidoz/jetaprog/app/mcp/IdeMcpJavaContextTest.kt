package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.build.java.standardScope
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.resources.ResourceContent
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class IdeMcpJavaContextTest {
    @Test
    fun javaPreflightIsReadOnlyAndWriteReportsFindingsWithoutBypassingApproval() =
        runTest {
            val root = File("/project").canonicalFile
            val session = mockk<ProjectSession>()
            every { session.projectPath } returns root.path
            val scopes =
                listOf(
                    standardScope(".", "main").copy(version = 8, api = 8),
                    standardScope(".", "test").copy(version = 17, api = 17),
                )
            coEvery { session.awaitJavaLevels() } returns JavaLevels(root.invariantSeparatorsPath, scopes)
            val server = EmbeddedMcpServer(McpServerConfig(enabled = false))
            val fs = mockk<FileSystem>()
            every { session.editorViewModel.state } returns MutableStateFlow(EditorState())
            coEvery { fs.exists(any()) } returns false
            val writes = mutableListOf<String>()
            coEvery { fs.writeReviewedText(any(), any(), null, any()) } answers {
                writes.add(firstArg())
                Result.success(true)
            }
            val prompts = mutableListOf<String>()
            var allow = false
            registerIdeTools(server, fs, currentSession = { session }, approve = { _, description ->
                prompts += description
                allow
            })

            suspend fun invoke(
                path: String,
                tool: String = "validate_java",
            ) = server.tools.execute(
                tool,
                buildJsonObject {
                    put("path", path)
                    put("content", "record R() { Object values() { return java.util.List.of(); } }")
                },
            )

            fun report(result: ToolResult) =
                assertIs<ToolContent.Text>(assertIs<ToolResult.Success>(result).content.single()).text

            val main = "src/main/R.java"
            val warning = report(invoke(main))
            assertContains(warning, "Records · Java 16+")
            assertContains(warning, "java.util.List.of unavailable in the Java 8 API")
            assertContains(report(invoke("src/test/R.java")), "No confirmed platform API issues")
            assertIs<ToolResult.Error>(invoke("src/main/R.kt"))
            assertIs<ToolResult.Error>(invoke("../R.java"))
            assertTrue(prompts.isEmpty())
            assertTrue(writes.isEmpty())
            assertIs<ToolResult.Error>(invoke(main, "write_file"))
            assertContains(prompts.single(), warning)
            assertTrue(writes.isEmpty())
            allow = true
            assertContains(report(invoke(main, "write_file")), warning)
            assertEquals(listOf(root.resolve(main).path), writes)
        }

    @Test
    fun projectInfoAndResourceUseTheCurrentCheckoutAndExactFile() =
        runTest {
            val root = File("/project").canonicalFile
            val path = root.resolve("src/Example.java").path
            val session = mockk<ProjectSession>()
            every { session.projectPath } returns root.path
            every { session.gitViewModel.state } returns MutableStateFlow(GitState())
            every { session.currentBuild() } returns GradleState()
            every { session.editorViewModel.state } returns
                MutableStateFlow(
                    EditorState(activeDocumentUri = DocumentUri.file(path)),
                )
            coEvery { session.javaAgentContext(emptyList()) } returns "Java project summary"
            coEvery { session.javaAgentContext(listOf(path)) } returns "Example.java — Java 8"
            var disabled = emptySet<String>()
            val server = EmbeddedMcpServer(McpServerConfig(enabled = false), allowTool = { it !in disabled })
            registerIdeTools(server, mockk(), currentSession = { session })

            suspend fun projectInfo(file: String?): String {
                val args = buildJsonObject { file?.let { put("path", it) } }
                val result = server.tools.execute("project_info", args)
                val success = assertIs<ToolResult.Success>(result)
                return assertIs<ToolContent.Text>(success.content.single()).text
            }
            assertContains(projectInfo(null), "Java project summary")
            assertContains(projectInfo(null), "validate_java")
            assertContains(projectInfo(null), "java_quick_fix")
            assertContains(projectInfo(null), "java_quick_fix_batch")
            assertContains(projectInfo(null), "fixLocations")
            assertContains(projectInfo(null), "afterValidation")
            assertContains(projectInfo(null), "nextPage")
            assertContains(projectInfo("src/Example.java"), "Example.java — Java 8")
            val context = server.resources.read("jetaprog://project/context").getOrThrow()
            assertContains(assertIs<ResourceContent.Text>(context).text, "Example.java — Java 8")
            assertContains(context.text, "java_quick_fix")
            assertContains(context.text, "java_quick_fix_batch")
            assertContains(context.text, "fixLocations")
            assertContains(context.text, "afterValidation")
            assertContains(context.text, "nextPage")
            disabled = setOf("java_quick_fix_batch")
            val description =
                server.tools
                    .list()
                    .single { it.name == "validate_java" }
                    .description
            assertContains(description, "java_quick_fix")
            assertTrue("java_quick_fix_batch" !in description)
            assertTrue("java_quick_fix_batch" !in projectInfo(null))
            assertContains(projectInfo(null), "java_quick_fix")
            disabled = setOf("validate_java")
            val restricted = projectInfo(null)
            assertContains(restricted, "Java project summary")
            assertTrue("validate_java" !in restricted && "java_quick_fix" !in restricted)
            val outside = server.tools.execute("project_info", buildJsonObject { put("path", "../Other.java") })
            assertIs<ToolResult.Error>(outside)
        }
}
