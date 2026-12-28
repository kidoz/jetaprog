package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.SqlCommand
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

internal class DatabasePage(
    val scope: Pair<String, JsonObject>,
    val header: JsonObject,
    val rows: List<JsonElement>,
    val expires: Long = System.nanoTime() + 60_000_000_000L,
)

internal suspend fun DatabaseRequest.query(
    name: String,
    args: JsonObject,
    compact: Boolean,
): ToolResult {
    if (name == "db_preview_change") return preview(args)
    val small = requireNotNull(args.previewPage(compact))
    val scope = name to JsonObject(args - "cursor")
    grant.pages.entries.removeIf { it.value.expires < System.nanoTime() }
    val start = System.nanoTime()
    val page =
        when {
            "cursor" in args -> {
                checkNotNull(grant.pages.remove(args.text("cursor"))).also { require(it.scope == scope) }
            }

            name == "db_test" -> {
                service.testConnection(read, credential)
                return structured(
                    buildJsonObject {
                        put("connected", true)
                        put("elapsedMillis", (System.nanoTime() - start) / 1_000_000)
                    },
                )
            }

            name == "db_describe" -> {
                describe(args, scope)
            }

            else -> {
                val result = fetch(args, name == "db_explain")
                val header =
                    buildJsonObject {
                        putJsonArray("columns") {
                            result.columns.forEach { column ->
                                addJsonObject {
                                    put("name", column.label)
                                    put("type", column.typeName)
                                }
                            }
                        }
                        put("elapsedMillis", result.elapsedMillis)
                        put("truncated", result.truncated)
                        put("clipped", result.warnings.isNotEmpty())
                    }
                snapshot(
                    scope,
                    header,
                    result.rows.asSequence().map { row -> JsonArray(row.map { JsonPrimitive(it) }) },
                )
            }
        }
    val budget = if (small) COMPACT_BYTES else PREVIEW_BYTES
    val batch = mutableListOf<JsonElement>()
    var remaining =
        budget -
            page.header
                .toString()
                .encodeToByteArray()
                .size - 128
    for (row in page.rows.take(if (small) COMPACT_ROWS else PAGE_ROWS)) {
        remaining -= row.toString().encodeToByteArray().size + 1
        if (remaining < 0) break
        batch += row
    }
    if (batch.isEmpty() && page.rows.isNotEmpty()) {
        return ToolResult.Error("Row exceeds the page budget. Request standard pages or fewer columns.")
    }
    val data = page.header.toMutableMap()
    data["rows"] = JsonArray(batch)
    if (batch.size < page.rows.size) {
        require(grant.pages.size < 8)
        val cursor = databaseId()
        grant.pages[cursor] = DatabasePage(scope, page.header, page.rows.drop(batch.size), page.expires)
        data["nextCursor"] = JsonPrimitive(cursor)
    }
    return structured(JsonObject(data))
}

private fun snapshot(
    scope: Pair<String, JsonObject>,
    header: JsonObject,
    source: Sequence<JsonElement>,
): DatabasePage {
    var bytes = 0
    val rows =
        source
            .take(2001)
            .takeWhile {
                bytes += it.toString().encodeToByteArray().size
                bytes <= 512 * 1024
            }.toList()
    val limited = bytes > 512 * 1024 || rows.size > 2000
    return DatabasePage(
        scope,
        if (limited) JsonObject(header + ("truncated" to JsonPrimitive(true))) else header,
        rows.take(2000),
    )
}

private suspend fun DatabaseRequest.describe(
    args: JsonObject,
    scope: Pair<String, JsonObject>,
): DatabasePage {
    val schemas = service.introspect(read, credential)
    val key =
        if (grant.access.writes && "schema" in args && "table" in args &&
            schemas.any {
                it.name == args.text("schema") && it.tables.any { table -> table.name == args.text("table") }
            }
        ) {
            changeKey(args, null)?.columns
        } else {
            null
        }
    val rows =
        sequence {
            for (schema in schemas) {
                if ("schema" in args && schema.name != args.text("schema")) continue
                for (table in schema.tables) {
                    if ("table" in args && table.name != args.text("table")) continue
                    val base =
                        buildJsonObject {
                            put("schema", schema.name)
                            put("table", table.name)
                            put("type", table.type)
                        }
                    if ("table" !in args || table.columns.isEmpty()) {
                        yield(base)
                    } else {
                        for (col in table.columns) {
                            yield(
                                buildJsonObject {
                                    base.forEach { (key, value) -> put(key, value) }
                                    put("column", col.name)
                                    put("dataType", col.typeName)
                                    put("nullable", col.nullable)
                                    key?.let { put("primaryKey", col.name in it) }
                                },
                            )
                        }
                    }
                }
            }
        }
    val limited =
        schemas.size >= 100 || schemas.sumOf { it.tables.size } >= 2000 ||
            schemas.any { it.tables.size >= 500 || it.tables.any { table -> table.columns.size >= 500 } }
    return snapshot(scope, buildJsonObject { put("truncated", limited) }, rows)
}

internal fun JsonObject.fields(key: String) = get(key)?.jsonObject ?: JsonObject(emptyMap())

internal fun String.identifier(): String = also { require(matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,62}"))) }

internal class DatabaseTableRef(
    val dialect: DatabaseDialect,
    val name: String,
    val columns: Set<String>,
) {
    fun column(field: String): String {
        require(field.identifier() in columns)
        return dialect.quoteIdentifier(field)
    }
}

internal suspend fun DatabaseRequest.table(args: JsonObject): DatabaseTableRef {
    val schemaName = args.text("schema").identifier()
    require(read.includedSchemas.isEmpty() || schemaName in read.includedSchemas)
    val schema =
        service
            .introspect(read.copy(includedSchemas = setOf(schemaName)), credential)
            .single { it.name == schemaName && !it.isSystem }
    val tableName = args.text("table").identifier()
    val table = schema.tables.single { it.name == tableName }
    return DatabaseTableRef(
        read.dialect,
        read.dialect.qualifyTableName(schema, table),
        table.columns.map { it.name }.toSet(),
    )
}

internal class DatabaseBindings(
    val table: DatabaseTableRef,
) {
    val values = mutableMapOf<String, String>()

    fun bind(value: JsonElement): String {
        if (value == JsonNull) return "NULL"
        val name = "v${values.size}"
        values[name] = value.jsonPrimitive.content
        return ":$name"
    }

    fun predicate(fields: Map<String, JsonElement>): String =
        fields.entries.joinToString(" AND ") { (key, value) ->
            table.column(key) + if (value == JsonNull) " IS NULL" else " = ${bind(value)}"
        }
}

private suspend fun DatabaseRequest.fetch(
    args: JsonObject,
    explain: Boolean,
): DatabaseQueryResult {
    val limit = args["limit"]?.jsonPrimitive?.int ?: 50
    val name = args.text("table")
    val dialect = read.dialect
    if (dialect == DatabaseDialect.REDIS) {
        require(args.keys.none { it in setOf("columns", "where", "sort", "schema") })
        val op = args["redis"]?.jsonPrimitive?.content ?: "PREVIEW"
        val command = "$op ${JsonPrimitive(name)}" + if (op == "PREVIEW") " $limit" else ""
        return service.execute(read, credential, command, limit)
    }
    require("redis" !in args)
    val fields = args.getValue("columns").jsonArray.map { it.jsonPrimitive.content.identifier() }
    val filter = args.fields("where")
    val sort = args.fields("sort")
    if (dialect == DatabaseDialect.MONGODB) {
        require("schema" !in args || args.text("schema") == read.database)
        (filter.keys + sort.keys).forEach { it.identifier() }
        val command =
            buildJsonObject {
                put("find", name.identifier())
                put("filter", filter)
                putJsonObject("projection") {
                    fields.forEach { put(it, 1) }
                    if ("_id" !in fields) put("_id", 0)
                }
                if (sort.isNotEmpty()) put("sort", sort)
            }
        return service.execute(read, credential, command.toString(), limit)
    }
    val table = table(args)
    val bindings = DatabaseBindings(table)
    val sql =
        buildString {
            append("SELECT ").append(fields.joinToString(", ", transform = table::column))
            append(" FROM ").append(table.name)
            if (filter.isNotEmpty()) append(" WHERE ").append(bindings.predicate(filter))
            if (sort.isNotEmpty()) {
                append(" ORDER BY ")
                append(
                    sort.entries.joinToString(", ") { (field, order) ->
                        table.column(field) + if (order.jsonPrimitive.int == 1) " ASC" else " DESC"
                    },
                )
            }
            append(" LIMIT ").append(if (explain) limit else limit + 1)
        }
    checkAccess()
    val command = SqlCommand(if (explain) dialect.explainQuery(sql) else sql, bindings.values)
    return service.executeCommand(read, credential, command, if (explain) PAGE_ROWS else limit)
}
