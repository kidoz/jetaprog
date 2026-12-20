package su.kidoz.jetaprog.app.mcp

import io.mockk.Called
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
        coEvery { session.awaitJavaLevels() } answers { levels.value }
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

    private suspend fun validate(content: String) =
        text(
            server.tools.execute(
                "validate_java",
                buildJsonObject {
                    put("path", path)
                    put("content", content)
                },
            ),
        )

    private suspend fun call(
        name: String,
        arguments: JsonObject,
    ): String {
        val dispatcher = McpDispatcher(ServerInfo("test", "1"), server.tools)
        val request =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "tools/call")
                putJsonObject("params") {
                    put("name", name)
                    put("arguments", arguments)
                }
            }
        val rpc = requireNotNull(dispatcher.handle(request)).getValue("result").jsonObject
        assertEquals(JsonPrimitive(false), rpc["isError"])
        val text =
            rpc
                .getValue("content")
                .jsonArray
                .single()
                .jsonObject
                .getValue("text")
                .jsonPrimitive.content
        val structured = rpc.getValue("structuredContent").jsonObject
        if (text.startsWith("{")) assertEquals(structured.toString(), text)
        return text
    }

    private suspend fun diagnostics(
        content: String,
        file: String = path,
        page: Int? = null,
    ): JsonObject {
        val arguments =
            buildJsonObject {
                put("path", file)
                put("content", content)
                put("format", "json")
                page?.let { put("page", it) }
            }
        return Json.parseToJsonElement(call("validate_java", arguments)).jsonObject
    }

    private fun JsonObject.locations(): List<JsonObject> = getValue("fixLocations").jsonArray.map { it.jsonObject }

    private fun batchArgs(
        draft: String,
        selected: List<JsonObject>,
        file: String = path,
        page: Int? = null,
    ) = buildJsonObject {
        put("path", file)
        put("content", draft)
        put("locations", JsonArray(selected))
        page?.let { put("page", it) }
    }

    private suspend fun batch(arguments: JsonObject): JsonObject =
        Json.parseToJsonElement(call("java_quick_fix_batch", arguments)).jsonObject

    @Test
    fun jsonDiagnosticsDriveBatchFixesWithoutParsingTextOrExposingTheDraft() =
        runTest {
            val draft =
                "// private note\r\n" +
                    "class C { String s = \"😀\"; void f() { var n = 1; } Object a = java.util.List.of(1, 2); }"
            val report = diagnostics(draft)
            assertEquals(JsonPrimitive("incompatible"), report["status"])
            val level = report.getValue("level").jsonObject
            assertEquals(JsonPrimitive(8), level["version"])
            assertEquals(JsonPrimitive("main"), level["sourceSet"])
            assertEquals(JsonPrimitive(false), level["preview"])
            assertEquals(JsonPrimitive(8), level["apiRelease"])
            assertEquals(JsonPrimitive(true), report["platformApisChecked"])
            val findings = report.getValue("diagnostics").jsonArray.map { it.jsonObject }
            assertEquals(2, findings.size)
            val syntax = findings.first()
            assertEquals(JsonPrimitive("syntax"), syntax["kind"])
            assertEquals(JsonPrimitive("VAR"), syntax["feature"])
            assertEquals(JsonPrimitive(10), syntax["since"])
            assertEquals(JsonPrimitive(2), syntax["line"])
            assertEquals(JsonPrimitive(draft.indexOf("var")), syntax["startOffset"])
            assertEquals(JsonPrimitive(draft.indexOf("var") + 3), syntax["endOffset"])
            assertEquals(JsonPrimitive(draft.substringAfter('\n').indexOf("var") + 1), syntax["column"])
            val api = findings.last()
            assertEquals(JsonPrimitive("platform_api"), api["kind"])
            assertEquals(JsonPrimitive("java.util.List.of"), api["symbol"])
            assertTrue(findings.all { it["canRequestFix"] == JsonPrimitive(true) })
            assertFalse("private note" in report.toString())
            val result = batch(batchArgs(draft, report.locations()))
            val updated = applyFix(draft, result)
            assertContains(updated, "int n = 1")
            assertContains(updated, "unmodifiableList")
            val checked = diagnostics(updated)
            assertEquals(JsonPrimitive("no_findings"), checked["status"])
            assertTrue(checked.locations().isEmpty())
            assertEquals(checked["summary"], result["after"])
            assertEquals(checked, result["afterValidation"])
            verify { fs wasNot Called }
        }

    @Test
    fun jsonDistinguishesUnavailableChecksAndManualFindingsFromCleanFiles() =
        runTest {
            val draft = "record PrivateName() {}"
            levels.value = levels.value.copy(scopes = listOf(main.copy(version = 15, api = null, estimated = true)))
            val report = diagnostics(draft)
            val record =
                report
                    .getValue("diagnostics")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(JsonPrimitive("RECORDS"), record["feature"])
            assertEquals(JsonPrimitive(true), record["previewAvailable"])
            assertEquals(JsonPrimitive(false), record["canRequestFix"])
            assertTrue(report.locations().isEmpty())
            assertFalse("PrivateName" in report.toString())
            val level = report.getValue("level").jsonObject
            assertEquals(JsonPrimitive(true), level["estimated"])
            assertEquals(JsonPrimitive(true), level["apiInferredFromSource"])
            val descriptor = diagnostics("module example {}", "src/main/module-info.java")
            assertEquals(JsonPrimitive(false), descriptor["platformApisChecked"])
            assertContains(descriptor.getValue("platformApiUncheckedReason").jsonPrimitive.content, "Module")
            levels.value = levels.value.copy(scopes = listOf(main.copy(stale = true)))
            val stale = diagnostics(draft)
            assertEquals(JsonPrimitive("unchecked"), stale["status"])
            assertEquals(JsonPrimitive("stale_model"), stale["uncheckedReason"])
            assertTrue(stale.locations().isEmpty())
            levels.value = JavaLevels(root.invariantSeparatorsPath)
            val unknown = diagnostics(draft)
            assertEquals(JsonPrimitive("unknown_level"), unknown["uncheckedReason"])
            assertTrue(unknown.getValue("diagnostics").jsonArray.isEmpty())
        }

    @Test
    fun validateDefaultsToTextAndRejectsBadFormatsOrNonStringDrafts() =
        runTest {
            val schema = requireNotNull(server.tools.get("validate_java")).inputSchema
            val format =
                schema
                    .getValue("properties")
                    .jsonObject
                    .getValue("format")
                    .jsonObject
            assertEquals(JsonPrimitive("text"), format["default"])
            assertEquals(listOf("text", "json"), format.getValue("enum").jsonArray.map { it.jsonPrimitive.content })
            val request = JsonObject(args() - "line" - "column")
            val plain = JsonObject(request + ("format" to JsonPrimitive("text")))
            assertEquals(validate(source), call("validate_java", plain))
            for (bad in listOf(JsonPrimitive(false), JsonPrimitive("xml"), JsonArray(emptyList()))) {
                val invalid = JsonObject(request + ("format" to bad))
                assertIs<ToolResult.Error>(server.tools.execute("validate_java", invalid))
            }
            val invalid = JsonObject(request + ("content" to JsonPrimitive(true)))
            assertIs<ToolResult.Error>(server.tools.execute("validate_java", invalid))
            val large = diagnostics(" ".repeat(MAX_JAVA_REVIEW_CHARS + 1))
            assertEquals(JsonPrimitive("file_too_large"), large["uncheckedReason"])
            assertTrue(large.locations().isEmpty())
            verify { fs wasNot Called }
        }

    @Test
    fun validationDiscardsFindingsWhenTheBuildLevelChangesDuringInspection() =
        runTest {
            val changed = levels.value.copy(scopes = listOf(main.copy(version = 17, api = 17)))
            coEvery { session.awaitJavaLevels() } returns levels.value andThen changed
            val request =
                buildJsonObject {
                    put("path", path)
                    put("content", source)
                    put("format", "json")
                }
            val result = server.tools.execute("validate_java", request)
            assertContains(assertIs<ToolResult.Error>(result).message, "changed")
            verify { fs wasNot Called }
        }

    @Test
    fun validationCoordinatesRoundTripThroughMcpWithoutWorkspaceAccess() =
        runTest {
            val draft = "// private note\r\nclass C { String s = \"😀\"; Object names = java.util.List.of(1, 2); }"

            val report = validate(draft)
            val found = requireNotNull(Regex("""(\d+):(\d+)  java.util.List.of""").find(report))
            val (line, column) = found.destructured
            val payload = call("java_quick_fix", args(draft, line.toInt(), column.toInt()))
            assertFalse("private note" in payload)
            val result = Json.parseToJsonElement(payload).jsonObject
            assertFalse("afterValidation" in result)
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

    @Test
    fun batchPreviewsOnlySelectedFindingsAndRoundTripsInApplicationOrder() =
        runTest {
            val draft =
                "// private note\r\n" +
                    "class C { String s = \"😀\"; void f() { var n = 1; var m = 2L; }\r\n" +
                    "Object names = java.util.List.of(1, 2); }"
            val report = diagnostics(draft)
            val before = report.getValue("summary").jsonPrimitive.content
            val found = report.locations()
            assertEquals(3, found.size, before)
            assertEquals(validate(draft), before)
            assertFalse("private note" in report.toString())
            val selected = listOf(found[2], found[0])
            val result = batch(batchArgs(draft, selected))
            assertEquals(before, result.getValue("before").jsonPrimitive.content)
            assertEquals(report["sourceSha256"], result["sourceSha256"])
            assertFalse("private note" in result.toString())
            val results = result.getValue("results").jsonArray.map { it.jsonObject }
            assertEquals(selected, results.map { JsonObject(it - "title" - "status") })
            assertTrue(results.all { it["status"] == JsonPrimitive("available") && "title" in it })
            val updated = applyFix(draft, result)
            assertContains(updated, "int n = 1; var m = 2L;")
            assertContains(updated, "unmodifiableList(java.util.Arrays.asList(1, 2))")
            val after = validate(updated)
            assertEquals(after, result.getValue("after").jsonPrimitive.content)
            assertEquals(1, diagnostics(updated).locations().size)
            verify { fs wasNot Called }
        }

    @Test
    fun afterValidationCanDriveAnotherBatchWithShiftedCoordinates() =
        runTest {
            val draft = "// private note\r\nclass C { String s = \"😀\"; void f() { var n = 1L; var m = 2; } }"
            val original = diagnostics(draft).locations()
            assertEquals(2, original.size)
            val first = batch(batchArgs(draft, original.take(1)))
            val updated = applyFix(draft, first)
            assertEquals(draft.replace("var n", "long n"), updated)
            val remaining = first.getValue("afterValidation").jsonObject
            assertEquals(JsonPrimitive("incompatible"), remaining["status"])
            assertEquals(first["after"], remaining["summary"])
            assertFalse("private note" in remaining.toString())
            assertEquals(
                original
                    .last()
                    .getValue("column")
                    .jsonPrimitive.int + 1,
                remaining
                    .locations()
                    .single()
                    .getValue("column")
                    .jsonPrimitive.int,
            )
            val second = batch(batchArgs(updated, remaining.locations()))
            assertEquals(remaining["sourceSha256"], second["sourceSha256"])
            val corrected = applyFix(updated, second)
            assertEquals(updated.replace("var m", "int m"), corrected)
            assertEquals(diagnostics(corrected), second["afterValidation"])
            verify { fs wasNot Called }
        }

    @Test
    fun noFixKeepsTheOriginalDiagnosticsAndHashEvenForAReportedCandidate() =
        runTest {
            val draft = "class C { Object a = java.util.Set.of(1, 1); }"
            val report = diagnostics(draft)
            val result = batch(batchArgs(draft, report.locations()))
            assertEquals(JsonPrimitive("no_fix"), result["status"])
            assertEquals(JsonPrimitive("incompatible"), report["status"])
            assertEquals(report, result["afterValidation"])
            assertEquals(report["sourceSha256"], result["sourceSha256"])
            assertTrue(result.getValue("edits").jsonArray.isEmpty())
            verify { fs wasNot Called }
        }

    @Test
    fun batchSkipsOverlappingAndUnsafeReplacementsAndReportsRemainingIssues() =
        runTest {
            val draft =
                """class C { Object a = java.util.List.of((String) "x".repeat(2)); """ +
                    "Object b = java.util.Set.of(1, 1); }"
            val found = diagnostics(draft).locations()
            assertEquals(3, found.size)
            val result = batch(batchArgs(draft, found))
            val statuses =
                result.getValue("results").jsonArray.map {
                    it.jsonObject
                        .getValue("status")
                        .jsonPrimitive.content
                }
            assertEquals(listOf("no_fix", "available", "no_fix"), statuses)
            val updated = applyFix(draft, result)
            assertContains(updated, "java.util.List.of((String) java.lang.String.join")
            assertContains(updated, "java.util.Set.of(1, 1)")
            assertEquals(validate(updated), result.getValue("after").jsonPrimitive.content)
            assertEquals(diagnostics(updated), result["afterValidation"])
        }

    @Test
    fun batchUsesTheExactFileLevelAndDiscardsResultsAfterAProjectSwitch() =
        runTest {
            val found = diagnostics(source).locations()
            val request = batchArgs(source, found)
            var open = true
            val tool = javaQuickFixTool(batch = true) { if (open) session.also { open = false } else null }
            assertContains(assertIs<ToolResult.Error>(tool.handler(request)).message, "changed")
            val supported = batch(batchArgs(source, found, "src/test/Names.java"))
            assertEquals(JsonPrimitive("no_fix"), supported["status"])
            assertTrue(supported.getValue("edits").jsonArray.isEmpty())
            levels.value = levels.value.copy(scopes = listOf(main.copy(stale = true)))
            val stale = batch(request)
            assertContains(stale.getValue("before").jsonPrimitive.content, "stale")
            assertEquals(stale["before"], stale["after"])
            assertEquals(diagnostics(source), stale["afterValidation"])
            assertTrue(stale.getValue("edits").jsonArray.isEmpty())
            verify { fs wasNot Called }
        }

    @Test
    fun batchRejectsAnInFlightLevelChangeEvenInTheSameSession() =
        runTest {
            val request = batchArgs(source, diagnostics(source).locations())
            var calls = 0
            val tool =
                javaQuickFixTool(batch = true) {
                    calls++
                    if (calls == 2) {
                        levels.value = levels.value.copy(scopes = listOf(main.copy(version = 17, api = 17)))
                    }
                    session
                }
            assertContains(assertIs<ToolResult.Error>(tool.handler(request)).message, "changed")
            verify { fs wasNot Called }
        }

    @Test
    fun pagesCoverEveryFindingInSourceOrderWithAbsoluteCoordinates() =
        runTest {
            val variables = (1..11).joinToString("\r\n") { "  var n$it = $it;" }
            val draft = "class C { void f() {\r\n$variables\r\n} }"
            val first = diagnostics(draft)
            assertEquals(diagnostics(draft, page = 1), first)
            assertEquals(validate(draft), first.getValue("summary").jsonPrimitive.content)
            val second = diagnostics(draft, page = first.getValue("nextPage").jsonPrimitive.int)
            val last = diagnostics(draft, page = second.getValue("nextPage").jsonPrimitive.int)
            val pages = listOf(first, second, last)
            assertEquals(listOf(1, 2, 3), pages.map { it.getValue("page").jsonPrimitive.int })
            assertEquals(listOf(5, 5, 1), pages.map { it.locations().size })
            assertFalse("nextPage" in last)
            for (page in pages) {
                assertEquals(JsonPrimitive(5), page["pageSize"])
                assertEquals(JsonPrimitive(11), page["totalFindings"])
                assertEquals(first["sourceSha256"], page["sourceSha256"])
                assertEquals(first["level"], page["level"])
            }
            val findings = pages.flatMap { it.getValue("diagnostics").jsonArray }.map { it.jsonObject }
            assertEquals((2..12).toList(), findings.map { it.getValue("line").jsonPrimitive.int })
            assertTrue(findings.all { it["column"] == JsonPrimitive(3) })
            assertEquals(
                (1..11).map { draft.indexOf("var n$it =") },
                findings.map { it.getValue("startOffset").jsonPrimitive.int },
            )
            val textPage =
                call(
                    "validate_java",
                    buildJsonObject {
                        put("path", path)
                        put("content", draft)
                        put("page", 2)
                    },
                )
            assertEquals(second["summary"], JsonPrimitive(textPage))
            assertContains(textPage, "7:3  Local variable")
            assertFalse("2:3  Local variable" in textPage)
            assertFalse("more findings" in last.getValue("summary").jsonPrimitive.content)
            verify { fs wasNot Called }
        }

    @Test
    fun pageWithoutCandidatesDoesNotHideLaterApiFindingsAndNoFixKeepsItsPage() =
        runTest {
            val records = (1..5).joinToString("\n") { "record R$it() {}" }
            val draft = "class C {\n$records\nString s = \"😀\"; Object x = java.util.Set.of(1, 1); }"
            val first = diagnostics(draft)
            assertTrue(first.locations().isEmpty())
            val second = diagnostics(draft, page = first.getValue("nextPage").jsonPrimitive.int)
            val issue =
                second
                    .getValue("diagnostics")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals(JsonPrimitive("platform_api"), issue["kind"])
            assertEquals(JsonPrimitive(draft.indexOf("of(")), issue["startOffset"])
            assertEquals(JsonPrimitive(draft.substringAfterLast('\n').indexOf("of(") + 1), issue["column"])
            val result = batch(batchArgs(draft, second.locations(), page = 2))
            assertEquals(JsonPrimitive("no_fix"), result["status"])
            assertEquals(second, result["afterValidation"])
            verify { fs wasNot Called }
        }

    @Test
    fun bothToolsRejectInvalidOrOutOfRangePages() =
        runTest {
            val request = batchArgs(source, diagnostics(source).locations())
            for (name in listOf("validate_java", "java_quick_fix_batch")) {
                val tool = requireNotNull(server.tools.get(name))
                val schema =
                    tool.inputSchema
                        .getValue("properties")
                        .jsonObject
                        .getValue("page")
                        .jsonObject
                assertEquals(JsonPrimitive("integer"), schema["type"])
                assertEquals(JsonPrimitive(1), schema["minimum"])
                assertEquals(JsonPrimitive(1), schema["default"])
                val base = if (name == "validate_java") JsonObject(request - "locations") else request
                val invalid =
                    listOf(0, -1, 2, Int.MAX_VALUE).map { JsonPrimitive(it) } +
                        listOf(JsonPrimitive("1"), JsonPrimitive(1.5), JsonPrimitive(true), JsonArray(emptyList()))
                for (page in invalid) {
                    val result = server.tools.execute(name, JsonObject(base + ("page" to page)))
                    assertContains(assertIs<ToolResult.Error>(result).message, "page")
                }
            }
            verify { fs wasNot Called }
        }

    @Test
    fun batchUsesOnlyTheRequestedPageAndRestartsAfterAnEdit() =
        runTest {
            val variables = (1..6).joinToString("\n") { "var n$it = $it;" }
            val draft = "class C { void f() {\n$variables\n} }"
            val report = diagnostics(draft)
            val found = report.locations()
            assertEquals(JsonPrimitive(6), report["totalFindings"])
            assertEquals(5, report.getValue("diagnostics").jsonArray.size)
            assertEquals(5, found.size)
            val hidden =
                buildJsonObject {
                    put("line", 7)
                    put("column", 1)
                }
            val skipped = batch(batchArgs(draft, listOf(hidden)))
            assertEquals(JsonPrimitive("no_fix"), skipped["status"])
            val second = diagnostics(draft, page = report.getValue("nextPage").jsonPrimitive.int)
            assertEquals(listOf(hidden), second.locations())
            val later = batch(batchArgs(draft, second.locations(), page = 2))
            assertEquals(second["summary"], later["before"])
            val corrected = applyFix(draft, later)
            assertEquals(draft.replace("var n6", "int n6"), corrected)
            val restarted = later.getValue("afterValidation").jsonObject
            assertEquals(diagnostics(corrected), restarted)
            assertEquals(found, restarted.locations())
            assertEquals(JsonPrimitive(1), restarted["page"])
            assertFalse("nextPage" in restarted)
            val visible = batch(batchArgs(draft, found))
            val updated = applyFix(draft, visible)
            assertEquals(draft.replace("var", "int").replace("int n6", "var n6"), updated)
            assertEquals(listOf(hidden), visible.getValue("afterValidation").jsonObject.locations())
        }

    @Test
    fun batchAdvertisesAndEnforcesBoundedUniqueCoordinates() =
        runTest {
            val tool = requireNotNull(server.tools.get("java_quick_fix_batch"))
            assertContains(tool.description, "afterValidation")
            assertContains(requireNotNull(server.tools.get("validate_java")).description, tool.name)
            val schema =
                tool.inputSchema
                    .getValue("properties")
                    .jsonObject
                    .getValue("locations")
                    .jsonObject
            assertEquals(JsonPrimitive(1), schema["minItems"])
            assertEquals(JsonPrimitive(5), schema["maxItems"])
            assertEquals(JsonPrimitive(true), schema["uniqueItems"])
            val point = diagnostics(source).locations().single()
            val valid = batchArgs(source, listOf(point))
            val invalid =
                listOf(
                    args(),
                    JsonObject(valid + ("locations" to point)),
                    batchArgs(source, emptyList()),
                    batchArgs(source, listOf(point, point)),
                    batchArgs(source, List(6) { JsonObject(point + ("column" to JsonPrimitive(it + 1))) }),
                    batchArgs(source, listOf(point, JsonObject(point - "line"))),
                    batchArgs(source, listOf(point, JsonObject(point + ("line" to JsonPrimitive("1"))))),
                    batchArgs(source, listOf(point, JsonObject(point + ("column" to JsonPrimitive(Int.MAX_VALUE))))),
                    batchArgs(source, listOf(point), "../Names.java"),
                )
            for (request in invalid) assertIs<ToolResult.Error>(server.tools.execute(tool.name, request))
            verify { fs wasNot Called }
        }
}
