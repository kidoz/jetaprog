package su.kidoz.jetaprog.app.database

import su.kidoz.jetaprog.database.DatabaseQueryResult

internal class RowDifference(
    val key: String,
    val index: Int?,
    val values: Map<Int, String?>,
)

internal class RowComparison(
    val differences: List<RowDifference> = emptyList(),
    val issue: String? = null,
    val unchanged: Int = 0,
    val destinationOnly: Int = 0,
) {
    fun stage(
        runId: Long,
        selection: Set<Int>,
    ): GridChanges? {
        if (issue != null || selection.size !in 1..GRID_CHANGE_LIMIT ||
            selection.any { it !in differences.indices }
        ) {
            return null
        }
        val rows = selection.sorted().map { differences[it] }
        return GridChanges(
            runId,
            updates = rows.filter { it.index != null }.associate { requireNotNull(it.index) to it.values },
            inserts = rows.filter { it.index == null }.map { it.values },
        )
    }
}

private val syncTypes =
    setOf(
        "int2",
        "int4",
        "int8",
        "numeric",
        "text",
        "varchar",
        "bpchar",
        "bool",
        "uuid",
        "date",
    )

private fun DatabaseQueryResult.uncertain(limit: Int?) =
    truncated || warnings.isNotEmpty() || (limit != null && rows.size >= limit) ||
        rows.any { row -> row.size != columns.size || row.any { it?.endsWith("…") == true } }

/** Compare original rows, without treating an absent source key as a deletion. */
internal fun compareRows(
    source: PinnedResult,
    destination: PinnedResult,
    key: String,
): RowComparison {
    val run = destination.run
    val left = source.result
    val right = destination.result
    if (run.table == null || run.transaction == null || run.id == source.run.id || source.run.context.explain) {
        return RowComparison(issue = "Choose a pinned query and an editable PostgreSQL preview.")
    }
    if (source.run.serverPage != null) {
        return RowComparison(issue = "A server page is only part of the table. Pin a complete query result instead.")
    }
    if (left.rows.size > GRID_CHANGE_LIMIT || right.rows.size > GRID_CHANGE_LIMIT) {
        return RowComparison(issue = "Compare at most $GRID_CHANGE_LIMIT rows at a time.")
    }
    if (left.uncertain(source.run.previewLimit) || right.uncertain(run.previewLimit)) {
        return RowComparison(
            issue = "Use complete results below the preview limit, without warnings or shortened cells.",
        )
    }
    val fields = right.columns.dropLast(2)
    val from = if (source.run.table == null) left.columns else left.columns.dropLast(2)
    val names = fields.map { it.label }
    val index = names.indexOf(key)
    if (index < 0 || fields.size != from.size || fields.toSet() != from.toSet() ||
        names.distinct().size != names.size ||
        names.any { it.isBlank() } || fields.any { it.typeName.lowercase() !in syncTypes }
    ) {
        return RowComparison(issue = "Match unique column names and supported PostgreSQL types on both sides.")
    }
    val mapping = fields.map { from.indexOf(it) }
    val lookup = right.rows.indices.associateBy { right.rows[it][index] }
    val keys = left.rows.map { it[mapping[index]] }
    if (null in lookup || null in keys || lookup.size != right.rows.size || keys.distinct().size != keys.size) {
        return RowComparison(issue = "Choose a unique, non-null key in both results.")
    }
    val differences = mutableListOf<RowDifference>()
    var matched = 0
    for ((i, row) in left.rows.withIndex()) {
        val value = requireNotNull(keys[i])
        val dest = lookup[value]
        if (dest != null) matched++
        val changed = fields.indices.filter { dest == null || right.rows[dest][it] != row[mapping[it]] }
        if (changed.isNotEmpty()) {
            differences.add(RowDifference(value, dest, changed.associateWith { row[mapping[it]] }))
        }
    }
    return RowComparison(
        differences,
        unchanged = keys.size - differences.size,
        destinationOnly = right.rows.size - matched,
    )
}

internal fun DatabaseState.syncDraft(intent: SqlIntent.SyncRows): GridChanges? {
    val tx = transaction ?: return null
    val latest = run ?: return null
    if (isBusy || showPinned || tx.changes != null || latest.id != intent.destination ||
        tx.token != latest.transaction ||
        tx.profileId != latest.context.profileId || review != null
    ) {
        return null
    }
    val source = snapshots().singleOrNull { it.run.id == intent.source } ?: return null
    val dest = PinnedResult(latest, result ?: return null)
    return compareRows(source, dest, intent.key).stage(latest.id, intent.selection)
}
