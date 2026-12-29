package su.kidoz.jetaprog.database

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.sql.Connection
import java.sql.Statement
import java.util.concurrent.atomic.AtomicReference

// One ordered query per connection. Using equality on the owner avoids interpreting _ and % as patterns.
private const val SERVER_COLUMNS = """
SELECT c.table_schema,c.table_name,t.table_type,c.column_name,c.data_type,c.is_nullable,c.ordinal_position
FROM information_schema.columns c
JOIN information_schema.tables t ON c.table_schema=t.table_schema AND c.table_name=t.table_name
WHERE c.table_schema NOT IN ('sys','INFORMATION_SCHEMA')
"""
private const val ORACLE_COLUMNS = """
SELECT c.owner,c.table_name,CASE WHEN v.view_name IS NULL THEN 'TABLE' ELSE 'VIEW' END,
       c.column_name,c.data_type,c.nullable,c.column_id
FROM all_tab_columns c LEFT JOIN all_views v ON v.owner=c.owner AND v.view_name=c.table_name
WHERE c.owner NOT IN ('SYS','SYSTEM')
"""
private const val CLICKHOUSE_COLUMNS = """
SELECT database,table,'TABLE',name,type,if(startsWith(type,'Nullable('),'YES','NO'),position
FROM system.columns WHERE database = ?
"""

internal suspend fun Connection.discoverColumns(
    profile: DatabaseConnectionProfile,
    active: AtomicReference<Statement?>,
): List<DatabaseSchema> {
    val scope = profile.includedSchemas
    val owners =
        when (profile.dialect) {
            DatabaseDialect.CLICKHOUSE -> listOf(profile.database)
            DatabaseDialect.ORACLE -> scope.ifEmpty { setOf(profile.username.uppercase()) }.toList()
            else -> scope.toList()
        }
    require(owners.size <= 100) { "Choose up to 100 schemas" }
    val placeholders = owners.joinToString { "?" }
    val sql =
        when (profile.dialect) {
            DatabaseDialect.CLICKHOUSE -> CLICKHOUSE_COLUMNS
            DatabaseDialect.ORACLE -> ORACLE_COLUMNS + " AND c.owner IN ($placeholders)"
            else -> SERVER_COLUMNS + if (owners.isEmpty()) "" else " AND c.table_schema IN ($placeholders)"
        }
    val schemas = linkedMapOf<String, MutableMap<Pair<String, String>, MutableList<DatabaseColumn>>>()
    var count = 0
    prepareStatement("$sql ORDER BY 1,2,7").use { statement ->
        active.set(statement)
        try {
            owners.forEachIndexed { index, owner -> statement.setString(index + 1, owner) }
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    currentCoroutineContext().ensureActive()
                    val owner = rows.getString(1)
                    if (scope.isNotEmpty() && owner !in scope) continue
                    if (owner !in schemas && schemas.size >= 100) break
                    val tables = schemas.getOrPut(owner) { linkedMapOf() }
                    val table = rows.getString(2) to rows.getString(3)
                    if (table !in tables && tables.size >= 500) continue
                    val columns =
                        tables.getOrPut(table) {
                            count++
                            mutableListOf()
                        }
                    if (count > 2000) {
                        tables.remove(table)
                        break
                    }
                    if (columns.size >= 500) continue
                    val nullable = rows.getString(6) in setOf("YES", "Y")
                    columns += DatabaseColumn(rows.getString(4), rows.getString(5), nullable, rows.getInt(7))
                }
            }
        } finally {
            active.compareAndSet(statement, null)
        }
    }
    return schemas.map { (owner, tables) ->
        DatabaseSchema(
            null,
            owner,
            tables.map { (table, columns) -> DatabaseTable(table.first, table.second, columns) },
        )
    }
}
