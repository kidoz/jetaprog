package su.kidoz.jetaprog.editor.search

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions

/**
 * Outcome of a Replace-in-Files attempt on a single file.
 */
public enum class FileReplaceStatus {
    /** The file was rewritten on disk. */
    REPLACED,

    /** The file was left untouched at the caller's request (e.g. open with unsaved changes). */
    SKIPPED,

    /** The new content could not be written; [FileReplaceResult.error] says why. */
    FAILED,
}

/**
 * The result of a Replace-in-Files attempt on a single file.
 */
public data class FileReplaceResult(
    /** The file path. */
    val filePath: String,
    /** What happened to the file. */
    val status: FileReplaceStatus,
    /** Occurrences replaced; zero unless [status] is [FileReplaceStatus.REPLACED]. */
    val replaced: Int = 0,
    /** The write error message, when [status] is [FileReplaceStatus.FAILED]. */
    val error: String? = null,
)

/** One match in traversal order. The index is valid only for the fingerprinted preview. */
public data class ReplacementMatch(
    val index: Int,
    val line: Int,
    val column: Int,
    val before: String,
    val after: String,
)

/** First change and exact count for a file in a replacement preview. */
public data class FileReplacementPreview(
    /** Workspace file path. */
    val path: String,
    /** Total non-empty matches in this file. */
    val occurrences: Int,
    /** One-based line number for the example. */
    val line: Int,
    /** Bounded sample of the actual match. */
    val before: String,
    /** Bounded sample with replacement group references expanded. */
    val after: String,
)

/** The exact set of files reviewed for a replacement, without retaining their full contents. */
public class ProjectReplacementPreview internal constructor(
    /** Per-file counts and examples in project traversal order. */
    public val files: List<FileReplacementPreview>,
    /** Whether more matching files exist beyond the replacement limit. */
    public val truncated: Boolean,
    /** Root used to display unambiguous relative paths. */
    public val root: String,
    internal val query: TextSearchQuery,
    internal val replacement: String,
    internal val fingerprints: Map<String, String>,
    internal val fingerprint: (String) -> String,
)

/**
 * Performs project-wide text replacement ("Replace in Files").
 *
 * Walks the project tree with the same rules as [ProjectTextSearcher] (skipped
 * build/VCS directories, file-size cap) and rewrites every file whose *current*
 * content matches [TextSearchQuery]. Files are re-read at replace time, so a
 * stale search result can never overwrite newer content.
 */
public class ProjectTextReplacer(
    private val fileSystem: FileSystem,
    private val excludedDirectories: Set<String> = ProjectTextSearcher.DEFAULT_EXCLUDED_DIRECTORIES,
    private val maxFileSizeBytes: Long = ProjectTextSearcher.DEFAULT_MAX_FILE_SIZE_BYTES,
    private val maxFiles: Int = ProjectTextSearcher.DEFAULT_MAX_RESULTS,
) {
    /**
     * Replaces matches of [query] in all text files under [rootPath] with
     * [replacement].
     *
     * @param skipPaths files to leave untouched, reported as
     *   [FileReplaceStatus.SKIPPED]; used to protect open editors with
     *   unsaved changes.
     * @return one result per affected file — replaced, skipped, or failed.
     *   Files without matches are not reported.
     */
    public suspend fun replaceAll(
        rootPath: String,
        query: TextSearchQuery,
        replacement: String,
        skipPaths: Set<String> = emptySet(),
    ): List<FileReplaceResult> = replaceFiles(rootPath, query, replacement, skipPaths, null)

    /**
     * Counts all proposed changes up to the file limit without writing or retaining file buffers.
     * [fingerprint] must produce a stable digest of the complete file text to detect later edits.
     */
    public suspend fun preview(
        rootPath: String,
        query: TextSearchQuery,
        replacement: String,
        fingerprint: (String) -> String,
    ): ProjectReplacementPreview {
        val files = mutableListOf<FileReplacementPreview>()
        val digests = mutableMapOf<String, String>()
        val regex = TextSearchMatcher.compile(query)
        val context = currentCoroutineContext()
        var truncated = false
        if (regex != null) {
            walk(rootPath) { path ->
                val text = fileSystem.readText(path).getOrNull() ?: return@walk true
                var count = 0
                var firstLine = 0
                var before = ""
                var after = ""
                TextSearchMatcher.forEachMatch(text, regex, query, context) { line, _, _, _, match ->
                    if (count == 0) {
                        firstLine = line + 1
                        before = match.value.sample()
                        after = TextSearchMatcher.expandReplacement(match, replacement, query.regex).sample()
                    }
                    count++
                }
                if (count > 0) {
                    if (files.size >= maxFiles) {
                        truncated = true
                        return@walk false
                    }
                    files += FileReplacementPreview(path, count, firstLine, before, after)
                    digests[path] = fingerprint(text)
                }
                true
            }
        }
        return ProjectReplacementPreview(files, truncated, rootPath, query, replacement, digests, fingerprint)
    }

    /** Re-read a bounded page on demand. A stale or inaccessible file cannot supply examples. */
    public suspend fun matches(
        preview: ProjectReplacementPreview,
        path: String,
        first: Int,
        limit: Int,
    ): List<ReplacementMatch> {
        require(first >= 0 && limit in 1..100)
        val digest = preview.fingerprints[path] ?: return emptyList()
        val regex = TextSearchMatcher.compile(preview.query) ?: return emptyList()
        val examples = mutableListOf<ReplacementMatch>()
        val context = currentCoroutineContext()
        walk(preview.root) { candidate ->
            if (candidate != path) return@walk true
            val text = fileSystem.readText(path).getOrNull() ?: return@walk false
            if (preview.fingerprint(text) != digest) return@walk false
            var index = 0
            TextSearchMatcher.forEachMatch(text, regex, preview.query, context) { line, _, column, _, hit ->
                if (index >= first) {
                    val after = TextSearchMatcher.expandReplacement(hit, preview.replacement, preview.query.regex)
                    examples += ReplacementMatch(index, line + 1, column + 1, hit.value.sample(), after.sample())
                    if (examples.size == limit) return@walk false
                }
                index++
            }
            false
        }
        return examples
    }

    /** Recheck containment and file contents before applying only the reviewed changes. */
    public suspend fun applyPreview(
        preview: ProjectReplacementPreview,
        skipPaths: Set<String> = emptySet(),
        excludedFiles: Set<String> = emptySet(),
        excludedMatches: Map<String, Set<Int>> = emptyMap(),
    ): List<FileReplaceResult> =
        replaceFiles(
            preview.root,
            preview.query,
            preview.replacement,
            skipPaths,
            preview,
            excludedFiles,
            excludedMatches,
        )

    private suspend fun walk(
        root: String,
        visit: suspend (String) -> Boolean,
    ) {
        ContainedFileWalker(fileSystem).walk(
            rootPath = root,
            onDirectory = { entry -> !ScanExclusions.skipDirectory(root, entry, excludedDirectories) },
        ) { entry ->
            currentCoroutineContext().ensureActive()
            entry.size !in 1..maxFileSizeBytes || visit(entry.path)
        }
    }

    private suspend fun replaceFiles(
        root: String,
        query: TextSearchQuery,
        replacement: String,
        skipPaths: Set<String>,
        preview: ProjectReplacementPreview?,
        excludedFiles: Set<String> = emptySet(),
        excludedMatches: Map<String, Set<Int>> = emptyMap(),
    ): List<FileReplaceResult> {
        val regex = TextSearchMatcher.compile(query) ?: return emptyList()
        val results = mutableListOf<FileReplaceResult>()
        val remaining =
            preview
                ?.fingerprints
                ?.keys
                ?.minus(excludedFiles)
                ?.toMutableSet()
        val context = currentCoroutineContext()
        walk(root) { path ->
            if (results.size >= maxFiles) return@walk false
            if (remaining != null && !remaining.remove(path)) return@walk true
            val text = fileSystem.readText(path).getOrNull()
            when {
                preview != null && path in skipPaths -> {
                    results += FileReplaceResult(path, FileReplaceStatus.SKIPPED)
                }

                preview != null && (text == null || preview.fingerprint(text) != preview.fingerprints[path]) -> {
                    results += changedFile(path)
                }

                text != null -> {
                    val result =
                        TextSearchMatcher.replaceInText(
                            text,
                            query,
                            replacement,
                            regex,
                            context,
                            excludedMatches[path].orEmpty(),
                        )
                    if (result.occurrences > 0) {
                        context.ensureActive()
                        results +=
                            if (path in skipPaths) {
                                FileReplaceResult(path, FileReplaceStatus.SKIPPED)
                            } else {
                                write(path, result)
                            }
                    }
                }
            }
            results.size < maxFiles && remaining?.isEmpty() != true
        }
        remaining?.forEach { results += changedFile(it) }
        return results
    }

    private fun changedFile(path: String): FileReplaceResult =
        FileReplaceResult(path, FileReplaceStatus.FAILED, error = "File changed or unavailable since preview")

    private suspend fun write(
        path: String,
        result: TextReplaceResult,
    ): FileReplaceResult =
        fileSystem.writeText(path, result.text).fold(
            onSuccess = { FileReplaceResult(path, FileReplaceStatus.REPLACED, result.occurrences) },
            onFailure = { FileReplaceResult(path, FileReplaceStatus.FAILED, error = it.message) },
        )
}

private const val SAMPLE_LENGTH = 80

private fun String.sample(): String = if (length > SAMPLE_LENGTH) take(SAMPLE_LENGTH) + "…" else this
