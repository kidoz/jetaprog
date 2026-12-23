package su.kidoz.jetaprog.editor.search

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions

/** Distinct matching paths and whether the full eligible tree could be inspected. */
public data class MatchingFiles(
    val paths: List<String>,
    val complete: Boolean,
)

/**
 * Performs project-wide full-text search ("Find in Files").
 *
 * Walks the project tree via [fileSystem], skipping well-known build/VCS
 * directories and files that are too large or not decodable as text, and applies
 * [TextSearchMatcher] to each file's contents.
 */
public class ProjectTextSearcher(
    private val fileSystem: FileSystem,
    private val excludedDirectories: Set<String> = DEFAULT_EXCLUDED_DIRECTORIES,
    private val maxFileSizeBytes: Long = DEFAULT_MAX_FILE_SIZE_BYTES,
    private val index: ProjectTextIndex? = null,
) {
    /**
     * Searches all text files under [rootPath] for [query].
     *
     * @param maxResults stops once this many total matches are collected.
     * @return per-file matches, in traversal order.
     */
    public suspend fun search(
        rootPath: String,
        query: TextSearchQuery,
        maxResults: Int = DEFAULT_MAX_RESULTS,
        include: (String) -> Boolean = { true },
        liveContent: (String) -> String? = { null },
    ): List<FileTextMatches> {
        if (maxResults <= 0) return emptyList()
        val regex = TextSearchMatcher.compile(query) ?: return emptyList()
        val context = currentCoroutineContext()
        val results = mutableListOf<FileTextMatches>()
        var total = 0

        val lookup = index?.begin(query)
        val untracked = mutableListOf<String>()
        val walker =
            ContainedFileWalker(fileSystem, onListing = { path, entries ->
                if (lookup != null && path != rootPath && entries.any { it.name == "pyvenv.cfg" }) untracked.add(path)
            })
        walker.walk(
            rootPath = rootPath,
            onDirectory = { entry ->
                val visit = !ScanExclusions.skipDirectory(rootPath, entry, excludedDirectories)
                if (lookup != null && visit &&
                    (entry.isSymbolicLink || entry.name == ".venv" || ScanExclusions.skipDirectory(rootPath, entry))
                ) {
                    untracked.add(entry.path)
                }
                visit
            },
        ) { entry ->
            context.ensureActive()
            if (!include(entry.path)) return@walk true
            val live = liveContent(entry.path)
            if (live != null || entry.size in 1..maxFileSizeBytes) {
                val content =
                    when {
                        live != null -> {
                            live
                        }

                        lookup == null || entry.isSymbolicLink || entry.lastModified == 0L ||
                            untracked.any { entry.path.startsWith("$it/") || entry.path.startsWith("$it\\") } -> {
                            fileSystem.readText(entry.path).getOrNull()
                        }

                        else -> {
                            lookup.read(entry) { fileSystem.readText(entry.path).getOrNull() }
                        }
                    }
                if (content != null) {
                    context.ensureActive()
                    val matches = TextSearchMatcher.matchesInText(content, regex, maxResults - total, query, context)
                    if (matches.isNotEmpty()) {
                        results += FileTextMatches(entry.path, matches)
                        total += matches.size
                    }
                }
            }
            total < maxResults
        }
        return results
    }

    /**
     * Enumerate eligible files independently of display limits. Read disk even on an index hit
     * so a pending filesystem event cannot narrow a write operation's review scope.
     */
    public suspend fun matchingFiles(
        rootPath: String,
        query: TextSearchQuery,
        limit: Int,
        include: (String) -> Boolean,
    ): MatchingFiles {
        require(limit > 0)
        val regex = TextSearchMatcher.compile(query) ?: return MatchingFiles(emptyList(), false)
        val context = currentCoroutineContext()
        val paths = linkedSetOf<String>()
        var complete = true
        ContainedFileWalker(fileSystem, onFailure = { complete = false }).walk(
            rootPath,
            onDirectory = { !ScanExclusions.skipDirectory(rootPath, it, excludedDirectories) },
        ) { entry ->
            context.ensureActive()
            if (!include(entry.path)) return@walk true
            val text = if (entry.size <= maxFileSizeBytes) fileSystem.readText(entry.path).getOrNull() else null
            if (text == null) {
                complete = false
            } else if (TextSearchMatcher.matchesInText(text, regex, 1, query, context).isNotEmpty()) {
                paths.add(entry.path)
            }
            paths.size < limit
        }
        return MatchingFiles(paths.toList(), complete && paths.size < limit)
    }

    public companion object {
        /** Directories skipped during traversal. */
        public val DEFAULT_EXCLUDED_DIRECTORIES: Set<String> =
            setOf("build", "out", ".git", ".gradle", ".kotlin", ".idea", "node_modules", ".jetaprog")

        /** Files larger than this (bytes) are skipped. */
        public const val DEFAULT_MAX_FILE_SIZE_BYTES: Long = 2L * 1024 * 1024

        /** Default cap on total matches. */
        public const val DEFAULT_MAX_RESULTS: Int = 1000
    }
}
