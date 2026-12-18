package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.editor.search.ProjectTextSearcher
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import java.io.File

/** Capture the type once during enumeration, including replacements at the same path. */
internal data class ProjectEntry(
    val file: File,
    val directory: Boolean,
    val depth: Int,
) {
    val path: String = file.absolutePath
}

/** Filter the expanded tree in one backwards pass, retaining each matching entry's ancestors. */
internal fun List<ProjectEntry>.filterProjectEntries(query: String): List<ProjectEntry> {
    val text = query.trim()
    if (text.isEmpty()) return this
    val matches = mutableListOf<ProjectEntry>()
    var parentDepth = -1
    for (index in indices.reversed()) {
        val entry = this[index]
        if (entry.depth == parentDepth || entry.file.name.contains(text, ignoreCase = true)) {
            matches.add(entry)
            parentDepth = entry.depth - 1
        }
    }
    matches.reverse()
    return matches
}

/** Keeps directory lifetimes independent of which lazy rows are currently on screen. */
internal class ProjectTree(
    root: File,
    private val expanded: SnapshotStateMap<String, Boolean>,
) {
    private val rootEntry = ProjectEntry(root, directory = true, depth = 0)
    private val listings = mutableStateMapOf<String, List<ProjectEntry>>()
    private val revisions = mutableStateMapOf<String, Int>()
    private var refresh by mutableStateOf(0)
    var rootExpanded by mutableStateOf(true)

    fun isExpanded(entry: ProjectEntry): Boolean =
        if (entry.depth == 0) rootExpanded else entry.directory && expanded[entry.path] == true

    fun toggle(entry: ProjectEntry) {
        if (entry.depth == 0) rootExpanded = !rootExpanded else expanded[entry.path] = !isExpanded(entry)
    }

    fun reload(path: String) {
        if (path in listings || path == rootEntry.path || expanded[path] == true) {
            revisions[path] = (revisions[path] ?: 0) + 1
        }
    }

    fun refreshAll() {
        refresh++
    }

    private fun append(
        entry: ProjectEntry,
        rows: MutableList<ProjectEntry>,
        folders: MutableList<ProjectEntry>,
    ) {
        rows.add(entry)
        if (!isExpanded(entry)) return
        folders.add(entry)
        listings[entry.path]?.forEach { append(it, rows, folders) }
    }

    private val snapshot by derivedStateOf {
        val rows = mutableListOf<ProjectEntry>()
        val folders = mutableListOf<ProjectEntry>()
        append(rootEntry, rows, folders)
        rows to folders
    }

    val rows: List<ProjectEntry> get() = snapshot.first
    val loading: Boolean get() = snapshot.second.any { it.path !in listings }

    @Composable
    fun Observe(
        fileSystem: FileSystem?,
        invalidateGitignore: () -> Unit,
    ) {
        val invalidate by rememberUpdatedState(invalidateGitignore)
        for (folder in snapshot.second) {
            val path = folder.path
            key(path) {
                // A collapsed or replaced branch cancels its pending scan and discards stale children.
                DisposableEffect(this) {
                    onDispose {
                        listings.remove(path)
                        revisions.remove(path)
                    }
                }
                LaunchedEffect(this, refresh, revisions[path]) {
                    listings[path] = withContext(Dispatchers.IO) { listChildren(folder) }
                }
                if (fileSystem != null) {
                    LaunchedEffect(this, fileSystem) {
                        runCatching {
                            fileSystem
                                .watch(path, recursive = false)
                                .filter { event ->
                                    event.type != FileSystemEventType.MODIFIED || File(event.path).name == ".gitignore"
                                }.flowOn(Dispatchers.IO)
                                .conflate()
                                .collectLatest {
                                    delay(WATCH_DEBOUNCE_MS)
                                    reload(path)
                                    invalidate()
                                }
                        }.onFailure { /* Watch failures leave the tree unrefreshed. */ }
                    }
                }
            }
        }
    }
}

private const val WATCH_DEBOUNCE_MS = 150L

private fun listChildren(parent: ProjectEntry): List<ProjectEntry> =
    parent.file
        .listFiles()
        ?.mapNotNull { file ->
            val directory = file.isDirectory
            if (directory && file.name in ProjectTextSearcher.DEFAULT_EXCLUDED_DIRECTORIES) {
                null
            } else {
                ProjectEntry(file, directory, parent.depth + 1)
            }
        }?.sortedWith(compareBy<ProjectEntry> { !it.directory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.file.name })
        .orEmpty()
