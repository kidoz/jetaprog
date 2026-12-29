package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.SqlCommand
import java.sql.SQLException

private const val PG_KEYS = """
SELECT a.attname FROM pg_catalog.pg_index i
JOIN pg_catalog.pg_class t ON t.oid=i.indrelid
JOIN pg_catalog.pg_namespace n ON n.oid=t.relnamespace
JOIN pg_catalog.pg_attribute a ON a.attrelid=t.oid AND a.attnum=i.indkey[0]
WHERE n.nspname=:schema AND t.relname=:table AND i.indisvalid AND i.indpred IS NULL
"""
private const val MYSQL_KEYS = """
SELECT column_name FROM information_schema.statistics
WHERE table_schema=:schema AND table_name=:table AND seq_in_index=1
"""
private const val SERVER_KEYS = """
SELECT c.name FROM sys.indexes i JOIN sys.objects t ON i.object_id=t.object_id
JOIN sys.schemas s ON s.schema_id=t.schema_id
JOIN sys.index_columns k ON k.object_id=t.object_id AND k.index_id=i.index_id
JOIN sys.columns c ON c.object_id=t.object_id AND c.column_id=k.column_id
WHERE s.name=:schema AND t.name=:table AND k.key_ordinal=1 AND i.is_disabled=0 AND i.has_filter=0
"""
private const val ORACLE_KEYS = """
SELECT column_name FROM all_ind_columns
WHERE table_owner=:schema AND table_name=:table AND column_position=1
"""
private const val SQLITE_KEYS = """
SELECT c.name FROM pragma_index_list(:table) i JOIN pragma_index_info(i.name) c
WHERE c.seqno=0 AND i.partial=0
UNION SELECT name FROM pragma_table_info(:table) WHERE pk=1
"""
private const val CLICKHOUSE_KEYS = """
SELECT name FROM system.columns WHERE database=:schema AND table=:table AND is_in_sorting_key=1
"""

private suspend fun DatabaseRequest.indexColumns(args: JsonObject): Set<String>? {
    val sql =
        when (profile.dialect) {
            DatabaseDialect.POSTGRESQL -> PG_KEYS
            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> MYSQL_KEYS
            DatabaseDialect.SQLSERVER -> SERVER_KEYS
            DatabaseDialect.ORACLE -> ORACLE_KEYS
            DatabaseDialect.SQLITE -> SQLITE_KEYS
            DatabaseDialect.CLICKHOUSE -> CLICKHOUSE_KEYS
            else -> return null
        }
    val values = mutableMapOf("table" to args.text("table"))
    if (profile.dialect != DatabaseDialect.SQLITE) values["schema"] = args.text("schema")
    checkAccess()
    return try {
        val result = service.executeCommand(read, credential, SqlCommand(sql, values), 256)
        if (result.truncated || result.warnings.isNotEmpty()) return null
        result.rows.mapNotNull { it.singleOrNull() }.toSet()
    } catch (_: SQLException) {
        currentCoroutineContext().ensureActive()
        null
    }
}

internal suspend fun DatabaseRequest.indexAnalysis(
    result: DatabaseQueryResult,
    args: JsonObject,
): JsonObject {
    val plan = planAnalysis(result, args)
    val existing = indexColumns(args)
    val sorting = profile.dialect == DatabaseDialect.CLICKHOUSE
    val equality = args.fields("where").keys
    val range = listOf("gt", "gte", "lt", "lte").flatMap { args.fields(it).keys }
    val keys =
        (equality + range + args.fields("sort").keys)
            .filter { '.' !in it && it != "mcp_value" }
            .take(8)
    val covered = keys.filter { existing?.contains(it) == true }
    val candidate = if (existing != null && covered.isEmpty()) keys.firstOrNull() else null
    return buildJsonObject {
        plan.forEach { (key, value) -> put(key, value) }
        put("planAvailable", profile.dialect.supportsExplain)
        put("indexMetadataAvailable", existing != null)
        put(if (sorting) "sortingKeyMatches" else "leadingKeyMatches", JsonArray(covered.map(::JsonPrimitive)))
        if (candidate != null) {
            put("candidateColumn", candidate)
            val advice =
                if (sorting) {
                    "Check whether sorting by $candidate would improve granule pruning for this workload."
                } else {
                    "Compare a leading index on $candidate with the current plan. Check selectivity and write cost first."
                }
            put("recommendation", advice)
        }
    }
}
