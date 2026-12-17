package su.kidoz.jetaprog.app.python

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.build.python.PythonBuildTool
import java.io.File

/** A bounded before/after view also works in a project with uncommitted changes or no VCS. */
internal suspend fun PythonEnvironment.packageFiles(): Map<String, List<String>> =
    withContext(Dispatchers.IO) {
        val lock = if (manifest.project.buildTool == PythonBuildTool.UV) "uv.lock" else "poetry.lock"
        listOf(File(root, "pyproject.toml"), File(manifest.workspaceRoot, lock)).associate { file ->
            val lines =
                when {
                    !file.isFile -> emptyList()
                    file.length() > 2_000_000 -> listOf("${file.length()} bytes, modified ${file.lastModified()}")
                    else -> runCatching { file.readLines() }.getOrElse { listOf("Unable to read ${file.name}") }
                }
            file.name to lines
        }
    }

internal fun packageChanges(
    before: Map<String, List<String>>,
    after: Map<String, List<String>>,
): String =
    after
        .mapNotNull { (name, lines) ->
            val old = before[name].orEmpty()
            if (old == lines) return@mapNotNull null
            var start = 0
            val size = minOf(old.size, lines.size)
            while (start < size && old[start] == lines[start]) start++
            var end = 0
            while (end < size - start && old[old.lastIndex - end] == lines[lines.lastIndex - end]) end++
            val removed = old.subList(start, old.size - end)
            val added = lines.subList(start, lines.size - end)
            buildString {
                appendLine("$name  ·  line ${start + 1}")
                removed.take(20).forEach { appendLine("- ${it.take(240)}") }
                added.take(20).forEach { appendLine("+ ${it.take(240)}") }
                if (added.size > 20 || removed.size > 20) appendLine("Showing the first 20 lines of each version.")
            }
        }.joinToString("\n")
