package su.kidoz.jetaprog.database

/** Named JDBC placeholders in encounter order, with repeated names retained. */
public data class SqlParameters(
    /** SQL suitable for a JDBC prepared statement. */
    val jdbcSql: String,
    /** Bind order for the placeholders in [jdbcSql]. */
    val names: List<String>,
) {
    public companion object {
        private val parameter = Regex("(?<!:):([A-Za-z_][A-Za-z_0-9]*)|\\?")

        /** Finds :name outside comments, casts, quoted values and identifiers. */
        public fun parse(
            sql: String,
            dialect: DatabaseDialect,
        ): SqlParameters {
            if (!dialect.isSql) return SqlParameters(sql, emptyList())
            val mask = SqlStatementExtractor.executableText(sql, dialect)
            val names = mutableListOf<String>()
            var from = 0
            val jdbc =
                buildString {
                    for (match in parameter.findAll(mask)) {
                        append(sql, from, match.range.first)
                        if (match.value == "?") {
                            // PostgreSQL JDBC escapes literal question-mark operators by doubling them.
                            append(if (dialect == DatabaseDialect.POSTGRESQL) "??" else "?")
                        } else {
                            names += match.groupValues[1]
                            append('?')
                        }
                        from = match.range.last + 1
                    }
                    append(sql, from, sql.length)
                }
            return SqlParameters(if (names.isEmpty()) sql else jdbc, names)
        }
    }
}

/** A single SQL command. Bound values are transient and never included in the command's string representation. */
public class SqlCommand(
    /** Original SQL, including named placeholders. */
    public val sql: String,
    /** Values to bind through JDBC. */
    public val values: Map<String, String> = emptyMap(),
    /** Non-null only for statements in the explicitly opened transaction. */
    public val transaction: String? = null,
    /** Require exactly one changed row for optimistic grid edits. */
    public val singleUpdate: Boolean = false,
)

/** Optional support for prepared statements and one explicitly owned manual transaction. */
public interface DatabaseSessionService : DatabaseExecutionService {
    /** Opens a dedicated JDBC transaction on a transactional engine until finish, abort or disposal. */
    public suspend fun begin(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        token: String,
    )

    /** Ends only the session identified by [token] and releases its connection. */
    public suspend fun finish(
        token: String,
        commit: Boolean,
    )

    /** Closes the manual session without committing. */
    public fun abort()

    /** Executes a prepared or session-bound command. */
    public suspend fun executeCommand(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        command: SqlCommand,
        rowLimit: Int,
    ): DatabaseQueryResult
}
