package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.build.java.buildLevelFor
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File
import java.nio.file.Files
import java.util.UUID

internal const val MAX_BATCH_FILES = 50
internal const val MAX_BATCH_EDITS = 1000
internal const val MAX_BATCH_BYTES = 4 * 1024 * 1024
private const val MAX_PENDING = 8

private fun batchSchema(): JsonObject =
    buildJsonObject {
        put("type", "object")
        put("additionalProperties", false)
        putJsonObject("properties") {
            putJsonObject("action") {
                put("type", "string")
                putJsonArray("enum") {
                    add("preview")
                    add("apply")
                }
            }
            putJsonObject("previewId") { put("type", "string") }
            putJsonObject("files") {
                put("type", "array")
                put("minItems", 1)
                put("maxItems", MAX_BATCH_FILES)
                putJsonObject("items") {
                    put("type", "object")
                    put("additionalProperties", false)
                    putJsonObject("properties") {
                        putJsonObject("path") { put("type", "string") }
                        putJsonObject("expectedSha256") { put("type", "string") }
                        fileEditSchema()
                    }
                    putJsonArray("required") {
                        add("path")
                        add("expectedSha256")
                        add("edits")
                    }
                }
            }
        }
    }

/** Cache the requested edits and review fingerprint, never the original files. */
private class PendingBatch(
    val tool: String,
    val session: ProjectSession,
    val arguments: JsonObject,
    val fingerprint: String,
)

private class BatchFile(
    val requestedPath: String,
    val relative: String,
    val change: ReviewedFileChange,
    val count: Int,
    val hash: String,
)

private class Batch(
    val files: List<BatchFile>,
    val diff: String,
) {
    val fingerprint = sourceSha256(diff + files.joinToString("") { sourceSha256(it.change.before) + it.hash })

    fun result(previewId: String? = null): ToolResult.Success =
        structured(
            buildJsonObject {
                put("status", if (previewId == null) "applied" else "preview")
                if (previewId != null) {
                    put("previewId", previewId)
                    put("diff", diff)
                }
                putJsonArray("files") {
                    for (file in files) {
                        add(
                            buildJsonObject {
                                put("path", file.relative)
                                put("edits", file.count)
                                put(if (previewId == null) "sourceSha256" else "proposedSha256", file.hash)
                            },
                        )
                    }
                }
            },
        )
}

internal class McpBatchEdits(
    private val files: FileSystem,
    private val current: () -> ProjectSession?,
    private val enabled: () -> Boolean,
    private val notify: (String) -> Unit,
    private val history: McpEditHistory? = null,
    private val review: suspend (String) -> Boolean,
) {
    private val pending = linkedMapOf<String, PendingBatch>()

    fun tool(
        name: String = "edit_files",
        description: String = "Preview line edits to existing files with disk hashes.",
        schema: JsonObject = batchSchema(),
        generate: (suspend (ProjectSession, JsonObject) -> JsonArray)? = null,
    ): Tool =
        Tool(
            name = name,
            description = "$description Send only action=apply and previewId for mandatory review.",
            annotations = ToolAnnotations(readOnlyHint = false, destructiveHint = true),
            inputSchema = schema,
            outputSchema = editOutputSchema,
        ) { args ->
            val session = current() ?: return@Tool ToolResult.Error("No project is open.")
            if (!enabled()) return@Tool ToolResult.Error("Enable $name and its required read and write tools.")
            val guard = WorkspacePathGuard { session.projectPath }

            suspend fun plan(input: JsonObject): Batch {
                check(current() === session && enabled()) { "Project or permissions changed." }
                val requests =
                    if (generate == null) {
                        input["files"] as? JsonArray ?: error("Supply files for a preview.")
                    } else {
                        require("files" !in input) { "Language edits are generated by the IDE." }
                        generate(session, input)
                    }
                return prepare(session, guard, requests, name)
            }
            when (args.sourceString("action") ?: "preview") {
                "preview" -> {
                    require("previewId" !in args) { "Omit previewId when previewing." }
                    val batch = plan(args)
                    val id = UUID.randomUUID().toString()
                    synchronized(pending) {
                        if (pending.size >= MAX_PENDING) pending.remove(pending.keys.first())
                        pending[id] = PendingBatch(name, session, args, batch.fingerprint)
                    }
                    batch.result(id)
                }

                "apply" -> {
                    require(args.keys == setOf("action", "previewId")) { "Apply the preview by ID only." }
                    val id = args.sourceString("previewId") ?: error("Missing previewId.")
                    val saved = synchronized(pending) { pending.remove(id) }
                    require(
                        saved != null && saved.session === session && saved.tool == name,
                    ) { "Unknown or expired previewId. Preview again." }
                    val batch = plan(saved.arguments)
                    require(batch.fingerprint == saved.fingerprint) { "Batch changed. Preview again." }
                    if (!review(batch.diff)) return@Tool ToolResult.Error("Batch denied.")
                    if (generate != null) {
                        require(plan(saved.arguments).fingerprint == saved.fingerprint) {
                            "Language edit changed. Preview again."
                        }
                    }
                    val requests = batch.files.associate { it.change.path to it.requestedPath }
                    val changes = batch.files.map { it.change }
                    session.commitReviewedChanges(files, changes, notify) { change ->
                        current() === session && enabled() &&
                            guard.resolve(requests.getValue(change.path)) == change.path
                    }
                    history?.record(name, changes, batch.diff)
                    notify("Agent edited ${batch.files.size} files")
                    batch.result()
                }

                else -> {
                    ToolResult.Error("Expected preview or apply.")
                }
            }
        }

    private suspend fun prepare(
        session: ProjectSession,
        guard: WorkspacePathGuard,
        requests: JsonArray,
        name: String,
    ): Batch {
        require(requests.size in 1..MAX_BATCH_FILES) { "Expected 1 to $MAX_BATCH_FILES files." }
        val root = File(session.projectPath).canonicalFile
        val targets = mutableListOf<File>()
        val diff = StringBuilder()
        if (name != "edit_files") diff.appendLine(name)
        diff.append("Edit ${requests.size} files\n")
        var remaining = MAX_BATCH_BYTES.toLong()
        var edits = 0
        val changes =
            requests.map { entry ->
                currentCoroutineContext().ensureActive()
                check(current() === session && enabled()) { "Project or permissions changed." }
                val request = entry as? JsonObject ?: error("Expected a patch per file.")
                val path = request.sourceString("path") ?: error("Missing path.")
                val resolved = guard.resolve(path)
                val file = File(resolved)
                val relative = file.relativeTo(root).invariantSeparatorsPath
                require(relative.none(Char::isISOControl)) { "Cannot display this file name safely." }
                require(file.isFile) { "Expected an existing project file for $relative." }
                require(targets.none { Files.isSameFile(it.toPath(), file.toPath()) }) { "Duplicate file $relative." }
                targets.add(file)
                remaining -= file.length()
                require(remaining >= 0) { "Batch exceeds 4 MiB of source files." }
                val before = files.readText(resolved).getOrThrow()
                require(
                    request.sourceString("expectedSha256") == sourceSha256(before),
                ) { "Stale base for $relative. Read it again." }
                require(session.matchesEditor(resolved, before)) { "Save or reload $relative before editing." }
                val patch = request.filePatch(before)
                edits += patch.count
                require(edits <= MAX_BATCH_EDITS) { "Batch exceeds $MAX_BATCH_EDITS edits." }
                diff.appendLine("--- $relative")
                if (languageOf(resolved) == "java") {
                    val level = session.awaitJavaLevels().buildLevelFor(resolved)
                    validateAgentJava(resolved, patch.content, level).warning?.let { diff.appendLine(it) }
                }
                diff.append(patch.preview)
                require(diff.length <= MAX_WRITE_PREVIEW) { "Batch diff too large to review." }
                BatchFile(
                    path,
                    relative,
                    ReviewedFileChange(resolved, before, patch.content, patch.ranges),
                    patch.count,
                    sourceSha256(patch.content),
                )
            }
        check(current() === session && enabled()) { "Project or permissions changed." }
        return Batch(changes, diff.toString())
    }
}
