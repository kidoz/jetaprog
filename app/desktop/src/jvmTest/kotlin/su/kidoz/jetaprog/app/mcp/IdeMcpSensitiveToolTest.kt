package su.kidoz.jetaprog.app.mcp

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ui.debug.DebugUiState
import su.kidoz.jetaprog.app.viewmodel.DebugViewModel
import su.kidoz.jetaprog.app.viewmodel.EditorViewModel
import su.kidoz.jetaprog.app.viewmodel.GradleViewModel
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class IdeMcpSensitiveToolTest {
    @Test
    fun metadataAlwaysRequiresReview() =
        runTest {
            val root =
                java.nio.file.Files
                    .createTempDirectory("metadata-review")
                    .toFile()
            try {
                val files = mockk<FileSystem>()
                coEvery { files.exists(any()) } returns false
                val decisions = mutableListOf<McpSensitiveAction>()
                val tools =
                    server(session(root, mockk(), mockk()), files) { action, _ ->
                        decisions.add(action)
                        false
                    }.tools
                for (path in listOf(".git/config", ".GIT/config", "sub/.npmrc", "src/Main.kt")) {
                    tools.execute(
                        "write_file",
                        buildJsonObject {
                            put("path", path)
                            put("content", "sample")
                        },
                    )
                    assertEquals(
                        if (path.startsWith("src/")) McpSensitiveAction.EDIT else McpSensitiveAction.REVIEW,
                        decisions.last(),
                    )
                }
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun deniesWritesBuildsAndDebugControlUntilTheUserAllowsThem() =
        runTest {
            val root = File(System.getProperty("java.io.tmpdir"), "mcp-gate-${System.nanoTime()}").apply { mkdirs() }
            try {
                val fileSystem = mockk<FileSystem>()
                coEvery { fileSystem.exists(any()) } returns false
                val gradle = mockk<GradleViewModel>(relaxed = true)
                every { gradle.state } returns MutableStateFlow(GradleState())
                val debug = mockk<DebugViewModel>(relaxed = true)
                every { debug.state } returns MutableStateFlow(DebugUiState(hasSession = true))
                var decisions = 0
                val tools =
                    server(session(root, gradle, debug), fileSystem) { _, _ ->
                        decisions += 1
                        false
                    }.tools

                val write =
                    tools.execute(
                        "write_file",
                        buildJsonObject {
                            put("path", "A.kt")
                            put("content", "fun main() {}")
                        },
                    )
                assertEquals(ToolResult.Error("The user denied: Write A.kt"), write)
                coVerify(exactly = 0) { fileSystem.writeReviewedText(any(), any(), any(), any()) }

                val option =
                    tools.execute(
                        "run_gradle_task",
                        buildJsonObject { put("task", "--init-script=evil.gradle") },
                    )
                assertEquals(ToolResult.Error("Not a Gradle task path: --init-script=evil.gradle"), option)

                val task = tools.execute("run_gradle_task", buildJsonObject { put("task", "clean") })
                assertEquals(ToolResult.Error("The user denied: Run Gradle task clean"), task)
                coVerify(exactly = 0) { gradle.startReviewedTask(any()) }

                val step = tools.execute("debug", buildJsonObject { put("action", "step_over") })
                assertEquals(ToolResult.Error("The user denied: Debug step_over"), step)
                coVerify(exactly = 0) { debug.perform(any()) }
                assertEquals(3, decisions)
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun startsATaskPathAfterTheUserAllowsIt() =
        runTest {
            val root = File(System.getProperty("java.io.tmpdir"), "mcp-allow-${System.nanoTime()}").apply { mkdirs() }
            try {
                val gradle = mockk<GradleViewModel>(relaxed = true)
                every { gradle.state } returns MutableStateFlow(GradleState())
                val tools =
                    server(
                        session(root, gradle, mockk(relaxed = true)),
                        mockk(relaxed = true),
                    ) { _, _ ->
                        true
                    }.tools

                coEvery { gradle.startReviewedTask(":app:test") } returns "run-1"
                val result = tools.execute("run_gradle_task", buildJsonObject { put("task", ":app:test") })

                assertIs<ToolResult.Success>(result)
                coVerify { gradle.startReviewedTask(":app:test") }
            } finally {
                root.deleteRecursively()
            }
        }

    private fun session(
        root: File,
        gradle: GradleViewModel,
        debug: DebugViewModel,
    ): ProjectSession {
        val editor = mockk<EditorViewModel>()
        every { editor.state } returns MutableStateFlow(EditorState())
        val project = mockk<ProjectSession>()
        every { project.projectPath } returns root.canonicalPath
        every { project.gradleViewModel } returns gradle
        every { project.currentBuild() } answers { gradle.state.value }
        every { project.debugViewModel } returns debug
        every { project.currentDebug() } answers { debug.state.value }
        every { project.editorViewModel } returns editor
        return project
    }

    private fun server(
        session: ProjectSession,
        fileSystem: FileSystem,
        approve: suspend (McpSensitiveAction, String) -> Boolean,
    ): EmbeddedMcpServer {
        val mcp = EmbeddedMcpServer(McpServerConfig(enabled = false))
        registerIdeTools(
            server = mcp,
            fileSystem = fileSystem,
            currentSession = { session },
            approve = approve,
        )
        return mcp
    }
}
