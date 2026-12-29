package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.QuoteMode
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseResultColumn
import su.kidoz.jetaprog.mcp.server.tools.ToolResult

// Quote every non-null field to preserve the distinction between an empty string and SQL NULL.
private val csv =
    CSVFormat.RFC4180
        .builder()
        .setQuoteMode(QuoteMode.ALL_NON_NULL)
        .setNullString("")
        .get()

internal suspend fun DatabaseRequest.exportSelection(args: JsonObject): ToolResult {
    val result = fetch(args, false)
    if (result.warnings.isNotEmpty()) return ToolResult.Error("Clipped values. Request smaller columns.")
    val fields = result.columns.map { it.label }
    require(fields.distinct().size == fields.size)
    val content =
        if (args.text("format") == "json") {
            JsonArray(
                result.rows.map { row ->
                    JsonObject(fields.zip(row.map { JsonPrimitive(it) }).toMap())
                },
            ).toString()
        } else {
            val output = StringBuilder()
            csv.print(output).use { writer ->
                writer.printRecord(fields)
                result.rows.forEach { writer.printRecord(it) }
            }
            output.toString()
        }
    val data =
        buildJsonObject {
            put("format", args.text("format"))
            put("data", content)
            put("rows", result.rows.size)
            put("truncated", result.truncated)
            if ("sort" in args) {
                val processed = (args["offset"]?.jsonPrimitive?.int ?: 0) + result.rows.size
                put("processed", processed)
                if (result.truncated && processed <= MAX_OFFSET) put("nextOffset", processed)
            }
        }
    if (data.toString().encodeToByteArray().size > maxBytes) return ToolResult.Error("Reduce columns or limit.")
    return structured(data)
}

private fun importRows(args: JsonObject): List<JsonObject> {
    val content = args.text("data")
    if (args.text("format") == "json") return Json.parseToJsonElement(content).jsonArray.map { it.jsonObject }
    return csv.parse(content.reader()).use { parser ->
        val records = parser.records
        require(records.size in 2..(MAX_BATCH + 1))
        val fields = records.first().map { requireNotNull(it).identifier() }
        require(fields.size in 1..32 && fields.distinct().size == fields.size)
        records.drop(1).map { record ->
            require(record.size() == fields.size)
            JsonObject(fields.zip(record.map { JsonPrimitive(it) }).toMap())
        }
    }
}

internal suspend fun DatabaseRequest.batch(args: JsonObject): ToolResult {
    val changes =
        args["changes"]?.jsonArray?.map { it.jsonObject } ?: importRows(args).map {
            buildJsonObject {
                put("operation", "insert")
                put("set", it)
            }
        }
    require(changes.size in 1..minOf(MAX_BATCH, maxRows))
    val target = args.filterKeys { it in setOf("connection", "schema", "table") }
    val requests = changes.map { JsonObject(target + it) }
    requests.forEach { validateDatabaseArguments("db_preview_change", it) }
    require(requests.sumOf { it.toString().length } <= 16384)
    grant.previews.entries.removeIf { !it.value.fresh() }
    require(grant.previews.size + changes.size <= MAX_BATCH)
    transfer?.total = changes.size
    val previews =
        requests.associateBy({ databaseId() }, {
            checkAccess()
            val preview = if (profile.dialect == DatabaseDialect.POSTGRESQL) postgresPreview(it) else jdbcPreview(it)
            transfer?.advance()
            preview
        })
    checkAccess()
    grant.previews.putAll(previews)
    return structured(
        buildJsonObject {
            put("previewIds", JsonArray(previews.keys.map(::JsonPrimitive)))
            put("changes", JsonArray(changes))
            put("expiresInSeconds", 180)
        },
    )
}

internal suspend fun DatabaseRequest.compareTables(args: JsonObject): DatabaseQueryResult {
    val start = System.nanoTime()
    val left = table(args).definitions
    checkAccess()
    val right =
        (other ?: this)
            .table(
                buildJsonObject {
                    put("schema", args.text("otherSchema"))
                    put("table", args.text("otherTable"))
                },
            ).definitions
    require(left.size < 500 && right.size < 500)
    val differences = (left.keys + right.keys).sorted().filter { left[it] != right[it] }
    return DatabaseQueryResult(
        listOf("column", "current", "other").map { DatabaseResultColumn(it, "text") },
        differences.map { listOf(it, left[it], right[it]) },
        null,
        (System.nanoTime() - start) / 1_000_000,
        false,
        emptyList(),
    )
}
