package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.SqlCommand

/** Unsubmitted changes keyed by preview row and column ordinals. Missing insert fields use server defaults. */
@Immutable
@ConsistentCopyVisibility
public data class GridChanges internal constructor(
    internal val runId: Long,
    internal val updates: Map<Int, Map<Int, String?>> = emptyMap(),
    internal val deletes: Set<Int> = emptySet(),
    internal val inserts: List<Map<Int, String?>> = emptyList(),
) {
    internal val size: Int get() = updates.size + deletes.size + inserts.size

    internal fun change(
        row: Int,
        column: Int,
        before: String?,
        after: String?,
    ): GridChanges {
        val fields = updates[row].orEmpty()
        val next = if (before == after) fields - column else fields + (column to after)
        return copy(updates = if (next.isEmpty()) updates - row else updates + (row to next))
    }

    internal fun remove(row: Int): GridChanges =
        if (row in deletes) copy(deletes = deletes - row) else copy(deletes = deletes + row, updates = updates - row)

    internal fun summary(): String = "${updates.size} updated · ${inserts.size} added · ${deletes.size} deleted"

    override fun toString(): String = "GridChanges(${summary()})"
}

internal const val GRID_CHANGE_LIMIT = 500

/** SQL and bindings are built from the same immutable snapshot for review and application. */
internal fun GridChanges.commands(
    run: SqlRun,
    result: DatabaseQueryResult,
): List<SqlCommand> {
    require(run.id == runId && size in 1..GRID_CHANGE_LIMIT)
    val token = requireNotNull(run.transaction)
    val table = requireNotNull(run.table)
    val columns = result.columns.dropLast(2)
    require(columns.isNotEmpty() && columns.distinctBy { it.label }.size == columns.size)
    val predicate = "WHERE ctid = :row_id::tid AND xmin = :version::xid"

    fun name(index: Int) = DatabaseDialect.POSTGRESQL.quoteIdentifier(columns[index].label)

    fun identity(row: Int): Map<String, String> {
        val data = result.rows[row]
        require(data.size == columns.size + 2)
        return mapOf("row_id" to requireNotNull(data[columns.size]), "version" to requireNotNull(data.last()))
    }

    fun bind(
        values: MutableMap<String, String>,
        index: Int,
        value: String?,
    ): String {
        if (value == null) return "NULL"
        val key = "field_$index"
        values[key] = value
        return ":$key"
    }

    return buildList {
        for (row in deletes) {
            add(SqlCommand("DELETE FROM ONLY $table $predicate", identity(row), token, true))
        }
        for ((row, fields) in updates) {
            require(row !in deletes && fields.isNotEmpty())
            val values = identity(row).toMutableMap()
            val changes =
                fields.toSortedMap().entries.joinToString { (index, value) ->
                    require(result.rows[row][index]?.endsWith("…") != true) { "Cannot edit a shortened value" }
                    "${name(index)} = ${bind(values, index, value)}"
                }
            add(SqlCommand("UPDATE ONLY $table SET $changes $predicate", values, token, true))
        }
        for (row in inserts) {
            require(row.isNotEmpty()) { "Choose at least one column" }
            val values = mutableMapOf<String, String>()
            val fields = row.keys.sorted()
            val names = fields.joinToString { name(it) }
            val placeholders = fields.joinToString { bind(values, it, row[it]) }
            add(SqlCommand("INSERT INTO $table ($names) VALUES ($placeholders)", values, token, true))
        }
    }
}
