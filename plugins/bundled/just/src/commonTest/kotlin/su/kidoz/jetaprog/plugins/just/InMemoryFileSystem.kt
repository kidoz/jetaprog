package su.kidoz.jetaprog.plugins.just

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent

/** A file system that holds text files in memory, with paths that start at the root. */
internal class InMemoryFileSystem(
    private val files: Map<String, String>,
) : FileSystem {
    override suspend fun readBytes(path: String): Result<ByteArray> = readText(path).map { it.encodeToByteArray() }

    override suspend fun readText(
        path: String,
        charset: String,
    ): Result<String> =
        files[path]?.let { Result.success(it) } ?: Result.failure(IllegalStateException("No file at $path"))

    override suspend fun exists(path: String): Boolean = isFile(path) || isDirectory(path)

    override suspend fun isDirectory(path: String): Boolean = files.keys.any { it.startsWith("$path/") } || path == "/"

    override suspend fun isFile(path: String): Boolean = path in files

    override suspend fun getInfo(path: String): Result<FileEntry> =
        Result.success(
            FileEntry(
                name = fileName(path),
                path = path,
                isDirectory = isDirectory(path),
                isFile = isFile(path),
                isSymbolicLink = false,
                size = files[path]?.length?.toLong() ?: 0L,
                lastModified = 0L,
                isHidden = false,
            ),
        )

    override suspend fun listDirectory(path: String): Result<List<FileEntry>> =
        Result.success(entriesIn(path).map { getInfo(it).getOrThrow() })

    /** The files and directories directly inside [path]. */
    private fun entriesIn(path: String): List<String> {
        val prefix = if (path == "/") "/" else "$path/"
        return files.keys
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .distinct()
            .map { prefix + it }
    }

    override fun resolve(
        base: String,
        relative: String,
    ): String {
        val absolute = if (relative.startsWith("/")) relative else base.trimEnd('/') + "/" + relative
        val parts = mutableListOf<String>()
        for (part in absolute.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts += part
            }
        }
        return "/" + parts.joinToString("/")
    }

    override fun parent(path: String): String? {
        val parent = path.substringBeforeLast('/', "")
        return if (parent.isEmpty()) null else parent
    }

    override fun fileName(path: String): String = path.substringAfterLast('/')

    override fun extension(path: String): String = fileName(path).substringAfterLast('.', "")

    override suspend fun writeBytes(
        path: String,
        content: ByteArray,
    ): Result<Unit> = unsupported()

    override suspend fun writeText(
        path: String,
        content: String,
        charset: String,
    ): Result<Unit> = unsupported()

    override suspend fun delete(path: String): Result<Unit> = unsupported()

    override suspend fun deleteRecursively(path: String): Result<Unit> = unsupported()

    override suspend fun createDirectory(path: String): Result<Unit> = unsupported()

    override suspend fun copy(
        source: String,
        destination: String,
        overwrite: Boolean,
    ): Result<Unit> = unsupported()

    override suspend fun move(
        source: String,
        destination: String,
    ): Result<Unit> = unsupported()

    override fun watch(
        path: String,
        recursive: Boolean,
    ): Flow<FileSystemEvent> = emptyFlow()

    private fun unsupported(): Nothing = error("The in-memory file system only reads")
}
