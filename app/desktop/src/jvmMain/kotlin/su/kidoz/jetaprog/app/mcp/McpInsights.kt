package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard

internal val insightTools =
    mapOf(
        "symbol_context" to "Summarize hover, definition, impact and likely tests at a symbol.",
        "impact_analysis" to "Find direct callers, implementations and references before an edit.",
        "related_tests" to "Find likely tests among direct callers and references by source path.",
    )

private val testPath =
    Regex(
        """(?:^|/)(?:(?i:tests?|__tests__)|[^/]+Tests?)/|(?:Tests?|Specs?|_test|\.test|\.spec)\.[^/]+$""",
    )

internal fun insightTool(
    name: String,
    description: String,
    tools: ToolsRegistry,
    current: () -> ProjectSession?,
): Tool =
    Tool(
        name = name,
        description = "$description Bounded, one-based UTF-16. Requires read_file. Check partial and unavailable.",
        annotations = ToolAnnotations(readOnlyHint = true),
        inputSchema =
            objectSchema(
                "path" to "Project file",
                "expectedSha256" to "Optional source revision",
                required = listOf("path", "line", "column"),
            ) {
                positiveField("line")
                positiveField("column")
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        val path = requireNotNull(args.sourceString("path"))
        val position = requireNotNull(args.symbolPosition())
        val point = JsonObject(args.filterKeys { it in setOf("path", "line", "column") })
        val selected = mutableListOf("find_references", "call_hierarchy")
        if (name != "related_tests") selected.add("find_implementations")
        if (name == "symbol_context") selected.addAll(listOf("get_hover", "go_to_definition"))

        fun allowed(tool: String) = tools.get(tool)?.annotations?.readOnlyHint == true
        val enabled = selected.filter(::allowed)
        require(enabled.isNotEmpty()) { "Enable navigation queries." }

        fun checkPolicy() {
            check(current() === session && allowed(name) && allowed("read_file") && enabled.all(::allowed)) {
                "Project or permissions changed."
            }
        }
        val absolute = WorkspacePathGuard { session.projectPath }.resolve(path)

        suspend fun origin(): JsonObject {
            checkPolicy()
            val source = if (session.editorViewModel.openDocumentContent(absolute) != null) "editor" else "disk"
            val input =
                buildJsonObject {
                    put("path", path)
                    put("source", source)
                    put("startLine", position.line + 1)
                    put("endLine", position.line + 1)
                    put("pageSize", "preview")
                }
            val result = tools.execute("read_file", input) as? ToolResult.Success
            return JsonObject(
                requireNotNull(result?.structuredContent).filterKeys {
                    it in setOf("path", "source", "dirty", "sourceSha256")
                },
            )
        }
        val anchor = origin()
        require("expectedSha256" !in args || anchor.getValue("sourceSha256") == args["expectedSha256"]) {
            "Stale source."
        }
        val reports =
            coroutineScope {
                enabled
                    .map { tool ->
                        async {
                            checkPolicy()
                            tool to (tools.execute(tool, point) as? ToolResult.Success)?.structuredContent
                        }
                    }.awaitAll()
                    .toMap()
            }
        require(anchor == origin()) { "Source changed during lookup." }
        checkPolicy()
        structured(insightResult(name, anchor, selected, reports))
    }

private fun insightResult(
    name: String,
    anchor: JsonObject,
    selected: List<String>,
    reports: Map<String, JsonObject?>,
): JsonObject {
    val unavailable = selected.filter { reports[it] == null }
    var partial = unavailable.isNotEmpty()
    val tests = linkedSetOf<String>()
    var remaining = COMPACT_BYTES
    val result =
        buildJsonObject {
            anchor.forEach { (key, value) -> put(key, value) }
            reports["get_hover"]?.sourceString("text")?.let { put("hover", it.fileChunk(0, 512)) }
            for ((key, report) in reports) {
                if (report == null || key == "get_hover") continue
                val rows = (report["locations"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                if (report["nextCursor"] != null || report["clipped"] == JsonPrimitive(true) ||
                    report.positiveInt("skippedFiles") != null || (report.positiveInt("total") ?: 0) > rows.size
                ) {
                    partial = true
                }
                val items = mutableListOf<JsonObject>()
                for (row in rows) {
                    if (row.sourceString("relation") == "root") continue
                    val path = row.sourceString("path") ?: continue
                    if ("approximate" in row || row.sourceString("relation") == "candidate") partial = true
                    if (key in setOf("find_references", "call_hierarchy") && testPath.containsMatchIn(path)) {
                        if (tests.size < 12 && path.encodeToByteArray().size <= 160) tests.add(path) else partial = true
                    }
                    if (name == "related_tests") continue
                    val size = row.toString().encodeToByteArray().size + 1
                    if (items.size >= 7 || size > remaining) {
                        partial = true
                        continue
                    }
                    items.add(row)
                    remaining -= size
                }
                if (name != "related_tests") put(key, JsonArray(items))
            }
            put("tests", JsonArray(tests.map(::JsonPrimitive)))
            put("partial", partial)
            if (unavailable.isNotEmpty()) put("unavailable", JsonArray(unavailable.map(::JsonPrimitive)))
        }
    require(result.toString().encodeToByteArray().size <= COMPACT_BYTES * 2) { "Context too large." }
    return result
}
