package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.JetaProgApplication
import su.kidoz.jetaprog.app.WorkspaceTrust
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Opt in with mcpCrossLanguageTest and the external language servers on PATH. */
class McpCrossLanguageLiveTest {
    @Test
    fun kotlin() =
        exercise(
            "Sample.kt",
            "package example\n\nclass Sample { fun value() = 42 }\nfun use(s: Sample) = s.value()\n",
        )

    @Test
    fun java() = exercise("Sample.java", "public class Sample { int value() { return 42; } Sample next; }")

    @Test
    fun go() = exercise("sample.go", "package sample\n\ntype Sample struct { Value int }\n")

    @Test
    fun typescript() = exercise("sample.ts", "export class Sample { value = 42; }")

    @Test
    fun csharp() = exercise("App/Sample.cs", "public class Sample { public int Value => 42; }")

    private fun fixture(
        root: File,
        file: File,
    ): File {
        when (file.extension) {
            "cs" -> {
                file.parentFile.resolve("App.csproj").writeText(
                    """<Project Sdk="Microsoft.NET.Sdk"><PropertyGroup>""" +
                        "<TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>",
                )
                return root.resolve("App.slnx").apply {
                    writeText("""<Solution><Project Path="App/App.csproj"/></Solution>""")
                }
            }

            "ts" -> {
                root.resolve("package.json").writeText("""{"name":"sample"}""")
                root.resolve("tsconfig.json").writeText("{}")
            }

            "go" -> {
                root.resolve("go.mod").writeText("module example.org/sample\n\ngo 1.22\n")
            }

            "kt" -> {
                root.resolve("settings.gradle").writeText("rootProject.name = 'sample'")
            }
        }
        return root
    }

    private fun exercise(
        path: String,
        source: String,
    ) = runBlocking<Unit> {
        val root = Files.createTempDirectory("mcp-language").toRealPath().toFile()
        val app = JetaProgApplication(mcpPort = 0)
        try {
            val file = root.resolve(path)
            file.parentFile.mkdirs()
            file.writeText(source)
            assertTrue(WorkspaceTrust(root.path, { true }).allow())
            app.openProject(fixture(root, file).path)
            val session = assertNotNull(app.session.value)
            if (file.extension == "cs") {
                session.dotNet.dispatch(DotNetIntent.Sync)
                val request =
                    withTimeout(10000) {
                        app.gradleApprovals.requests
                            .filterNotNull()
                            .first()
                    }
                assertTrue(root.path in request.message)
                request.allow()
                val model = withTimeout(60000) { session.dotNet.state.first { it.evaluated || it.problem != null } }
                assertEquals(null, model.problem)
            }
            val tools = app.mcpServer.tools
            val args = buildJsonObject { put("path", path) }
            val caret =
                buildJsonObject {
                    put("path", path)
                    put("line", source.take(source.indexOf("Sample")).count { it == '\n' } + 1)
                    put("column", source.substringBefore("Sample").substringAfterLast('\n').length + 2)
                    put("expectedSha256", sourceSha256(source))
                }
            session.editorViewModel.perform(EditorIntent.OpenFile(file.path))
            withTimeout(90000) {
                while (true) {
                    val health = tools.execute("lsp_health", args) as ToolResult.Success
                    val servers = assertNotNull(health.structuredContent).getValue("servers").jsonArray
                    check(servers.none { it.jsonObject.sourceString("state") == "initialization_failed" }) {
                        "Startup failed for $path. Check server binaries and dependencies. $servers"
                    }
                    if (servers.any { it.jsonObject.sourceString("state") == "running" }) {
                        val result = tools.execute("document_highlights", caret)
                        val data = (result as? ToolResult.Success)?.structuredContent
                        if (data != null && data.getValue("highlights").jsonArray.isNotEmpty()) {
                            assertEquals(sourceSha256(source), data.sourceString("sourceSha256"))
                            val ranges = data.getValue("highlights").jsonArray
                            val match =
                                ranges.any {
                                    val row = it.jsonObject
                                    val line = row.getValue("line").toString().toInt()
                                    val column = row.getValue("column").toString().toInt()
                                    val end = row.getValue("endColumn").toString().toInt()
                                    source.lines()[line - 1].substring(column - 1, end - 1) == "Sample"
                                }
                            assertTrue(match)
                            if (file.extension in setOf("kt", "java")) assertTrue(ranges.size >= 2)
                            val start = System.nanoTime()
                            repeat(3) {
                                val repeated = tools.execute("document_highlights", caret)
                                assertEquals(data, (repeated as ToolResult.Success).structuredContent)
                            }
                            val elapsed = (System.nanoTime() - start) / 1000000
                            println("MCP $path 3 repeat queries in $elapsed ms. $servers $data")
                            break
                        }
                    }
                    delay(300)
                }
            }
            assertEquals(source, file.readText())
        } finally {
            app.shutdown()
            root.deleteRecursively()
        }
    }
}
