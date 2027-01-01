package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.adapter.SnapshotTextDocument
import su.kidoz.jetaprog.app.build.java.buildLevelFor
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextRange
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import su.kidoz.jetaprog.plugins.api.services.CodeAction
import su.kidoz.jetaprog.plugins.api.services.CodeActionContext
import su.kidoz.jetaprog.plugins.api.services.TextDocument
import su.kidoz.jetaprog.plugins.kotlin.analysis.compileKotlinPreview
import su.kidoz.jetaprog.plugins.kotlin.analysis.kotlinIntegerActions
import java.io.File

private const val MAX_CONTEXT = 7
private const val MAX_CHARS = 256 * 1024
private val compilerDispatcher = Dispatchers.Default.limitedParallelism(1)

internal fun JsonObjectBuilder.contextField() {
    putJsonObject("contextPaths") {
        put("type", "array")
        put("description", "Additional saved Java or Kotlin files in this compilation. Repeat on preview.")
        put("maxItems", MAX_CONTEXT)
        putJsonObject("items") { put("type", "string") }
    }
}

internal class ReviewableActions(
    val actions: List<CodeAction>,
    val hash: String,
    val sources: Map<String, String> = emptyMap(),
)

private suspend fun ProjectSession.contextDocuments(
    document: TextDocument,
    args: JsonObject,
    files: FileSystem,
): List<TextDocument> {
    val paths = args["contextPaths"] ?: return listOf(document)
    require(paths is JsonArray && paths.size <= MAX_CONTEXT) { "Expected up to seven context paths." }
    val guard = WorkspacePathGuard { projectPath }
    val documents = mutableListOf(document)
    var remaining = MAX_CHARS - document.getText().length
    for (item in paths) {
        require(item is JsonPrimitive && item.isString)
        val path = guard.resolve(item.content)
        require(File(path).extension == File(document.uri.value.filePath()).extension) {
            "Use one language per compilation."
        }
        val text = savedSource(files, path, remaining.toLong() * 4)
        remaining -= text.length
        require(remaining >= 0) { "Compilation exceeds the source limit." }
        val other = SnapshotTextDocument.of(path, document.languageId, text)
        require(documents.none { it.uri == other.uri }) { "Repeated context file." }
        documents.add(other)
    }
    return documents
}

/** Use the same immutable inputs for discovery and both review checks. Defer bytecode generation until preview. */
internal suspend fun ProjectSession.reviewableActions(
    document: TextDocument,
    range: TextRange,
    hash: String,
    args: JsonObject,
    files: FileSystem,
): ReviewableActions {
    val provided = languageRegistry.provideCodeActions(document, range, CodeActionContext(emptyList()))
    val language = document.languageId.value
    val extension = File(document.uri.value.filePath()).extension
    val supported = (language == "java" && extension == "java") || (language == "kotlin" && extension == "kt")
    if (!supported || document.getText().length > MAX_CHARS) {
        require("contextPaths" !in args) { "Context requires bounded Java or Kotlin sources." }
        return ReviewableActions(provided, hash)
    }
    val documents = contextDocuments(document, args, files)
    val sources = documents.associate { it.uri.value to it.getText() }
    val java =
        if (language == "java") {
            val model = awaitJavaLevels()
            val levels = sources.keys.map { model.buildLevelFor(it.filePath()) }.distinct()
            require(levels.size == 1) { "Select Java files from one compilation." }
            JavaRefactorings(levels.single())
        } else {
            null
        }
    val fingerprint =
        if ("contextPaths" in args) {
            sourceSha256(sources.entries.joinToString("") { sourceSha256(it.key) + sourceSha256(it.value) })
        } else {
            hash
        }
    val offered =
        provided
            .filter { it.command == null && (it.edit != null || it.resolveEdit != null) }
            .mapNotNull { it.refactoring() }
            .toSet()
    val local =
        withContext(compilerDispatcher) {
            java?.actions(documents, range) ?: kotlinIntegerActions(documents, range)
        }

    fun checked(action: CodeAction): CodeAction {
        if (action.command != null || (action.edit == null && action.resolveEdit == null)) return action
        return action.copy(edit = null, resolveEdit = {
            val edit = action.edit ?: action.resolveEdit?.invoke() ?: error("No edit available.")
            require(sources.keys.containsAll(edit.changes.keys)) { "Include all affected files in contextPaths." }
            val proposed = sources.mapValues { (uri, text) -> text.formatted(edit.changes[uri].orEmpty()) }
            val valid =
                withContext(compilerDispatcher) {
                    java?.compile(proposed) ?: compileKotlinPreview(proposed)
                }
            require(valid) { "Proposed refactoring failed isolated compilation." }
            edit
        })
    }
    val external = if ("contextPaths" in args) provided.map(::checked) else provided
    val verified = local.filter { it.refactoring() !in offered }.map(::checked)
    return ReviewableActions(external + verified, fingerprint, sources)
}
