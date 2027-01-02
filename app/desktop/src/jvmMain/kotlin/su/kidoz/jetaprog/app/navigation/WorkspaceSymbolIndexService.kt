package su.kidoz.jetaprog.app.navigation

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.index.CSharpSymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.FileContentProvider
import su.kidoz.jetaprog.editor.navigation.index.GoSymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.SqlSymbolExtractor
import su.kidoz.jetaprog.editor.navigation.index.SymbolIndexer
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions
import su.kidoz.jetaprog.platform.filesystem.isCanonicalPathInside
import java.io.File
import java.io.IOException

private val logger = KotlinLogging.logger {}
private val scriptWorkers = Dispatchers.IO.limitedParallelism(4)

/**
 * Indexes workspace source files into the generic symbol index.
 *
 * Powers Go to Class/Symbol, file structure, and definition fallback for languages that
 * have a registered symbol extractor but no native analyzer and no running language server.
 */
public class WorkspaceSymbolIndexService(
    private val indexer: SymbolIndexer,
    private val fileSystem: FileSystem = JvmFileSystem(),
    private val onReadFailure: (String) -> Unit = {},
) {
    internal var scripts: ScriptIndex? = null

    internal fun remove(path: String) {
        scripts?.remove(path)
        indexer.removeFile(path)
    }

    @Volatile
    private var workspaceRoot: String? = null

    /**
     * Walks the workspace and indexes every file a registered extractor understands.
     */
    public suspend fun indexWorkspace(
        rootPath: String,
        subtree: String = rootPath,
        publish: suspend (String, suspend () -> Unit) -> Unit = { _, commit -> commit() },
    ): Unit =
        withContext(Dispatchers.IO) {
            val root = fileSystem.canonicalize(rootPath).getOrNull() ?: return@withContext
            val target =
                if (rootPath == subtree) root else fileSystem.canonicalize(subtree).getOrNull() ?: return@withContext
            if (!isCanonicalPathInside(root, target) || !fileSystem.isDirectory(subtree)) return@withContext
            workspaceRoot = root

            val batch = mutableListOf<String>()
            val budget = coroutineContext[ScanBudget]

            suspend fun flush() {
                if (batch.isEmpty()) return
                val workers = budget?.workers() ?: 1
                if (workers == 1 || batch.size == 1) {
                    for (path in batch) {
                        ensureActive()
                        budget?.beforeRead(0)
                        publish(path, prepareFile(path))
                    }
                } else {
                    val next =
                        java.util.concurrent.atomic
                            .AtomicInteger()
                    val results = arrayOfNulls<suspend () -> Unit>(batch.size)
                    // An uneven group of files must not leave the other workers idle behind a large parse.
                    List(minOf(workers, batch.size)) {
                        async(scriptWorkers) {
                            while (true) {
                                ensureActive()
                                val index = next.getAndIncrement()
                                if (index >= batch.size) break
                                results[index] = prepareFile(batch[index])
                            }
                        }
                    }.awaitAll()
                    // Restore traversal order so scheduling never affects search ties or cache eviction.
                    for (i in batch.indices) publish(batch[i], checkNotNull(results[i]))
                }
                batch.clear()
            }

            ContainedFileWalker(fileSystem, onFailure = onReadFailure).walk(
                rootPath = subtree,
                onDirectory = { entry ->
                    !entry.name.startsWith(".") &&
                        !ScanExclusions.skipDirectory(rootPath, entry, EXCLUDED_DIRECTORIES)
                },
            ) { entry ->
                // Closing the project cancels the scope; stop the walk instead of finishing it.
                ensureActive()
                if (entry.size <= MAX_INDEXED_FILE_BYTES && indexer.canIndex(entry.path)) {
                    budget?.beforeRead(entry.size)
                    // Local updates win publication. Skip known duplicates and still guard racing edits at commit.
                    if (budget != null && entry.path in budget.alreadyPrepared) return@walk true
                    if (budget != null && scripts != null && indexer.extractorFor(entry.path) is ScriptExtractor) {
                        batch.add(entry.path)
                        if (batch.size == 16) flush()
                    } else {
                        flush()
                        publish(entry.path, prepareFile(entry.path))
                    }
                }
                true
            }
            flush()
        }

    /**
     * Re-indexes one file after a save or open; removes it from the index when it no
     * longer exists.
     */
    public suspend fun indexFile(
        path: String,
        liveText: String? = null,
    ): Unit = indexProjectFile(null, path, liveText)

    internal suspend fun indexProjectFile(
        project: String?,
        path: String,
        liveText: String? = null,
    ): Unit =
        withContext(Dispatchers.IO) {
            val root = workspaceRoot ?: project?.let { fileSystem.canonicalize(it).getOrNull() }
            if (!indexer.canIndex(path) || (project != null && (root == null || isExcluded(project, path)))) {
                remove(path)
                return@withContext
            }
            val canonical = fileSystem.canonicalize(path).getOrNull()
            if (canonical == null || (root != null && !isCanonicalPathInside(root, canonical))) {
                remove(path)
                return@withContext
            }
            val entry = fileSystem.getInfo(canonical).getOrNull()
            if (entry?.isFile != true || entry.size > MAX_INDEXED_FILE_BYTES ||
                (root != null && (root != project || canonical != path) && isExcluded(root, canonical))
            ) {
                remove(path)
                return@withContext
            }
            prepareFile(path, liveText, local = true).invoke()
        }

    private suspend fun prepareFile(
        path: String,
        liveText: String? = null,
        local: Boolean = false,
    ): suspend () -> Unit {
        try {
            val extractor = indexer.extractorFor(path) ?: return {}
            val store = scripts
            val supported =
                extractor is CSharpSymbolExtractor || extractor is GoSymbolExtractor || extractor is SqlSymbolExtractor
            val declarations = supported && (!local || store?.trackingDeclarations() == true)
            val content =
                when {
                    liveText != null -> {
                        IndexSource.Text(liveText)
                    }

                    store != null && fileSystem is JvmFileSystem && (declarations || extractor is ScriptExtractor) -> {
                        IndexSource.Utf8(fileSystem.readBytes(path).getOrThrow())
                    }

                    else -> {
                        IndexSource.Text(fileSystem.readText(path).getOrThrow())
                    }
                }
            if (store != null && extractor is ScriptExtractor) {
                val (key, data) = store.extract(path, content, liveText != null, extractor)
                val symbols = data?.declarations?.map { it.symbol } ?: extractor.fallback(path, content.text())
                return {
                    store.publish(path, key, data)
                    indexer.getIndex().indexFile(path, symbols)
                }
            }
            if (store != null && liveText == null && declarations) {
                val record = store.extractSymbols(path, content, extractor)
                return {
                    store.publishSymbols(path, record)
                    indexer.getIndex().indexFile(path, record.symbols)
                }
            }
            val symbols = extractor.extractSymbols(content.text(), path)
            return { indexer.getIndex().indexFile(path, symbols) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logger.debug { "Could not index $path: ${error.message}" }
            return {
                onReadFailure(path)
                remove(path)
            }
        }
    }

    public companion object {
        /** Build output and dependency caches, the names every workspace scan skips. */
        public val EXCLUDED_DIRECTORIES: Set<String> = ScanExclusions.OUTPUT_DIRECTORY_NAMES

        /** Files larger than this are skipped to keep indexing fast. */
        public const val MAX_INDEXED_FILE_BYTES: Long = 1_000_000L

        /**
         * Whether [path] lies under a directory the workspace walk skips (hidden
         * directories, build output, dependency caches) relative to [rootPath].
         * Single-file re-indexing applies the same rule, so saving a file under
         * `build/` no longer adds its symbols to the index.
         */
        public fun isExcluded(
            rootPath: String,
            path: String,
            directory: Boolean = false,
        ): Boolean {
            val relative = path.removePrefix(rootPath).trimStart('/', '\\')
            val parts = relative.split('/', '\\')
            val directories = if (directory) parts else parts.dropLast(1)
            return directories.any { it.startsWith(".") } ||
                ScanExclusions.isExcludedRelativePath(directories.joinToString("/"), EXCLUDED_DIRECTORIES)
        }
    }
}

/**
 * Reads file content from disk for index-based navigation fallbacks.
 */
public class DiskFileContentProvider(
    private val projectRoot: File? = null,
    /** Text of a file as the editor currently holds it, or null when it is not open. */
    private val liveContent: (String) -> String? = { null },
) : FileContentProvider {
    override fun getOffset(
        filePath: String,
        position: TextPosition,
    ): Int? {
        val content = getContent(filePath) ?: return null
        var index = 0
        var line = 0
        while (index < content.length && line < position.line) {
            if (content[index] == '\n') line++
            index++
        }
        return (index + position.column).coerceAtMost(content.length)
    }

    override fun getPosition(
        filePath: String,
        offset: Int,
    ): TextPosition? {
        val content = getContent(filePath) ?: return null
        val safeOffset = offset.coerceIn(0, content.length)
        var line = 0
        var column = 0
        for (index in 0 until safeOffset) {
            if (content[index] == '\n') {
                line++
                column = 0
            } else {
                column++
            }
        }
        return TextPosition(line, column)
    }

    override fun getContent(filePath: String): String? =
        liveContent(filePath)
            ?: try {
                val file = File(filePath).canonicalFile
                val inside = projectRoot == null || file.startsWith(projectRoot.canonicalFile)
                if (inside && file.isFile) file.readText() else null
            } catch (_: IOException) {
                null
            }
}
