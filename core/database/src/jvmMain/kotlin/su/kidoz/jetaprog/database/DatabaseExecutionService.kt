package su.kidoz.jetaprog.database

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.common.Disposable
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference

/** Cancellable JDBC operations used by connection tests, schema import, and SQL execution. */
public interface DatabaseExecutionService : Disposable {
    /** Opens and validates a connection, returning server and driver information. */
    public suspend fun testConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseConnectionInfo

    /** Loads schemas (PostgreSQL) or catalog databases (StarRocks), tables, views, and columns. */
    public suspend fun introspect(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        includeSystemSchemas: Boolean = false,
    ): List<DatabaseSchema>

    /** Executes one SQL statement and materializes at most [rowLimit] result rows. */
    public suspend fun execute(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        sql: String,
        rowLimit: Int = DEFAULT_ROW_LIMIT,
    ): DatabaseQueryResult

    /** Cancels the current connection test, schema import, or SQL execution. */
    public fun cancel()

    public companion object {
        /** Default maximum number of rows materialized for the result grid. */
        public const val DEFAULT_ROW_LIMIT: Int = 500
    }
}

/** Standard JDBC implementation with a single cancellable operation lane. */
public class JvmDatabaseExecutionService internal constructor(
    private val connectionFactory: JdbcConnectionFactory,
) : DatabaseExecutionService {
    /** Creates a service backed by JDBC [DriverManager]. */
    public constructor() : this(DriverManagerJdbcConnectionFactory)

    private val operationMutex = Mutex()
    private val activeConnection = AtomicReference<Connection?>()
    private val activeStatement = AtomicReference<Statement?>()

    override suspend fun testConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseConnectionInfo =
        withConnection(profile, credential) { connection ->
            val metadata = connection.metaData
            DatabaseConnectionInfo(
                productName = metadata.databaseProductName,
                productVersion = metadata.databaseProductVersion,
                driverName = metadata.driverName,
            )
        }

    override suspend fun introspect(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> =
        withConnection(profile, credential) { connection ->
            when (profile.dialect) {
                DatabaseDialect.POSTGRESQL -> {
                    introspectPostgres(connection.metaData, profile, includeSystemSchemas)
                }

                DatabaseDialect.STARROCKS -> {
                    introspectStarRocks(connection, profile, includeSystemSchemas)
                }
            }
        }

    override suspend fun execute(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        sql: String,
        rowLimit: Int,
    ): DatabaseQueryResult {
        require(sql.isNotBlank()) { "SQL statement cannot be blank" }
        require(rowLimit > 0) { "Row limit must be positive" }
        return withConnection(profile, credential) { connection ->
            val startedAt = System.nanoTime()
            connection.createStatement().use { statement ->
                activeStatement.set(statement)
                try {
                    statement.maxRows = rowLimit + 1
                    val hasResultSet = statement.execute(sql)
                    if (hasResultSet) {
                        statement.resultSet.use { resultSet ->
                            materializeResult(statement, resultSet, rowLimit, startedAt)
                        }
                    } else {
                        val updated =
                            runCatching { statement.largeUpdateCount }
                                .getOrElse { statement.updateCount.toLong() }
                        DatabaseQueryResult(
                            columns = emptyList(),
                            rows = emptyList(),
                            affectedRows = updated.takeIf { it >= 0L },
                            elapsedMillis = elapsedMillis(startedAt),
                            truncated = false,
                            warnings = statement.collectWarnings(),
                        )
                    }
                } finally {
                    activeStatement.compareAndSet(statement, null)
                }
            }
        }
    }

    override fun cancel() {
        activeStatement.getAndSet(null)?.closeAfterCancel()
        activeConnection.getAndSet(null)?.closeQuietly()
    }

    override fun dispose() {
        cancel()
    }

    private suspend fun <T> withConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        block: suspend (Connection) -> T,
    ): T {
        val validationErrors = profile.validationErrors()
        require(validationErrors.isEmpty()) { validationErrors.joinToString(". ") }
        return operationMutex.withLock {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val connection = runInterruptible { connectionFactory.open(profile, credential) }
                activeConnection.set(connection)
                try {
                    if (profile.readOnly) {
                        runCatching { connection.isReadOnly = true }.onFailure { /* Ignore read-only hint failures. */ }
                    }
                    block(connection)
                } catch (error: SQLException) {
                    if (!currentCoroutineContext().isActive) {
                        throw CancellationException("Database operation cancelled", error)
                    }
                    throw error
                } finally {
                    activeStatement.set(null)
                    activeConnection.compareAndSet(connection, null)
                    connection.closeQuietly()
                }
            }
        }
    }

    private suspend fun introspectPostgres(
        metadata: DatabaseMetaData,
        profile: DatabaseConnectionProfile,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        val schemas = readPostgresSchemas(metadata, profile, includeSystemSchemas)
        var remainingTableCount = MAX_TOTAL_TABLES
        return schemas.map { schema ->
            currentCoroutineContext().ensureActive()
            val tables =
                readTablesWithBatchedColumns(
                    metadata = metadata,
                    jdbcCatalog = schema.catalog,
                    jdbcSchemaPattern = schema.name,
                    tableTypes = POSTGRES_TABLE_TYPES,
                    remainingTableCount = remainingTableCount,
                )
            remainingTableCount -= tables.size
            schema.copy(tables = tables)
        }
    }

    private suspend fun introspectStarRocks(
        connection: Connection,
        profile: DatabaseConnectionProfile,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        val metadata = connection.metaData
        val databases = readStarRocksDatabases(connection, metadata, profile, includeSystemSchemas)
        var remainingTableCount = MAX_TOTAL_TABLES
        return databases.map { databaseSchema ->
            currentCoroutineContext().ensureActive()
            // MySQL/StarRocks Connector/J maps the database name to the JDBC catalog argument.
            val tables =
                readTablesWithBatchedColumns(
                    metadata = metadata,
                    jdbcCatalog = databaseSchema.name,
                    jdbcSchemaPattern = null,
                    tableTypes = STARROCKS_TABLE_TYPES,
                    remainingTableCount = remainingTableCount,
                )
            remainingTableCount -= tables.size
            databaseSchema.copy(tables = tables)
        }
    }

    private fun readPostgresSchemas(
        metadata: DatabaseMetaData,
        profile: DatabaseConnectionProfile,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        val schemas = mutableListOf<DatabaseSchema>()
        metadata.schemas.use { resultSet ->
            while (resultSet.next() && schemas.size < MAX_SCHEMAS) {
                val name = resultSet.getString("TABLE_SCHEM") ?: profile.database
                val isSystem = isPostgresSystemSchema(name)
                if (!includeSystemSchemas && isSystem) continue
                schemas +=
                    DatabaseSchema(
                        catalog = resultSet.getString("TABLE_CATALOG"),
                        name = name,
                        tables = emptyList(),
                        isSystem = isSystem,
                    )
            }
        }
        if (schemas.isEmpty()) {
            val fallbackName = profile.defaultSchema.ifBlank { "public" }
            schemas +=
                DatabaseSchema(
                    catalog = profile.database,
                    name = fallbackName,
                    tables = emptyList(),
                    isSystem = isPostgresSystemSchema(fallbackName),
                )
        }
        return schemas
            .distinctBy { it.catalog to it.name }
            .sortedWith(
                compareBy<DatabaseSchema> { it.isSystem }
                    .thenBy { it.name != profile.defaultSchema.ifBlank { "public" } }
                    .thenBy { it.name.lowercase() },
            )
    }

    private fun readStarRocksDatabases(
        connection: Connection,
        metadata: DatabaseMetaData,
        profile: DatabaseConnectionProfile,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        val catalogName = profile.catalog.ifBlank { DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG }
        val names =
            if (profile.database.isNotBlank()) {
                listOf(profile.database)
            } else {
                queryStarRocksDatabases(connection, catalogName)
                    .ifEmpty { readJdbcCatalogNames(metadata) }
            }
        return names
            .distinct()
            .map { dbName ->
                DatabaseSchema(
                    catalog = catalogName,
                    name = dbName,
                    tables = emptyList(),
                    isSystem = isStarRocksSystemDatabase(dbName),
                )
            }.filter { includeSystemSchemas || !it.isSystem || it.name == profile.database }
            .take(MAX_SCHEMAS)
            .sortedWith(compareBy<DatabaseSchema> { it.isSystem }.thenBy { it.name.lowercase() })
    }

    private fun queryStarRocksDatabases(
        connection: Connection,
        catalogName: String,
    ): List<String> =
        runCatching {
            val quotedCatalog = DatabaseDialect.STARROCKS.quoteIdentifier(catalogName)
            connection.createStatement().use { statement ->
                activeStatement.set(statement)
                try {
                    statement.executeQuery("SHOW DATABASES FROM $quotedCatalog").use { resultSet ->
                        buildList {
                            while (resultSet.next() && size < MAX_SCHEMAS) {
                                resultSet.getString(1)?.takeIf { it.isNotBlank() }?.let(::add)
                            }
                        }
                    }
                } finally {
                    activeStatement.compareAndSet(statement, null)
                }
            }
        }.getOrElse { emptyList() }

    private fun readJdbcCatalogNames(metadata: DatabaseMetaData): List<String> =
        runCatching {
            metadata.catalogs.use { resultSet ->
                buildList {
                    while (resultSet.next() && size < MAX_SCHEMAS) {
                        resultSet.getString("TABLE_CAT")?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
        }.getOrElse { emptyList() }

    private suspend fun readTablesWithBatchedColumns(
        metadata: DatabaseMetaData,
        jdbcCatalog: String?,
        jdbcSchemaPattern: String?,
        tableTypes: Array<String>,
        remainingTableCount: Int,
    ): List<DatabaseTable> {
        if (remainingTableCount <= 0) return emptyList()
        val tableLimit = minOf(MAX_TABLES_PER_SCHEMA, remainingTableCount)
        val rawTables = mutableListOf<Pair<String, String>>()
        metadata.getTables(jdbcCatalog, jdbcSchemaPattern, "%", tableTypes).use { resultSet ->
            while (resultSet.next() && rawTables.size < tableLimit) {
                currentCoroutineContext().ensureActive()
                val tableName = resultSet.getString("TABLE_NAME") ?: continue
                val tableType = resultSet.getString("TABLE_TYPE") ?: "TABLE"
                rawTables += tableName to tableType
            }
        }
        if (rawTables.isEmpty()) return emptyList()
        val columnsByTable = readColumnsBatched(metadata, jdbcCatalog, jdbcSchemaPattern)
        return rawTables
            .map { (tableName, tableType) ->
                val cols =
                    columnsByTable[tableName]
                        ?: readColumnsForTable(metadata, jdbcCatalog, jdbcSchemaPattern, tableName)
                DatabaseTable(
                    name = tableName,
                    type = tableType,
                    columns = cols.sortedBy { it.ordinal },
                )
            }.sortedWith(compareBy<DatabaseTable> { it.type }.thenBy { it.name.lowercase() })
    }

    private suspend fun readColumnsBatched(
        metadata: DatabaseMetaData,
        jdbcCatalog: String?,
        jdbcSchemaPattern: String?,
    ): Map<String, List<DatabaseColumn>> =
        runCatching {
            val grouped = LinkedHashMap<String, MutableList<DatabaseColumn>>()
            metadata.getColumns(jdbcCatalog, jdbcSchemaPattern, "%", "%").use { resultSet ->
                while (resultSet.next()) {
                    currentCoroutineContext().ensureActive()
                    val tableName = resultSet.getString("TABLE_NAME") ?: continue
                    val list = grouped.getOrPut(tableName) { mutableListOf() }
                    if (list.size >= MAX_COLUMNS_PER_TABLE) continue
                    list +=
                        DatabaseColumn(
                            name = resultSet.getString("COLUMN_NAME") ?: continue,
                            typeName = resultSet.getString("TYPE_NAME") ?: "unknown",
                            nullable = resultSet.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                            ordinal = resultSet.getInt("ORDINAL_POSITION"),
                        )
                }
            }
            grouped
        }.getOrElse { emptyMap() }

    private fun readColumnsForTable(
        metadata: DatabaseMetaData,
        jdbcCatalog: String?,
        jdbcSchemaPattern: String?,
        tableName: String,
    ): List<DatabaseColumn> =
        runCatching {
            val columns = mutableListOf<DatabaseColumn>()
            metadata.getColumns(jdbcCatalog, jdbcSchemaPattern, tableName, "%").use { resultSet ->
                while (resultSet.next() && columns.size < MAX_COLUMNS_PER_TABLE) {
                    columns +=
                        DatabaseColumn(
                            name = resultSet.getString("COLUMN_NAME") ?: continue,
                            typeName = resultSet.getString("TYPE_NAME") ?: "unknown",
                            nullable = resultSet.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls,
                            ordinal = resultSet.getInt("ORDINAL_POSITION"),
                        )
                }
            }
            columns
        }.getOrElse { emptyList() }

    private suspend fun materializeResult(
        statement: Statement,
        resultSet: ResultSet,
        rowLimit: Int,
        startedAt: Long,
    ): DatabaseQueryResult {
        val metadata = resultSet.metaData
        val columns =
            (1..metadata.columnCount).map { index ->
                DatabaseResultColumn(
                    label = metadata.getColumnLabel(index),
                    typeName = metadata.getColumnTypeName(index),
                )
            }
        val rows = mutableListOf<List<String?>>()
        var truncated = false
        while (resultSet.next()) {
            currentCoroutineContext().ensureActive()
            if (rows.size == rowLimit) {
                truncated = true
                break
            }
            rows += (1..metadata.columnCount).map { index -> resultSet.getObject(index).renderCellValue() }
        }
        return DatabaseQueryResult(
            columns = columns,
            rows = rows,
            affectedRows = null,
            elapsedMillis = elapsedMillis(startedAt),
            truncated = truncated,
            warnings = statement.collectWarnings(),
        )
    }

    private companion object {
        val POSTGRES_TABLE_TYPES =
            arrayOf("TABLE", "PARTITIONED TABLE", "VIEW", "MATERIALIZED VIEW", "FOREIGN TABLE")
        val STARROCKS_TABLE_TYPES = arrayOf("TABLE", "VIEW", "MATERIALIZED VIEW")
        const val MAX_SCHEMAS = 100
        const val MAX_TABLES_PER_SCHEMA = 500
        const val MAX_TOTAL_TABLES = 2_000
        const val MAX_COLUMNS_PER_TABLE = 500
        const val MAX_CELL_LENGTH = 10_000

        fun isPostgresSystemSchema(name: String): Boolean {
            val normalized = name.lowercase()
            return normalized == "pg_catalog" ||
                normalized == "information_schema" ||
                normalized == "pg_toast" ||
                normalized.startsWith("pg_temp_") ||
                normalized.startsWith("pg_toast_temp_")
        }

        fun isStarRocksSystemDatabase(name: String): Boolean {
            val normalized = name.lowercase()
            return normalized == "information_schema" ||
                normalized == "_statistics_" ||
                normalized == "sys"
        }

        fun elapsedMillis(startedAt: Long): Long = (System.nanoTime() - startedAt) / 1_000_000L

        fun Any?.renderCellValue(): String? =
            when (this) {
                null -> null
                is ByteArray -> joinToString(prefix = "0x", separator = "") { byte -> "%02x".format(byte) }
                else -> toString()
            }?.let { value ->
                if (value.length <= MAX_CELL_LENGTH) value else value.take(MAX_CELL_LENGTH) + "…"
            }

        fun Statement.collectWarnings(): List<String> =
            buildList {
                var warning = warnings
                while (warning != null) {
                    add(warning.message ?: warning.sqlState ?: "Database warning")
                    warning = warning.nextWarning
                }
            }

        fun Statement.closeAfterCancel() {
            runCatching { cancel() }.onFailure { /* Best effort cancellation. */ }
            runCatching { close() }.onFailure { /* Best effort cleanup. */ }
        }

        fun Connection.closeQuietly() {
            runCatching { close() }.onFailure { /* Best effort cleanup. */ }
        }
    }
}

internal fun interface JdbcConnectionFactory {
    fun open(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): Connection
}

private object DriverManagerJdbcConnectionFactory : JdbcConnectionFactory {
    override fun open(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): Connection {
        val properties =
            Properties().apply {
                setProperty("user", profile.username)
                setProperty("password", credential.value)
                when (profile.dialect) {
                    DatabaseDialect.POSTGRESQL -> {
                        setProperty("connectTimeout", profile.connectTimeoutSeconds.toString())
                        setProperty("sslmode", profile.sslMode.postgresValue)
                        if (profile.defaultSchema.isNotBlank()) {
                            setProperty("currentSchema", profile.defaultSchema)
                        }
                        if (profile.readOnly) {
                            setProperty("readOnly", "true")
                        }
                    }

                    DatabaseDialect.STARROCKS -> {
                        setProperty("connectTimeout", (profile.connectTimeoutSeconds * MILLIS_PER_SECOND).toString())
                        setProperty("sslMode", profile.sslMode.starRocksValue)
                    }
                }
            }
        return DriverManager.getConnection(profile.jdbcUrl(), properties)
    }

    private const val MILLIS_PER_SECOND = 1_000
}
