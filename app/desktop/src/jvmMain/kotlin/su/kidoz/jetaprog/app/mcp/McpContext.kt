package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.mcp.server.tools.ToolsRegistry
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard

/** A bounded read-only plan. All nested reads go through the same policy and accounting as direct calls. */
internal suspend fun ToolsRegistry.languageContext(
    session: ProjectSession,
    current: () -> ProjectSession?,
    args: JsonObject,
): ToolResult {
    require("queries" !in args && "brief" !in args) { "Use auto or explicit queries." }
    val path = requireNotNull(args.sourceString("path"))
    val guard = WorkspacePathGuard { session.projectPath }
    val absolute = guard.resolve(path)
    val state = session.editorViewModel.state.value
    val uri = fileUri(absolute)
    val active = state.activeDocumentUri?.value == uri
    val position =
        if ("line" in args || "column" in args) {
            requireNotNull(args.symbolPosition()) { "Supply positive line and column." }
        } else {
            require(active) { "Supply line and column for an inactive file." }
            state.cursor.position
        }
    val used = mutableSetOf(LANGUAGE_BATCH, "read_file")

    fun checkPolicy() {
        check(current() === session && used.all { get(it)?.annotations?.readOnlyHint == true }) {
            "Project or read-only permissions changed."
        }
    }

    suspend fun query(
        name: String,
        input: JsonObject,
    ): JsonObject? {
        checkPolicy()
        if (get(name)?.annotations?.readOnlyHint != true) return null
        used.add(name)
        return (execute(name, input) as? ToolResult.Success)?.structuredContent
    }

    suspend fun excerpt(
        file: String,
        line: Int,
    ): JsonObject? {
        val target = guard.resolve(file)
        val editor = session.editorViewModel.openDocumentContent(target) != null
        val input =
            buildJsonObject {
                put("path", file)
                put("source", if (editor) "editor" else "disk")
                put("startLine", line)
                put("endLine", line)
                put("pageSize", "preview")
            }
        val result = query("read_file", input) ?: return null
        val text = result.sourceString("text").orEmpty()
        return buildJsonObject {
            (result - setOf("text", "clipped", "nextCursor")).forEach { (key, value) -> put(key, value) }
            val snippet = text.fileChunk(0, 512)
            put("line", line)
            put("text", snippet)
            if (text != snippet || result["clipped"] == JsonPrimitive(true)) put("clipped", true)
        }
    }
    val line = position.line + 1
    val origin = excerpt(path, line) ?: return ToolResult.Error("Cannot read the selected file.")
    val hash = origin.getValue("sourceSha256")
    require("expectedSha256" !in args || hash == args["expectedSha256"]) { "Stale source." }
    val input =
        buildJsonObject {
            put("path", path)
            put("line", line)
            put("column", position.column + 1)
        }
    val anchored = JsonObject(input + ("expectedSha256" to hash))
    val hover = query("get_hover", anchored)?.sourceString("text")?.fileChunk(0, 768)
    val problem =
        state.workspaceDiagnostics.any {
            it.uri.value == uri && position in it.diagnostic.range.start..it.diagnostic.range.end
        }
    val fixes =
        if (problem || (active && state.cursor.hasSelection)) {
            (query("code_actions", anchored)?.get("actions") as? JsonArray)?.take(3)?.mapNotNull {
                (it as? JsonObject)?.sourceString("title")?.fileChunk(0, 100)
            }
        } else {
            null
        }
    val seen = mutableSetOf(origin.sourceString("path"))
    val context = mutableListOf<JsonObject>()
    var remaining = COMPACT_BYTES - origin.toString().encodeToByteArray().size
    for (name in listOf("go_to_definition", "find_references")) {
        val result = query(name, input) ?: continue
        val locations = result["locations"] as? JsonArray ?: continue
        for (location in locations.filterIsInstance<JsonObject>()) {
            if (seen.size >= 5 || remaining < 256) break
            val file = location.sourceString("path") ?: continue
            val row = location.positiveInt("line") ?: continue
            if (!seen.add(file)) continue
            val snippet = excerpt(file, row) ?: continue
            val item =
                buildJsonObject {
                    put("tool", name)
                    snippet.forEach { (key, value) -> put(key, value) }
                    location["approximate"]?.let { put("approximate", it) }
                }
            remaining -= item.toString().encodeToByteArray().size
            if (remaining >= 0) context.add(item)
        }
    }
    require(origin == excerpt(path, line)) { "Source changed during lookup." }
    checkPolicy()
    val data =
        buildJsonObject {
            origin.forEach { (key, value) -> put(key, value) }
            put("column", position.column + 1)
            hover?.let { put("hover", it) }
            fixes?.let { put("actions", JsonArray(it.map(::JsonPrimitive))) }
            put("context", JsonArray(context))
        }
    require(data.toString().encodeToByteArray().size <= COMPACT_BYTES * 2) { "Context too large." }
    return structured(data)
}
