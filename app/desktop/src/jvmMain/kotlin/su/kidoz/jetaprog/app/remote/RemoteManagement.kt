package su.kidoz.jetaprog.app.remote

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** The host rejected the operation before changing the requested path. */
internal class FolderChangeRejected(
    message: String,
) : IllegalStateException(message)

internal enum class FileOperation(
    val title: String,
    val button: String,
) {
    FILE("New remote file", "Create file"),
    FOLDER("New remote folder", "Create folder"),
    RENAME("Rename remote item", "Rename"),
    MOVE("Move remote item", "Move"),
    DELETE("Delete remote item", "Move to Trash"),
    RESTORE("Restore remote item", "Restore"),
}

internal val trashSlot = Regex("[0-9]{13}-[0-9a-f]{32}")
private val entryVersion = Regex("[0-9a-f]{64}")

private fun relativePath(
    folder: String,
    name: String,
): String = if (folder.isEmpty()) name else "$folder/$name"

@Serializable
internal data class FolderChange(
    val kind: FileOperation,
    val entry: FolderEntry?,
    val value: String,
) {
    fun destination(folder: String): String =
        when (kind) {
            FileOperation.MOVE -> relativePath(value, checkNotNull(entry).name)
            FileOperation.DELETE -> relativePath(folder, checkNotNull(entry).name)
            else -> relativePath(folder, value)
        }

    fun problem(folder: String): String? {
        val creating = kind == FileOperation.FILE || kind == FileOperation.FOLDER
        if (creating != (entry == null)) return "Choose an item first."
        if (entry != null) {
            if (!allowedSegment(entry.name) || !entryVersion.matches(entry.version)) return "Refresh the folder."
            val restoring = kind == FileOperation.RESTORE
            val validSlot = if (restoring) trashSlot.matches(entry.slot) else entry.slot.isEmpty()
            if (!validSlot) return "Invalid Trash item."
        }
        if (kind == FileOperation.DELETE) return null
        if (kind == FileOperation.MOVE) {
            val source = relativePath(folder, checkNotNull(entry).name)
            return when {
                value.isNotEmpty() && !value.split('/').all(::allowedSegment) -> "Use a workspace-relative folder path."
                value == folder -> "Choose a different folder."
                entry.folder && (value == source || value.startsWith("$source/")) -> "A folder cannot contain itself."
                else -> null
            }
        }
        return when {
            value.isBlank() -> "Enter a name."
            !allowedSegment(value) -> "Choose a supported name without slashes or a leading dot."
            kind == FileOperation.RENAME && value == entry?.name -> "Enter a different name."
            else -> null
        }
    }

    fun message(folder: String): String {
        val path = destination(folder)
        return when (kind) {
            FileOperation.FILE, FileOperation.FOLDER -> "Created $path"
            FileOperation.RENAME -> "Renamed to $path"
            FileOperation.MOVE -> "Moved to $path"
            FileOperation.DELETE -> "Moved $path to Trash"
            FileOperation.RESTORE -> "Restored $path"
        }
    }
}

@Immutable
internal data class ManagementState(
    val item: FolderEntry? = null,
    val change: FolderChange? = null,
    val trash: FolderPage? = null,
    val offset: Int = 0,
    val skipped: Int = 0,
) {
    val title get() = change?.kind?.title ?: if (trash != null) "Folder Trash" else "Manage remote item"
}

internal sealed interface ManagementIntent : ExplorerIntent {
    data class Select(
        val name: String,
    ) : ManagementIntent

    data class Choose(
        val kind: FileOperation,
    ) : ManagementIntent

    data class Type(
        val value: String,
    ) : ManagementIntent

    data class Trash(
        val offset: Int = 0,
    ) : ManagementIntent

    data class Recover(
        val slot: String,
    ) : ManagementIntent

    data object Apply : ManagementIntent
}

/** Only an explicit Apply can change the host. A failed operation is never replayed automatically. */
internal class RemoteManagement(
    private val copies: RemoteCopies,
    private val refresh: suspend (SshEndpoint, Boolean) -> Unit,
    private val publish: (ExplorerState) -> Unit,
    private val request: (ExplorerState, String, suspend () -> ExplorerState) -> Unit,
) {
    private fun apply(
        before: ExplorerState,
        target: SshEndpoint,
        change: FolderChange,
    ) {
        if (change.problem(before.folder) != null) return
        val resolved = checkNotNull(before.resolved)
        val affected = listOfNotNull(change.entry?.let { before.relative(it.name) }, change.destination(before.folder))

        fun affectedPath(path: String) = affected.any { path == it || path.startsWith("$it/") }

        request(before, "Updating remote folder…") {
            val result =
                try {
                    copies.manage(target, resolved, before.folder, change)
                } finally {
                    refresh(target, true)
                }
            before.copy(
                management = null,
                offset = 0,
                page = result.page,
                skipped = result.skipped,
                selected = before.selected.filterNot { affectedPath(it.key) },
                previews = before.previews.filterNot { affectedPath(it.key) },
                message = change.message(before.folder),
            )
        }
    }

    fun dispatch(
        before: ExplorerState,
        target: SshEndpoint,
        intent: ExplorerIntent,
    ) {
        val page = before.page ?: return
        val resolved = before.resolved ?: return
        if (before.reviewing || before.preview != null) return
        val clean = before.copy(error = null, message = null)
        val current = before.management
        val change = current?.change

        fun show(next: ManagementState?) = publish(clean.copy(management = next))
        when (intent) {
            ExplorerIntent.Back -> {
                if (change != null && (current.item != null || current.trash != null)) {
                    show(current.copy(change = null))
                } else {
                    show(null)
                }
            }

            is ManagementIntent.Select -> {
                if (current != null) return
                val item = page.entries.singleOrNull { it.name == intent.name } ?: return
                show(ManagementState(item = item))
            }

            is ManagementIntent.Choose -> {
                if (change != null || current?.trash != null) return
                val item = current?.item
                val value =
                    when (intent.kind) {
                        FileOperation.FILE, FileOperation.FOLDER -> if (item == null) "" else return
                        FileOperation.RENAME -> item?.name ?: return
                        FileOperation.MOVE -> if (item != null) before.folder else return
                        FileOperation.DELETE -> if (item != null) "" else return
                        FileOperation.RESTORE -> return
                    }
                show(ManagementState(item, FolderChange(intent.kind, item, value)))
            }

            is ManagementIntent.Type -> {
                if (change == null || change.kind == FileOperation.DELETE) return
                show(current.copy(change = change.copy(value = intent.value)))
            }

            is ManagementIntent.Trash -> {
                if (current != null && (current.trash == null || change != null)) return
                if (intent.offset < 0 || intent.offset % FOLDER_PAGE_SIZE != 0) return
                request(clean, "Reading folder Trash…") {
                    val query = FolderQuery(before.folder, intent.offset, FOLDER_PAGE_SIZE, trash = true)
                    val result = copies.browse(target, query, resolved)
                    clean.copy(
                        management =
                            ManagementState(
                                trash = result.page,
                                offset = intent.offset,
                                skipped = result.skipped,
                            ),
                    )
                }
            }

            is ManagementIntent.Recover -> {
                if (change != null) return
                val entry = current?.trash?.entries?.singleOrNull { it.slot == intent.slot } ?: return
                show(current.copy(change = FolderChange(FileOperation.RESTORE, entry, entry.name)))
            }

            ManagementIntent.Apply -> {
                if (change != null) apply(clean, target, change)
            }

            else -> {
                return
            }
        }
    }
}
