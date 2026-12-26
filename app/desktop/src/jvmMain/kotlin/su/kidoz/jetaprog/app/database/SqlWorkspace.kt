package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSchema
import su.kidoz.jetaprog.database.SqlParameters
import su.kidoz.jetaprog.database.SqlStatementExtractor
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Original editor range, retained even if the active tab or its binding changes. */
@Immutable
public data class SqlSource(
    /** Source document. */
    val uri: String,
    /** Revision at extraction. */
    val version: Int,
    /** Start offset in the source document. */
    val offset: Int,
    /** One-based line number. */
    val line: Int,
    /** Source name when the command was issued. */
    val name: String,
)

/** One statement available for review. */
@Immutable
public data class SqlChoice(
    /** SQL before parameter binding. */
    val sql: String,
    /** Editor origin for editor commands. */
    val source: SqlSource? = null,
) {
    /** Compact location for the result header. */
    public val location: String
        get() = source?.let { "${it.name} · L${it.line}–${it.line + sql.count { ch -> ch == '\n' }}" }.orEmpty()
}

/** Review prompt with immutable target and SQL. Parameter values stay outside the state. */
@Immutable
public data class SqlReview(
    /** Connection at request time. */
    val profile: DatabaseConnectionProfile,
    /** Exactly one of these statements may be submitted. */
    val choices: List<SqlChoice>,
    /** Whether to request a plan only. */
    val explain: Boolean,
    /** Session identity at request time. */
    val transaction: String?,
    /** Optional schema from the bottom panel or a retry. */
    val panelScope: String? = null,
)

/** Metadata for a run or history entry. */
@Immutable
public data class SqlRun(
    /** Project-local sequence. */
    val id: Long,
    /** Snapshot of the connection and limit. */
    val context: QueryContext,
    /** Original SQL, never interpolated with parameter values. */
    val choice: SqlChoice,
    /** Database and configured scope. */
    val target: String,
    /** Optional schema selected when opening a scoped console. */
    val schema: String? = null,
    /** Local start time. */
    val time: String = LocalTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
    /** Current or final outcome. */
    val outcome: String = "Running",
    /** Editable PostgreSQL table, only for generated previews in the matching transaction. */
    val table: String? = null,
    /** Manual session identifier, if any. */
    val transaction: String? = null,
)

/** An in-memory result retained until unpinned or the project closes. */
@Immutable
public data class PinnedResult(
    /** Captured execution metadata. */
    val run: SqlRun,
    /** Original unfiltered data. */
    val result: DatabaseQueryResult,
)

/** A single dedicated PostgreSQL transaction in this project. */
@Immutable
public data class SqlTransaction(
    /** Never reused across reconnects. */
    val token: String,
    /** Owning document. */
    val uri: String,
    /** Original profile identifier. */
    val profileId: String,
)

/** Snapshot of the last successful metadata refresh. */
@Immutable
public data class SchemaLoad(
    /** Time of last successful refresh. */
    val time: String,
    /** Whether at least one metadata cap was reached. */
    val limited: Boolean,
    /** Whether a later refresh failed. */
    val stale: Boolean = false,
)

internal fun List<DatabaseSchema>.loadStatus(): SchemaLoad =
    SchemaLoad(
        LocalTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
        size >= 100 || sumOf { it.tables.size } >= 2_000 ||
            any { it.tables.size >= 500 || it.tables.any { table -> table.columns.size >= 500 } },
    )

internal fun DatabaseConnectionProfile.inSchema(schema: String?): DatabaseConnectionProfile =
    when {
        schema == null -> this
        dialect == DatabaseDialect.POSTGRESQL -> copy(defaultSchema = schema)
        else -> copy(database = schema)
    }

internal fun DatabaseConnectionProfile.scopeLabel(): String =
    if (dialect == DatabaseDialect.POSTGRESQL) {
        "${targetSummary()} · ${defaultSchema.ifBlank { "server search path" }}"
    } else {
        targetSummary()
    }

private val destructive =
    Regex("""\b(DELETE|UPDATE|DROP|TRUNCATE|ALTER|INSERT|MERGE|GRANT|REVOKE|COPY)\b""", RegexOption.IGNORE_CASE)

internal fun SqlChoice.needsReview(
    profile: DatabaseConnectionProfile,
    explain: Boolean,
): Boolean =
    if (!profile.dialect.isSql) {
        !profile.readOnly
    } else {
        SqlParameters.parse(sql, profile.dialect).names.isNotEmpty() ||
            (!explain && destructive.containsMatchIn(SqlStatementExtractor.executableText(sql, profile.dialect)))
    }

internal fun DatabaseQueryResult.canPin(): Boolean {
    var bytes = 0L
    for (row in rows) {
        for (value in row) {
            bytes += 32L + (value?.length ?: 0) * 2L
            if (bytes > 16L * 1024 * 1024) return false
        }
    }
    return true
}

internal fun DatabaseState.finishRun(outcome: String): DatabaseState {
    val finished = run?.copy(outcome = outcome) ?: return this
    return copy(run = finished, history = history.map { if (it.id == finished.id) finished else it })
}

internal sealed interface SqlIntent : DatabaseIntent {
    data class BindPanel(
        val id: String,
    ) : SqlIntent

    data class Request(
        val review: SqlReview,
        val ambiguous: Boolean,
    ) : SqlIntent

    class Confirm(
        val review: SqlReview,
        val choice: SqlChoice,
        val values: Map<String, String>,
    ) : SqlIntent

    data object CancelReview : SqlIntent

    data object Pin : SqlIntent

    data object Unpin : SqlIntent

    data class ShowPinned(
        val show: Boolean,
    ) : SqlIntent

    data class Begin(
        val uri: String,
        val profileId: String,
    ) : SqlIntent

    data class Finish(
        val token: String,
        val commit: Boolean,
    ) : SqlIntent

    data class CloseOwner(
        val token: String,
    ) : SqlIntent

    data class EditCell(
        val runId: Long,
        val row: Int,
        val column: Int,
        val value: String,
    ) : SqlIntent

    data class ShowSource(
        val choice: SqlChoice,
    ) : SqlIntent
}

internal data class GoToSql(
    val choice: SqlChoice,
) : DatabaseEffect

internal fun SqlRun.updateSql(
    result: DatabaseQueryResult,
    column: Int,
): String {
    val target = requireNotNull(table)
    val name = DatabaseDialect.POSTGRESQL.quoteIdentifier(result.columns[column].label)
    return "UPDATE ONLY $target SET $name = :value WHERE ctid = :row_id::tid AND xmin = :version::xid"
}
