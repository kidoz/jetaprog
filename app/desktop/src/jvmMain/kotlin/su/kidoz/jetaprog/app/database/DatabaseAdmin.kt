package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.SqlCommand
import java.time.LocalTime
import java.time.temporal.ChronoUnit

internal enum class AdminPage(
    val title: String,
) {
    PROFILE("Query profile"),
    MONITOR("Monitor"),
    SESSIONS("Sessions"),
    ROUTINES("Routines"),
    TRIGGERS("Triggers"),
    MAINTENANCE("Maintenance"),
}

internal val DatabaseDialect.adminPages: List<AdminPage>
    get() =
        when (this) {
            DatabaseDialect.POSTGRESQL, DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> AdminPage.entries
            DatabaseDialect.SQLITE -> listOf(AdminPage.PROFILE, AdminPage.TRIGGERS, AdminPage.MAINTENANCE)
            else -> listOf(AdminPage.PROFILE)
        }

internal const val ADMIN_LIMIT = 200

/** A bounded metadata response kept apart from SQL results, pins and console history. */
@Immutable
public class AdminSnapshot internal constructor(
    internal val request: AdminRequest,
    internal val result: DatabaseQueryResult? = null,
    internal val time: String = LocalTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
)

internal class AdminRequest(
    val profile: DatabaseConnectionProfile,
    val page: AdminPage,
    val schema: String?,
) {
    fun command(): SqlCommand {
        val dialect = profile.dialect
        require(page in dialect.adminPages && page != AdminPage.PROFILE && page != AdminPage.MONITOR)
        val pg = dialect == DatabaseDialect.POSTGRESQL
        if (page == AdminPage.SESSIONS) {
            val text =
                if (pg) {
                    """
                SELECT pid, usename, state, wait_event_type,
                       floor(extract(epoch FROM clock_timestamp()-state_change))::bigint
                FROM pg_catalog.pg_stat_activity
                WHERE datname=current_database() AND pid<>pg_backend_pid() AND backend_type='client backend'
                ORDER BY state_change, pid LIMIT 201
                """
                } else {
                    """
                SELECT ID, USER, COMMAND, STATE, TIME
                FROM information_schema.PROCESSLIST
                WHERE DB=DATABASE() AND ID<>CONNECTION_ID()
                ORDER BY TIME DESC, ID LIMIT 201
                """
                }
            return SqlCommand(text.trimIndent())
        }
        val owner = requireNotNull(schema)
        if (page == AdminPage.MAINTENANCE) return maintenanceCommand(dialect, owner)
        if (dialect == DatabaseDialect.SQLITE) {
            require(owner == "main")
            return SqlCommand(
                """
                SELECT 'TRIGGER', name, tbl_name, 'SQLite', sql
                FROM main.sqlite_schema WHERE type='trigger'
                ORDER BY name LIMIT 201
                """.trimIndent(),
            )
        }
        val text =
            when {
                page == AdminPage.ROUTINES && pg -> {
                    """
                SELECT CASE p.prokind WHEN 'p' THEN 'PROCEDURE' ELSE 'FUNCTION' END,
                       p.proname, pg_catalog.pg_get_function_identity_arguments(p.oid),
                       l.lanname, pg_catalog.pg_get_functiondef(p.oid)
                FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON p.pronamespace=n.oid
                JOIN pg_catalog.pg_language l ON p.prolang=l.oid
                WHERE n.nspname=:owner AND p.prokind IN ('f','p')
                ORDER BY p.proname,p.oid LIMIT 201
                """
                }

                page == AdminPage.ROUTINES -> {
                    """
                SELECT ROUTINE_TYPE, ROUTINE_NAME, DATA_TYPE, SQL_DATA_ACCESS, ROUTINE_DEFINITION
                FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=:owner
                ORDER BY ROUTINE_NAME, ROUTINE_TYPE LIMIT 201
                """
                }

                pg -> {
                    """
                SELECT 'TRIGGER', t.tgname, c.relname,
                       CASE t.tgenabled WHEN 'D' THEN 'Disabled' WHEN 'O' THEN 'Enabled'
                            WHEN 'R' THEN 'Replica' ELSE 'Always' END, pg_catalog.pg_get_triggerdef(t.oid)
                FROM pg_catalog.pg_trigger t JOIN pg_catalog.pg_class c ON c.oid=t.tgrelid
                JOIN pg_catalog.pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname=:owner AND NOT t.tgisinternal
                ORDER BY c.relname,t.tgname LIMIT 201
                """
                }

                else -> {
                    """
                SELECT 'TRIGGER', TRIGGER_NAME, EVENT_OBJECT_TABLE,
                       CONCAT(ACTION_TIMING,' ',EVENT_MANIPULATION), ACTION_STATEMENT
                FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=:owner
                ORDER BY EVENT_OBJECT_TABLE,TRIGGER_NAME LIMIT 201
                """
                }
            }
        return SqlCommand(text.trimIndent(), mapOf("owner" to owner))
    }
}

/** Produces a draft only. Body text is never interpolated into a generated command. */
internal fun AdminRequest.draft(
    row: List<String?>,
    newName: String,
): String? {
    val dialect = profile.dialect
    if (profile.readOnly || page !in dialect.adminPages || schema == null || row.size != 5) return null
    val kind = row[0] ?: return null
    val original = row[1] ?: return null
    val owner = dialect.quoteIdentifier(schema)
    val name = dialect.quoteIdentifier(original)
    if (page == AdminPage.MAINTENANCE && kind == "TABLE") {
        val verb = if (dialect.mysqlSyntax) "ANALYZE TABLE" else "ANALYZE"
        return "$verb $owner.$name;"
    }
    if (page == AdminPage.TRIGGERS && kind == "TRIGGER") {
        if (dialect != DatabaseDialect.POSTGRESQL) return "DROP TRIGGER $owner.$name;"
        val table = dialect.quoteIdentifier(row[2] ?: return null)
        val verb =
            when (row[3]) {
                "Disabled" -> "ENABLE"
                "Enabled" -> "DISABLE"
                else -> return null
            }
        return "ALTER TABLE $owner.$table $verb TRIGGER $name;"
    }
    if (page != AdminPage.ROUTINES || kind !in listOf("FUNCTION", "PROCEDURE")) return null
    if (dialect != DatabaseDialect.POSTGRESQL) return "DROP $kind $owner.$name;"
    if (newName.isBlank() || newName == original || newName.toByteArray().size > 63 ||
        newName.any { it.isISOControl() }
    ) {
        return null
    }
    val arguments = row[2] ?: return null
    if (arguments.any { it.isISOControl() || it == ';' } || "--" in arguments || "/*" in arguments) return null
    return "ALTER $kind $owner.$name($arguments) RENAME TO ${dialect.quoteIdentifier(newName)};"
}

private fun maintenanceCommand(
    dialect: DatabaseDialect,
    schema: String,
): SqlCommand {
    if (dialect == DatabaseDialect.SQLITE) {
        require(schema == "main")
        return SqlCommand(
            """
            SELECT 'TABLE',t.name,t.ncol,
                   (SELECT count(*) FROM pragma_index_list(t.name, 'main')),s.sql
            FROM pragma_table_list t JOIN main.sqlite_schema s ON s.name=t.name AND s.type='table'
            WHERE t.schema='main' AND t.type='table' AND t.name NOT GLOB 'sqlite_*'
            ORDER BY t.name LIMIT 201
            """.trimIndent(),
        )
    }
    val text =
        if (dialect == DatabaseDialect.POSTGRESQL) {
            """
        SELECT 'TABLE',s.relname,s.n_live_tup,s.n_dead_tup,
               concat('Last analyze  ',coalesce(greatest(s.last_analyze,s.last_autoanalyze)::text,'Unknown'),
                      '   ·   Last vacuum  ',coalesce(greatest(s.last_vacuum,s.last_autovacuum)::text,'Unknown'))
        FROM pg_catalog.pg_stat_user_tables s
        WHERE s.schemaname=:owner ORDER BY s.n_dead_tup DESC,s.relname LIMIT 201
        """
        } else {
            """
        SELECT 'TABLE',TABLE_NAME,ENGINE,TABLE_ROWS,
               CONCAT('Data bytes  ',COALESCE(DATA_LENGTH,0),'   ·   Index bytes  ',COALESCE(INDEX_LENGTH,0))
        FROM information_schema.TABLES
        WHERE TABLE_SCHEMA=:owner AND TABLE_TYPE='BASE TABLE' ORDER BY DATA_LENGTH DESC,TABLE_NAME LIMIT 201
        """
        }
    return SqlCommand(text.trimIndent(), mapOf("owner" to schema))
}
