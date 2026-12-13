package su.kidoz.jetaprog.editor.search

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileSystem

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
    ): List<FileTextMatches> {
        if (maxResults <= 0) return emptyList()
        val regex = TextSearchMatcher.compile(query) ?: return emptyList()
        val context = currentCoroutineContext()
        val results = mutableListOf<FileTextMatches>()
        var total = 0

        ContainedFileWalker(fileSystem).walk(
            rootPath = rootPath,
            onDirectory = { entry -> entry.name !in excludedDirectories },
        ) { entry ->
            context.ensureActive()
            if (total >= maxResults) return@walk false
            if (entry.size in 1..maxFileSizeBytes) {
                val content = fileSystem.readText(entry.path).getOrNull()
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
