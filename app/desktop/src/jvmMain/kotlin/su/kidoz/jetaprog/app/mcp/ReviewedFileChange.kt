package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import java.io.File

internal data class ReviewedFileChange(
    val path: String,
    val before: String,
    val after: String,
    val ranges: List<McpEditRange> = emptyList(),
)

internal class ReviewedTargetChanged(
    path: String,
) : IllegalStateException("Target changed before writing $path. Preview again.")

internal fun ProjectSession.matchesEditor(
    path: String,
    content: String,
): Boolean = !dirtyEditor(path) && editorViewModel.openDocumentContent(path)?.let { it == content } != false

internal suspend fun ProjectSession.commitReviewedChanges(
    files: FileSystem,
    changes: List<ReviewedFileChange>,
    notify: (String) -> Unit,
    allowed: (ReviewedFileChange) -> Boolean,
) {
    val modified = changes.filter { it.before != it.after }
    editorViewModel.commitReviewedFiles(modified.map { it.path }.toSet()) {
        writeReviewedFiles(files, changes, notify) { change ->
            allowed(change) && matchesEditor(change.path, change.before)
        }
    }
    modified.forEach { reindexFile(it.path) }
}

private suspend fun ReviewedFileChange.checkBase(
    files: FileSystem,
    allowed: (ReviewedFileChange) -> Boolean,
) {
    if (!allowed(this) || files.readText(path).getOrThrow() != before) throw ReviewedTargetChanged(path)
}

/** Check the whole batch first, then compare each base again inside the filesystem's write lock. */
internal suspend fun writeReviewedFiles(
    files: FileSystem,
    changes: List<ReviewedFileChange>,
    notify: (String) -> Unit,
    allowed: (ReviewedFileChange) -> Boolean,
) {
    val context = currentCoroutineContext()
    val written = mutableListOf<ReviewedFileChange>()
    for (change in changes) {
        context.ensureActive()
        change.checkBase(files, allowed)
    }
    try {
        for (change in changes) {
            context.ensureActive()
            check(allowed(change)) { "Target or permission changed for ${change.path}. Preview again." }
            if (change.before == change.after) continue
            // Record the write before cancellation can interrupt the handoff back to this coroutine.
            withContext(NonCancellable) {
                val saved =
                    files
                        .writeReviewedText(change.path, change.after, change.before) {
                            context.ensureActive()
                            allowed(change)
                        }.getOrThrow()
                check(saved) { "Target or permission changed for ${change.path}. Preview again." }
                written.add(change)
            }
        }
        for (change in changes) {
            context.ensureActive()
            check(allowed(change) && files.readText(change.path).getOrThrow() == change.after) {
                "Target changed during the batch for ${change.path}."
            }
        }
    } catch (cancelled: CancellationException) {
        rollback(files, written, notify)
        throw cancelled
    } catch (failure: Exception) {
        val warning = rollback(files, written, notify)
        val message =
            warning ?: if (written.isEmpty()) {
                failure.message
            } else {
                "${failure.message} Restored all ${written.size} earlier writes."
            }
        throw IllegalStateException(message, failure)
    }
}

/** Restore only our own exact versions. A failed restore must not prevent the remaining attempts. */
private suspend fun rollback(
    files: FileSystem,
    written: List<ReviewedFileChange>,
    notify: (String) -> Unit,
): String? =
    withContext(NonCancellable) {
        val incomplete =
            written.asReversed().mapNotNull { change ->
                val restored =
                    runCatching {
                        fun sameTarget(): Boolean = File(change.path).canonicalPath == change.path
                        sameTarget() &&
                            files.writeReviewedText(change.path, change.before, change.after, ::sameTarget).getOrThrow()
                    }.getOrDefault(false)
                change.path.takeUnless { restored }
            }
        if (incomplete.isEmpty()) return@withContext null
        val warning = "Could not restore these files. Review them individually.\n" + incomplete.joinToString("\n")
        notify(warning)
        warning
    }
