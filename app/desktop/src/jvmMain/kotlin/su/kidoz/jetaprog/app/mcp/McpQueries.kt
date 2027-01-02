package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.navigation.typeRelation
import su.kidoz.jetaprog.app.ui.navigation.HierarchyEdge
import su.kidoz.jetaprog.app.ui.navigation.HierarchyMode
import su.kidoz.jetaprog.app.ui.navigation.HierarchyPage
import su.kidoz.jetaprog.app.ui.navigation.impact
import su.kidoz.jetaprog.build.gradle.state.GradleState
import su.kidoz.jetaprog.build.gradle.test.GradleTestStatus
import su.kidoz.jetaprog.common.fileUri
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

internal val navigationTools =
    mapOf(
        "go_to_definition" to "Find the definition.",
        "find_references" to "Find project references.",
        "find_implementations" to "Find implementations of an interface or method.",
        "call_hierarchy" to "Show callers or callees up to depth 1–6 (default 1).",
        "type_hierarchy" to "Show direct supertypes and subtypes. Repeat at a returned position to expand.",
    )

internal fun navigationTool(
    name: String,
    description: String,
    current: () -> ProjectSession?,
    compact: () -> Boolean,
): Tool =
    Tool(
        name = name,
        description = "$description Use a one-based line and UTF-16 column. The caret stays in place.",
        annotations = ToolAnnotations(readOnlyHint = true),
        inputSchema =
            objectSchema("path" to "Project file", required = listOf("path", "line", "column")) {
                positiveField("line")
                positiveField("column")
                pageFields()
                if (name == "call_hierarchy") {
                    putJsonObject("depth") {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", 6)
                    }
                    putJsonObject("direction") {
                        put("type", "string")
                        put("description", "incoming (default) or outgoing")
                        putJsonArray("enum") {
                            add("incoming")
                            add("outgoing")
                        }
                    }
                }
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        val path = args.sourceString("path") ?: return@Tool ToolResult.Error("Missing path.")
        val guard = WorkspacePathGuard { session.projectPath }
        val absolute = guard.resolve(path)
        val position = args.symbolPosition() ?: return@Tool ToolResult.Error("Expected positive line and column.")
        val direction = args.sourceString("direction") ?: "incoming"
        if (direction != "incoming" && direction != "outgoing") return@Tool ToolResult.Error("Unknown direction.")
        val depth = if ("depth" in args) args.positiveInt("depth") else 1
        if (depth == null || depth !in 1..6 || (depth > 1 && name != "call_hierarchy")) {
            return@Tool ToolResult.Error("Call depth must be between 1 and 6.")
        }
        val page = McpPage("$absolute:$position:$name:$direction:$depth", args.sourceString("cursor"), compact())
        var truncated: Boolean? = null
        val navigation = session.navigationService
        var skipped = 0

        fun addLocation(
            target: NavigationTarget,
            relation: String = "",
            approximate: Boolean = false,
            sites: Int = 0,
            edge: HierarchyEdge? = null,
        ) {
            if (target.library != null || target.filePath.isBlank() || !guard.isInsideWorkspace(target.filePath)) {
                skipped++
                return
            }
            val relative = File(guard.resolve(target.filePath)).relativeTo(File(session.projectPath).canonicalFile)
            val path = relative.invariantSeparatorsPath
            val parent =
                edge?.parent?.let {
                    val file = File(guard.resolve(it.filePath))
                    file.relativeTo(File(session.projectPath).canonicalFile).invariantSeparatorsPath
                }
            val prefix =
                if (edge != null && parent != null) {
                    "depth ${edge.depth} from ${edge.parent.location(parent)} "
                } else {
                    ""
                }
            if (edge != null) page.revision("$approximate:$sites")
            page.add(prefix + relation + target.location(path)) {
                buildJsonObject {
                    target.writeLocation(this, path)
                    if (relation.isNotEmpty()) put("relation", relation.trim())
                    if (approximate || target.approximate) put("approximate", true)
                    if (sites > 0) put("callSites", sites)
                    if (edge != null && parent != null) {
                        put("depth", edge.depth)
                        putJsonObject("parent") { edge.parent.writeLocation(this, parent) }
                    }
                }
            }
        }

        val unavailable = ToolResult.Error("Unresolved symbol or navigation unavailable. Check indexing and position.")
        when (name) {
            "find_references" -> {
                val usages = navigation.findUsages(absolute, position, SearchScope.PROJECT) ?: return@Tool unavailable
                usages.groups.forEach { group ->
                    group.usages.forEach {
                        addLocation(it.target, "${it.usageKind.name.lowercase()} ", usages.approximate)
                    }
                }
            }

            "go_to_definition" -> {
                addLocation(navigation.getDefinition(absolute, position) ?: return@Tool unavailable)
            }

            "find_implementations" -> {
                val targets = navigation.getImplementations(absolute, position)
                if (targets.isEmpty() &&
                    !session.languageRegistry.supportsImplementation(languageOf(absolute), fileUri(absolute))
                ) {
                    return@Tool ToolResult.Error(
                        "Implementation lookup unavailable. Open the file with a supporting language server.",
                    )
                }
                targets.forEach { addLocation(it) }
            }

            else -> {
                val calls = name == "call_hierarchy"
                val hierarchy =
                    if (calls) {
                        navigation.getCallHierarchy(absolute, position, direction == "incoming")
                    } else {
                        navigation.getTypeHierarchy(absolute, position)
                    } ?: return@Tool unavailable
                if (!hierarchy.chooseRoot) addLocation(hierarchy.target, "root ", hierarchy.approximate)
                if (depth > 1 && !hierarchy.chooseRoot) {
                    val mode = if (direction == "incoming") HierarchyMode.CALLERS else HierarchyMode.CALLEES
                    val graph =
                        navigation.impact(
                            HierarchyPage(mode, hierarchy),
                            maxDepth = depth,
                            allowed = {
                                it.library == null && it.filePath.isNotBlank() && guard.isInsideWorkspace(it.filePath)
                            },
                        ) { current() === session }
                    truncated = graph.message != null
                    for (edge in graph.impact.orEmpty()) {
                        val child = edge.node
                        addLocation(child.target, "$direction ", edge.approximate, child.callSites.size, edge)
                    }
                } else {
                    for (child in hierarchy.children) {
                        val relation =
                            when {
                                hierarchy.chooseRoot -> "candidate"
                                calls -> direction
                                else -> child.typeRelation
                            }
                        addLocation(
                            child.target,
                            "$relation ",
                            hierarchy.approximate || child.approximate,
                            child.callSites.size,
                        )
                    }
                }
            }
        }
        if (current() !== session) return@Tool ToolResult.Error("Project changed.")
        page.finish("No project locations.", skipped, symbolLimitReached = truncated)
    }

internal fun JsonObject.symbolPosition(): TextPosition? {
    val line = positiveInt("line") ?: return null
    val column = positiveInt("column") ?: return null
    return TextPosition(line - 1, column - 1)
}

internal fun NavigationTarget.writeLocation(
    output: JsonObjectBuilder,
    path: String,
) {
    output.put("path", path)
    output.put("name", name)
    output.put("kind", kind.name)
    output.put("line", position.line + 1)
    output.put("column", position.column + 1)
    endPosition?.let {
        output.put("endLine", it.line + 1)
        output.put("endColumn", it.column + 1)
    }
}

internal fun NavigationTarget.location(relative: String): String {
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
            (state.runningTask ?: result?.taskPath ?: state.cancelledTask)?.let { put("task", it.bytePreview(512)) }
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
