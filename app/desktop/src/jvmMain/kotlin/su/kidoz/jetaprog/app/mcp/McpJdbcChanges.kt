package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.SqlCommand

internal class JdbcChange(
    args: JsonObject,
    val target: String,
    val key: Set<String>,
    val command: SqlCommand,
) : DatabasePreview(args)

private const val SERVER_PRIMARY = """
SELECT k.column_name FROM information_schema.key_column_usage k
JOIN information_schema.table_constraints c ON c.constraint_schema=k.constraint_schema
AND c.constraint_name=k.constraint_name AND c.table_name=k.table_name
WHERE k.table_schema=:schema AND k.table_name=:name AND c.constraint_type='PRIMARY KEY'
ORDER BY k.ordinal_position
"""
private const val ORACLE_PRIMARY = """
SELECT k.column_name FROM all_cons_columns k
JOIN all_constraints c ON c.owner=k.owner AND c.constraint_name=k.constraint_name AND c.table_name=k.table_name
WHERE k.owner=:schema AND k.table_name=:name AND c.constraint_type='P' AND c.status='ENABLED'
ORDER BY k.position
"""
private const val MYSQL_PRIMARY = """
SELECT k.column_name FROM information_schema.key_column_usage k
JOIN information_schema.tables t ON k.table_schema=t.table_schema AND k.table_name=t.table_name
WHERE k.table_schema=:schema AND k.table_name=:name AND k.constraint_name='PRIMARY'
AND t.engine='InnoDB' ORDER BY k.ordinal_position
"""
private const val SQLITE_PRIMARY = """
SELECT p.name FROM pragma_table_info(:name) p
WHERE p.pk > 0 AND EXISTS (SELECT 1 FROM main.sqlite_schema WHERE type='table' AND name=:name)
ORDER BY p.pk
"""

private suspend fun DatabaseRequest.jdbcKey(
    args: JsonObject,
    token: String?,
): Set<String> {
    val name = args.text("table")
    val command =
        if (profile.dialect == DatabaseDialect.SQLITE) {
            SqlCommand(SQLITE_PRIMARY, mapOf("name" to name), token)
        } else {
            val sql =
                when (profile.dialect) {
                    DatabaseDialect.SQLSERVER -> SERVER_PRIMARY
                    DatabaseDialect.ORACLE -> ORACLE_PRIMARY
                    else -> MYSQL_PRIMARY
                }
            SqlCommand(sql, mapOf("schema" to args.text("schema"), "name" to name), token)
        }
    val result = service.executeCommand(if (token == null) read else profile, credential, command, 32)
    require(result.rows.isNotEmpty() && !result.truncated && result.warnings.isEmpty())
    return result.rows.map { requireNotNull(it.single()).identifier() }.toSet()
}

internal suspend fun DatabaseRequest.jdbcPreview(args: JsonObject): JdbcChange {
    val op = args.text("operation")
    require("idType" !in args && op in setOf("insert", "update", "delete"))
    val target = table(args)
    val key = jdbcKey(args, null)
    val set = args.fields("set")
    val where = args.fields("where")
    val expected = args.fields("expected")
    val bind = DatabaseBindings(target)
    val sql =
        if (op == "insert") {
            require(set.isNotEmpty() && where.isEmpty() && expected.isEmpty())
            val names = set.keys.joinToString(", ", transform = target::column)
            val values = set.values.joinToString(", ", transform = bind::bind)
            "INSERT INTO ${target.name} ($names) VALUES ($values)"
        } else {
            require(where.keys == key && where.values.none { it == JsonNull } && expected.isNotEmpty())
            require(key.none { it in set || it in expected } && (op == "delete") == set.isEmpty())
            val action =
                if (op == "delete") {
                    "DELETE FROM ${target.name}"
                } else {
                    val updates =
                        set.entries.joinToString(", ") { (field, value) ->
                            "${target.column(field)} = ${bind.bind(value)}"
                        }
                    "UPDATE ${target.name} SET $updates"
                }
            val test = DatabaseBindings(target)
            val predicate = test.predicate(where + expected)
            val check = profile.dialect.window("SELECT 1 FROM ${target.name} WHERE $predicate", 2)
            require(service.executeCommand(read, credential, SqlCommand(check, test.values), 2).rows.size == 1)
            "$action WHERE ${bind.predicate(where + expected)}"
        }
    return JdbcChange(args, target.name, key, SqlCommand(sql, bind.values))
}

internal suspend fun DatabaseRequest.executeJdbc(
    change: JdbcChange,
    token: String,
) {
    val pin = SqlCommand("SELECT 1 FROM ${change.target} WHERE 1=0", transaction = token)
    service.executeCommand(profile, credential, pin, 1)
    require(jdbcKey(change.args, token) == change.key)
    checkAccess()
    require(change.fresh())
    val command = SqlCommand(change.command.sql, change.command.values, token, singleUpdate = true)
    val result = service.executeCommand(profile, credential, command, 1)
    require(result.affectedRows == 1L && result.warnings.isEmpty())
}
