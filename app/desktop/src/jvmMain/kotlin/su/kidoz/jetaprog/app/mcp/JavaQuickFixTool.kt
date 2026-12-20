package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.JavaAgentValidation
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_FINDINGS
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_REVIEW_CHARS
import su.kidoz.jetaprog.app.build.java.buildLevelFor
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.app.build.java.verifyJavaFixes
import su.kidoz.jetaprog.editor.quickfix.TextReplacement
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel

/** Operate exclusively on the caller's proposed content, including files that do not yet exist. */
internal fun javaQuickFixTool(
    batch: Boolean = false,
    currentSession: () -> ProjectSession?,
): Tool =
    Tool(
        name = if (batch) "java_quick_fix_batch" else "java_quick_fix",
        description =
            (
                if (batch) {
                    "Preview fixes for up to $MAX_JAVA_FINDINGS validate_java locations in one file without writing. " +
                        "Use the same page as validate_java. Skips unverified or overlapping fixes. " +
                        "Edits reset afterValidation to page 1. Match its sourceSha256 before reusing locations. "
                } else {
                    "Request a verified compatibility fix at a validate_java finding without writing. "
                }
            ) +
                "Use the same path and full content. Returns JSON with status available or no_fix. " +
                "Check sourceSha256 against the UTF-8 draft, apply edits in order and revalidate before writing.",
        inputSchema = fixSchema(batch),
        annotations = ToolAnnotations(readOnlyHint = true),
        outputSchema = javaOutputSchema(validation = false),
    ) { args ->
        val session = currentSession() ?: return@Tool ToolResult.Error("No project is open.")
        val path =
            args.sourceString("path")?.takeIf { it.isNotBlank() }
                ?: return@Tool ToolResult.Error("Provide a Java file path.")
        val content = args.sourceString("content") ?: return@Tool ToolResult.Error("Provide the full proposed source.")
        if (content.length > MAX_JAVA_REVIEW_CHARS) return@Tool ToolResult.Error("File too large.")
        val resolved =
            try {
                WorkspacePathGuard { session.projectPath }.resolve(path)
            } catch (error: WorkspacePathException) {
                return@Tool ToolResult.Error(error.message ?: "Invalid project path")
            }
        if (languageOf(resolved) != "java") return@Tool ToolResult.Error("Expected a Java source file.")
        val level = session.awaitJavaLevels().buildLevelFor(resolved)
        val response =
            if (batch) {
                val locations =
                    args.locations(content)
                        ?: return@Tool ToolResult.Error(
                            "Provide 1 to $MAX_JAVA_FINDINGS distinct one-based locations within the proposed source.",
                        )
                val before =
                    args.javaValidationPage(resolved, content, level) ?: return@Tool ToolResult.Error(JAVA_PAGE_ERROR)
                batchResponse(resolved, content, level, locations, before)
            } else {
                val line = args.positiveInt("line") ?: return@Tool ToolResult.Error("Provide a one-based line.")
                val column = args.positiveInt("column") ?: return@Tool ToolResult.Error("Provide a one-based column.")
                val offset =
                    content.findingOffset(line, column)
                        ?: return@Tool ToolResult.Error("The requested position is outside the proposed source.")
                val report = validateAgentJava(resolved, content, level, fixOffset = offset)
                fixResponse(content, report.summary, report.fix?.edits.orEmpty()) {
                    report.fix?.let { put("title", it.title) }
                }
            }
        if (currentSession() !== session || session.awaitJavaLevels().buildLevelFor(resolved) != level) {
            return@Tool ToolResult.Error("The project or build level changed. Run validate_java again.")
        }
        structured(response)
    }

private fun fixSchema(batch: Boolean): JsonObject =
    buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("path") {
                put("type", "string")
                put("description", "Project-relative Java source file path")
            }
            putJsonObject("content") {
                put("type", "string")
                put("maxLength", MAX_JAVA_REVIEW_CHARS)
                put("description", "Full proposed source as passed to validate_java")
            }
            if (batch) {
                javaPageSchema()
                putJsonObject("locations") {
                    put("type", "array")
                    put("minItems", 1)
                    put("maxItems", MAX_JAVA_FINDINGS)
                    put("uniqueItems", true)
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") { coordinateFields() }
                        putJsonArray("required") {
                            add("line")
                            add("column")
                        }
                    }
                }
            } else {
                coordinateFields()
            }
        }
        putJsonArray("required") {
            add("path")
            add("content")
            if (batch) {
                add("locations")
            } else {
                add("line")
                add("column")
            }
        }
    }

private fun JsonObjectBuilder.coordinateFields() {
    for (field in listOf("line", "column")) {
        putJsonObject(field) {
            put("type", "integer")
            put("minimum", 1)
            put("description", "One-based $field from validate_java. Columns count UTF-16 code units.")
        }
    }
}

private data class Location(
    val line: Int,
    val column: Int,
    val offset: Int,
)

private fun JsonObject.locations(content: String): List<Location>? {
    val items = this["locations"] as? JsonArray ?: return null
    if (items.size !in 1..MAX_JAVA_FINDINGS) return null
    val locations =
        items.map {
            val item = it as? JsonObject ?: return null
            val line = item.positiveInt("line") ?: return null
            val column = item.positiveInt("column") ?: return null
            val offset = content.findingOffset(line, column) ?: return null
            Location(line, column, offset)
        }
    return locations.takeIf { it.distinct().size == it.size }
}

internal fun JsonObject.sourceString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.positiveInt(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }

// Match validate_java's LF-based line numbering and UTF-16 columns without normalizing the buffer.
private fun String.findingOffset(
    line: Int,
    column: Int,
): Int? {
    var start = 0
    repeat(line - 1) {
        val newline = indexOf('\n', start)
        if (newline < 0) return null
        start = newline + 1
    }
    val end = indexOf('\n', start).let { if (it < 0) length else it }
    if (column > end - start) return null
    val offset = start + (column - 1)
    return offset.takeUnless { this[it] == '\r' || this[it].isLowSurrogate() }
}

private suspend fun batchResponse(
    path: String,
    content: String,
    level: LanguageLevel?,
    locations: List<Location>,
    before: JavaAgentValidation,
): JsonObject {
    val offsets = locations.map { it.offset }.intersect(before.fixLocations.keys)
    val batch = verifyJavaFixes(path, content, level, offsets)
    val after = if (batch.fixes.isEmpty()) before else validateAgentJava(path, batch.updated, level)
    return fixResponse(content, before.summary, batch.fixes.values.flatMap { it.edits }) {
        put("after", after.summary)
        put("afterValidation", after.validationJson(batch.updated, level))
        putJsonArray("results") {
            for (location in locations) {
                val fix = batch.fixes[location.offset]
                add(
                    buildJsonObject {
                        put("line", location.line)
                        put("column", location.column)
                        put("status", if (fix == null) "no_fix" else "available")
                        fix?.let { put("title", it.title) }
                    },
                )
            }
        }
    }
}

private fun fixResponse(
    content: String,
    before: String,
    edits: List<TextReplacement>,
    details: JsonObjectBuilder.() -> Unit,
): JsonObject =
    buildJsonObject {
        put("status", if (edits.isEmpty()) "no_fix" else "available")
        put("before", before)
        put("sourceSha256", sourceSha256(content))
        put("offsets", "Zero-based UTF-16 code units, end exclusive. Apply in listed order.")
        details()
        putJsonArray("edits") {
            for (edit in edits.sortedByDescending { it.startOffset }) {
                add(
                    buildJsonObject {
                        put("startOffset", edit.startOffset)
                        put("endOffset", edit.endOffset)
                        put("newText", edit.newText)
                    },
                )
            }
        }
    }
