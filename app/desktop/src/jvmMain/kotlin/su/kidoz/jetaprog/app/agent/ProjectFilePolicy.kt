package su.kidoz.jetaprog.app.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File

private val protectedNames =
    setOf(
        ".git",
        ".jetaprog",
        ".claude",
        ".codex",
        ".vscode",
        ".idea",
        ".mcp.json",
        ".venv",
        "venv",
        "node_modules",
        ".npmrc",
        ".envrc",
        ".mvn",
        "mvnw",
        "mvnw.cmd",
        "gradlew",
        "gradlew.bat",
        "gradle-wrapper.jar",
        "gradle-wrapper.properties",
    )

internal fun requiresFileReview(
    root: String,
    path: String,
): Boolean {
    val project = File(root).canonicalFile
    val target = File(path).canonicalFile
    if (!target.startsWith(project)) return true
    val relative = target.relativeTo(project).invariantSeparatorsPath.lowercase()
    if (relative.split('/').any { it in protectedNames } || "/gradle/wrapper/" in "/$relative/") return true
    val pointer = project.resolve(".git")
    if (!pointer.isFile) return false
    val line = pointer.bufferedReader().use { it.readLine() } ?: return true
    if (!line.startsWith("gitdir:")) return true
    return target.startsWith(project.resolve(line.substringAfter(':').trim()).canonicalFile)
}

private val pathFields =
    setOf("file_path", "filePath", "path", "abs_path", "source", "destination", "new_path", "old_path")
private val fileFields =
    pathFields + setOf("content", "old_string", "new_string", "replace_all", "offset", "limit", "line")

internal data class FilePermissionScope(
    val automatic: Boolean,
    val display: String?,
)

internal fun PermissionToolCall.fileScope(
    root: String,
    editing: Boolean,
): FilePermissionScope {
    val input = rawInput as? JsonObject
    val guard = WorkspacePathGuard { root }
    val paths =
        input.orEmpty().filterKeys { it in pathFields }.values.map {
            (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content.orEmpty()
        } + locations.map { it.path }
    var automatic = paths.isNotEmpty() && input.orEmpty().keys.all { it in fileFields }
    val labels =
        paths.distinct().map { path ->
            val resolved =
                if (path.isBlank() || path.startsWith('~') ||
                    "://" in path
                ) {
                    null
                } else {
                    runCatching { guard.resolve(path) }.getOrNull()
                }
            if (resolved == null) {
                automatic = false
                "$path (outside the project or unresolved)"
            } else {
                if (editing && requiresFileReview(root, resolved)) automatic = false
                resolved
            }
        }
    return FilePermissionScope(automatic, labels.takeIf { it.isNotEmpty() }?.joinToString("\n"))
}
