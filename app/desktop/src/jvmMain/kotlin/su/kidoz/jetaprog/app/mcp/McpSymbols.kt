package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.navigation.IndexedSymbolLookup
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File

private const val SYMBOL_LIMIT = 200
private const val VERIFICATION_BUDGET = 4 * 1024 * 1024

internal suspend fun ProjectSession.symbolResults(
    query: String,
    cursor: String?,
    compact: Boolean,
    fileSystem: FileSystem,
): ToolResult {
    val root = File(projectPath).canonicalFile
    val guard = WorkspacePathGuard { root.path }
    val hits = searchIndexedSymbols(query, SYMBOL_LIMIT + 1)
    val page = McpPage("symbols:$compact:$query", cursor, compact)
    val verifier = SymbolVerifier(this, fileSystem, hits)
    var skipped = 0
    page.revision(hits.size.toString())
    for (hit in hits.take(SYMBOL_LIMIT)) {
        val file =
            try {
                File(guard.resolve(hit.filePath))
            } catch (_: WorkspacePathException) {
                skipped++
                continue
            }
        val path = file.relativeTo(root).invariantSeparatorsPath
        val column = verifier.column(file, hit)
        val signature = hit.signature?.bytePreview(256)
        val row = "${hit.name} ${hit.kind} $path:${hit.line + 1}" + (column?.let { ":$it" } ?: "")
        page.revision(signature.orEmpty())
        page.add(row) {
            buildJsonObject {
                put("path", path)
                put("name", hit.name)
                put("kind", hit.kind)
                put("line", hit.line + 1)
                column?.let { put("column", it) }
                signature?.let { put("signature", it) }
            }
        }
    }
    return page.finish("No matches.", skipped, symbolLimitReached = hits.size > SYMBOL_LIMIT)
}

/** Index entries can be stale or have a default column. Verify against the editor first, then disk. */
private class SymbolVerifier(
    private val session: ProjectSession,
    private val files: FileSystem,
    hits: List<IndexedSymbolLookup>,
) {
    private val requests = hits.groupBy { it.filePath }
    private val lines = mutableMapOf<String, Map<Int, String>>()
    private var remaining = VERIFICATION_BUDGET

    suspend fun column(
        file: File,
        hit: IndexedSymbolLookup,
    ): Int? {
        val column = hit.column ?: return null
        val selected =
            lines.getOrPut(hit.filePath) {
                val requested = requests.getValue(hit.filePath).mapTo(mutableSetOf()) { it.line }
                val text = source(file)
                if (text == null) {
                    emptyMap()
                } else {
                    text
                        .lineSequence()
                        .take(requested.max() + 1)
                        .withIndex()
                        .filter { it.index in requested }
                        .associate { it.index to it.value }
                }
            }
        val line = selected[hit.line] ?: return null
        if (!line.startsWith(hit.name, column)) return null
        if (line.getOrNull(column - 1)?.isJavaIdentifierPart() == true ||
            line.getOrNull(column + hit.name.length)?.isJavaIdentifierPart() == true
        ) {
            return null
        }
        return column + 1
    }

    private suspend fun source(file: File): String? {
        val editor = session.editorViewModel.openDocumentContent(file.path)
        if (editor != null) {
            if (editor.length > remaining) return null
            remaining -= editor.length
            return editor
        }
        if (!file.isFile) return null
        val size = file.length()
        if (size > remaining) return null
        remaining -= size.toInt()
        return files.readText(file.path).getOrNull()
    }
}
