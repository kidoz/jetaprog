package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.NativeChange
import su.kidoz.jetaprog.database.SqlCommand
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

internal sealed class DatabasePreview(
    val args: JsonObject,
) {
    private val expires = System.nanoTime() + 180_000_000_000L

    fun fresh(): Boolean = System.nanoTime() < expires

    fun message(profile: DatabaseConnectionProfile): String {
        if (this is MigrationChange) {
            return "Execute this migration on ${profile.targetSummary()} as ${profile.username}?\n" +
                "${script.text("up")}\n${script.text("risk")}\nReversal for reference only\n${script.text("down")}"
        }
        val warning =
            if (this is StarChange) {
                "StarRocks changes cannot be rolled back. An upsert can replace an existing row."
            } else {
                "This commits immediately."
            }
        return "Apply one ${profile.dialect.displayName} change on ${profile.targetSummary()} " +
            "as ${profile.username}?\n" +
            "${JsonObject(args - "connection")}\n$warning"
    }
}

internal class PostgresChange(
    args: JsonObject,
    val table: DatabaseTableRef,
    val relation: String,
    val version: List<String?>?,
) : DatabasePreview(args)

internal class DocumentChange(
    args: JsonObject,
    val mutation: NativeChange,
) : DatabasePreview(args)

internal class StarChange(
    args: JsonObject,
    val definition: String,
    val command: SqlCommand,
) : DatabasePreview(args)

// Restrict changes to ordinary tables without rewrite rules, user triggers or cascading changes.
private const val KEY_SQL = """
SELECT c.oid::text, a.attname
FROM pg_catalog.pg_class c
JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
JOIN pg_catalog.pg_index i ON i.indrelid = c.oid AND i.indisprimary
JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY(i.indkey)
WHERE n.nspname = :schema AND c.relname = :table AND c.relkind = 'r'
AND NOT c.relhasrules AND NOT c.relispartition AND i.indnkeyatts = i.indnatts
AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_trigger t WHERE t.tgrelid = c.oid AND NOT t.tgisinternal)
AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_constraint f WHERE f.confrelid = c.oid
 AND (f.confdeltype IN ('c','n','d') OR f.confupdtype IN ('c','n','d')))
"""

internal class ChangeKey(
    val relation: String,
    val columns: Set<String>,
)

internal suspend fun DatabaseRequest.changeKey(
    args: JsonObject,
    transaction: String?,
): ChangeKey? {
    val result =
        service.executeCommand(
            if (transaction == null) read else profile,
            credential,
            SqlCommand(KEY_SQL, mapOf("schema" to args.text("schema"), "table" to args.text("table")), transaction),
            32,
        )
    if (result.truncated || result.rows.isEmpty()) return null
    return ChangeKey(checkNotNull(result.rows.first()[0]), result.rows.map { checkNotNull(it[1]) }.toSet())
}

private suspend fun DatabaseRequest.relation(
    args: JsonObject,
    transaction: String? = null,
): String {
    val key = requireNotNull(changeKey(args, transaction))
    if (args.text("operation") != "insert") {
        require(key.columns == args.fields("where").keys && key.columns.none { it in args.fields("set") })
    }
    return key.relation
}

internal suspend fun DatabaseRequest.postgresPreview(args: JsonObject): PostgresChange {
    require(args.text("operation") in setOf("insert", "update", "delete"))
    require("idType" !in args)
    require(profile.dialect == DatabaseDialect.POSTGRESQL && !profile.readOnly)
    val insert = args.text("operation") == "insert"
    require(("set" in args) == (args.text("operation") != "delete"))
    require(("where" in args) != insert && (!insert || "expected" !in args))
    require(
        args
            .fields("where")
            .keys
            .intersect(args.fields("expected").keys)
            .isEmpty(),
    )
    val table = table(args)
    args.fields("set").keys.forEach { table.column(it) }
    val relation = relation(args)
    val version =
        if (insert) {
            null
        } else {
            val bindings = DatabaseBindings(table)
            val predicate = bindings.predicate(args.fields("where") + args.fields("expected"))
            val sql = "SELECT tableoid::text, xmin::text, ctid::text FROM ONLY ${table.name} WHERE $predicate LIMIT 2"
            service.executeCommand(read, credential, SqlCommand(sql, bindings.values), 2).rows.single().also {
                require(it.first() == relation)
            }
        }
    return PostgresChange(args, table, relation, version)
}

internal suspend fun DatabaseRequest.preview(args: JsonObject): ToolResult {
    require(!profile.readOnly && grant.access.writes)
    val change =
        when (profile.dialect) {
            DatabaseDialect.POSTGRESQL -> postgresPreview(args)

            DatabaseDialect.STARROCKS -> starPreview(args)

            DatabaseDialect.CLICKHOUSE -> error("ClickHouse MCP access is read only")

            DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE,
            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.SQLITE,
            -> jdbcPreview(args)

            DatabaseDialect.MONGODB, DatabaseDialect.REDIS -> nativePreview(args)
        }
    checkAccess()
    grant.previews.entries.removeIf { !it.value.fresh() }
    require(grant.previews.size < MAX_BATCH)
    val id = databaseId()
    grant.previews[id] = change
    return structured(
        buildJsonObject {
            put("previewId", id)
            put("change", JsonObject(args - "connection"))
            put("expectedRows", 1)
            put("expiresInSeconds", 180)
        },
    )
}

private fun PostgresChange.command(token: String): SqlCommand {
    val bindings = DatabaseBindings(table)
    val set = args.fields("set")
    val sql =
        if (version == null) {
            val fields = set.keys.joinToString(", ", transform = table::column)
            val values = set.values.joinToString(", ", transform = bindings::bind)
            "INSERT INTO ${table.name} ($fields) VALUES ($values)"
        } else {
            val action =
                if (set.isEmpty()) {
                    "DELETE FROM ONLY ${table.name}"
                } else {
                    val assignments =
                        set.entries.joinToString(", ") { (field, value) ->
                            "${table.column(field)} = ${bindings.bind(value)}"
                        }
                    "UPDATE ONLY ${table.name} SET $assignments"
                }
            val predicate = bindings.predicate(args.fields("where") + args.fields("expected"))
            bindings.values["xmin"] = checkNotNull(version[1])
            bindings.values["ctid"] = checkNotNull(version[2])
            "$action WHERE $predicate AND xmin::text = :xmin AND ctid::text = :ctid"
        }
    return SqlCommand(sql, bindings.values, transaction = token, singleUpdate = true)
}

internal suspend fun DatabaseRequest.applyChange(
    preview: DatabasePreview,
    committing: () -> Unit,
): String =
    when (preview) {
        is PostgresChange -> {
            transact(listOf(preview), true, committing)
        }

        is DocumentChange -> {
            checkAccess()
            committing()
            val driver = service as JvmDatabaseExecutionService
            if (driver.applyNative(profile, credential, preview.mutation)) "committed" else "conflict"
        }

        is JdbcChange -> {
            transact(listOf(preview), true, committing)
        }

        is MigrationChange -> {
            applyMigration(preview, committing)
        }

        is StarChange -> {
            applyStar(preview, committing)
        }
    }

internal suspend fun DatabaseRequest.transact(
    changes: List<DatabasePreview>,
    commit: Boolean,
    committing: () -> Unit,
): String {
    val token = databaseId()
    service.begin(profile, credential, token)
    try {
        for (preview in changes) {
            checkAccess()
            if (preview is JdbcChange) {
                executeJdbc(preview, token)
                continue
            }
            require(preview is PostgresChange)
            val lock = SqlCommand("LOCK TABLE ONLY ${preview.table.name} IN ROW EXCLUSIVE MODE", transaction = token)
            service.executeCommand(profile, credential, lock, 1)
            require(relation(preview.args, token) == preview.relation)
            checkAccess()
            require(preview.fresh())
            val result = service.executeCommand(profile, credential, preview.command(token), 1)
            require(result.affectedRows == 1L)
        }
        checkAccess()
        if (commit) committing()
        service.finish(token, commit)
        return if (commit) "committed" else "rolled_back"
    } finally {
        service.abort()
    }
}
