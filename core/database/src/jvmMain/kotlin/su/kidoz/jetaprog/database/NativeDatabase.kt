package su.kidoz.jetaprog.database

/** A single operation on a non-JDBC driver. */
internal interface NativeDatabase : AutoCloseable {
    fun testConnection(): DatabaseConnectionInfo

    fun introspect(limit: Int): List<DatabaseSchema>

    fun execute(
        command: String,
        rowLimit: Int,
    ): DatabaseQueryResult
}

internal fun DatabaseConnectionProfile.objectTree(
    names: List<String>,
    type: String,
): List<DatabaseSchema> =
    listOf(DatabaseSchema(null, database, names.sorted().map { DatabaseTable(it, type, emptyList()) }))

/** Shared cell and row limits for native results. Callers fetch at most one extra row. */
internal class NativeResult(
    val limit: Int,
) {
    private val start = System.nanoTime()

    fun value(value: Any?): DatabaseQueryResult = rows(listOf("value"), sequenceOf(listOf(value)))

    fun rows(
        labels: List<String>,
        values: Sequence<List<Any?>>,
    ): DatabaseQueryResult {
        var clipped = false
        val rows = values.take(limit + 1).map { row -> row.map { it.renderCellValue { clipped = true } } }.toList()
        return DatabaseQueryResult(
            columns = labels.map { DatabaseResultColumn(it, "text") },
            rows = rows.take(limit),
            affectedRows = null,
            elapsedMillis = (System.nanoTime() - start) / 1_000_000L,
            truncated = rows.size > limit,
            warnings =
                if (clipped) {
                    listOf("Long values were shortened. CSV and cell copy use the displayed data.")
                } else {
                    emptyList()
                },
        )
    }
}

internal const val MAX_CELL_LENGTH = 10_000

internal fun Any?.renderCellValue(onClip: () -> Unit): String? =
    when (this) {
        null -> null
        is ByteArray -> joinToString(prefix = "0x", separator = "") { byte -> "%02x".format(byte) }
        else -> toString()
    }?.let { value ->
        if (value.length <= MAX_CELL_LENGTH) return@let value
        onClip()
        val length = if (value[MAX_CELL_LENGTH - 1].isHighSurrogate()) MAX_CELL_LENGTH - 1 else MAX_CELL_LENGTH
        value.take(length) + "…"
    }
