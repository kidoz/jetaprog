package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.SqlCommand

/** Position and unique ordering of a single read-only server window. Contains no bound values. */
@Immutable
@ConsistentCopyVisibility
public data class ServerPage internal constructor(
    internal val index: Int,
    internal val keys: List<String>,
)

internal val TableStructure.supportsPaging: Boolean
    get() =
        table.type in setOf("TABLE", "BASE TABLE") && table.columns.isNotEmpty() &&
            when (profile.dialect) {
                DatabaseDialect.POSTGRESQL -> true
                DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> schema.name == profile.database
                DatabaseDialect.SQLITE -> schema.name == "main"
                else -> false
            }

/** Check one table on demand. Do not fetch indexes for every table during discovery. */
internal fun TableStructure.primaryKeyQuery(): SqlCommand {
    require(supportsPaging)
    val sql =
        when (profile.dialect) {
            DatabaseDialect.SQLITE -> {
                // Ordinary SQLite rowid tables can allow NULL in a declared primary key.
                // A true INTEGER PRIMARY KEY aliases the rowid and has no separate primary index.
                """
                SELECT name, CASE WHEN "notnull" = 1 OR (
                    upper(type) = 'INTEGER' AND NOT EXISTS (
                        SELECT 1 FROM pragma_index_list(:table, 'main') WHERE origin = 'pk'
                    )
                ) THEN 1 ELSE 0 END
                FROM pragma_table_info(:table, 'main') WHERE pk > 0 ORDER BY pk
                """
            }

            DatabaseDialect.POSTGRESQL -> {
                // A parent primary key need not be unique across inherited rows.
                """
                SELECT a.attname, 1
                FROM pg_catalog.pg_constraint k
                JOIN pg_catalog.pg_class t ON t.oid = k.conrelid
                JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
                CROSS JOIN LATERAL unnest(k.conkey) WITH ORDINALITY AS p(num, pos)
                JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid AND a.attnum = p.num
                WHERE k.contype = 'p' AND n.nspname = :schema AND t.relname = :table
                  AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_inherits i WHERE i.inhparent = t.oid)
                ORDER BY p.pos
                """
            }

            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> {
                """
                SELECT COLUMN_NAME, 1 FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA = :schema AND TABLE_NAME = :table AND CONSTRAINT_NAME = 'PRIMARY'
                ORDER BY ORDINAL_POSITION
                """
            }

            else -> {
                error("Unsupported preview")
            }
        }
    val args =
        buildMap {
            put("table", table.name)
            if (profile.dialect != DatabaseDialect.SQLITE) put("schema", schema.name)
        }
    return SqlCommand(sql.trimIndent(), args)
}

internal fun TableStructure.pageKeys(result: DatabaseQueryResult): List<String> {
    val keys = result.rows.mapNotNull { it.firstOrNull() }
    check(
        !result.truncated && result.warnings.isEmpty() && keys.isNotEmpty() &&
            keys.size == result.rows.size && keys.distinct().size == keys.size &&
            result.rows.all { it.getOrNull(1) == "1" } &&
            keys.all { key -> table.columns.count { it.name == key } == 1 },
    ) { "Server pages need a complete, non-null primary key. The current preview is unchanged." }
    return keys
}

internal fun DatabaseState.pageTarget(request: SqlIntent.FetchPage): TableStructure? {
    val latest = run ?: return null
    val current = result ?: return null
    val size = latest.previewLimit ?: return null
    val source = latest.origin?.resolve(this) ?: return null
    if (showPinned || latest.id != request.runId || transaction != null || review != null ||
        latest.transaction != null || latest.context.explain || latest.outcome != "Done" ||
        latest.sourceFiltered != (activeFilter != null) || !source.supportsPaging ||
        loads[source.profile.id]?.stale == true || size !in 1..minOf(100, rowLimit) ||
        request.index !in 0..(Int.MAX_VALUE / size - 1)
    ) {
        return null
    }
    if (request.index == 0) return source
    val index = latest.serverPage?.index ?: return null
    val allowed =
        request.index == index - 1 || request.index == index ||
            (current.truncated && request.index == index + 1)
    return source.takeIf { allowed }
}
