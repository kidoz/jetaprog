package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.database.DatabaseTable
import java.io.File
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

internal enum class TransferKind(
    val label: String,
) {
    VISIBLE("Visible rows"),
    MATCHING("All matching rows"),
    IMPORT("Import"),
}

/** Session-only transfer receipt. No paths, values, commands or credentials. */
@Immutable
@ConsistentCopyVisibility
public data class TransferRecord internal constructor(
    internal val scope: String,
    internal val kind: TransferKind,
    internal val options: TransferOptions,
    internal val name: String,
    internal val id: String = UUID.randomUUID().toString(),
    internal val time: String = LocalTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
    internal val count: Long = 0L,
    internal val outcome: String? = null,
    internal val transaction: String? = null,
)

internal fun SqlRun.transferScope(): String =
    transferKey(context.profileId, target, origin?.schema.orEmpty(), objectName.orEmpty())

internal class ExportRequest(
    val runId: Long,
    val file: File,
    val options: TransferOptions,
    val matching: Boolean,
    val visible: DatabaseQueryResult,
    val confirmed: Boolean,
) : SqlIntent

internal class ImportRequest(
    val runId: Long,
    val options: TransferOptions,
    val fields: List<Int>,
    val rows: List<List<String?>>,
    val bulk: Boolean,
    val confirmed: Boolean,
) : SqlIntent

internal data object ClearTransfers : SqlIntent

internal fun DatabaseState.transferSource(entry: SqlRun): TableStructure? {
    if (showPinned || run?.id != entry.id || transaction != null || entry.transaction != null ||
        entry.previewLimit == null || entry.sourceFiltered != (activeFilter != null) ||
        entry.context.explain || entry.outcome != "Done" || loads[entry.context.profileId]?.stale == true
    ) {
        return null
    }
    val source = entry.origin?.resolve(this) ?: return null
    val current = result?.columns?.map { it.label } ?: return null
    if (source.table.columns.map { it.name } != current || current.distinct().size != current.size) return null
    return source.takeIf {
        it.profile.dialect in
            setOf(
                DatabaseDialect.POSTGRESQL,
                DatabaseDialect.SQLITE,
                DatabaseDialect.MYSQL,
                DatabaseDialect.MARIADB,
            )
    }
}

internal fun DatabaseState.transferUpdate(
    id: String,
    count: Long? = null,
    outcome: String? = null,
): DatabaseState {
    val first = transfers.firstOrNull() ?: return this
    if (first.id != id || first.outcome != null) return this
    return copy(transfers = listOf(first.copy(count = count ?: first.count, outcome = outcome)) + transfers.drop(1))
}

internal fun DatabaseState.transferOutcomes(
    token: String?,
    outcome: String,
): List<TransferRecord> =
    transfers.map {
        if (token != null && it.transaction == token && it.outcome == "Awaiting commit") {
            it.copy(outcome = outcome)
        } else {
            it
        }
    }

internal fun DatabaseState.stopTransfer(message: String): DatabaseState {
    val pending = transfers.firstOrNull()?.takeIf { it.outcome == null } ?: return this
    return transferUpdate(pending.id, outcome = message)
}

internal fun importIssue(
    columns: List<DatabaseResultColumn>,
    metadata: DatabaseTable?,
    fields: List<Int>,
    rows: List<List<String?>>,
): String? {
    if (fields.isEmpty()) return "Map at least one field."
    if (fields.distinct().size != fields.size) return "Use each destination column once."
    if (fields.any { it !in columns.indices }) return "Refresh the column mapping."
    if (rows.size !in 1..IMPORT_ROWS || rows.size.toLong() * fields.size > IMPORT_CELLS) return "Check the import size."
    val required =
        metadata
            ?.columns
            .orEmpty()
            .filterNot { it.nullable }
            .map { it.name }
            .toSet()
    val types = fields.map { columns[it].typeName.lowercase() }
    for ((index, row) in rows.withIndex()) {
        if (row.size != fields.size) return "Row ${index + 1} has the wrong number of fields."
        for ((i, value) in row.withIndex()) {
            val label = columns[fields[i]].label
            val problem = fieldIssue(value, types[i], label in required)
            if (problem != null) return "Row ${index + 1} · $label · $problem."
        }
    }
    return null
}

private fun fieldIssue(
    value: String?,
    type: String,
    required: Boolean,
): String? {
    if (value == null) return if (required) "NULL is not allowed" else null
    if ('\u0000' in value) return "contains a zero byte"
    val text = value.trim()
    return when (type) {
        "int2", "smallint" -> if (text.toShortOrNull() == null) "expected a small integer" else null
        "int4", "integer", "int" -> if (text.toIntOrNull() == null) "expected an integer" else null
        "int8", "bigint" -> if (text.toLongOrNull() == null) "expected a large integer" else null
        "uuid" -> if (runCatching { UUID.fromString(text) }.isFailure) "expected a UUID" else null
        "bool", "boolean" -> if (text.lowercase() !in booleanValues) "expected a boolean" else null
        else -> null
    }
}

private val booleanValues = setOf("true", "false", "1", "0", "t", "f", "y", "n", "yes", "no", "on", "off")
