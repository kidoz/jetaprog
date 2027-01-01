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

internal const val MAX_CONTEXT = 7
private const val MAX_CHARS = 256 * 1024
private val compilerDispatcher = Dispatchers.Default.limitedParallelism(1)

internal fun JsonObjectBuilder.contextField(describe: Boolean = true) {
    putJsonObject("discoverCallers") {
        put("type", "boolean")
        if (describe) {
            put(
                "description",
                "Set true at a declared method name to scan for caller files instead of contextPaths.",
            )
        }
    }
    putJsonObject("destinationPath") {
        put("type", "string")
        if (describe) put("description", "Existing same-package file for move_symbol. Repeat on preview.")
    }
    putJsonObject("contextPaths") {
        put("type", "array")
        if (describe) {
            put(
                "description",
                "Additional saved Java or Kotlin files in this compilation. Repeat on preview.",
            )
        }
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
    range: TextRange,
    calls: JvmCallIndex,
): List<TextDocument> {
    val explicit = args["contextPaths"] ?: JsonArray(emptyList())
    require(explicit is JsonArray && explicit.size <= MAX_CONTEXT) { "Expected up to seven context paths." }
    val paths =
        explicit
            .map {
                require(it is JsonPrimitive && it.isString)
                it.content
            }.toMutableList()
    if ("discoverCallers" in args) paths.addAll(calls.callers(this, document, range, files))
    val guard = WorkspacePathGuard { projectPath }
    val documents = mutableListOf(document)
    var remaining = MAX_CHARS - document.getText().length
    val destination = args.sourceString("destinationPath")?.let { guard.resolve(it) }
    if ("destinationPath" in args) requireNotNull(destination)
    if (destination != null) {
        paths.removeAll { guard.resolve(it) == destination }
        paths.add(0, destination)
    }
    require(paths.size <= MAX_CONTEXT)
    for (item in paths) {
        val path = guard.resolve(item)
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
    calls: JvmCallIndex,
): ReviewableActions {
    val provided = languageRegistry.provideCodeActions(document, range, CodeActionContext(emptyList()))
    val language = document.languageId.value
    val extension = File(document.uri.value.filePath()).extension
    val supported = (language == "java" && extension == "java") || (language == "kotlin" && extension == "kt")
    if (!supported || document.getText().length > MAX_CHARS) {
        require(!args.hasContext()) { "Context requires bounded Java or Kotlin sources." }
        return ReviewableActions(provided, hash)
    }
    val documents = contextDocuments(document, args, files, range, calls)
    val move = "destinationPath" in args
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
        if (args.hasContext()) {
            sourceSha256(
                "$move:${"discoverCallers" in args}:" +
                    sources.entries.joinToString("") { sourceSha256(it.key) + sourceSha256(it.value) },
            )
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
            java?.actions(documents, range, move) ?: kotlinIntegerActions(documents, range, move)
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
    val external = if (args.hasContext()) provided.map(::checked) else provided
    val verified = local.filter { it.refactoring() !in offered }.map(::checked)
    return ReviewableActions(external + verified, fingerprint, sources)
}
