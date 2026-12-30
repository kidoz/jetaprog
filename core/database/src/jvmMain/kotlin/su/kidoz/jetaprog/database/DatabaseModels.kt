package su.kidoz.jetaprog.database

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/** Database engines supported by the IDE database tools. */
@Serializable
public enum class DatabaseDialect(
    /** Human-readable engine name. */
    public val displayName: String,
    /** Short badge label used in compact tool-window lists. */
    public val shortBadge: String,
    /** Default server port. */
    public val defaultPort: Int,
    /** Recommended TLS policy when creating a new connection profile. */
    public val defaultSslMode: DatabaseSslMode,
) {
    /** PostgreSQL database server. */
    POSTGRESQL(
        displayName = "PostgreSQL",
        shortBadge = "PG",
        defaultPort = 5432,
        defaultSslMode = DatabaseSslMode.PREFER,
    ),

    /** StarRocks analytics database server. */
    STARROCKS(
        displayName = "StarRocks",
        shortBadge = "SR",
        defaultPort = 9030,
        defaultSslMode = DatabaseSslMode.DISABLE,
    ),

    /** MySQL server over the MariaDB JDBC driver. */
    MYSQL("MySQL", "MY", 3306, DatabaseSslMode.VERIFY_FULL),

    /** MariaDB server. */
    MARIADB("MariaDB", "MA", 3306, DatabaseSslMode.VERIFY_FULL),

    /** Microsoft SQL Server using the default TCP endpoint. */
    SQLSERVER("SQL Server", "MS", 1433, DatabaseSslMode.VERIFY_FULL),

    /** Oracle JDBC Thin using a service name. */
    ORACLE("Oracle", "OR", 1521, DatabaseSslMode.VERIFY_FULL),

    /** ClickHouse over HTTPS. */
    CLICKHOUSE("ClickHouse", "CH", 8443, DatabaseSslMode.VERIFY_FULL),

    /** Local SQLite database file. */
    SQLITE("SQLite", "SQ", 0, DatabaseSslMode.DISABLE),

    /** MongoDB document database. */
    MONGODB("MongoDB", "MG", 27017, DatabaseSslMode.DISABLE),

    /** Redis key-value server. */
    REDIS("Redis", "RD", 6379, DatabaseSslMode.DISABLE),
    ;

    /** Whether the engine accepts SQL and supports JDBC console features. */
    public val isSql: Boolean get() = this != MONGODB && this != REDIS

    /** Whether a connection exposes named schemas within the selected database or service. */
    public val hasSchemas: Boolean get() = this == POSTGRESQL || this == SQLSERVER || this == ORACLE

    /** Whether the engine has a single-statement, non-executing explain command. */
    public val supportsExplain: Boolean get() = isSql && this != SQLSERVER && this != ORACLE

    /** Whether MCP can offer reviewed custom SELECT statements on this dialect. */
    public val supportsReviewedSql: Boolean get() = supportsExplain && this != CLICKHOUSE

    /** Applies a validated row window to a generated SELECT. SQL Server offsets need ORDER BY. */
    public fun window(
        sql: String,
        limit: Int,
        offset: Int = 0,
    ): String {
        require(isSql && limit > 0 && offset >= 0 && sql.startsWith("SELECT "))
        return when {
            this == SQLSERVER && offset == 0 -> "SELECT TOP ($limit) " + sql.removePrefix("SELECT ")
            this == SQLSERVER || this == ORACLE -> "$sql OFFSET $offset ROWS FETCH NEXT $limit ROWS ONLY"
            offset > 0 -> "$sql LIMIT $limit OFFSET $offset"
            else -> "$sql LIMIT $limit"
        }
    }

    /** MySQL-family statement quoting rules. */
    public val mysqlSyntax: Boolean get() = this == STARROCKS || this == MYSQL || this == MARIADB

    /** Initial database name or Redis logical database index. */
    public val defaultDatabase: String
        get() =
            when (this) {
                POSTGRESQL -> "postgres"
                SQLSERVER -> ""
                ORACLE -> "FREEPDB1"
                CLICKHOUSE -> "default"
                STARROCKS, MYSQL, MARIADB, SQLITE -> ""
                MONGODB -> "test"
                REDIS -> "0"
            }

    /** TLS modes supported by the selected driver. */
    public val sslModes: List<DatabaseSslMode>
        get() =
            when (this) {
                SQLITE -> listOf(DatabaseSslMode.DISABLE)
                ORACLE, CLICKHOUSE -> listOf(DatabaseSslMode.DISABLE, DatabaseSslMode.VERIFY_FULL)
                SQLSERVER -> listOf(DatabaseSslMode.REQUIRE, DatabaseSslMode.VERIFY_FULL)
                MYSQL, MARIADB -> listOf(DatabaseSslMode.DISABLE, DatabaseSslMode.REQUIRE, DatabaseSslMode.VERIFY_FULL)
                REDIS, MONGODB -> listOf(DatabaseSslMode.DISABLE, DatabaseSslMode.VERIFY_FULL)
                else -> DatabaseSslMode.entries
            }

    /** Quotes a single SQL identifier using this dialect's quoting rules. */
    public fun quoteIdentifier(identifier: String): String =
        when (this) {
            SQLSERVER -> "[" + identifier.replace("]", "]]") + "]"
            CLICKHOUSE -> "\"" + identifier.replace("\\", "\\\\").replace("\"", "\"\"") + "\""
            POSTGRESQL, SQLITE, ORACLE -> "\"${identifier.replace("\"", "\"\"")}\""
            MONGODB, REDIS -> JsonPrimitive(identifier).toString()
            STARROCKS, MYSQL, MARIADB -> "`${identifier.replace("`", "``")}`"
        }

    /** Formats a qualified table reference for SQL queries. */
    public fun qualifyTableName(
        schema: DatabaseSchema,
        table: DatabaseTable,
    ): String =
        when (this) {
            MONGODB, REDIS -> {
                table.name
            }

            POSTGRESQL, MYSQL, MARIADB, SQLITE, SQLSERVER, ORACLE, CLICKHOUSE -> {
                "${quoteIdentifier(schema.name)}.${quoteIdentifier(table.name)}"
            }

            STARROCKS -> {
                val catalogPart = schema.catalog?.takeIf { it.isNotBlank() }
                if (catalogPart != null) {
                    "${quoteIdentifier(catalogPart)}.${quoteIdentifier(schema.name)}.${quoteIdentifier(table.name)}"
                } else {
                    "${quoteIdentifier(schema.name)}.${quoteIdentifier(table.name)}"
                }
            }
        }

    /** Builds a bounded preview query for [table] in [schema]. */
    public fun previewQuery(
        schema: DatabaseSchema,
        table: DatabaseTable,
        limit: Int = DEFAULT_PREVIEW_LIMIT,
    ): String =
        when (this) {
            MONGODB -> """{"find": ${quoteIdentifier(table.name)}, "limit": $limit}"""
            REDIS -> "PREVIEW ${quoteIdentifier(table.name)} $limit"
            else -> window("SELECT * FROM ${qualifyTableName(schema, table)}", limit) + ";"
        }

    /** Builds a dialect-appropriate EXPLAIN query for [sql]. */
    public fun explainQuery(sql: String): String {
        val trimmed = sql.trim().trimEnd(';')
        return when (this) {
            MONGODB, REDIS, SQLSERVER, ORACLE -> error("Single-statement explain is unavailable")
            CLICKHOUSE -> "EXPLAIN indexes = 1\n$trimmed"
            POSTGRESQL -> "EXPLAIN (ANALYZE FALSE)\n$trimmed;"
            SQLITE -> "EXPLAIN QUERY PLAN\n$trimmed;"
            STARROCKS, MYSQL, MARIADB -> "EXPLAIN\n$trimmed;"
        }
    }

    /** Builds a dialect-appropriate statement to inspect [table]'s DDL, or null if unsupported directly. */
    public fun showDdlQuery(
        schema: DatabaseSchema,
        table: DatabaseTable,
    ): String =
        when (this) {
            MONGODB, REDIS -> {
                error("DDL requires SQL")
            }

            POSTGRESQL -> {
                val escapedSchema = schema.name.replace("'", "''")
                val escapedTable = table.name.replace("'", "''")
                if (table.type.contains("VIEW", ignoreCase = true)) {
                    "SELECT definition FROM pg_views WHERE schemaname = '$escapedSchema' " +
                        "AND viewname = '$escapedTable';"
                } else {
                    "SELECT column_name, data_type, is_nullable, column_default " +
                        "FROM information_schema.columns " +
                        "WHERE table_schema = '$escapedSchema' AND table_name = '$escapedTable' " +
                        "ORDER BY ordinal_position;"
                }
            }

            ORACLE, SQLSERVER, CLICKHOUSE -> {
                val owner = schema.name.replace("'", "''")
                val name = table.name.replace("'", "''")
                when (this) {
                    ORACLE -> {
                        "SELECT column_name,data_type,nullable FROM all_tab_columns " +
                            "WHERE owner='$owner' AND table_name='$name' ORDER BY column_id"
                    }

                    CLICKHOUSE -> {
                        "DESCRIBE TABLE ${qualifyTableName(schema, table)}"
                    }

                    else -> {
                        "SELECT column_name,data_type,is_nullable FROM information_schema.columns " +
                            "WHERE table_schema='$owner' AND table_name='$name' ORDER BY ordinal_position"
                    }
                }
            }

            SQLITE -> {
                val name = table.name.replace("'", "''")
                "SELECT sql FROM main.sqlite_schema WHERE tbl_name='$name' ORDER BY type, name;"
            }

            STARROCKS, MYSQL, MARIADB -> {
                if (table.type.contains("MATERIALIZED", ignoreCase = true)) {
                    "SHOW CREATE MATERIALIZED VIEW ${qualifyTableName(schema, table)};"
                } else if (table.type.contains("VIEW", ignoreCase = true)) {
                    "SHOW CREATE VIEW ${qualifyTableName(schema, table)};"
                } else {
                    "SHOW CREATE TABLE ${qualifyTableName(schema, table)};"
                }
            }
        }
}

private const val DEFAULT_PREVIEW_LIMIT = 100

/** TLS policy for a database connection. */
@Serializable
public enum class DatabaseSslMode(
    /** Human-readable label shown in the connection dialog. */
    public val displayName: String,
    /** Value passed to PostgreSQL JDBC `sslmode`. */
    public val postgresValue: String,
    /** Value passed to StarRocks / MySQL Connector/J `sslMode`. */
    public val starRocksValue: String,
) {
    /** Do not negotiate TLS. */
    DISABLE("Disable", "disable", "DISABLED"),

    /** Use TLS when the server supports it, otherwise fall back to plaintext. */
    PREFER("Prefer", "prefer", "PREFERRED"),

    /** Require a TLS-protected connection. */
    REQUIRE("Require", "require", "REQUIRED"),

    /** Require TLS and verify the server certificate against a trusted CA. */
    VERIFY_CA("Verify CA", "verify-ca", "VERIFY_CA"),

    /** Require TLS and verify both the CA chain and server hostname. */
    VERIFY_FULL("Verify Full", "verify-full", "VERIFY_IDENTITY"),
}

/** Editable form field on [DatabaseConnectionProfile] for inline validation feedback. */
public enum class DatabaseProfileField {
    /** Connection display name. */
    NAME,

    /** Server host or IP address. */
    HOST,

    /** Server port number. */
    PORT,

    /** StarRocks catalog name. */
    CATALOG,

    /** Initial database name. */
    DATABASE,

    /** Optional PostgreSQL default schema (`search_path`). */
    DEFAULT_SCHEMA,

    /** Database used to authenticate MongoDB users. */
    AUTH_SOURCE,

    /** Login username. */
    USERNAME,

    /** Connection timeout in seconds. */
    CONNECT_TIMEOUT,
}

/**
 * Persistable connection settings. Passwords are deliberately absent and must be supplied separately.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
public data class DatabaseConnectionProfile(
    /** Stable profile identifier. */
    val id: String,
    /** Name shown in the Database tool window. */
    val name: String,
    /** Database engine. */
    val dialect: DatabaseDialect,
    /** Server hostname or IP address. */
    val host: String,
    /** Server port. */
    val port: Int,
    /** StarRocks catalog; ignored by PostgreSQL. */
    val catalog: String = DEFAULT_STARROCKS_CATALOG,
    /** Initial database name (required for PostgreSQL, optional for StarRocks catalog-level connections). */
    val database: String,
    /** Login username. */
    val username: String,
    /** TLS policy. */
    val sslMode: DatabaseSslMode = DatabaseSslMode.DISABLE,
    /** Connection timeout in seconds. */
    val connectTimeoutSeconds: Int = 10,
    /** Request read-only JDBC mode or disallow native write commands. */
    val readOnly: Boolean = !dialect.supportsReviewedSql,
    /** Optional PostgreSQL initial schema (`currentSchema`); ignored by StarRocks. */
    val defaultSchema: String = "",
    /** Exact schema or database names to introspect. Empty loads all eligible names. */
    val includedSchemas: Set<String> = emptySet(),
    /** MongoDB authentication database, independent of the database being browsed. */
    val authSource: String = "admin",
    /** User-designated production target. Console runs require explicit review. */
    val production: Boolean = false,
    /** Optional label for a non-production connection. Production review always takes precedence. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val environment: DatabaseEnvironment = DatabaseEnvironment.UNSPECIFIED,
    /** Optional folder in the connection manager. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val group: String = "",
    /** Show this connection in the manager's favorites. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val favorite: Boolean = false,
) {
    /** Returns field-keyed validation errors, or an empty map when the profile is usable. */
    public fun fieldValidationErrors(): Map<DatabaseProfileField, String> =
        buildMap {
            if (name.isBlank()) put(DatabaseProfileField.NAME, "Connection name is required")
            if (dialect == DatabaseDialect.SQLITE) {
                val path = java.io.File(database)
                if (!path.isAbsolute || database.startsWith("//") || database.startsWith("\\") ||
                    database.any { it == '?' || it == '#' || it.isISOControl() }
                ) {
                    put(DatabaseProfileField.DATABASE, "Use an absolute local SQLite file path")
                }
                if (connectTimeoutSeconds !in MIN_TIMEOUT_SECONDS..MAX_TIMEOUT_SECONDS) {
                    put(DatabaseProfileField.CONNECT_TIMEOUT, "Invalid timeout")
                }
                return@buildMap
            }
            if (host.isBlank()) {
                put(DatabaseProfileField.HOST, "Host is required")
            } else if ('@' in host) {
                put(DatabaseProfileField.HOST, "Enter only the hostname or IP address. Put the login in Username.")
            } else if (host.any { it.isWhitespace() || it == '/' || it == '?' || it == '#' }) {
                put(DatabaseProfileField.HOST, "Host contains unsupported URL characters")
            }
            if (dialect in setOf(DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE)) {
                if (!host.matches(Regex("""[A-Za-z0-9._-]+|\[[0-9A-Fa-f:]+]"""))) {
                    put(DatabaseProfileField.HOST, "Enter a hostname or IP address without connection options")
                }
                if (!database.matches(Regex("[A-Za-z0-9_.-]+")) || database in setOf(".", "..")) {
                    put(DatabaseProfileField.DATABASE, "Enter a database or service name without connection options")
                }
                if (sslMode !in dialect.sslModes) put(DatabaseProfileField.HOST, "Choose a supported TLS mode")
            }
            if (port !in MIN_PORT..MAX_PORT) {
                put(DatabaseProfileField.PORT, "Port must be between $MIN_PORT and $MAX_PORT")
            }
            if (dialect != DatabaseDialect.STARROCKS && database.isBlank()) {
                put(DatabaseProfileField.DATABASE, "Database is required")
            } else if (database.hasUnsupportedPathCharacters()) {
                put(DatabaseProfileField.DATABASE, "Database contains unsupported URL characters")
            }
            if (dialect == DatabaseDialect.STARROCKS) {
                if (catalog.isBlank()) {
                    put(DatabaseProfileField.CATALOG, "Catalog is required")
                } else if (catalog.hasUnsupportedPathCharacters()) {
                    put(DatabaseProfileField.CATALOG, "Catalog contains unsupported URL characters")
                }
            } else if (catalog.hasUnsupportedPathCharacters()) {
                put(DatabaseProfileField.CATALOG, "Catalog contains unsupported URL characters")
            }
            if (dialect == DatabaseDialect.POSTGRESQL && defaultSchema.hasUnsupportedPathCharacters()) {
                put(DatabaseProfileField.DEFAULT_SCHEMA, "Default schema contains unsupported URL characters")
            }
            if (dialect == DatabaseDialect.REDIS && (database.toIntOrNull() ?: -1) < 0) {
                put(DatabaseProfileField.DATABASE, "Enter a nonnegative database index")
            }
            if (dialect == DatabaseDialect.MONGODB &&
                (authSource.isBlank() || authSource.hasUnsupportedPathCharacters())
            ) {
                put(DatabaseProfileField.AUTH_SOURCE, "Enter a valid authentication database")
            }
            if (dialect.isSql && username.isBlank()) put(DatabaseProfileField.USERNAME, "Username is required")
            if (connectTimeoutSeconds !in MIN_TIMEOUT_SECONDS..MAX_TIMEOUT_SECONDS) {
                put(
                    DatabaseProfileField.CONNECT_TIMEOUT,
                    "Connection timeout must be between $MIN_TIMEOUT_SECONDS and $MAX_TIMEOUT_SECONDS seconds",
                )
            }
        }

    /** Returns validation messages, or an empty list when the profile is usable. */
    public fun validationErrors(): List<String> = fieldValidationErrors().values.toList()

    /** Builds the JDBC URL for this profile without credentials. */
    public fun jdbcUrl(): String =
        when (dialect) {
            DatabaseDialect.MONGODB, DatabaseDialect.REDIS -> {
                error("This engine does not use JDBC")
            }

            DatabaseDialect.SQLSERVER -> {
                "jdbc:sqlserver://$host:$port"
            }

            DatabaseDialect.ORACLE -> {
                val protocol = if (sslMode == DatabaseSslMode.VERIFY_FULL) "tcps" else "tcp"
                "jdbc:oracle:thin:@$protocol://$host:$port/$database"
            }

            DatabaseDialect.CLICKHOUSE -> {
                val protocol = if (sslMode == DatabaseSslMode.VERIFY_FULL) "https" else "http"
                "jdbc:ch:$protocol://$host:$port/$database"
            }

            DatabaseDialect.SQLITE -> {
                val mode = if (readOnly) "ro" else "rw"
                "jdbc:sqlite:${java.io.File(database).toURI().toASCIIString()}?mode=$mode"
            }

            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> {
                "jdbc:mariadb://$host:$port/$database"
            }

            DatabaseDialect.POSTGRESQL -> {
                "jdbc:postgresql://$host:$port/$database"
            }

            DatabaseDialect.STARROCKS -> {
                // A lone path segment names a database, even when it matches a catalog.
                val target = if (database.isBlank()) "" else "$catalog.$database"
                "jdbc:starrocks://$host:$port/$target"
            }
        }

    /** Compact target summary displayed beneath the connection name. */
    public fun targetSummary(): String =
        when (dialect) {
            DatabaseDialect.SQLITE -> {
                database
            }

            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB,
            DatabaseDialect.SQLSERVER, DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE,
            DatabaseDialect.POSTGRESQL, DatabaseDialect.MONGODB, DatabaseDialect.REDIS,
            -> {
                "$host:$port/$database"
            }

            DatabaseDialect.STARROCKS -> {
                val scope = if (database.isNotBlank()) "$catalog.$database" else catalog
                "$host:$port/$scope"
            }
        }

    /** Creates a new profile populated with defaults for [dialect]. */
    public companion object {
        /** Default StarRocks internal catalog name. */
        public const val DEFAULT_STARROCKS_CATALOG: String = "default_catalog"

        /** Creates a profile suitable for editing in the connection dialog. */
        public fun create(dialect: DatabaseDialect = DatabaseDialect.POSTGRESQL): DatabaseConnectionProfile =
            DatabaseConnectionProfile(
                id = UUID.randomUUID().toString(),
                name = dialect.displayName,
                dialect = dialect,
                host = "localhost",
                port = dialect.defaultPort,
                database = dialect.defaultDatabase,
                readOnly = !dialect.supportsReviewedSql || dialect == DatabaseDialect.SQLITE,
                username = "",
                sslMode = dialect.defaultSslMode,
            )

        private const val MIN_PORT = 1
        private const val MAX_PORT = 65_535
        private const val MIN_TIMEOUT_SECONDS = 1
        private const val MAX_TIMEOUT_SECONDS = 300
    }
}

/** Display groups for non-production connections. */
@Serializable
public enum class DatabaseEnvironment(
    /** Full name in the connection manager. */
    public val title: String,
    /** Compact environment label for editors and results. */
    public val badge: String,
) {
    /** No environment assigned. */
    UNSPECIFIED("Unassigned", ""),

    /** Local development server. */
    LOCAL("Local", "LOCAL"),

    /** Shared development environment. */
    DEVELOPMENT("Development", "DEV"),

    /** Automated or manual test environment. */
    TESTING("Testing", "TEST"),

    /** Pre-production environment. */
    STAGING("Staging", "STAGE"),
}

/** A password value whose string representation never exposes the secret. */
public class DatabaseCredential private constructor(
    internal val value: String,
) {
    /** Whether a connection would send a nonempty password. */
    public val hasPassword: Boolean get() = value.isNotEmpty()

    override fun toString(): String = "DatabaseCredential(***)"

    /** Creates a transient credential from [password]. */
    public companion object {
        /** Wraps [password] in a redacting value object. */
        public fun fromPassword(password: String): DatabaseCredential = DatabaseCredential(password)

        /** Credential for servers that accept an empty password. */
        public val Empty: DatabaseCredential = DatabaseCredential("")
    }
}

/** Basic server information returned after a successful connection test. */
public data class DatabaseConnectionInfo(
    /** Database product reported by JDBC. */
    val productName: String,
    /** Database product version reported by JDBC. */
    val productVersion: String,
    /** JDBC driver name. */
    val driverName: String,
)

/** A database column discovered through JDBC metadata. */
public data class DatabaseColumn(
    /** Column name. */
    val name: String,
    /** Vendor-specific database type name. */
    val typeName: String,
    /** Whether the column accepts null values. */
    val nullable: Boolean,
    /** One-based ordinal position within the table. */
    val ordinal: Int,
)

/** A table, view, MongoDB collection or Redis key. */
public data class DatabaseTable(
    /** Table name. */
    val name: String,
    /** JDBC table type, such as TABLE, VIEW, MATERIALIZED VIEW, or PARTITIONED TABLE. */
    val type: String,
    /** Columns ordered by their ordinal position. */
    val columns: List<DatabaseColumn>,
)

/** A schema (PostgreSQL) or database within a catalog (StarRocks) and its tables. */
public data class DatabaseSchema(
    /** Catalog containing the schema/database, when reported by the driver or profile. */
    val catalog: String?,
    /** Schema name (PostgreSQL) or database name (StarRocks). */
    val name: String,
    /** Tables and views in the schema. */
    val tables: List<DatabaseTable>,
    /** Whether this schema is a built-in engine system schema (`pg_catalog`, `information_schema`, etc.). */
    val isSystem: Boolean = false,
)

/** A result-set column displayed in the query results grid. */
public data class DatabaseResultColumn(
    /** Column label reported by JDBC. */
    val label: String,
    /** Vendor-specific database type name. */
    val typeName: String,
)

/** Result of a database command. */
public data class DatabaseQueryResult(
    /** Result-set columns, empty for update statements. */
    val columns: List<DatabaseResultColumn>,
    /** String-rendered row values aligned with [columns]. */
    val rows: List<List<String?>>,
    /** Affected row count for update statements, otherwise null. */
    val affectedRows: Long?,
    /** Elapsed execution time in milliseconds. */
    val elapsedMillis: Long,
    /** Whether more rows existed beyond the configured limit. */
    val truncated: Boolean,
    /** Non-fatal JDBC warnings. */
    val warnings: List<String>,
)

private fun String.hasUnsupportedPathCharacters(): Boolean =
    any { it.isWhitespace() || it == '/' || it == '?' || it == '#' || it == '\\' }
