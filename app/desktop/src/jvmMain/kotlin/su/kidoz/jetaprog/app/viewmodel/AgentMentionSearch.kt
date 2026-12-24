package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.app.ui.agent.MentionMatch
import su.kidoz.jetaprog.app.ui.agent.isSafeRelative
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard

/** Lists one checkout directory at a time, independently of the project-wide file index. */
internal suspend fun browseMentions(
    query: String,
    fileSystem: FileSystem,
    guard: WorkspacePathGuard,
): List<MentionMatch> {
    val prefix = query.substring(0, query.lastIndexOf('/') + 1)
    val filter = query.removePrefix(prefix)
    val path = prefix.removeSuffix("/")
    if (prefix.isNotEmpty() && (!isSafeRelative(path) || ':' in path)) return emptyList()
    if (path.split('/').any { it in ScanExclusions.TOOL_STATE_DIRECTORY_NAMES }) return emptyList()
    val directory =
        try {
            guard.resolve(path)
        } catch (_: WorkspacePathException) {
            return emptyList()
        }
    val entries = fileSystem.listDirectory(directory).getOrThrow()
    return buildList {
        // Only offer the directory itself after it has been resolved and successfully listed.
        if (prefix.isNotEmpty() && filter.isEmpty()) add(MentionMatch(prefix, prefix))
        entries
            .asSequence()
            .filter { it.isDirectory || it.isFile }
            .filter { !it.isHidden && it.name !in ScanExclusions.TOOL_STATE_DIRECTORY_NAMES }
            .filter { it.name.contains(filter, ignoreCase = true) }
            .filter { !it.isSymbolicLink || guard.isInsideWorkspace(prefix + it.name) }
            .sortedWith(
                compareByDescending<FileEntry> { it.isDirectory }
                    .thenByDescending { it.name.startsWith(filter, ignoreCase = true) }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            ).forEach { entry ->
                val label = if (entry.isDirectory) "${entry.name}/" else entry.name
                add(MentionMatch(label, prefix + label))
            }
    }
}
