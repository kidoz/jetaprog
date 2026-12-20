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
        add("Use project-relative paths and one-based lines and UTF-16 columns.")
        if ("inspect" in names) add("Call inspect with no arguments to discover read-only queries.")
        if ("read_file" in names) {
            add("read_file uses disk by default. Choose editor for unsaved text.")
            if ("write_file" in names) add("Pass the disk sourceSha256 as expectedSha256. Re-read after conflicts.")
        }
        if ("edit_files" in names ||
            "rename_symbol" in names
        ) {
            add("Preview batch edits and renames before applying with previewId.")
        }
        if ("run_gradle_task" in names) add("Check build state before retrying an interrupted run.")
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
