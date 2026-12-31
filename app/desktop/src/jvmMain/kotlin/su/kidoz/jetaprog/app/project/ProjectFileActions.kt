package su.kidoz.jetaprog.app.project

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.CopyActionResult
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyToRecursively
import kotlin.io.path.deleteRecursively

/** Result of a project-tree file operation. */
public sealed interface FileActionResult {
    /** The operation succeeded; [path] is the resulting file or directory. */
    public data class Success(
        val path: String,
    ) : FileActionResult

    /** Nothing changed on disk; [reason] is user-facing. */
    public data class Failure(
        val reason: String,
    ) : FileActionResult
}

/**
 * Create, paste, rename and delete operations for the project tree.
 *
 * Names are validated before touching disk so the tree reports a clear reason
 * instead of surfacing a raw I/O failure, and existing files are never
 * silently overwritten.
 */
public class ProjectFileActions(
    private val fileSystem: FileSystem,
    private val moveToTrash: ((String) -> Boolean)? = null,
) {
    internal val trashName: String? =
        when {
            moveToTrash == null -> null
            File.separatorChar == '\\' -> "Recycle Bin"
            else -> "Trash"
        }

    /** Never substitute permanent deletion for an unavailable or failed trash operation. */
    internal suspend fun trash(path: String): FileActionResult =
        withContext(Dispatchers.IO) {
            val move = moveToTrash ?: return@withContext FileActionResult.Failure("Trash is unavailable.")
            if (move(path)) {
                FileActionResult.Success(path)
            } else {
                FileActionResult.Failure("Could not move \"${fileSystem.fileName(path)}\" to $trashName.")
            }
        }

    /** Copy one native clipboard entry without merging directories or following nested links. */
    @OptIn(ExperimentalPathApi::class)
    internal suspend fun paste(
        root: File,
        directory: File,
        source: File,
    ): FileActionResult =
        withContext(Dispatchers.IO) {
            val name = source.name
            if (!source.isAbsolute || name.isEmpty() || name == "." || name == "..") {
                return@withContext invalidName(name)
            }
            try {
                val parent = directory.toPath().toRealPath()
                if (!parent.startsWith(root.toPath().toRealPath())) {
                    return@withContext FileActionResult.Failure("Cannot paste outside the project.")
                }
                val target = parent.resolve(name)
                if (Files.exists(target, NOFOLLOW_LINKS)) throw FileAlreadyExistsException(name)
                val from = source.toPath()
                if (Files.isDirectory(from, NOFOLLOW_LINKS) && parent.startsWith(from.toRealPath())) {
                    return@withContext FileActionResult.Failure("Cannot paste \"$name\" inside itself.")
                }

                // Publish only a complete copy. Never clean up a path that belonged to the user.
                val staging = Files.createTempDirectory(parent, ".jetaprog-paste-")
                try {
                    val copy = staging.resolve(name)
                    from.copyToRecursively(copy, followLinks = false) { entry, destination ->
                        ensureActive()
                        if (Files.readAttributes(entry, BasicFileAttributes::class.java, NOFOLLOW_LINKS).isOther) {
                            throw IOException("Unsupported file \"$entry\".")
                        }
                        Files.copy(entry, destination, NOFOLLOW_LINKS)
                        CopyActionResult.CONTINUE
                    }
                    ensureActive()
                    Files.move(copy, target)
                } finally {
                    staging.deleteRecursively()
                }
                FileActionResult.Success(directory.resolve(name).absolutePath)
            } catch (_: FileAlreadyExistsException) {
                FileActionResult.Failure("\"$name\" already exists.")
            } catch (error: IOException) {
                FileActionResult.Failure("Could not paste \"$name\": ${error.message}")
            }
        }

    /** Creates an empty file named [name] inside [parentDirectory]. */
    public suspend fun createFile(
        parentDirectory: String,
        name: String,
    ): FileActionResult {
        val target = validateNewChild(parentDirectory, name) ?: return invalidName(name)
        if (fileSystem.exists(target)) return FileActionResult.Failure("\"$name\" already exists.")

        return fileSystem
            .writeText(target, "")
            .fold(
                onSuccess = { FileActionResult.Success(target) },
                onFailure = { FileActionResult.Failure("Could not create \"$name\": ${it.message}") },
            )
    }

    /** Creates a directory named [name] inside [parentDirectory]. */
    public suspend fun createDirectory(
        parentDirectory: String,
        name: String,
    ): FileActionResult {
        val target = validateNewChild(parentDirectory, name) ?: return invalidName(name)
        if (fileSystem.exists(target)) return FileActionResult.Failure("\"$name\" already exists.")

        return fileSystem
            .createDirectory(target)
            .fold(
                onSuccess = { FileActionResult.Success(target) },
                onFailure = { FileActionResult.Failure("Could not create \"$name\": ${it.message}") },
            )
    }

    /** Renames [path] to [newName], keeping it in the same directory. */
    public suspend fun rename(
        path: String,
        newName: String,
    ): FileActionResult {
        if (!fileSystem.exists(path)) {
            return FileActionResult.Failure("\"${fileSystem.fileName(path)}\" no longer exists.")
        }
        val parent = fileSystem.parent(path) ?: return FileActionResult.Failure("Cannot rename the project root.")
        val target = validateNewChild(parent, newName) ?: return invalidName(newName)
        if (target == path) return FileActionResult.Failure("The new name matches the current one.")
        if (fileSystem.exists(target)) return FileActionResult.Failure("\"$newName\" already exists.")

        return fileSystem
            .move(path, target)
            .fold(
                onSuccess = { FileActionResult.Success(target) },
                onFailure = { FileActionResult.Failure("Could not rename to \"$newName\": ${it.message}") },
            )
    }

    /** Deletes [path], including directory contents. */
    public suspend fun delete(path: String): FileActionResult {
        val name = fileSystem.fileName(path)
        if (!fileSystem.exists(path)) {
            return FileActionResult.Failure("\"$name\" no longer exists.")
        }

        return fileSystem
            .deleteRecursively(path)
            .fold(
                onSuccess = { FileActionResult.Success(path) },
                onFailure = { FileActionResult.Failure("Could not delete \"$name\": ${it.message}") },
            )
    }

    /**
     * Returns the absolute path for a new child named [name], or null when the
     * name could not be used as a single file or directory name.
     */
    private fun validateNewChild(
        parentDirectory: String,
        name: String,
    ): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed == "." || trimmed == "..") return null
        if (trimmed.any { it in INVALID_NAME_CHARS || it.isISOControl() }) return null
        return fileSystem.resolve(parentDirectory, trimmed)
    }

    private fun invalidName(name: String): FileActionResult =
        FileActionResult.Failure(
            if (name.isBlank()) "Enter a name." else "\"$name\" is not a valid file name.",
        )

    private companion object {
        /** Path separators; a name must be a single segment. Spaces are allowed. */
        val INVALID_NAME_CHARS = charArrayOf('/', '\\')
    }
}
