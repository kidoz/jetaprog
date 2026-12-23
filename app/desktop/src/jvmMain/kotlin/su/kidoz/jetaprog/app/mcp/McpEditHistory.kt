package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.agent.requiresFileReview
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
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
    internal val id: String = UUID.randomUUID().toString(),
    internal val time: Long = System.currentTimeMillis(),
    internal val parts: List<McpEditPart> = emptyList(),
    internal val restored: Set<Int> = emptySet(),
) {
    internal val undoable: Boolean get() = restored.size < parts.size
    internal val redoable: Boolean get() = restored.isNotEmpty()
    internal val undone: Boolean get() = redoable && !undoable

    internal fun available(redo: Boolean): Set<Int> = if (redo) restored else parts.indices.toSet() - restored
}

/** In-memory history for one project opening. Only the local settings dialog can request undo or redo. */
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
    private val pending = MutableStateFlow<McpMergeReview?>(null)
    internal val merge = pending.asStateFlow()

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
        val edit = McpEdit(tool, paths, diff.takeIf { it.length <= MAX_CHARS }.orEmpty(), created, parts = parts)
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
        val review = pending.value
        if (review != null && entries.none { it.edit === review.edit }) pending.value = null
        records.value = entries.map { it.edit }
    }

    internal suspend fun undo(
        id: String,
        selection: Set<Int>? = null,
    ): String? = applySelection(id, selection, redo = false)

    internal suspend fun redo(
        id: String,
        selection: Set<Int>? = null,
    ): String? = applySelection(id, selection, redo = true)

    private suspend fun applySelection(
        id: String,
        selection: Set<Int>?,
        redo: Boolean,
    ): String? {
        pending.value = null
        val entry = synchronized(this) { entries.firstOrNull { it.edit.id == id } }
        val session = current()
        if (entry == null || session == null) return "This edit is no longer available."
        val edit = entry.edit
        val available = edit.available(redo)
        val selected = selection?.toSet() ?: available
        if (selected.isEmpty() || !available.containsAll(selected)) {
            return "This selection is no longer available. Review the edit again."
        }
        val next = if (redo) edit.restored - selected else edit.restored + selected
        if (entry.changes.any { requiresFileReview(session.projectPath, it.path) }) {
            return "Protected project files must be restored manually in the editor."
        }
        val guard = WorkspacePathGuard { session.projectPath }

        fun allowed(path: String): Boolean =
            current() === session && synchronized(this) { entry in entries } && guard.resolve(path) == path

        try {
            if (edit.created) {
                session.toggleCreation(entry.changes.single(), redo, ::allowed)
            } else {
                val changes = edit.transition(entry.changes, next)
                try {
                    session.commitReviewedChanges(files, changes, notify) { allowed(it.path) && File(it.path).isFile }
                } catch (_: ReviewedTargetChanged) {
                    val review = prepareMerge(entry, session, changes, selected, redo, ::allowed)
                    synchronized(this) {
                        check(entry in entries && current() === session) { "This edit has expired." }
                        pending.value = review
                    }
                    return "Saved files changed. Review the three-way comparison."
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val action = if (redo) "Redo" else "Undo"
            return "$action stopped. " + (failure.message ?: "Check the files and any unsaved edits.")
        }
        updateRestored(entry, next)
        return null
    }

    private suspend fun prepareMerge(
        entry: Entry,
        session: ProjectSession,
        changes: List<ReviewedFileChange>,
        selected: Set<Int>,
        redo: Boolean,
        allowed: (String) -> Boolean,
    ): McpMergeReview {
        var remaining = MAX_CHARS
        var preview = 0L
        val compared =
            changes.map { change ->
                val file = entry.changes.indexOfFirst { it.path == change.path }
                val path = change.path
                val relative = entry.edit.paths[file]
                check(allowed(path) && File(path).isFile) { "Check the original path for $relative." }
                remaining -= File(path).length()
                check(remaining >= 0) { "Files are too large for a merge review." }
                val disk = files.readText(path).getOrThrow()
                check(allowed(path) && session.matchesEditor(path, disk)) {
                    "Save or reload $relative before reviewing a merge."
                }
                val comparison = entry.edit.mergeFile(file, entry.changes[file], change, disk, selected)
                preview +=
                    comparison.blocks.sumOf { it.current.length.toLong() + it.expected.length + it.proposed.length }
                check(preview <= MAX_MERGE_CHARS) { "The merge is too large to review. Select fewer changes." }
                comparison
            }
        return McpMergeReview(entry.edit, redo, compared)
    }

    internal fun cancelMerge(id: String) {
        val review = pending.value ?: return
        if (review.id == id) pending.compareAndSet(review, null)
    }

    internal suspend fun applyMerge(
        id: String,
        choices: Map<Int, Boolean>,
        customResults: Map<Int, String> = emptyMap(),
    ): String? {
        val review = pending.value?.takeIf { it.id == id && !it.submitted } ?: return "This merge review expired."
        val results = McpMergeResults(choices, customResults)
        results.error(review.conflicts)?.let { return it }
        val accepted = review.accepted(results)
        val locked = if (results.hasEdits && accepted.isNotEmpty()) review.submittedCopy() else null
        if (!pending.compareAndSet(review, locked)) return "This merge review expired."
        if (accepted.isEmpty()) return null
        val session = current() ?: return "This project is closed."
        val edit = review.edit
        val entry = synchronized(this) { entries.firstOrNull { it.edit === edit } } ?: return "This edit expired."
        if (entry.changes.any { requiresFileReview(session.projectPath, it.path) }) {
            return "Protected project files must be restored manually in the editor."
        }
        val guard = WorkspacePathGuard { session.projectPath }
        try {
            val changes = review.files.map { it.resolve(results) }
            session.commitReviewedChanges(files, changes, notify) {
                current() === session && synchronized(this) { entry in entries } &&
                    guard.resolve(it.path) == it.path && File(it.path).isFile
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ReviewedTargetChanged) {
            return "Files changed during review. Check the files and start a new review."
        } catch (failure: Exception) {
            return "Merge stopped. " + (failure.message ?: "Check the files and any unsaved edits.")
        }
        updateRestored(entry, if (review.redo) edit.restored - accepted else edit.restored + accepted)
        return null
    }

    private suspend fun ProjectSession.toggleCreation(
        change: ReviewedFileChange,
        redo: Boolean,
        allowed: (String) -> Boolean,
    ) {
        val path = change.path
        editorViewModel.commitReviewedFiles(emptySet()) {
            fun closed(): Boolean =
                allowed(path) && !dirtyEditor(path) && editorViewModel.openDocumentContent(path) == null

            if (redo) {
                val target = File(path).toPath()

                fun safe(): Boolean =
                    closed() && Files.isDirectory(target.parent) && Files.notExists(target, LinkOption.NOFOLLOW_LINKS)

                check(safe() && files.writeReviewedText(path, change.after, null, ::safe).getOrThrow()) {
                    "Close the editor and check that the original folder exists and the file path is free."
                }
            } else {
                check(closed() && files.deleteReviewedText(path, change.after, ::closed).getOrThrow()) {
                    "Close the created file and check that its contents have not changed."
                }
            }
        }
        reindexFile(path)
    }

    @Synchronized
    private fun updateRestored(
        entry: Entry,
        restored: Set<Int>,
    ) {
        val index = entries.indexOf(entry)
        if (index < 0) return
        val edit = entry.edit
        val updated =
            McpEdit(
                edit.tool,
                edit.paths,
                edit.diff,
                edit.created,
                id = edit.id,
                time = edit.time,
                parts = edit.parts,
                restored = restored,
            )
        // Even a fully undone edit needs the original snapshots for a later selective redo.
        entries[index] = Entry(updated, entry.changes)
        publish()
    }
}
