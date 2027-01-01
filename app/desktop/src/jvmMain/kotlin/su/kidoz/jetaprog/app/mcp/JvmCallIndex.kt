package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.navigation.WorkspaceSymbolIndexService
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import java.io.File

/** Cache candidate relationships by content, never by timestamp. Compiler resolution still owns every edit. */
internal class JvmCallIndex {
    private val byHash = LinkedHashMap<String, IntArray>(256, 0.75f, true)
    private var weight = 0
    private val identifiers = Regex("""[\p{javaJavaIdentifierStart}][\p{javaJavaIdentifierPart}]*""")

    // A hash collision can only add a candidate. Keep neither source text nor project paths in the cache.
    @Synchronized
    internal fun contains(
        text: String,
        name: String,
    ): Boolean {
        val hash = sourceSha256(text)
        val symbols =
            byHash[hash] ?: run {
                val values =
                    identifiers
                        .findAll(text)
                        .map { it.value.hashCode() }
                        .distinct()
                        .toList()
                        .toIntArray()
                values.sort()
                byHash[hash] = values
                weight += values.size
                while (byHash.size > 8192 || weight > 2_000_000) {
                    weight -= byHash.remove(byHash.keys.first())!!.size
                }
                values
            }
        return symbols.binarySearch(name.hashCode()) >= 0
    }

    suspend fun callers(
        session: ProjectSession,
        document: TextDocument,
        range: TextRange,
        files: FileSystem,
    ): List<String> {
        val text = document.getText()
        val at = document.offsetAt(range.start)
        val symbol =
            requireNotNull(identifiers.findAll(text).firstOrNull { at in it.range }) {
                "Place the caret on the declared method name."
            }
        require(text.substring(symbol.range.last + 1).trimStart().startsWith("(")) {
            "Place the caret on the declared method name."
        }
        val root = session.projectPath
        val guard = WorkspacePathGuard { root }
        val main = guard.resolve(document.uri.value.filePath())
        val result = mutableSetOf<String>()
        var remaining = 64L * 1024 * 1024
        var count = 0
        ContainedFileWalker(files, onFailure = { error("Incomplete workspace scan. Specify contextPaths.") }).walk(
            root,
            onDirectory = { !WorkspaceSymbolIndexService.isExcluded(root, it.path, true) },
        ) { entry ->
            currentCoroutineContext().ensureActive()
            if (entry.name.substringAfterLast('.') !in setOf("kt", "java")) return@walk true
            val path = guard.resolve(entry.path)
            if (path == main) return@walk true
            require(++count <= 8192 && entry.size in 0..minOf(remaining, 1_000_000L)) {
                "Workspace exceeds caller search limits. Specify contextPaths."
            }
            remaining -= entry.size
            val source = files.readText(path).getOrThrow()
            val open = session.editorViewModel.openDocumentContent(path)
            if (contains(source, symbol.value) || (open != null && open != source && contains(open, symbol.value))) {
                require(session.matchesEditor(path, source)) { "Save potential callers first." }
                require(File(main).extension == File(path).extension) {
                    "Mixed-language caller requires manual review."
                }
                result.add(path)
                require(result.size <= MAX_CONTEXT) { "Too many candidate files. Narrow the compilation." }
            }
            true
        }
        return result.sorted()
    }
}

internal fun JsonObject.hasContext() = "contextPaths" in this || "destinationPath" in this || "discoverCallers" in this

internal fun JsonObject.checkDiscovery(enabled: (String) -> Boolean) {
    if (hasContext()) require(enabled("read_file")) { "Enable read_file for context." }
    if ("discoverCallers" in this) {
        require(this["discoverCallers"] == JsonPrimitive(true) && "contextPaths" !in this) {
            "Use discoverCallers=true or contextPaths."
        }
        require(enabled("search_text")) { "Enable search_text for caller discovery." }
    }
}
