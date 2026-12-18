package su.kidoz.jetaprog.app.library

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.UUID

internal enum class LibraryKind(
    val label: String,
) {
    NOTE("Note"),
    SCRATCH("Scratch"),
    SNIPPET("Snippet"),
}

internal enum class LibraryScope(
    val label: String,
) {
    PROJECT("This Project"),
    GLOBAL("All Projects"),
}

@Immutable
@Serializable
internal data class LibraryItem(
    val kind: LibraryKind,
    val id: String,
    val modified: Long,
    val title: String = "",
    val body: String = "",
    val language: String = "plaintext",
    val pinned: Boolean = false,
    val source: String? = null,
    val line: Int = 1,
    @kotlinx.serialization.Transient val scope: LibraryScope = LibraryScope.PROJECT,
) {
    val name: String
        get() =
            title.ifBlank {
                body
                    .lineSequence()
                    .firstOrNull { it.isNotBlank() }
                    ?.trim()
                    ?.take(80) ?: "Untitled ${kind.label}"
            }
}

/** All desktop windows share a writer lock. Only a change counter crosses project boundaries. */
internal class LibraryStore(
    private val project: File,
    private val personal: File,
    private val shared: File,
) {
    private val files = JvmFileSystem(privateStorage = true)
    private val guard = WorkspacePathGuard { project.path }

    private fun directory(scope: LibraryScope): File = if (scope == LibraryScope.GLOBAL) shared else personal

    private fun path(item: LibraryItem): File {
        require(UUID.fromString(item.id).toString() == item.id)
        return directory(item.scope).resolve("${item.id}.json")
    }

    private fun read(
        file: File,
        scope: LibraryScope,
    ): LibraryItem {
        require(!Files.isSymbolicLink(file.toPath()))
        val item = Json.decodeFromString<LibraryItem>(file.readText()).copy(scope = scope)
        require(path(item) == file)
        return item
    }

    suspend fun load(onUnreadable: (File) -> Unit = {}): List<LibraryItem> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                LibraryScope.entries.flatMap { scope ->
                    val dir = directory(scope)
                    if (!dir.exists()) return@flatMap emptyList()
                    checkNotNull(dir.listFiles()) { "Cannot read ${scope.label}" }
                        .filter { it.extension == "json" }
                        .mapNotNull { file ->
                            try {
                                read(file, scope)
                            } catch (_: IOException) {
                                onUnreadable(file)
                                null
                            } catch (_: IllegalArgumentException) {
                                onUnreadable(file)
                                null
                            }
                        }
                }
            }
        }

    /** Compare against the version the user edited. A competing save must never be overwritten. */
    suspend fun change(
        before: LibraryItem?,
        after: LibraryItem?,
    ): Boolean =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val original = before?.let(::path)
                val target = after?.let(::path)
                if (before != null &&
                    (original == null || !original.exists() || read(original, before.scope) != before)
                ) {
                    return@withLock false
                }
                if (target != null && target != original && target.exists()) return@withLock false
                when {
                    target == null -> {
                        Files.delete(requireNotNull(original).toPath())
                    }

                    original != null && original != target -> {
                        files.createDirectory(target.parent).getOrThrow()
                        if (before.copy(scope = after.scope) == after) {
                            Files.move(original.toPath(), target.toPath())
                        } else {
                            // A project note loses its source link when promoted.
                            files.writeText(target.path, Json.encodeToString(after)).getOrThrow()
                            try {
                                Files.delete(original.toPath())
                            } catch (failure: Exception) {
                                Files.deleteIfExists(target.toPath())
                                throw failure
                            }
                        }
                    }

                    else -> {
                        files.writeText(target.path, Json.encodeToString(after)).getOrThrow()
                    }
                }
                if (before?.scope == LibraryScope.GLOBAL || after?.scope == LibraryScope.GLOBAL) {
                    changes.update { it + 1 }
                }
                true
            }
        }

    fun sourcePath(relative: String): String = guard.resolve(relative)

    suspend fun export(
        relative: String,
        body: String,
    ) = withContext(Dispatchers.IO) {
        require(relative.isNotBlank() && !File(relative).isAbsolute) { "Enter a project-relative file name" }
        val destination = File(guard.resolve(relative)).toPath()
        require(Files.isDirectory(destination.parent)) { "Choose an existing folder" }
        Files.writeString(destination, body, StandardOpenOption.CREATE_NEW)
    }

    companion object {
        private val lock = Mutex()
        val changes = MutableStateFlow(0L)
    }
}
