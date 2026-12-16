package su.kidoz.jetaprog.app.mcp

import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.JavaLevels
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_REVIEW_CHARS
import su.kidoz.jetaprog.app.build.java.standardScope
import su.kidoz.jetaprog.mcp.server.EmbeddedMcpServer
import su.kidoz.jetaprog.mcp.server.McpServerConfig
import su.kidoz.jetaprog.mcp.server.protocol.McpDispatcher
import su.kidoz.jetaprog.mcp.server.protocol.ServerInfo
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JavaQuickFixToolTest {
    private val server = EmbeddedMcpServer(McpServerConfig(enabled = false))
    private val root = File("/project").canonicalFile
    private val main = standardScope(".", "main").copy(version = 8, api = 8, estimated = false)
    private val test = standardScope(".", "test").copy(version = 17, api = 17)
    private val levels = MutableStateFlow(JavaLevels(root.invariantSeparatorsPath, listOf(main, test)))
    private val session = mockk<ProjectSession>()
    private val fs = mockk<FileSystem>()
    private val path = "src/main/Names.java"
    private val source = "class Names { Object names = java.util.List.of(1, 2); }"

    init {
        every { session.projectPath } returns root.path
        every { session.javaLevels } returns levels
        registerIdeTools(server, fs, currentSession = { session }, approve = { _, _ -> error("Unexpected approval") })
    }

    private fun args(
        content: String = source,
        line: Int = 1,
        column: Int = content.indexOf("of(") + 1,
        file: String = path,
    ) = buildJsonObject {
        put("path", file)
        put("content", content)
        put("line", line)
        put("column", column)
    }

    private fun text(result: ToolResult): String =
        assertIs<ToolContent.Text>(assertIs<ToolResult.Success>(result).content.single()).text

    private suspend fun fix(arguments: JsonObject): JsonObject =
        Json.parseToJsonElement(text(server.tools.execute("java_quick_fix", arguments))).jsonObject

    private fun applyFix(
        content: String,
        result: JsonObject,
    ): String {
        assertEquals("available", result.getValue("status").jsonPrimitive.content)
        val hash = MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).toHexString()
        assertEquals(hash, result.getValue("sourceSha256").jsonPrimitive.content)
        return result.getValue("edits").jsonArray.fold(content) { draft, edit ->
            val change = edit.jsonObject
            draft.replaceRange(
                change.getValue("startOffset").jsonPrimitive.int,
                change.getValue("endOffset").jsonPrimitive.int,
                change.getValue("newText").jsonPrimitive.content,
            )
        }
    }

    @Test
    fun validationCoordinatesRoundTripThroughMcpWithoutWorkspaceAccess() =
        runTest {
            val dispatcher = McpDispatcher(ServerInfo("test", "1"), server.tools)
            val draft = "// private note\r\nclass C { String s = \"😀\"; Object names = java.util.List.of(1, 2); }"

            suspend fun validate(content: String) =
                text(
                    server.tools.execute(
                        "validate_java",
                        buildJsonObject {
                            put("path", path)
                            put("content", content)
                        },
                    ),
                )
            val report = validate(draft)
            val found = requireNotNull(Regex("""(\d+):(\d+)  java.util.List.of""").find(report))
            val (line, column) = found.destructured
            val request =
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", 1)
                    put("method", "tools/call")
                    putJsonObject("params") {
                        put("name", "java_quick_fix")
                        put("arguments", args(draft, line.toInt(), column.toInt()))
                    }
                }
            val rpc = requireNotNull(dispatcher.handle(request)).getValue("result").jsonObject
            assertEquals(JsonPrimitive(false), rpc["isError"])
            val payload =
                rpc
                    .getValue("content")
                    .jsonArray
                    .single()
                    .jsonObject
                    .getValue("text")
                    .jsonPrimitive.content
            assertFalse("private note" in payload)
            val result = Json.parseToJsonElement(payload).jsonObject
            val updated = applyFix(draft, result)
            assertContains(updated, "unmodifiableList(java.util.Arrays.asList(1, 2))")
            assertContains(validate(updated), "No confirmed platform API issues")
            verify { fs wasNot Called }
        }

    @Test
    fun listingDescribesTheRequiredValidationCoordinates() {
        val tool = requireNotNull(server.tools.get("java_quick_fix"))
        val schema = tool.inputSchema
        assertEquals(
            listOf("path", "content", "line", "column"),
            schema.getValue("required").jsonArray.map { it.jsonPrimitive.content },
        )
        val properties = schema.getValue("properties").jsonObject
        for (field in listOf("line", "column")) {
            assertEquals(JsonPrimitive("integer"), properties.getValue(field).jsonObject["type"])
            assertEquals(JsonPrimitive(1), properties.getValue(field).jsonObject["minimum"])
        }
        assertContains(requireNotNull(server.tools.get("validate_java")).description, tool.name)
    }

    @Test
    fun orderedEditsCanBeAppliedWithoutResortingEvenForNestedMapReplacements() =
        runTest {
            val draft = """class C { Object f(String v) { return java.util.Map.of("a", v, "b", "c"); } }"""
            val result = fix(args(draft))
            val updated = applyFix(draft, result)
            assertContains(updated, "unmodifiableMap")
            assertContains(updated, "requireNonNull(v)")
            val validation =
                server.tools.execute(
                    "validate_java",
                    buildJsonObject {
                        put("path", path)
                        put("content", updated)
                    },
                )
            assertContains(text(validation), "No confirmed platform API issues")
        }

    @Test
    fun syntaxFixRechecksTheProposedBufferAndLeavesOtherFindingsAlone() =
        runTest {
            val draft = "class C { void f() { var n = 1; } Object x = java.util.List.of(); }"
            val result = fix(args(draft, column = draft.indexOf("var") + 1))
            assertEquals(draft.replace("var", "int"), applyFix(draft, result))
            assertContains(result.getValue("title").jsonPrimitive.content, "Replace var")
        }

    @Test
    fun returnsNoEditsForSupportedUnsafeUnrelatedOrStaleFindings() =
        runTest {
            val record = "record R() {}"
            val duplicate = "class C { Object a = java.util.Set.of(1, 1); }"
            val requests =
                listOf(
                    args(file = "src/test/Names.java"),
                    args(duplicate),
                    args(record, column = 1),
                    args(column = 1),
                )
            for (request in requests) {
                val result = fix(request)
                assertEquals("no_fix", result.getValue("status").jsonPrimitive.content)
                assertTrue(result.getValue("edits").jsonArray.isEmpty())
            }
            levels.value = levels.value.copy(scopes = listOf(main.copy(stale = true)))
            val stale = fix(args())
            assertContains(stale.getValue("before").jsonPrimitive.content, "stale")
            assertTrue(stale.getValue("edits").jsonArray.isEmpty())
            levels.value = JavaLevels(root.invariantSeparatorsPath)
            assertContains(fix(args()).getValue("before").jsonPrimitive.content, "unknown")
        }

    @Test
    fun rejectsInvalidPathsPositionsAndOversizedProposals() =
        runTest {
            val invalid =
                listOf(
                    args(file = "../Names.java"),
                    args(file = "Names.kt"),
                    args(line = 0),
                    args(line = Int.MAX_VALUE),
                    args(column = Int.MAX_VALUE),
                    args(content = "x\r\n", column = 2),
                    args(content = " ".repeat(MAX_JAVA_REVIEW_CHARS + 1), column = 1),
                    JsonObject(args() - "column"),
                    JsonObject(args() + ("line" to JsonPrimitive("1"))),
                    JsonObject(args() + ("content" to JsonPrimitive(false))),
                )
            for (request in invalid) assertIs<ToolResult.Error>(server.tools.execute("java_quick_fix", request))
            verify { fs wasNot Called }
        }

    @Test
    fun refusesToReturnEditsAfterSwitchingProjects() =
        runTest {
            var open = true
            val tool = javaQuickFixTool { if (open) session.also { open = false } else null }
            val failure = assertIs<ToolResult.Error>(tool.handler(args()))
            assertContains(failure.message, "changed")
            assertIs<ToolResult.Error>(tool.handler(args()))
        }
}
