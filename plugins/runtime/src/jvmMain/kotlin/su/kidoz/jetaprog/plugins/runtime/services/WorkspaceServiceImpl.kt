package su.kidoz.jetaprog.plugins.runtime.services

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.fileUri
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions
import su.kidoz.jetaprog.plugins.api.services.SettingsAccessService
import su.kidoz.jetaprog.plugins.api.services.WorkspaceFolder
import su.kidoz.jetaprog.plugins.api.services.WorkspaceService
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

/**
 * Implementation of WorkspaceService using the platform FileSystem and the
 * IDE's settings for the plugin-facing configuration access.
 */
public class WorkspaceServiceImpl(
    private val fileSystem: FileSystem,
    private val workspacePath: String,
    private val settingsAccess: SettingsAccessService,
) : WorkspaceService {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val watchJobs = ConcurrentHashMap<String, Job>()

    override val rootPath: String? = workspacePath

    override val name: String? = File(workspacePath).name

    override suspend fun getWorkspaceFolders(): List<WorkspaceFolder> =
        listOf(
            WorkspaceFolder(
                uri = fileUri(workspacePath),
                name = name ?: "workspace",
                index = 0,
            ),
        )

    override suspend fun findFiles(
        pattern: String,
        exclude: String?,
        maxResults: Int,
    ): List<String> {
        val files = mutableListOf<String>()

        suspend fun searchDir(dir: String) {
            if (files.size >= maxResults) return

            val entriesResult = fileSystem.listDirectory(dir)
            val entries = entriesResult.getOrNull() ?: return

            for (entry in entries) {
                if (files.size >= maxResults) return

                if (entry.isDirectory) {
                    if (exclude != null && matchesPattern(entry.name, exclude)) continue
                    // Build output and tool state hold no project files and dwarf the sources.
                    if (ScanExclusions.isExcludedDirectoryName(entry.name)) continue
                    searchDir(entry.path)
                } else {
                    if (matchesPattern(entry.name, pattern)) {
                        files.add(entry.path)
                    }
                }
            }
        }

        searchDir(workspacePath)
        return files
    }

    override suspend fun readFile(path: String): Result<String> = fileSystem.readText(path)

    override suspend fun writeFile(
        path: String,
        content: String,
    ): Result<Unit> = fileSystem.writeText(path, content)

    override suspend fun listDirectory(path: String): Result<List<FileEntry>> = fileSystem.listDirectory(path)

    override suspend fun exists(path: String): Boolean = fileSystem.exists(path)

    override suspend fun createDirectory(path: String): Result<Unit> = fileSystem.createDirectory(path)

    override suspend fun delete(path: String): Result<Unit> = fileSystem.delete(path)

    override fun watchFiles(pattern: String): Flow<FileSystemEvent> {
        // Watch the workspace root recursively and filter by pattern
        return fileSystem
            .watch(workspacePath, recursive = true)
            .filter { event -> matchesPattern(File(event.path).name, pattern) }
    }

    override fun onDidChangeWatchedFiles(
        pattern: String,
        handler: suspend (List<FileSystemEvent>) -> Unit,
    ): Disposable {
        val watchKey = "watch:$pattern:${System.nanoTime()}"
        val events = mutableListOf<FileSystemEvent>()

        val job =
            scope.launch {
                watchFiles(pattern).collect { event ->
                    events.add(event)
                    // Batch events and deliver them
                    if (events.size >= 10 || events.isNotEmpty()) {
                        val batch = events.toList()
                        events.clear()
                        handler(batch)
                    }
                }
            }

        watchJobs[watchKey] = job

        return Disposable {
            job.cancel()
            watchJobs.remove(watchKey)
        }
    }

    override fun getConfigurationValue(
        section: String,
        key: String,
        type: KClass<*>,
    ): Any? {
        val raw = settingsAccess.getAllSettings()["$section.$key"] ?: return null
        return when (type) {
            String::class -> raw
            Int::class -> raw.toIntOrNull()
            Long::class -> raw.toLongOrNull()
            Boolean::class -> raw.toBooleanStrictOrNull()
            Double::class -> raw.toDoubleOrNull()
            Float::class -> raw.toFloatOrNull()
            else -> null
        }
    }

    /**
     * Configuration updates are not supported: IDE settings are typed models
     * managed in the Settings dialog, not a generic key-value store. The call
     * fails explicitly instead of silently doing nothing.
     */
    override suspend fun updateConfiguration(
        section: String,
        key: String,
        value: Any?,
        global: Boolean,
    ): Result<Unit> =
        Result.failure(
            UnsupportedOperationException(
                "Updating configuration '$section.$key' is not supported. " +
                    "IDE settings are managed in the Settings dialog.",
            ),
        )

    /** Match basename globs and optional exact project-relative paths in one contained traversal. */
    public suspend fun matchingFilePatterns(
        patterns: Set<String>,
        relativePaths: Set<String> = emptySet(),
        inspect: (FileEntry) -> Unit = {},
    ): Set<String> =
        withContext(Dispatchers.IO) {
            if (patterns.isEmpty() && relativePaths.isEmpty()) return@withContext emptySet()
            val exact = relativePaths.associateBy { File(workspacePath, it).path }.toMutableMap()
            val pending = patterns.associateWith { filePattern(it).toPattern().matcher("") }.toMutableMap()
            ContainedFileWalker(fileSystem).walk(
                rootPath = workspacePath,
                onDirectory = { !ScanExclusions.isExcludedDirectoryName(it.name) && it.name !in ignoredEnvironments },
            ) { entry ->
                inspect(entry)
                exact.remove(entry.path)
                pending.values.removeAll { it.reset(entry.name).matches() }
                pending.isNotEmpty() || exact.isNotEmpty()
            }
            (patterns - pending.keys) + (relativePaths - exact.values.toSet())
        }

    private val ignoredEnvironments = setOf(".venv", "venv", ".tox", "__pycache__", ".nox")

    private fun matchesPattern(
        name: String,
        pattern: String,
    ): Boolean = filePattern(pattern).matches(name)

    private fun filePattern(pattern: String): Regex =
        pattern
            .replace(".", "\\.")
            .replace("*", ".*")
            .replace("?", ".")
            .toRegex()
}
