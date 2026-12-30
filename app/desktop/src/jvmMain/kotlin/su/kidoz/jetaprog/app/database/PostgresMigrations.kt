package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SqlCommand
import java.io.File
import java.sql.SQLException
import java.util.UUID

private const val HISTORY_MARK = "JetaProg migrations v1"

private val objects =
    """
    SELECT c.relname::text, c.relkind::text, a.attname::text, t.typname::text,
        CASE WHEN EXISTS (
            SELECT 1 FROM pg_catalog.pg_index i WHERE i.indrelid = c.oid AND i.indisunique
            AND i.indisvalid AND i.indimmediate AND i.indpred IS NULL AND i.indnkeyatts = 1
            AND i.indkey[0] = a.attnum
        ) THEN 'yes' ELSE 'no' END,
        CASE WHEN c.relkind = 'i' THEN pg_catalog.pg_get_indexdef(c.oid)
            ELSE pg_catalog.pg_get_expr(d.adbin, d.adrelid) END,
        a.attnotnull::text, a.atttypmod::text, a.attidentity::text, a.attgenerated::text, a.attnum::text
    FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
    LEFT JOIN pg_catalog.pg_attribute a ON c.oid = a.attrelid AND a.attnum > 0 AND NOT a.attisdropped
    LEFT JOIN pg_catalog.pg_type t ON t.oid = a.atttypid
    LEFT JOIN pg_catalog.pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum
    WHERE n.nspname = :schema AND c.relname <> '$MIGRATION_HISTORY' AND c.relkind IN ('r','p','i','m','v','f')
    UNION ALL
    SELECT c.relname::text, 'constraint', '', '', '', k.conname::text,
           pg_catalog.pg_get_constraintdef(k.oid), '', '', '', ''
    FROM pg_catalog.pg_constraint k JOIN pg_catalog.pg_class c ON c.oid = k.conrelid
    JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = :schema AND c.relname <> '$MIGRATION_HISTORY'
    ORDER BY 1, 2, 3, 6
    """.trimIndent()

private val incoming =
    """
    WITH links AS (
        SELECT r.ev_class AS src, d.refobjid AS dest, d.refobjsubid AS field, 'View' AS kind, '' AS constraint_name
        FROM pg_catalog.pg_rewrite r JOIN pg_catalog.pg_depend d ON d.objid = r.oid
        WHERE d.classid = 'pg_catalog.pg_rewrite'::regclass AND d.refclassid = 'pg_catalog.pg_class'::regclass
          AND r.ev_class <> d.refobjid AND r.rulename = '_RETURN'
        UNION ALL
        SELECT k.conrelid, k.confrelid, pg_catalog.unnest(k.confkey), 'Foreign key on', k.conname::text
        FROM pg_catalog.pg_constraint k WHERE k.contype = 'f'
    )
    SELECT DISTINCT t.relname, a.attname, s.nspname, c.relname, l.kind, l.constraint_name
    FROM links l JOIN pg_catalog.pg_class t ON t.oid = l.dest
    JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
    JOIN pg_catalog.pg_class c ON c.oid = l.src
    JOIN pg_catalog.pg_namespace s ON s.oid = c.relnamespace
    LEFT JOIN pg_catalog.pg_attribute a ON a.attrelid = t.oid AND a.attnum = l.field
    WHERE n.nspname = :schema
    ORDER BY 1, 2, 3, 4, 5, 6
    """.trimIndent()

/** Binds project discovery and catalog reads to one reviewed target. All writes share one owned transaction. */
internal class PostgresMigrations(
    private val driver: JvmDatabaseExecutionService,
    private val credential: DatabaseCredential,
    private val root: File,
    private val profile: DatabaseConnectionProfile,
    private val schema: String,
) {
    private val namespace = migrationId(schema)
    private val log = "$namespace.${migrationId(MIGRATION_HISTORY)}"
    private val scope = mapOf("schema" to schema)

    init {
        require(profile.dialect == DatabaseDialect.POSTGRESQL && schema.isNotBlank())
        require(!schema.startsWith("pg_") && schema != "information_schema")
        require(profile.includedSchemas.isEmpty() || schema in profile.includedSchemas)
    }

    private suspend fun query(
        sql: String,
        token: String?,
        values: Map<String, String> = emptyMap(),
    ): List<List<String>> {
        val result = driver.executeCommand(profile, credential, SqlCommand(sql, values, token), 10000)
        check(!result.truncated && result.warnings.isEmpty()) { "Incomplete migration metadata or driver warning." }
        return result.rows.map { row -> row.map { it.orEmpty() } }
    }

    private suspend fun catalog(token: String?) = MigrationCatalog(query(objects, token, scope))

    suspend fun inspect(token: String? = null): MigrationBoard {
        val scripts = projectMigrations(root)
        val marker =
            query(
                """
                SELECT CASE WHEN c.oid IS NULL THEN 'absent' ELSE pg_catalog.obj_description(c.oid, 'pg_class') END
                FROM pg_catalog.pg_namespace n LEFT JOIN pg_catalog.pg_class c
                ON c.relnamespace = n.oid AND c.relname = '$MIGRATION_HISTORY'
                WHERE n.nspname = :schema
                """.trimIndent(),
                token,
                scope,
            ).singleOrNull()?.single()
        check(
            marker == "absent" || marker == HISTORY_MARK,
        ) { "Missing schema or incompatible migration history table." }
        val initialized = marker == HISTORY_MARK
        val events =
            if (initialized) {
                query(
                    "SELECT version, script_name, checksum, status, recorded::text, detail, prior " +
                        "FROM $log ORDER BY seq",
                    token,
                ).map { MigrationEvent(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }
            } else {
                emptyList()
            }
        val expected =
            if (events.any { it.status != "Failed" }) {
                query(
                    """
                    SELECT key, value FROM pg_catalog.jsonb_each_text(
                        (SELECT snapshot FROM $log WHERE status <> 'Failed' ORDER BY seq DESC LIMIT 1)
                    )
                    """.trimIndent(),
                    token,
                ).associate { it[0] to it[1] }
            } else {
                null
            }
        val dependencies =
            query(incoming, token, scope).map {
                MigrationDependency(it[0], it[1], it[2], it[3], it[4], it[5])
            }
        return MigrationBoard(
            profile,
            schema,
            MigrationInventory(scripts, catalog(token), events, expected, initialized, dependencies),
        )
    }

    suspend fun afterCommit(outcome: String): MigrationBoard =
        try {
            inspect()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw IllegalStateException("$outcome. Status refresh failed. Check history before retrying.", error)
        }

    suspend fun execute(
        request: MigrationIntent.Execute,
        progress: (String) -> Unit,
    ): String {
        val board = request.board
        val entry = request.entry
        require(!profile.readOnly && profile == board.profile && schema == board.schema && request.confirmed())
        val token = UUID.randomUUID().toString()
        progress("Checking files and live schema…")
        driver.begin(profile, credential, token)
        try {
            query("SET LOCAL lock_timeout = '3s'", token)
            query("SET LOCAL statement_timeout = '30s'", token)
            val locked =
                query(
                    "SELECT pg_catalog.pg_try_advisory_xact_lock(128508, pg_catalog.hashtext(:schema))::text",
                    token,
                    scope,
                )
            check(locked.single().single() == "true") { "Another migration is running. Refresh and retry." }
            val names =
                entry.steps
                    .flatMap { listOf(it.table, it.change.parent) }
                    .filter { it.isNotBlank() }
                    .toSet()
            for (name in names.sorted()) {
                if (name in board.inventory.catalog.signatures) {
                    query("LOCK TABLE ONLY $namespace.${migrationId(name)} IN ACCESS EXCLUSIVE MODE NOWAIT", token)
                }
            }
            val checked = inspect(token)
            check(
                checked.inventory == board.inventory,
            ) { "Files, history or schema changed. Refresh and review again." }
            if (!checked.inventory.initialized) createHistory(token)
            val outcome = applySteps(token, entry, checked, progress)
            progress("Committing migration history…")
            currentCoroutineContext().ensureActive()
            try {
                driver.finish(token, true)
            } catch (failure: SQLException) {
                throw IllegalStateException("Commit outcome unknown. Refresh history before retrying.", failure)
            }
            return outcome
        } finally {
            driver.abort()
        }
    }

    private suspend fun createHistory(token: String) {
        query(
            """
            CREATE TABLE $log (
                seq bigint GENERATED ALWAYS AS IDENTITY, version text NOT NULL, script_name text NOT NULL,
                checksum text NOT NULL, status text NOT NULL, recorded timestamptz NOT NULL DEFAULT clock_timestamp(),
                detail text NOT NULL, prior text NOT NULL, snapshot jsonb NOT NULL
            )
            """.trimIndent(),
            token,
        )
        query("COMMENT ON TABLE $log IS '$HISTORY_MARK'", token)
    }

    private suspend fun applySteps(
        token: String,
        entry: MigrationEntry,
        checked: MigrationBoard,
        progress: (String) -> Unit,
    ): String {
        val script = entry.script
        val before = checked.inventory.catalog
        var position = 0
        var status = if (entry.undo) "Reverted" else "Applied"
        var detail = "${entry.steps.size} statements"
        try {
            driver.withSavepoint(token) {
                val path = query("SHOW search_path", token).single().single()
                query("SET LOCAL search_path TO pg_catalog", token)
                for (statement in entry.statements) {
                    currentCoroutineContext().ensureActive()
                    position++
                    progress("${entry.action} V${script.version} · $position of ${entry.steps.size}")
                    query(statement, token)
                }
                query("SELECT pg_catalog.set_config('search_path', :path, true)", token, mapOf("path" to path))
            }
        } catch (failure: SQLException) {
            currentCoroutineContext().ensureActive()
            status = "Failed"
            detail = "${entry.action} · step $position · SQLSTATE ${failure.sqlState} · rolled back"
        }
        val after = catalog(token)
        if (status == "Reverted") {
            val applied = checked.history.last { it.version == script.version && it.status == "Applied" }
            check(
                applied.before == after.digest,
            ) { "Rollback would not restore the original structure. No changes saved." }
        }
        val values =
            mapOf(
                "version" to script.version,
                "name" to script.name,
                "checksum" to script.checksum,
                "status" to status,
                "detail" to detail,
                "prior" to before.digest,
                "snapshot" to Json.encodeToString(after.signatures),
            )
        query(
            """
            INSERT INTO $log (version, script_name, checksum, status, detail, prior, snapshot)
            VALUES (:version, :name, :checksum, :status, :detail, :prior, :snapshot::jsonb)
            """.trimIndent(),
            token,
            values,
        )
        return "$status · V${script.version} · $detail"
    }
}
