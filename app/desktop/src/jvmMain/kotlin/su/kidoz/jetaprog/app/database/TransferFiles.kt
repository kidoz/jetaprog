package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import java.util.prefs.Preferences

internal const val IMPORT_ROWS = 100_000
internal const val IMPORT_CELLS = 500_000

@Serializable
internal data class TransferOptions(
    val format: String = "xlsx",
    val separator: Char = ',',
    val encoding: String = "UTF-8",
    val quoteAll: Boolean = false,
    val nullText: String = "",
) {
    init {
        require(format in listOf("csv", "json", "xlsx"))
        require(separator in listOf(',', ';', '\t', '|'))
        require(encoding in listOf("UTF-8", "UTF-16LE", "windows-1252"))
        require(nullText in listOf("", "\\N", "NULL"))
    }
}

internal fun transferKey(vararg parts: String): String =
    UUID.nameUUIDFromBytes(parts.joinToString("\u0000").toByteArray()).toString()

internal object TransferPreferences {
    private fun store() = Preferences.userNodeForPackage(DatabaseLayout::class.java).node("transfer")

    fun read(key: String): TransferOptions? =
        runCatching {
            store().get(key, null)?.let { Json.decodeFromString<TransferOptions>(it) }
        }.getOrNull()

    fun write(
        key: String,
        options: TransferOptions?,
    ) {
        val prefs = store()
        if (options == null) prefs.remove(key) else prefs.put(key, Json.encodeToString(options))
        prefs.flush()
    }

    fun mapping(
        key: String,
        size: Int,
        limit: Int,
    ): List<Int?>? =
        runCatching {
            store()
                .get(key, null)
                ?.let { Json.decodeFromString<List<Int?>>(it) }
                ?.takeIf { it.size == size && it.filterNotNull().all { index -> index in 0 until limit } }
        }.getOrNull()

    fun saveMapping(
        key: String,
        mapping: List<Int?>,
    ) {
        val prefs = store()
        prefs.put(key, Json.encodeToString(mapping))
        prefs.flush()
    }
}

private fun Writer.csvLine(
    values: List<String?>,
    options: TransferOptions,
) {
    val delimiter = options.separator
    values.forEachIndexed { index, value ->
        if (index != 0) write(delimiter.code)
        when {
            value == null -> {
                write(options.nullText)
            }

            options.quoteAll || value == options.nullText || value.any { it == delimiter || it in "\"\r\n" } -> {
                write('"'.code)
                write(value.replace("\"", "\"\""))
                write('"'.code)
            }

            else -> {
                write(value)
            }
        }
    }
    write("\r\n")
}

internal typealias RowProducer = suspend ((List<String?>) -> Unit) -> Unit

private suspend fun writeTextRows(
    stream: OutputStream,
    options: TransferOptions,
    columns: List<String>,
    produce: RowProducer,
) {
    val csv = options.format == "csv"
    val charset = if (csv) Charset.forName(options.encoding) else Charsets.UTF_8
    OutputStreamWriter(stream, charset.newEncoder()).buffered().use { writer ->
        if (csv) {
            writer.csvLine(columns, options)
            produce { writer.csvLine(it, options) }
        } else {
            require(
                columns.distinct().size == columns.size,
            ) { "Give duplicate columns distinct aliases before JSON export" }
            writer.write("[")
            var first = true
            produce { row ->
                if (!first) writer.write(",")
                first = false
                writer.write(JsonObject(columns.indices.associate { columns[it] to JsonPrimitive(row[it]) }).toString())
            }
            writer.write("]")
        }
    }
}

/** Publish a complete new file in the same directory. Never replace an existing destination. */
internal suspend fun writeTransfer(
    file: File,
    options: TransferOptions,
    columns: List<String>,
    progress: (Long) -> Unit,
    produce: RowProducer,
): Long =
    withContext(Dispatchers.IO) {
        val destination = file.toPath().toAbsolutePath()
        require(file.extension.equals(options.format, true)) { "Use the selected .${options.format} extension" }
        require(!Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) { "Choose a new file name." }
        val temporary = Files.createTempFile(destination.parent, ".jetaprog-", ".part")
        var count = 0L
        val context = currentCoroutineContext()
        val counted: RowProducer = { emit ->
            produce { row ->
                context.ensureActive()
                require(row.size == columns.size) { "Row width changed during export" }
                emit(row)
                count++
                if (count % 256L == 0L) progress(count)
            }
        }
        try {
            Files.newOutputStream(temporary).buffered().use { stream ->
                if (options.format == "xlsx") {
                    writeWorkbook(stream, columns, counted)
                } else {
                    writeTextRows(stream, options, columns, counted)
                }
            }
            progress(count)
            context.ensureActive()
            try {
                Files.createLink(destination, temporary)
            } catch (_: UnsupportedOperationException) {
                Files.move(temporary, destination)
            }
            count
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
