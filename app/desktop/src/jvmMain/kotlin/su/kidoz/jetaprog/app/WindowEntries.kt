package su.kidoz.jetaprog.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import java.nio.file.Path

internal data class WindowEntry(
    val window: ProjectWindow,
    val label: String,
)

internal val LocalWindowEntries = compositionLocalOf { emptyList<WindowEntry>() }

@Composable
internal fun windowEntries(windows: List<ProjectWindow>): List<WindowEntry> {
    val paths =
        windows.map { window ->
            key(window) {
                val session by window.app.session.collectAsState()
                session?.projectPath
            }
        }
    val entries = windows.zip(windowLabels(paths), ::WindowEntry)
    return entries.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

/** Show parent folders for duplicate names and for "-", which AWT reserves for separators. */
internal fun windowLabels(paths: List<String?>): List<String> {
    val projects = paths.map { it?.let(Path::of) }
    val names = projects.map { (it?.fileName ?: it)?.toString() ?: "Welcome" }
    var welcome = 0
    return projects.mapIndexed { index, project ->
        val name = names[index]
        when {
            project == null && names.count { it == "Welcome" } > 1 -> "Welcome ${++welcome}"
            project == null -> "Welcome"
            name == "-" -> project.toAbsolutePath().toString()
            names.count { it == name } == 1 -> name
            else -> uniqueSuffix(project, projects.filterNotNull())
        }
    }
}

private fun uniqueSuffix(
    project: Path,
    projects: List<Path>,
): String {
    for (start in project.nameCount - 2 downTo 0) {
        val suffix = project.subpath(start, project.nameCount)
        if (projects.count { it.endsWith(suffix) } == 1) return suffix.toString()
    }
    return project.toString()
}
