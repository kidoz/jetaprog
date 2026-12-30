package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.SqlStatementExtractor
import java.util.UUID

/** One session-local timing sample without SQL text, parameter values or result cells. */
@Immutable
public class QueryMeasurement internal constructor(
    internal val profileId: String,
    internal val group: UUID,
    internal val operation: String,
    internal val sequence: Long,
    internal val time: String,
    internal val millis: Long,
    internal val rows: Long,
    internal val truncated: Boolean,
    internal val schema: String?,
)

private const val SAMPLE_LIMIT = 100
private val verbs =
    setOf("SELECT", "WITH", "SHOW", "DESCRIBE", "INSERT", "UPDATE", "DELETE", "CREATE", "ALTER", "DROP", "PRAGMA")

internal fun SqlRun.measure(
    profile: DatabaseConnectionProfile,
    result: DatabaseQueryResult,
): QueryMeasurement? {
    if (!profile.dialect.isSql || gridUpdate || context.explain) return null
    val sql = choice.sql.trim()
    val prefix =
        SqlStatementExtractor
            .executableText(sql.take(256), profile.dialect)
            .trimStart()
            .takeWhile { it.isLetter() }
            .uppercase()
    val key = listOf(profile.id, target, schema, context.rowLimit, transaction != null, sql).joinToString("\u0000")
    return QueryMeasurement(
        profile.id,
        UUID.nameUUIDFromBytes(key.toByteArray()),
        prefix.takeIf { it in verbs } ?: "SQL",
        id,
        time,
        result.elapsedMillis,
        result.affectedRows ?: result.rows.size.toLong(),
        result.truncated,
        schema,
    )
}

internal fun List<QueryMeasurement>.including(sample: QueryMeasurement?): List<QueryMeasurement> =
    if (sample == null) this else (listOf(sample) + this).take(SAMPLE_LIMIT)

internal class QuerySeries(
    val samples: List<QueryMeasurement>,
) {
    val latest = samples.first()
    val total = samples.sumOf { it.millis }
    val average = total.toDouble() / samples.size
    val peak = samples.maxOf { it.millis }
    val recentMedian = medianAt(0)
    val previousMedian = medianAt(3)
    val slowdown =
        if (recentMedian != null && previousMedian != null &&
            recentMedian - previousMedian >= 100 && recentMedian / 2 >= previousMedian
        ) {
            recentMedian - previousMedian
        } else {
            0L
        }

    private fun medianAt(offset: Int): Long? =
        if (samples.size < offset + 3) null else samples.subList(offset, offset + 3).map { it.millis }.sorted()[1]

    val p95 = samples.map { it.millis }.sorted()[(samples.size * 95 - 1) / 100]
}

internal fun List<QueryMeasurement>.series(profileId: String): List<QuerySeries> =
    filter { it.profileId == profileId }
        .groupBy { it.group }
        .values
        .map(::QuerySeries)
        .sortedByDescending { it.total }
