package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File
import java.util.UUID

private const val MAX_RECORDS = 20
private const val MAX_CHARS = 12L * 1024 * 1024

private fun List<ReviewedFileChange>.snapshotSize(): Long = sumOf { it.before.length.toLong() + it.after.length }

/** One local review. Keep source text out of diagnostic strings and serialized settings. */
public class McpEdit internal constructor(
    internal val tool: String,
    internal val paths: List<String>,
    internal val diff: String,
    internal val created: Boolean = false,
    internal val undoable: Boolean = true,
    internal val undone: Boolean = false,
    internal val id: String = UUID.randomUUID().toString(),
    internal val time: Long = System.currentTimeMillis(),
    internal val parts: List<McpEditPart> = emptyList(),
    internal val restored: Set<Int> = emptySet(),
)

/** In-memory history for one project opening. Only the local settings dialog can request undo. */
public class McpEditHistory internal constructor(
    private val files: JvmFileSystem,
    private val current: () -> ProjectSession?,
    private val notify: (String) -> Unit,
) {
    private class Entry(
        val edit: McpEdit,
        val changes: List<ReviewedFileChange>,
    ) {
        val size = edit.diff.length + changes.snapshotSize()
    }

    private val entries = mutableListOf<Entry>()
    private val records = MutableStateFlow<List<McpEdit>>(emptyList())
    internal val history = records.asStateFlow()

    @Synchronized
    internal fun record(
        tool: String,
        changes: List<ReviewedFileChange>,
        diff: String,
        created: Boolean = false,
    ) {
        val session = current() ?: return
        if (!created && changes.all { it.before == it.after }) return
        val project = File(session.projectPath)
        val root = runCatching { project.canonicalFile }.getOrDefault(project.absoluteFile)
        val paths = changes.map { File(it.path).relativeToOrSelf(root).invariantSeparatorsPath }
        val size = diff.length + changes.snapshotSize()
        val keep = size <= MAX_CHARS
        val parts = if (keep) changes.editParts() else emptyList()
        val edit = McpEdit(tool, paths, diff.takeIf { it.length <= MAX_CHARS }.orEmpty(), created, keep, parts = parts)
        entries.add(0, Entry(edit, if (keep) changes else emptyList()))
        while (entries.size > MAX_RECORDS || entries.sumOf { it.size } > MAX_CHARS) entries.removeLast()
        publish()
    }

    @Synchronized
    internal fun clear() {
        entries.clear()
        publish()
    }

    private fun publish() {
        records.value = entries.map { it.edit }
    }

    internal suspend fun undo(
        id: String,
        selection: Set<Int>? = null,
    ): String? {
        val entry = synchronized(this) { entries.firstOrNull { it.edit.id == id && it.edit.undoable } }
        val session = current()
        if (entry == null || session == null) return "This edit is no longer available."
        val edit = entry.edit
        val remaining = edit.parts.indices.toSet() - edit.restored
        val selected = selection?.toSet() ?: remaining
        if (selected.isEmpty() ||
            !remaining.containsAll(selected)
        ) {
            return "Review the remaining changes before undoing."
        }
        val guard = WorkspacePathGuard { session.projectPath }

        fun allowed(path: String): Boolean =
            current() === session && synchronized(this) { entry in entries } &&
                guard.resolve(path) == path && File(path).isFile

        try {
            if (entry.edit.created) {
                val change = entry.changes.single()
                session.editorViewModel.commitReviewedFiles(emptySet()) {
                    fun safe(): Boolean =
                        allowed(change.path) && !session.dirtyEditor(change.path) &&
                            session.editorViewModel.openDocumentContent(change.path) == null
                    check(safe() && files.deleteReviewedText(change.path, change.after, ::safe).getOrThrow()) {
                        "Close the created file and check that its contents have not changed."
                    }
                }
                session.reindexFile(change.path)
            } else {
                val inverse = edit.inverse(entry.changes, selected)
                session.commitReviewedChanges(files, inverse, notify) { allowed(it.path) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return "Undo stopped. " + (failure.message ?: "Check the files and any unsaved edits.")
        }
        markUndone(entry, edit.restored + selected)
        return null
    }

    @Synchronized
    private fun markUndone(
        entry: Entry,
        restored: Set<Int>,
    ) {
        val index = entries.indexOf(entry)
        if (index < 0) return
        val edit = entry.edit
        val complete = restored.size == edit.parts.size
        val updated =
            McpEdit(
                edit.tool,
                edit.paths,
                edit.diff,
                edit.created,
                undoable = !complete,
                undone = complete,
                id = edit.id,
                time = edit.time,
                parts = if (complete) emptyList() else edit.parts,
                restored = if (complete) emptySet() else restored,
            )
        entries[index] = Entry(updated, if (complete) emptyList() else entry.changes)
        publish()
    }
}
