package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.test.GradleTestStatus
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationTarget
import su.kidoz.jetaprog.editor.navigation.SearchScope
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File

internal fun javaOutputSchema(validation: Boolean): JsonObject =
    buildJsonObject {
        val fields =
            if (validation) {
                mapOf("status" to "string", "summary" to "string", "diagnostics" to "array", "fixLocations" to "array")
            } else {
                mapOf("status" to "string", "before" to "string", "sourceSha256" to "string", "edits" to "array")
            }
        put("type", "object")
        putJsonObject("properties") {
            for ((key, type) in fields) putJsonObject(key) { put("type", type) }
        }
        putJsonArray("required") { fields.keys.forEach { add(it) } }
    }

internal fun navigationTool(
    references: Boolean,
    current: () -> ProjectSession?,
): Tool =
    Tool(
        name = if (references) "find_references" else "go_to_definition",
        description = "Query project navigation at a one-based line and UTF-16 column without moving the caret.",
        annotations = ToolAnnotations(readOnlyHint = true),
        inputSchema =
            objectSchema("path" to "Project file", required = listOf("path", "line", "column")) {
                positiveField("line")
                positiveField("column")
                pageFields()
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        val path = args.sourceString("path") ?: return@Tool ToolResult.Error("Missing path.")
        val guard = WorkspacePathGuard { session.projectPath }
        val absolute = guard.resolve(path)
        val line = args.positiveInt("line") ?: return@Tool ToolResult.Error("Expected positive line.")
        val column = args.positiveInt("column") ?: return@Tool ToolResult.Error("Expected positive column.")
        val position = TextPosition(line - 1, column - 1)
        val navigation = session.navigationService
        val targets =
            if (references) {
                navigation.findUsages(absolute, position, SearchScope.PROJECT)?.groups?.flatMap { group ->
                    group.usages.map { it.target }
                }
            } else {
                navigation.getDefinition(absolute, position)?.let(::listOf)
            }
                ?: return@Tool ToolResult.Error(
                    "Unresolved symbol or navigation unavailable. Check indexing and position.",
                )
        if (current() !== session) return@Tool ToolResult.Error("Project changed.")
        val page = McpPage("$absolute:$line:$column:$references", args.sourceString("cursor"))
        var skipped = 0
        targets.forEach {
            if (guard.isInsideWorkspace(it.filePath)) {
                val relative = File(guard.resolve(it.filePath)).relativeTo(File(session.projectPath).canonicalFile)
                page.add(it.location(relative.invariantSeparatorsPath))
            } else {
                skipped++
            }
        }
        page.finish("No project locations.", skipped)
    }

private fun NavigationTarget.location(relative: String): String {
    val end = endPosition ?: position
    val start = "$relative:${position.line + 1}:${position.column + 1}"
    return "$start-${end.line + 1}:${end.column + 1} $name [IDE navigation]"
}

internal fun buildStatus(
    state: GradleState,
    id: String,
): ToolResult {
    if (state.runId != id) return ToolResult.Error("Unknown or superseded build. This ID has no current results.")
    val result = state.lastBuildResult
    val data =
        buildJsonObject {
            put("runId", id)
            put("task", state.runningTask ?: result?.taskPath ?: state.cancelledTask)
            val status =
                when {
                    state.isRunning -> "running"
                    state.cancelledTask != null -> "cancelled"
                    result?.success == true -> "passed"
                    result != null -> "failed"
                    else -> "unavailable"
                }
            put("status", status)
            result?.let { put("exitCode", it.exitCode) }
            put("diagnosticCount", state.diagnostics.size)
            putJsonArray("diagnostics") {
                state.diagnostics.take(20).forEach {
                    val pos = it.position
                    add("${it.filePath}:${pos.line + 1}:${pos.column + 1} ${it.message}".bytePreview(512))
                }
            }
            state.testRun?.let { tests ->
                put("passed", tests.passedCount)
                put("failed", tests.failedCount)
                put("skipped", tests.skippedCount)
                putJsonArray("failures") {
                    tests.suites
                        .asSequence()
                        .flatMap { it.cases }
                        .filter { it.status == GradleTestStatus.FAILED }
                        .take(20)
                        .forEach {
                            add("${it.suiteName}.${it.name} ${it.failureMessage.orEmpty()}".bytePreview(512))
                        }
                }
            }
        }
    return structured(data)
}
