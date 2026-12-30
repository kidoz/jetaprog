package su.kidoz.jetaprog.database

/** Read-only counters and bounded session metadata captured through a single short-lived connection. */
public class DatabaseActivity internal constructor(
    /** PostgreSQL per-database totals, or server-wide status rows for MySQL and MariaDB. */
    public val counters: DatabaseQueryResult,
    /** Visible database sessions without statement text, parameter values or client addresses. */
    public val sessions: DatabaseQueryResult,
)

internal const val SESSION_CAP = 200

internal val postgresCounters =
    """
    SELECT xact_commit + xact_rollback, blks_read, blks_read + blks_hit,
           deadlocks, temp_bytes, xact_rollback, extract(epoch FROM stats_reset)::text
    FROM pg_catalog.pg_stat_database WHERE datname = pg_catalog.current_database()
    """.trimIndent()

internal val mysqlCounters =
    """
    SHOW GLOBAL STATUS WHERE Variable_name IN
        ('Questions','Innodb_buffer_pool_reads','Innodb_buffer_pool_read_requests',
         'Innodb_deadlocks','Created_tmp_disk_tables','Uptime','Uptime_since_flush_status')
    """.trimIndent()

internal val postgresSessions =
    """
    SELECT pid, state, wait_event_type, wait_event,
           floor(extract(epoch FROM statement_timestamp() -
               CASE WHEN state = 'active' THEN query_start ELSE state_change END))::bigint,
           floor(extract(epoch FROM statement_timestamp() - xact_start))::bigint,
           CASE WHEN wait_event_type = 'Lock'
               THEN array_to_string(pg_catalog.pg_blocking_pids(pid), ',') END
    FROM pg_catalog.pg_stat_activity
    WHERE datname = pg_catalog.current_database() AND pid <> pg_catalog.pg_backend_pid()
        AND backend_type = 'client backend'
    ORDER BY (wait_event_type = 'Lock') DESC NULLS LAST,
             (state = 'active' OR state LIKE 'idle in transaction%') DESC NULLS LAST, 5 DESC NULLS LAST, pid
    LIMIT 201
    """.trimIndent()

internal val mysqlSessions =
    """
    SELECT ID, COMMAND, STATE, TIME
    FROM information_schema.PROCESSLIST
    WHERE DB = DATABASE() AND ID <> CONNECTION_ID()
    ORDER BY (STATE = 'Locked' OR STATE LIKE 'Waiting%lock%') DESC, (COMMAND <> 'Sleep') DESC, TIME DESC, ID
    LIMIT 201
    """.trimIndent()
