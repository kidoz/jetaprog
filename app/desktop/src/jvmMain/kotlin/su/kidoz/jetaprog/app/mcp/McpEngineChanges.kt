package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SqlCommand

internal suspend fun DatabaseRequest.nativePreview(args: JsonObject): DocumentChange {
    val driver = service as JvmDatabaseExecutionService
    val op = args.text("operation")
    val name = args.text("table")
    val values = args.fields("set")
    val where = args.fields("where")
    require("schema" !in args || args.text("schema") == profile.database)
    val mutation =
        if (profile.dialect == DatabaseDialect.MONGODB) {
            require("expected" !in args && op in setOf("insert", "update", "delete"))
            require((op == "insert") == where.isEmpty())
            require((op == "delete") == values.isEmpty())
            require((op == "insert") == ("_id" in values))
            require(where.isEmpty() || where.keys == setOf("_id"))
            values.keys.forEach { it.identifier() }
            val id = (where["_id"] ?: values.getValue("_id")).jsonPrimitive
            require(id.isString || id.longOrNull != null)
            driver.previewDocument(
                profile,
                credential,
                name.identifier(),
                op,
                id.toString(),
                JsonObject(values - "_id").toString(),
                "idType" in args,
            )
        } else {
            require("idType" !in args && op in setOf("SET", "HSET", "DEL"))
            require(where.keys == if (op == "HSET") setOf("field") else emptySet())
            require(values.keys == if (op == "DEL") emptySet() else setOf("value"))
            val expected = args.fields("expected")
            require(expected.isEmpty() || expected.keys == setOf("value"))
            driver.previewRedis(
                profile,
                credential,
                name,
                where["field"]?.let { where.text("field") },
                values.redisValue(),
                expected.redisValue(),
            )
        }
    return DocumentChange(args, mutation)
}

private fun JsonObject.redisValue(): String? = get("value")?.jsonPrimitive?.also { require(it.isString) }?.content

internal suspend fun DatabaseRequest.starDefinition(table: DatabaseTableRef): String {
    val result = service.execute(read, credential, "SHOW CREATE TABLE ${table.name}", 1)
    require(result.warnings.isEmpty() && !result.truncated)
    return requireNotNull(result.rows.single()[1])
}

private val primary = Regex("""(?im)^\s*PRIMARY KEY\s*\(([^)]+)\)""")

internal suspend fun DatabaseRequest.starPreview(args: JsonObject): StarChange {
    require("idType" !in args && profile.catalog == DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG)
    val table = table(args)
    val definition = starDefinition(table)
    val key =
        primary
            .findAll(definition)
            .single()
            .groupValues[1]
            .split(",")
            .map { it.trim().trim('`').identifier() }
            .toSet()
    val set = args.fields("set")
    val where = args.fields("where")
    val expected = args.fields("expected")
    val bind = DatabaseBindings(table)
    val op = args.text("operation")
    val sql =
        if (op == "upsert") {
            require(
                where.isEmpty() && expected.isEmpty() && set.keys == table.columns && key.all { set[it] != JsonNull },
            )
            val columns = set.keys.joinToString(", ", transform = table::column)
            val values = set.values.joinToString(", ", transform = bind::bind)
            "INSERT INTO ${table.name} ($columns) VALUES ($values)"
        } else {
            require(op in setOf("update", "delete") && key == where.keys && expected.isNotEmpty())
            require(key.none { it in set || it in expected } && (op == "delete") == set.isEmpty())
            val action =
                if (op == "delete") {
                    "DELETE FROM ${table.name}"
                } else {
                    val assignments =
                        set.entries.joinToString(", ") { (k, v) -> "${table.column(k)} = ${bind.bind(v)}" }
                    "UPDATE ${table.name} SET $assignments"
                }
            val predicate = bind.predicate(where + expected)
            val check = DatabaseBindings(table)
            val match = check.predicate(where + expected)
            val select = SqlCommand("SELECT 1 FROM ${table.name} WHERE $match LIMIT 2", check.values)
            require(service.executeCommand(read, credential, select, 2).rows.size == 1)
            "$action WHERE $predicate"
        }
    return StarChange(args, definition, SqlCommand(sql, bind.values))
}

internal suspend fun DatabaseRequest.applyStar(
    change: StarChange,
    committing: () -> Unit,
): String {
    require(starDefinition(table(change.args)) == change.definition)
    checkAccess()
    require(change.fresh())
    committing()
    return when (service.executeCommand(profile, credential, change.command, 1).affectedRows) {
        1L -> "committed"
        0L -> "no_match"
        else -> "unknown"
    }
}
