package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal fun agentInstructions(names: Set<String>): String? {
    if (names.isEmpty()) return null
    return buildList {
        val queries =
            listOfNotNull(
                "language server status".takeIf { "lsp_status" in names },
                "hover".takeIf { "get_hover" in names },
                "file outlines".takeIf { "document_symbols" in names },
                "indexed symbols".takeIf { "search_symbol" in names },
                "references".takeIf { "find_references" in names },
                "callers and callees".takeIf { "call_hierarchy" in names },
                "diagnostics".takeIf { "get_diagnostics" in names },
            )
        if (queries.isNotEmpty()) add("IDE queries include ${queries.joinToString()}.")
        add("Use project-relative paths and one-based lines and UTF-16 columns.")
        if ("inspect" in names) {
            add("Call inspect with {} for suggestions, tool for a schema, or tool and arguments to run.")
        }
        if ("read_file" in names) {
            add("read_file uses disk by default. Choose editor for unsaved text.")
            if ("write_file" in names) add("Pass the disk sourceSha256 as expectedSha256. Re-read after conflicts.")
        }
        if ("write_file" in names) {
            if ("edit_files" in names && "read_file" in names) add("Preview edit_files before applying with previewId.")
            if ("rename_symbol" in names) add("Preview rename_symbol before applying with previewId.")
        }
        if ("run_gradle_task" in names && "build_status" in names) {
            val route = if ("inspect" in names) "inspect with tool build_status" else "build_status"
            add("After an interrupted Gradle start, check $route with the original operationId before retrying.")
        }
    }.joinToString(" ")
}

private fun field(
    type: String,
    vararg choices: String,
): JsonObject =
    buildJsonObject {
        put("type", type)
        if (choices.isNotEmpty()) putJsonArray("enum") { choices.forEach { add(it) } }
    }

private fun arrayOfItems(items: JsonObject): JsonObject =
    buildJsonObject {
        put("type", "array")
        put("items", items)
    }

private fun record(
    required: List<String>,
    vararg fields: Pair<String, JsonObject>,
): JsonObject =
    buildJsonObject {
        put("type", "object")
        putJsonArray("required") { required.forEach { add(it) } }
        putJsonObject("properties") { fields.forEach { (name, schema) -> put(name, schema) } }
    }

private val stringField = field("string")
private val integerField = field("integer")
private val booleanField = field("boolean")

internal val readOutputSchema =
    record(
        listOf("path", "source", "dirty", "sourceSha256", "clipped"),
        "path" to stringField,
        "source" to field("string", "editor", "disk"),
        "dirty" to booleanField,
        "sourceSha256" to stringField,
        "text" to stringField,
        "clipped" to booleanField,
        "nextCursor" to stringField,
        "revision" to stringField,
        "baseSha256" to stringField,
        "edits" to
            arrayOfItems(
                record(
                    listOf("startLine", "deleteCount", "text"),
                    "startLine" to integerField,
                    "deleteCount" to integerField,
                    "text" to stringField,
                    "continued" to booleanField,
                ),
            ),
    )

internal val editOutputSchema =
    record(
        listOf("status", "files"),
        "status" to field("string", "preview", "applied"),
        "previewId" to stringField,
        "diff" to stringField,
        "files" to
            arrayOfItems(
                record(
                    listOf("path", "edits"),
                    "path" to stringField,
                    "edits" to integerField,
                    "sourceSha256" to stringField,
                    "proposedSha256" to stringField,
                ),
            ),
    )

internal val symbolOutputSchema =
    record(
        listOf("locations", "truncated"),
        "locations" to
            arrayOfItems(
                record(
                    listOf("path", "name", "kind", "line"),
                    "path" to stringField,
                    "name" to stringField,
                    "kind" to stringField,
                    "line" to integerField,
                    "column" to integerField,
                    "signature" to stringField,
                ),
            ),
        "nextCursor" to stringField,
        "truncated" to booleanField,
    )

internal val buildOutputSchema =
    record(
        listOf("runId", "status", "diagnosticCount", "diagnostics"),
        "runId" to stringField,
        "task" to stringField,
        "status" to field("string", "running", "passed", "failed", "cancelled", "unavailable"),
        "exitCode" to integerField,
        "diagnosticCount" to integerField,
        "diagnostics" to arrayOfItems(stringField),
        "passed" to integerField,
        "failed" to integerField,
        "skipped" to integerField,
        "failures" to arrayOfItems(stringField),
    )
