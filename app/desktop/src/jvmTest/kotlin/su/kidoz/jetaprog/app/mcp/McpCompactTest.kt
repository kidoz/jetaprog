package su.kidoz.jetaprog.app.mcp

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.newProjectMcpServer
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.ServerInfo
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpCompactTest {
    private val session = mockk<ProjectSession>()
    private val editor = MutableStateFlow(EditorState())
    private var disabled = emptySet<String>()
    private var compact = false
    private val server = newProjectMcpServer(0) { it !in disabled }
    private val dispatcher = McpDispatcher(ServerInfo("test", "1"), server.tools)

    init {
        every { session.editorViewModel.state } returns editor
        every { session.currentBuild() } returns GradleState()
        registerIdeTools(server, JvmFileSystem(), { session }, compact = { compact })
    }

    private suspend fun request(
        name: String? = null,
        arguments: JsonObject = buildJsonObject {},
    ): JsonObject =
        requireNotNull(
            dispatcher.handle(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", 1)
                    put("method", if (name == null) "tools/list" else "tools/call")
                    if (name != null) {
                        putJsonObject("params") {
                            put("name", name)
                            put("arguments", arguments)
                        }
                    }
                },
            ),
        )

    private suspend fun inspect(
        name: String? = null,
        args: JsonObject? = null,
    ) = request(
        "inspect",
        buildJsonObject {
            if (name != null) put("tool", name)
            if (args != null) put("arguments", args)
        },
    )

    private fun JsonObject.result() = getValue("result").jsonObject

    private fun JsonObject.text() =
        result()
            .getValue("content")
            .jsonArray
            .single()
            .jsonObject
            .getValue("text")
            .jsonPrimitive.content

    private fun JsonObject.data() = result().getValue("structuredContent").jsonObject

    private fun JsonObject.catalog() =
        result().getValue("tools").jsonArray.associateBy {
            it.jsonObject
                .getValue("name")
                .jsonPrimitive.content
        }

    private fun JsonObject.bytes() = toString().encodeToByteArray().size

    @Test
    fun compactCatalogKeepsActionsSeparateAndLoadsExactSchemas() =
        runTest {
            val full = request()
            assertTrue("error" in inspect())
            compact = true
            val small = request()
            val direct = mcpActions + setOf("project_info", "read_file", "search_text")
            assertEquals(direct + "inspect", small.catalog().keys)
            for (name in direct) assertEquals(full.catalog()[name], small.catalog()[name])
            for (name in full.catalog().keys - direct) {
                assertEquals(full.catalog()[name], Json.parseToJsonElement(inspect(name).text()))
            }
            println("Catalog bytes ${full.bytes()} -> ${small.bytes()}")
            assertTrue(small.bytes() * 2 < full.bytes())
            assertEquals(request("get_diagnostics"), inspect("get_diagnostics", buildJsonObject {}))
            assertEquals("true", inspect("validate_java", buildJsonObject {}).result()["isError"].toString())
            for (name in mcpActions + "inspect") assertTrue("error" in inspect(name, buildJsonObject {}))
            disabled = setOf("get_diagnostics")
            assertFalse("get_diagnostics" in request().toString())
            assertTrue("error" in inspect("get_diagnostics", buildJsonObject {}))
            assertTrue("error" in request("get_diagnostics"))
            disabled = mcpEntries
            assertTrue(request().catalog().isEmpty())
        }

    @Test
    fun liveSuggestionsRespectPolicyWithoutChangingCachedCatalog() =
        runTest {
            compact = true
            val catalog = request()
            assertTrue(inspect().text().startsWith("list_directory"))
            editor.value = EditorState(activeDocumentUri = DocumentUri.file("/project/Private.java"))
            assertTrue(inspect().text().startsWith("validate_java"))
            assertFalse("Private" in inspect().text())
            every { session.currentBuild() } returns GradleState(runId = "test")
            assertTrue(inspect().text().startsWith("build_status"))
            assertEquals(catalog, request())
            disabled = mcpJava + "build_status"
            val filtered = inspect().text()
            assertTrue(filtered.startsWith("go_to_definition"))
            assertTrue(disabled.none { it in filtered })
        }

    @Test
    fun compactPagesPreserveSourceAndEverySearchHit() =
        runTest {
            val root = Files.createTempDirectory("compact").toRealPath().toFile()
            try {
                every { session.projectPath } returns root.path
                val file = root.resolve("Sample.kt")
                val source = "a".repeat(COMPACT_BYTES - 1) + "🌲" + "b".repeat(PREVIEW_BYTES)
                file.writeText(source)
                val read = buildJsonObject { put("path", file.name) }
                val large = request("read_file", read)
                compact = true
                val small = request("read_file", read)
                println("File page bytes ${large.bytes()} -> ${small.bytes()}")
                assertTrue(small.bytes() * 6 < large.bytes())
                assertEquals(large.data()["sourceSha256"], small.data()["sourceSha256"])
                assertEquals(source, pages("read_file", read).joinToString(""))
                file.writeText((1..201).joinToString("\n") { "match $it" })
                val search = buildJsonObject { put("query", "match") }
                val hits = pages("search_text", search)
                assertEquals(11, hits.size)
                assertEquals((1..201).map { "Sample.kt:$it:match $it" }, hits.flatMap { it.lines() })
            } finally {
                root.deleteRecursively()
            }
        }

    private suspend fun pages(
        name: String,
        args: JsonObject,
    ): List<String> =
        buildList {
            var next = request(name, args).data()
            while (true) {
                val text = next.getValue("text").jsonPrimitive.content
                assertTrue(text.encodeToByteArray().size <= COMPACT_BYTES)
                add(text)
                val cursor = next["nextCursor"] ?: break
                check(size < 20)
                next = request(name, JsonObject(args + ("cursor" to cursor))).data()
            }
        }
}
