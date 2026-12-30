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
        get() {
            val origin = source ?: return ""
            val start = "${origin.name} · L${origin.line}"
            val lines = sql.count { it == '\n' }
            return if (lines == 0) start else "$start–${origin.line + lines}"
        }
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
    /** Bound used by a generated preview, independent of the global query limit. */
    val previewLimit: Int? = null,
    /** Whether the command was a reviewed grid update. */
    val gridUpdate: Boolean = false,
    /** Manual session identifier, if any. */
    val transaction: String? = null,
    /** Confirmed outcome of the owning transaction, if available. */
    val sessionOutcome: String? = null,
    /** Duration reported by the driver for a completed run. */
    val elapsedMillis: Long? = null,
    /** Table label for named snapshot tabs. */
    val objectName: String? = null,
    /** Origin for filtering loaded tables without guessing from arbitrary SQL. */
    val origin: PreviewOrigin? = null,
    /** Whether the source query used the filter builder. */
    val sourceFiltered: Boolean = false,
    /** Server page position for a read-only table preview, also retained by pins. */
    val serverPage: ServerPage? = null,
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
    /** Human-readable owner at Begin. */
    val owner: String = uri.substringAfterLast('/'),
    /** Successful grid submissions only. Other SQL may also have effects. */
    val gridUpdates: Int = 0,
    /** Number of successful commands excluding grid submissions. */
    val statements: Int = 0,
    /** Most recent editable preview, with no row values or row versions. */
    val preview: DatabaseIntent.PreviewTable? = null,
    /** Recent successful statements for review, excluding parameter values and row contents. */
    val activity: List<String> = emptyList(),
    /** Local changes awaiting explicit review. */
    val changes: GridChanges? = null,
    /** Reversible local actions in the current editable preview. */
    val undo: List<GridChanges> = emptyList(),
    /** Local actions eligible for redo until the next edit. */
    val redo: List<GridChanges> = emptyList(),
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
        schema == null ||
            dialect in
            setOf(
                DatabaseDialect.SQLITE,
                DatabaseDialect.ORACLE,
                DatabaseDialect.SQLSERVER,
                DatabaseDialect.CLICKHOUSE,
            ) -> this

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
    Regex(
        """\b(DELETE|UPDATE|DROP|TRUNCATE|ALTER|INSERT|MERGE|CREATE|GRANT|REVOKE|COPY|ANALYZE|VACUUM)\b""",
        RegexOption.IGNORE_CASE,
    )

internal fun SqlChoice.needsReview(
    profile: DatabaseConnectionProfile,
    explain: Boolean,
): Boolean =
    if (profile.production && !explain) {
        true
    } else if (!profile.dialect.isSql) {
        !profile.readOnly
    } else {
        SqlParameters.parse(sql, profile.dialect).names.isNotEmpty() ||
            (!explain && destructive.containsMatchIn(SqlStatementExtractor.executableText(sql, profile.dialect)))
    }

internal fun DatabaseState.snapshots(): List<PinnedResult> = (otherPins + listOfNotNull(pinned)).sortedBy { it.run.id }

internal fun DatabaseState.retainSnapshot(): DatabaseState {
    val latest = run ?: return this
    val data = result ?: return this
    val previous = snapshots()
    if (previous.size >= 4 || previous.any { it.run.id == latest.id }) return this
    if (!(previous.map { it.result } + data).withinBudget()) return this
    return copy(pinned = PinnedResult(latest, data), otherPins = previous, showPinned = true)
}

private fun List<DatabaseQueryResult>.withinBudget(): Boolean {
    var bytes = 0L
    for (row in asSequence().flatMap { it.rows.asSequence() }) {
        for (value in row) {
            bytes += 32L + (value?.length ?: 0) * 2L
            if (bytes > 16L * 1024 * 1024) return false
        }
    }
    return true
}

internal fun DatabaseState.finishRun(
    outcome: String,
    millis: Long? = null,
): DatabaseState {
    val finished = run?.copy(outcome = outcome, elapsedMillis = millis) ?: return this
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

    data class Browse(
        val choices: List<TableStructure>,
    ) : SqlIntent

    data class FetchPage(
        val runId: Long,
        val index: Int,
    ) : SqlIntent

    class FilterTable(
        val target: TableStructure,
        val filter: SourceFilter,
        val limit: Int,
    ) : SqlIntent

    class SetLayout(
        val profileId: String,
        val layout: DatabaseLayout,
    ) : SqlIntent

    class ReadAdmin(
        val request: AdminRequest,
    ) : SqlIntent

    data object ClearAdmin : SqlIntent

    data class ClearMeasurements(
        val profileId: String,
    ) : SqlIntent

    class ReadFolder(
        val listing: ObjectListing?,
    ) : SqlIntent

    class Definition(
        val target: TableStructure,
    ) : SqlIntent

    class LoadObject(
        val target: TableStructure,
    ) : SqlIntent

    data class Describe(
        val target: TableStructure,
        val diagram: Boolean = false,
    ) : SqlIntent

    class Dependencies(
        val target: TableStructure,
    ) : SqlIntent

    class SyncRows(
        val source: Long,
        val destination: Long,
        val key: String,
        val selection: Set<Int>,
    ) : SqlIntent

    data object CancelReview : SqlIntent

    data object Pin : SqlIntent

    data object Unpin : SqlIntent

    data class SelectPin(
        val id: Long,
    ) : SqlIntent

    data class ShowPinned(
        val show: Boolean,
    ) : SqlIntent

    data class Begin(
        val uri: String,
        val profileId: String,
        val owner: String = uri.substringAfterLast('/'),
    ) : SqlIntent

    data class Finish(
        val token: String,
        val commit: Boolean,
    ) : SqlIntent

    data class ResolveStop(
        val runId: Long,
        val stop: Boolean,
    ) : SqlIntent

    data object ReopenPreview : SqlIntent

    data class CloseOwner(
        val token: String,
    ) : SqlIntent

    data class Stage(
        val draft: GridChanges,
    ) : SqlIntent

    data class MoveEdit(
        val runId: Long,
        val forward: Boolean,
    ) : SqlIntent

    data class DiscardEdits(
        val reviewed: GridChanges,
    ) : SqlIntent

    data class ForgetFailedBatch(
        val batch: FailedGridBatch,
    ) : SqlIntent

    data class Apply(
        val reviewed: GridChanges,
    ) : SqlIntent

    data class ShowSource(
        val choice: SqlChoice,
    ) : SqlIntent
}

internal data class GoToSql(
    val choice: SqlChoice,
) : DatabaseEffect

private const val ACTIVITY_LIMIT = 8
private const val ACTIVITY_PREVIEW_LENGTH = 100

internal fun SqlTransaction.record(
    run: SqlRun,
    tablePreview: DatabaseIntent.PreviewTable?,
): SqlTransaction {
    val sql =
        run.choice.sql
            .trimStart()
            .take(ACTIVITY_PREVIEW_LENGTH)
    val statement = sql.replace('\n', ' ')
    val kind =
        when {
            run.gridUpdate -> "Grid update"
            run.context.explain -> "Explain"
            tablePreview != null -> "Preview"
            else -> "SQL"
        }
    val line = "#${run.id} · $kind · $statement"
    return copy(
        gridUpdates = gridUpdates + if (run.gridUpdate) 1 else 0,
        statements = statements + if (run.gridUpdate) 0 else 1,
        preview = tablePreview ?: preview,
        activity = (activity + line).takeLast(ACTIVITY_LIMIT),
    )
}

internal fun SqlTransaction.summary(): String {
    val updates = if (gridUpdates == 1) "1 grid change" else "$gridUpdates grid changes"
    val others = if (statements == 1) "1 other statement" else "$statements other statements"
    val local = changes?.let { " · ${it.size} local edits" }.orEmpty()
    return "$owner · $updates · $others$local"
}
