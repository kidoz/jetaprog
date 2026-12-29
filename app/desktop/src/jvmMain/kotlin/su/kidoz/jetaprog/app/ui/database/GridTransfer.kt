package su.kidoz.jetaprog.app.ui.database

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.app.database.GRID_CHANGE_LIMIT
import su.kidoz.jetaprog.app.database.IMPORT_CELLS
import su.kidoz.jetaprog.app.database.IMPORT_ROWS
import su.kidoz.jetaprog.app.database.TransferOptions
import su.kidoz.jetaprog.app.database.writeTransfer
import su.kidoz.jetaprog.database.DatabaseQueryResult
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset

internal const val INPUT_BYTES = 8 * 1024 * 1024
internal const val MAX_FIELDS = 256

internal data class ImportRows(
    val headers: List<String>,
    val rows: List<List<String?>>,
) {
    init {
        require(
            headers.size in 1..MAX_FIELDS && headers.none { it.isBlank() } && headers.distinct().size == headers.size,
        ) {
            "Use 1–$MAX_FIELDS distinct nonempty headers"
        }
        require(rows.size in 1..IMPORT_ROWS && rows.size * headers.size <= IMPORT_CELLS) {
            "Import 1–$IMPORT_ROWS rows and up to $IMPORT_CELLS cells"
        }
        require(rows.all { it.size == headers.size }) { "Row width differs from the header" }
    }

    fun mapTo(mapping: List<Int?>): List<Map<Int, String?>> {
        val targets = mapping.filterNotNull()
        require(mapping.size == headers.size && targets.isNotEmpty() && targets.distinct().size == targets.size)
        return rows.map { row ->
            buildMap { mapping.forEachIndexed { i, target -> if (target != null) put(target, row[i]) } }
        }
    }
}

internal fun importRows(
    file: File,
    options: TransferOptions = TransferOptions(),
): ImportRows {
    require(file.isFile && file.length() <= INPUT_BYTES) { "Choose a local file up to 8 MiB" }
    if (file.extension.equals("xlsx", true)) return readWorkbook(file)
    val bytes = file.inputStream().use { it.readNBytes(INPUT_BYTES + 1) }
    require(bytes.size <= INPUT_BYTES)
    val charset = if (file.extension.equals("csv", true)) Charset.forName(options.encoding) else Charsets.UTF_8
    val text =
        charset
            .newDecoder()
            .decode(ByteBuffer.wrap(bytes))
            .toString()
            .removePrefix("\uFEFF")
    return when (file.extension.lowercase()) {
        "csv" -> {
            parseCsv(text, options)
        }

        "json" -> {
            val array = Json.parseToJsonElement(text) as? JsonArray ?: error("Expected an array of objects")
            require(array.size in 1..IMPORT_ROWS) { "Import up to $IMPORT_ROWS rows" }
            val headers = (array.first() as? JsonObject)?.keys?.toList() ?: error("Expected an array of objects")
            val keys = headers.toSet()
            ImportRows(
                headers,
                array.map { obj ->
                    require(obj is JsonObject && obj.keys == keys) { "Each object must contain the same fields" }
                    headers.map { name ->
                        when (val item = obj.getValue(name)) {
                            JsonNull -> null
                            is JsonPrimitive -> item.content
                            else -> item.toString()
                        }
                    }
                },
            )
        }

        else -> {
            error("Use a CSV, JSON or XLSX file")
        }
    }
}

internal fun parseCsv(
    text: String,
    options: TransferOptions = TransferOptions(),
): ImportRows {
    val rows = parseDelimited(text, options.separator, options.nullText.takeIf { it.isNotEmpty() }, IMPORT_ROWS)
    return ImportRows(rows.firstOrNull().orEmpty().map { it.orEmpty() }, rows.drop(1))
}

internal fun delimitedRows(
    text: String,
    separator: Char,
): List<List<String>> = parseDelimited(text, separator, null, GRID_CHANGE_LIMIT).map { row -> row.map { it.orEmpty() } }

private fun parseDelimited(
    text: String,
    separator: Char,
    nullText: String?,
    limit: Int,
): List<List<String?>> {
    val rows = mutableListOf<List<String?>>()
    var row = mutableListOf<String?>()
    var fields = 0
    val cell = StringBuilder()
    var quoted = false
    var closed = false
    var index = 0

    fun finishField() {
        require(row.size < MAX_FIELDS) { "Too many columns" }
        fields++
        require(fields <= IMPORT_CELLS + MAX_FIELDS) { "Import up to $IMPORT_CELLS cells" }
        val value = cell.toString()
        row.add(if (rows.isNotEmpty() && !closed && value == nullText) null else value)
        cell.clear()
        closed = false
    }

    fun finishRow() {
        require(rows.size <= limit) { "Too many rows" }
        finishField()
        rows.add(row)
        row = mutableListOf()
    }
    while (index < text.length) {
        val c = text[index++]
        when {
            quoted && c == '"' -> {
                if (text.getOrNull(index) == '"') {
                    cell.append(c)
                    index++
                } else {
                    quoted = false
                    closed = true
                }
            }

            quoted -> {
                cell.append(c)
            }

            c == separator -> {
                finishField()
            }

            c == '\n' || c == '\r' -> {
                if (c == '\r' && text.getOrNull(index) == '\n') index++
                finishRow()
            }

            closed -> {
                error("Unexpected text after a closing quote")
            }

            c == '"' -> {
                require(cell.isEmpty()) { "Unexpected quote" }
                quoted = true
            }

            else -> {
                cell.append(c)
            }
        }
    }
    require(!quoted) { "Incomplete quoted field" }
    if (closed || row.isNotEmpty() || cell.isNotEmpty()) finishRow()
    return rows
}

internal suspend fun exportRows(
    file: File,
    data: DatabaseQueryResult,
) {
    val options = TransferOptions(file.extension.lowercase())
    writeTransfer(file, options, data.columns.map { it.label }, {}) { emit -> data.rows.forEach(emit) }
}
