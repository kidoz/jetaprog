package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.database.DatabaseQueryResult

private const val HISTORY_DEPTH = 30
private const val HISTORY_CHARS = 4L * 1024 * 1024
private const val REPORT_CHARS = 1024 * 1024

private fun List<GridChanges>.push(changes: GridChanges): List<GridChanges> {
    var remaining = HISTORY_CHARS
    return (this + changes).takeLast(HISTORY_DEPTH).takeLastWhile { entry ->
        for (fields in entry.updates.values + entry.inserts) {
            for (value in fields.values) remaining -= 16L + (value?.length ?: 0)
        }
        remaining >= 0
    }
}

internal fun SqlTransaction.stage(next: GridChanges): SqlTransaction {
    val previous = changes ?: GridChanges(next.runId)
    if (previous == next) return this
    return copy(changes = next.takeIf { it.size > 0 }, undo = undo.push(previous), redo = emptyList())
}

internal fun SqlTransaction.moveEdit(
    runId: Long,
    forward: Boolean,
): SqlTransaction {
    val target = (if (forward) redo else undo).lastOrNull() ?: return this
    if (target.runId != runId) return this
    val current = changes ?: GridChanges(runId)
    return copy(
        changes = target.takeIf { it.size > 0 },
        undo = if (forward) undo.push(current) else undo.dropLast(1),
        redo = if (forward) redo.dropLast(1) else redo.push(current),
    )
}

internal fun SqlTransaction.withoutEdits(): SqlTransaction =
    copy(changes = null, undo = emptyList(), redo = emptyList())

/** Read-only, session-local reconciliation notes for the last failed grid batch. */
@Immutable
public class FailedGridBatch internal constructor(
    internal val target: String,
    internal val summary: String,
    internal val details: String,
) {
    override fun toString(): String = "FailedGridBatch($summary)"
}

internal class GridBatchFailure(
    val batch: FailedGridBatch,
    cause: Exception,
) : Exception("${batch.summary}. ${cause.message ?: "Grid change failed"}", cause)

/** Only the execution job holds source rows. Never retain reusable commands or row versions on failure. */
internal class GridSubmission(
    private val run: SqlRun,
    private val data: DatabaseQueryResult,
    private val changes: GridChanges,
) {
    fun failed(index: Int): FailedGridBatch {
        val sources = changes.deletes.toList() + changes.updates.keys
        val summary = "Change ${index + 1} of ${changes.size} failed"
        val columns = data.columns.dropLast(2)
        val details =
            buildString {
                // Prioritize the failed operation even if the remaining report would exceed the cap.
                for (i in listOf(index) + (0 until changes.size).filter { it != index }) {
                    val row = sources.getOrNull(i)
                    val delete = i < changes.deletes.size
                    val action =
                        when {
                            row == null -> "Insert"
                            delete -> "Delete original row ${row + 1}"
                            else -> "Update original row ${row + 1}"
                        }
                    appendLine("${if (i == index) "Failed · " else ""}${i + 1}. $action")
                    val values =
                        when {
                            row == null -> changes.inserts[i - sources.size]
                            delete -> emptyMap()
                            else -> changes.updates.getValue(row)
                        }
                    for (field in columns.indices) {
                        if (length >= REPORT_CHARS) {
                            appendLine("Report shortened. Check the original data.")
                            return@buildString
                        }
                        if (row == null && field !in values) continue
                        append(columns[field].label).append(" · ")
                        if (row != null) append(quoted(data.rows[row][field]))
                        if (field in values) {
                            if (row != null) append(" → ")
                            append(quoted(values[field]))
                        }
                        appendLine()
                    }
                    appendLine()
                }
            }
        return FailedGridBatch("${run.context.profileName} · ${run.target} · ${run.table}", summary, details)
    }

    private fun quoted(value: String?): String =
        when {
            value == null -> "NULL"
            value.length > REPORT_CHARS -> "(value exceeds report limit)"
            else -> JsonPrimitive(value).toString()
        }
}
