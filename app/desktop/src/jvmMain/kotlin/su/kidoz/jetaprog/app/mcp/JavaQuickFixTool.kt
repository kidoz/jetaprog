package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.JavaAgentValidation
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_REVIEW_CHARS
import su.kidoz.jetaprog.app.build.java.buildLevelFor
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolContent
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.security.MessageDigest

/** Operate exclusively on the caller's proposed content, including files that do not yet exist. */
internal fun javaQuickFixTool(currentSession: () -> ProjectSession?): Tool =
    Tool(
        name = "java_quick_fix",
        description =
            "Request a verified compatibility fix at a validate_java finding without writing. " +
                "Use the same path and full content. Returns JSON with status available or no_fix. " +
                "Check sourceSha256 against the UTF-8 draft, apply edits in order and run validate_java again.",
        inputSchema =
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
                    for (field in listOf("line", "column")) {
                        putJsonObject(field) {
                            put("type", "integer")
                            put("minimum", 1)
                            put("description", "One-based $field from validate_java. Columns count UTF-16 code units.")
                        }
                    }
                }
                putJsonArray("required") {
                    add("path")
                    add("content")
                    add("line")
                    add("column")
                }
            },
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
        val line = args.positiveInt("line") ?: return@Tool ToolResult.Error("Provide a one-based line.")
        val column = args.positiveInt("column") ?: return@Tool ToolResult.Error("Provide a one-based column.")
        val offset =
            content.findingOffset(line, column)
                ?: return@Tool ToolResult.Error("The requested position is outside the proposed source.")
        val level = session.javaLevels.value.buildLevelFor(resolved)
        val report = validateAgentJava(resolved, content, level, fixOffset = offset)
        if (currentSession() !== session || session.javaLevels.value.buildLevelFor(resolved) != level) {
            return@Tool ToolResult.Error("The project or build level changed. Run validate_java again.")
        }
        ToolResult.Success(listOf(ToolContent.Text(report.quickFixResponse(content).toString())))
    }

private fun JsonObject.sourceString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.positiveInt(key: String): Int? =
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

private fun JavaAgentValidation.quickFixResponse(content: String): JsonObject =
    buildJsonObject {
        put("status", if (fix == null) "no_fix" else "available")
        put("before", summary)
        put("sourceSha256", MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).toHexString())
        put("offsets", "Zero-based UTF-16 code units, end exclusive. Apply in listed order.")
        fix?.let { put("title", it.title) }
        putJsonArray("edits") {
            for (edit in fix?.edits.orEmpty().sortedByDescending { it.startOffset }) {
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
