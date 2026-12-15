package su.kidoz.jetaprog.app.mcp

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.viewmodel.GitState
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.resources.ResourceContent
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertIs

class IdeMcpJavaContextTest {
    @Test
    fun projectInfoAndResourceUseTheCurrentCheckoutAndExactFile() =
        runTest {
            val root = File("/project").canonicalFile
            val path = root.resolve("src/Example.java").path
            val session = mockk<ProjectSession>()
            every { session.projectPath } returns root.path
            every { session.gitViewModel.state } returns MutableStateFlow(GitState())
            every { session.gradleViewModel.state } returns MutableStateFlow(GradleState())
            every { session.editorViewModel.state } returns
                MutableStateFlow(
                    EditorState(activeDocumentUri = DocumentUri.file(path)),
                )
            every { session.javaAgentContext(emptyList()) } returns "Java project summary"
            every { session.javaAgentContext(listOf(path)) } returns "Example.java — Java 8"
            val server = EmbeddedMcpServer(McpServerConfig(enabled = false))
            registerIdeTools(server, mockk(), currentSession = { session })

            suspend fun projectInfo(file: String?): String {
                val args = buildJsonObject { file?.let { put("path", it) } }
                val result = server.tools.execute("project_info", args)
                val success = assertIs<ToolResult.Success>(result)
                return assertIs<ToolContent.Text>(success.content.single()).text
            }
            assertContains(projectInfo(null), "Java project summary")
            assertContains(projectInfo("src/Example.java"), "Example.java — Java 8")
            val context = server.resources.read("jetaprog://project/context").getOrThrow()
            assertContains(assertIs<ResourceContent.Text>(context).text, "Example.java — Java 8")
            val outside = server.tools.execute("project_info", buildJsonObject { put("path", "../Other.java") })
            assertIs<ToolResult.Error>(outside)
        }
}
