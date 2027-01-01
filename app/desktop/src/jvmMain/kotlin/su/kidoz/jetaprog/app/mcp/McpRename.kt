package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.refactoring.RenameOccurrence
import su.kidoz.jetaprog.app.refactoring.RenamePlan
import su.kidoz.jetaprog.app.refactoring.RenamePreparation
import su.kidoz.jetaprog.app.refactoring.SourceLines
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.lsp.protocol.LspTextEdit
import su.kidoz.jetaprog.mcp.server.protocol.ToolAnnotations
import su.kidoz.jetaprog.mcp.server.tools.Tool
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File

private const val MAX_FILES = 50
private const val MAX_EDITS = 1000
private const val MAX_CHARS = 4 * 1024 * 1024
internal val renameIdentifier = Regex("[A-Za-z_][A-Za-z0-9_]*")

internal fun renameTool(
    files: FileSystem,
    current: () -> ProjectSession?,
    enabled: () -> Boolean,
    notify: (String) -> Unit,
    history: McpEditHistory? = null,
    review: suspend (String) -> Boolean,
): Tool =
    Tool(
        name = "rename_symbol",
        description =
            "Preview a semantic rename at a one-based line and UTF-16 column. " +
                "Repeat with action=apply and previewId for explicit user review. Save affected files first.",
        annotations = ToolAnnotations(readOnlyHint = false, destructiveHint = true),
        inputSchema =
            objectSchema(
                "path" to "Project file",
                "newName" to "New identifier",
                "action" to "preview (default) or apply",
                "previewId" to "Required for apply. Use the exact ID returned by preview.",
                required = listOf("path", "line", "column", "newName"),
            ) {
                positiveField("line")
                positiveField("column")
            },
    ) { args ->
        val session = current() ?: return@Tool ToolResult.Error("No project is open.")
        val action = args.sourceString("action") ?: "preview"
        if (action !in setOf("preview", "apply")) return@Tool ToolResult.Error("Expected preview or apply.")
        val guard = WorkspacePathGuard { session.projectPath }
        val path = guard.resolve(args.sourceString("path") ?: return@Tool ToolResult.Error("Missing path."))
        val position = args.symbolPosition() ?: return@Tool ToolResult.Error("Expected positive line and column.")
        val name = args.sourceString("newName") ?: return@Tool ToolResult.Error("Missing newName.")
        if (!renameIdentifier.matches(name) || name.length > 255) return@Tool ToolResult.Error("Invalid identifier.")
        val rename = SymbolRename(session, files, guard, path, position, name)
        val preview = rename.preview()
        if (current() !== session) return@Tool ToolResult.Error("Project changed.")
        if (action == "preview") return@Tool preview.result(false)
        if (args.sourceString("previewId") != preview.id) return@Tool ToolResult.Error("Missing or stale previewId.")
        if (!enabled()) return@Tool ToolResult.Error("Enable both rename_symbol and write_file to apply.")
        if (!review(preview.diff)) return@Tool ToolResult.Error("Rename denied.")

        fun allowed(): Boolean = current() === session && enabled()
        if (!allowed() || rename.preview().id != preview.id) {
            return@Tool ToolResult.Error("Rename changed. Preview again.")
        }
        session.commitReviewedChanges(files, preview.changes, notify) { change ->
            allowed() && guard.resolve(change.path) == change.path
        }
        history?.record("rename_symbol", preview.changes, preview.diff)
        notify("Agent renamed ${preview.oldName} to $name in ${preview.changes.size} files")
        preview.result(true)
    }

private class Preview(
    val changes: List<ReviewedFileChange>,
    val oldName: String,
    val newName: String,
    val count: Int,
    val diff: String,
    val id: String,
) {
    fun result(applied: Boolean): ToolResult =
        structured(
            buildJsonObject {
                put("status", if (applied) "applied" else "preview")
                put("oldName", oldName)
                put("newName", newName)
                put("files", changes.size)
                put("occurrences", count)
                put("previewId", id)
                if (!applied) put("diff", diff)
            },
        )
}

private class SymbolRename(
    val session: ProjectSession,
    val files: FileSystem,
    val guard: WorkspacePathGuard,
    val path: String,
    val position: TextPosition,
    val name: String,
) {
    private val root = File(session.projectPath).canonicalFile

    private suspend fun read(file: String): String {
        require(guard.resolve(file) == file && File(file).isFile && File(file).length() <= MAX_CHARS) {
            "Expected a regular project file of at most 4 MiB."
        }
        val text = files.readText(file).getOrThrow()
        require(session.matchesEditor(file, text)) { "Save or reload affected files before renaming." }
        return text
    }

    suspend fun preview(): Preview {
        val content = read(path)
        val kotlin = path.endsWith(".kt") || path.endsWith(".kts")
        val plan =
            if (kotlin) {
                when (val result = session.renameService.prepare(path, position, content)) {
                    is RenamePreparation.Ready -> result.plan
                    is RenamePreparation.Unavailable -> error(result.reason)
                }
            } else {
                serverPlan(content)
            }
        val old = plan.symbolName
        require(old != name && old.isNotBlank()) { "Choose a different name." }
        if (kotlin) session.renameService.validateName(name, old)?.let { error(it) }
        require(
            path in plan.affectedFiles && plan.affectedFiles.size <= MAX_FILES && plan.occurrenceCount in 1..MAX_EDITS,
        ) {
            "Rename needs a local target, at most 50 files and 1000 changes."
        }
        val diff = StringBuilder("Rename $old to $name\n")
        val fingerprint = StringBuilder("$path\u0000$position\u0000$name\u0000")
        var remaining = MAX_CHARS
        val changes =
            plan.occurrences.toSortedMap().map { (file, edits) ->
                val before = if (file == path) content else read(file)
                remaining -= before.length
                require(remaining >= 0) { "Rename exceeds the review size limit." }
                val after = rewriteIdentifiers(before, edits, old, name)
                val relative = File(file).relativeTo(root).invariantSeparatorsPath
                require(relative.none(Char::isISOControl)) { "Cannot display this file name safely." }
                diff.appendLine("--- $relative").appendLine(writePreview(before, after))
                require(diff.length <= PREVIEW_BYTES) { "Rename diff is too large to review." }
                fingerprint
                    .append(file)
                    .append('\u0000')
                    .append(sourceSha256(before))
                    .append(sourceSha256(after))
                ReviewedFileChange(file, before, after, renameRanges(before, edits, name))
            }
        return Preview(changes, old, name, plan.occurrenceCount, diff.toString(), sourceSha256(fingerprint.toString()))
    }

    private suspend fun serverPlan(content: String): RenamePlan {
        val uri = fileUri(path)
        val registry = session.languageRegistry
        val language = session.sourceLanguage(path, content)
        val server =
            registry.renameProvider(language, uri, content)
                ?: error("Open the saved file and wait for a single rename-capable language server.")
        val range = server.prepareRename(uri, position) ?: error("Server cannot prepare a rename at this position.")
        val source = SourceLines(content)
        val selected = source.occurrence(range)
        require(position.line == range.start.line && position.column in range.start.character..range.end.character) {
            "The server resolved a different position."
        }
        val old = source.text(range)
        require(renameIdentifier.matches(old)) { "Only plain identifier renames are supported." }
        val edit = server.rename(uri, position, name) ?: error("Server could not resolve the rename.")
        val targets = mutableMapOf<String, List<LspTextEdit>>()

        fun add(
            uri: String,
            edits: List<LspTextEdit>,
        ) {
            require(uri.startsWith("file:") && edits.isNotEmpty()) { "Only project text edits are supported." }
            val file = guard.resolve(uri.filePath())
            require(targets.put(file, edits) == null) { "Duplicate rename file." }
        }
        edit.changes.orEmpty().forEach(::add)
        edit.documentChanges.orEmpty().forEach {
            val doc = it.textDocument
            doc.version?.let { version ->
                require(registry.matchesVersion(server, doc.uri, version)) { "Stale document version." }
            }
            add(doc.uri, it.edits)
        }
        require(targets.size <= MAX_FILES && targets.values.sumOf { it.size } <= MAX_EDITS) { "Rename too large." }
        var remaining = MAX_CHARS
        val occurrences =
            targets.mapValues { (file, edits) ->
                val text = if (file == path) content else read(file)
                remaining -= text.length
                require(remaining >= 0) { "Rename exceeds the review size limit." }
                val lines = SourceLines(text)
                edits.map {
                    require(it.newText == name) { "Server proposed additional edits. Use the IDE rename dialog." }
                    lines.occurrence(it.range)
                }
            }
        require(selected in occurrences[path].orEmpty()) { "Rename omitted the selected symbol." }
        require(registry.renameProvider(language, uri, content) === server) { "Language server changed." }
        return RenamePlan(old, path, content, occurrences)
    }
}

internal fun rewriteIdentifiers(
    text: String,
    edits: List<RenameOccurrence>,
    old: String,
    name: String,
): String {
    var end = text.length
    val result = StringBuilder(text)
    for (edit in edits.sortedByDescending { it.startOffset }) {
        val start = edit.startOffset
        val stop = edit.endOffset
        require(start >= 0 && stop <= end && stop - start == old.length && text.startsWith(old, start)) {
            "Stale or overlapping rename edits."
        }
        result.replace(start, stop, name)
        end = start
    }
    return result.toString()
}
