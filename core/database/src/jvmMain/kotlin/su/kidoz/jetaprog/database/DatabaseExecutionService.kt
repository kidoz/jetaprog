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
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.sql.Types
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference

/** A dedicated metadata client. Never shared with SQL, transfers or a manual transaction. */
public interface DatabaseExplorerSession : AutoCloseable {
    /** Server details observed when the client was opened. */
    public val info: DatabaseConnectionInfo

    /** Refresh metadata using this client. A failure requires a new session. */
    public suspend fun introspect(includeSystemSchemas: Boolean): List<DatabaseSchema>
}

/** Cancellable database operations used by connection tests, schema import, and SQL execution. */
public interface DatabaseExecutionService : Disposable {
    /** Opens and validates a connection, returning server and driver information. */
    public suspend fun testConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseConnectionInfo

    /** Loads the database object tree for the configured engine. */
    public suspend fun introspect(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        includeSystemSchemas: Boolean = false,
    ): List<DatabaseSchema>

    /** Executes one statement or native command and materializes at most [rowLimit] result rows. */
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

/** JDBC and native drivers with a single cancellable operation lane. */
public class JvmDatabaseExecutionService public constructor(
    private val connectionFactory: JdbcConnectionFactory,
) : DatabaseSessionService,
    DatabaseTransferService {
    /** Creates a service backed by the bundled drivers. */
    public constructor() : this(DriverManagerJdbcConnectionFactory())

    /** Isolates bounded background queries from interactive console connections. */
    public constructor(timeoutSeconds: Int) : this(DriverManagerJdbcConnectionFactory(timeoutSeconds)) {
        require(timeoutSeconds in 1..60)
    }

    private class Session(
        val token: String,
        val profile: DatabaseConnectionProfile,
        val connection: Connection,
    )

    private val manual = AtomicReference<Session?>()
    private val operationMutex = Mutex()
    private val activeConnection = AtomicReference<Connection?>()
    private val activeNative = AtomicReference<NativeDatabase?>()
    private val activeStatement = AtomicReference<Statement?>()
    private val activeExplorer = AtomicReference<Explorer?>()

    override suspend fun testConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseConnectionInfo {
        if (!profile.dialect.isSql) return withNative(profile, credential) { it.testConnection() }
        return withConnection(profile, credential) { connection ->
            val metadata = connection.metaData
            DatabaseConnectionInfo(
                productName = metadata.databaseProductName,
                productVersion = metadata.databaseProductVersion,
                driverName = metadata.driverName,
            )
        }
    }

    override suspend fun introspect(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        if (!profile.dialect.isSql) return withNative(profile, credential) { it.introspect(MAX_TABLES_PER_SCHEMA) }
        return withConnection(profile, credential) { readSchemas(it, profile, includeSystemSchemas) }
    }

    /** Open an explicitly owned explorer client. The caller must close it on disconnect or project shutdown. */
    public suspend fun openExplorer(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseExplorerSession {
        require(profile.validationErrors().isEmpty())
        var opened: AutoCloseable? = null
        try {
            return operationMutex.withLock {
                runInterruptible(Dispatchers.IO) {
                    val client: AutoCloseable =
                        if (profile.dialect.isSql) {
                            connectionFactory.open(profile, credential)
                        } else {
                            nativeClient(profile, credential)
                        }
                    opened = client
                    val details =
                        when (client) {
                            is Connection -> {
                                client.applyReadOnly(profile)
                                val metadata = client.metaData
                                DatabaseConnectionInfo(
                                    metadata.databaseProductName,
                                    metadata.databaseProductVersion,
                                    metadata.driverName,
                                )
                            }

                            is NativeDatabase -> {
                                client.testConnection()
                            }

                            else -> {
                                error("Invalid explorer client")
                            }
                        }
                    Explorer(profile, client, details)
                }
            }
        } catch (failure: Throwable) {
            runCatching { opened?.close() }.onFailure { failure.addSuppressed(it) }
            throw failure
        }
    }

    private inner class Explorer(
        private val profile: DatabaseConnectionProfile,
        client: AutoCloseable,
        override val info: DatabaseConnectionInfo,
    ) : DatabaseExplorerSession {
        private val current = AtomicReference<AutoCloseable?>(client)

        override suspend fun introspect(includeSystemSchemas: Boolean): List<DatabaseSchema> =
            operationMutex.withLock {
                withContext(Dispatchers.IO) {
                    activeExplorer.set(this@Explorer)
                    try {
                        currentCoroutineContext().ensureActive()
                        when (val client = current.get()) {
                            is Connection -> readSchemas(client, profile, includeSystemSchemas)
                            is NativeDatabase -> runInterruptible { client.introspect(MAX_TABLES_PER_SCHEMA) }
                            else -> error("Explorer session closed")
                        }
                    } finally {
                        activeStatement.set(null)
                        activeExplorer.compareAndSet(this@Explorer, null)
                    }
                }
            }

        override fun close() {
            current.getAndSet(null)?.close()
        }
    }

    private suspend fun readSchemas(
        connection: Connection,
        profile: DatabaseConnectionProfile,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        return when (profile.dialect) {
            DatabaseDialect.MONGODB, DatabaseDialect.REDIS -> {
                error("Expected JDBC profile")
            }

            DatabaseDialect.ORACLE, DatabaseDialect.SQLSERVER, DatabaseDialect.CLICKHOUSE -> {
                connection.discoverColumns(profile, activeStatement)
            }

            DatabaseDialect.POSTGRESQL -> {
                introspectPostgres(connection.metaData, profile, includeSystemSchemas)
            }

            DatabaseDialect.MYSQL, DatabaseDialect.MARIADB, DatabaseDialect.SQLITE -> {
                val sqlite = profile.dialect == DatabaseDialect.SQLITE
                val schema = if (sqlite) "main" else profile.database
                if (profile.includedSchemas.isNotEmpty() &&
                    schema !in profile.includedSchemas
                ) {
                    return emptyList()
                }
                val tables =
                    readTablesWithBatchedColumns(
                        connection.metaData,
                        if (sqlite) null else profile.database,
                        null,
                        arrayOf("TABLE", "BASE TABLE", "VIEW"),
                        MAX_TABLES_PER_SCHEMA,
                    )
                listOf(DatabaseSchema(null, schema, tables.filterNot { sqlite && it.name.startsWith("sqlite_") }))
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
    ): DatabaseQueryResult = executeCommand(profile, credential, SqlCommand(sql), rowLimit)

    /** Read counters and visible sessions without opening a manual transaction or reading other users' SQL. */
    public suspend fun readActivity(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): DatabaseActivity {
        val postgres = profile.dialect == DatabaseDialect.POSTGRESQL
        require(postgres || profile.dialect == DatabaseDialect.MYSQL || profile.dialect == DatabaseDialect.MARIADB)
        return withConnection(profile.copy(readOnly = true), credential) { connection ->
            suspend fun read(
                sql: String,
                limit: Int,
            ): DatabaseQueryResult {
                currentCoroutineContext().ensureActive()
                val started = System.nanoTime()
                return connection.createStatement().use { statement ->
                    activeStatement.set(statement)
                    try {
                        statement.queryTimeout = 5
                        statement.maxRows = limit + 1
                        statement.executeQuery(sql).use { rows -> materializeResult(statement, rows, limit, started) }
                    } finally {
                        activeStatement.compareAndSet(statement, null)
                    }
                }
            }

            val counters = read(if (postgres) postgresCounters else mysqlCounters, 10)
            val sessions = read(if (postgres) postgresSessions else mysqlSessions, SESSION_CAP)
            DatabaseActivity(counters, sessions)
        }
    }

    override suspend fun begin(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        token: String,
    ) {
        require(
            profile.dialect.isSql && profile.dialect !in setOf(DatabaseDialect.STARROCKS, DatabaseDialect.CLICKHOUSE) &&
                !profile.readOnly,
        )
        require(profile.validationErrors().isEmpty())
        operationMutex.withLock {
            withContext(Dispatchers.IO) {
                check(manual.get() == null) { "A transaction is already open" }
                val connection = connectionFactory.open(profile, credential)
                try {
                    connection.autoCommit = false
                    currentCoroutineContext().ensureActive()
                    val session = Session(token, profile, connection)
                    check(manual.compareAndSet(null, session))
                    if (!currentCoroutineContext().isActive) {
                        manual.compareAndSet(session, null)
                        currentCoroutineContext().ensureActive()
                    }
                } finally {
                    if (manual.get()?.connection !== connection) connection.closeQuietly()
                }
            }
        }
    }

    /** Run part of an owned PostgreSQL transaction behind a savepoint, preserving earlier work on SQL failure. */
    public suspend fun withSavepoint(
        token: String,
        block: suspend () -> Unit,
    ) {
        suspend fun <T> access(action: (Connection) -> T): T =
            operationMutex.withLock {
                withContext(Dispatchers.IO) {
                    val session = checkNotNull(manual.get()) { "Transaction closed" }
                    check(session.token == token && session.profile.dialect == DatabaseDialect.POSTGRESQL)
                    action(session.connection)
                }
            }

        val point = access { it.setSavepoint() }
        try {
            block()
        } catch (failure: SQLException) {
            access { it.rollback(point) }
            throw failure
        }
        access { it.releaseSavepoint(point) }
    }

    override suspend fun finish(
        token: String,
        commit: Boolean,
    ) {
        operationMutex.withLock {
            withContext(Dispatchers.IO) {
                val session = checkNotNull(manual.get()) { "Transaction closed" }
                check(session.token == token && manual.compareAndSet(session, null))
                session.connection.use {
                    if (commit) it.commit() else it.rollback()
                }
            }
        }
    }

    override fun abort() {
        val session = manual.getAndSet(null) ?: return
        try {
            session.connection.rollback()
        } catch (_: SQLException) {
            // Cancellation can already have closed the session.
        } finally {
            session.connection.closeQuietly()
        }
    }

    override suspend fun executeCommand(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        command: SqlCommand,
        rowLimit: Int,
    ): DatabaseQueryResult {
        require(rowLimit > 0) { "Row limit must be positive" }
        if (!profile.dialect.isSql) {
            require(command.transaction == null && command.values.isEmpty() && !command.singleUpdate)
            return withNative(profile, credential) { it.execute(command.sql.trim(), rowLimit) }
        }
        require(SqlStatementExtractor.splitStatements(command.sql, profile.dialect).size == 1) {
            "Choose a single SQL statement"
        }
        require(!command.singleUpdate || command.transaction != null)
        val sql =
            if (profile.dialect in setOf(DatabaseDialect.ORACLE, DatabaseDialect.CLICKHOUSE)) {
                command.sql.trimEnd().removeSuffix(";")
            } else {
                command.sql
            }
        val parameters = SqlParameters.parse(sql, profile.dialect)
        require(parameters.names.toSet() == command.values.keys) { "Review SQL parameters" }
        if (command.transaction != null) {
            val text = SqlStatementExtractor.executableText(command.sql, profile.dialect)
            require(
                !TRANSACTION_CONTROL.containsMatchIn(text),
            ) { "Use the transaction controls to finish this session" }
        }
        return withConnection(profile, credential, command.transaction) { connection ->
            val startedAt = System.nanoTime()
            val prepared = if (parameters.names.isEmpty()) null else connection.prepareStatement(parameters.jdbcSql)
            (prepared ?: connection.createStatement()).use { statement ->
                activeStatement.set(statement)
                try {
                    statement.maxRows = rowLimit + 1
                    val hasResultSet =
                        if (prepared == null) {
                            statement.execute(sql)
                        } else {
                            prepared.bind(parameters, command.values, profile.dialect)
                            prepared.execute()
                        }
                    if (hasResultSet) {
                        statement.resultSet.use { resultSet ->
                            materializeResult(statement, resultSet, rowLimit, startedAt)
                        }
                    } else {
                        val updated =
                            runCatching { statement.largeUpdateCount }
                                .getOrElse { statement.updateCount.toLong() }
                        if (command.singleUpdate) {
                            check(
                                updated == 1L,
                            ) { "Row changed or disappeared. Reload the preview." }
                        }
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

    override suspend fun streamRows(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        command: SqlCommand,
        columns: List<String>,
        consume: (List<String?>) -> Unit,
    ) {
        val dialect = profile.dialect
        require(dialect.canStream && command.transaction == null && command.sql.startsWith("SELECT * FROM "))
        require(SqlStatementExtractor.splitStatements(command.sql, dialect).size == 1)
        val parameters = SqlParameters.parse(command.sql, dialect)
        require(parameters.names.toSet() == command.values.keys)
        withConnection(profile.copy(readOnly = true), credential) { connection ->
            // PostgreSQL uses a server cursor only with autocommit disabled.
            if (dialect == DatabaseDialect.POSTGRESQL) connection.autoCommit = false
            connection.prepareStatement(parameters.jdbcSql).use { statement ->
                activeStatement.set(statement)
                try {
                    if (dialect != DatabaseDialect.SQLITE) statement.fetchSize = TRANSFER_BATCH
                    statement.bind(parameters, command.values, dialect)
                    statement.executeQuery().use { rows ->
                        val meta = rows.metaData
                        check((1..meta.columnCount).map { meta.getColumnLabel(it) } == columns) {
                            "The columns changed. Refresh the table and review the export again."
                        }
                        val context = currentCoroutineContext()
                        while (rows.next()) {
                            context.ensureActive()
                            consume(List(columns.size) { rows.transferCell(it + 1) })
                        }
                    }
                } finally {
                    activeStatement.compareAndSet(statement, null)
                }
            }
        }
    }

    override suspend fun insertRows(
        profile: DatabaseConnectionProfile,
        token: String,
        schema: String,
        table: String,
        columns: List<String>,
        rows: List<List<String?>>,
        progress: (Int) -> Unit,
    ) {
        val dialect = profile.dialect
        require(dialect == DatabaseDialect.POSTGRESQL && !profile.readOnly)
        require(columns.isNotEmpty() && columns.distinct() == columns && rows.isNotEmpty())
        require(rows.all { it.size == columns.size })
        val target = dialect.quoteIdentifier(schema) + "." + dialect.quoteIdentifier(table)
        val fields = columns.joinToString { dialect.quoteIdentifier(it) }
        val slots = columns.joinToString { "?" }
        val sql = "INSERT INTO $target ($fields) VALUES ($slots)"
        withConnection(profile, DatabaseCredential.Empty, token) { connection ->
            connection.prepareStatement(sql).use { statement ->
                activeStatement.set(statement)
                try {
                    for (start in rows.indices step TRANSFER_BATCH) {
                        val end = minOf(rows.size, start + TRANSFER_BATCH)
                        currentCoroutineContext().ensureActive()
                        try {
                            for (i in start until end) {
                                rows[i].forEachIndexed { column, value ->
                                    statement.setObject(column + 1, value, Types.OTHER)
                                }
                                statement.addBatch()
                            }
                            val counts = statement.executeBatch()
                            check(
                                counts.size == end - start && counts.all { it == 1 || it == Statement.SUCCESS_NO_INFO },
                            ) {
                                "Expected one insert per record in rows ${start + 1}–$end."
                            }
                        } catch (error: SQLException) {
                            currentCoroutineContext().ensureActive()
                            val code = error.sqlState ?: "unknown"
                            throw IllegalStateException("Import rows ${start + 1}–$end failed (SQLSTATE $code).", error)
                        }
                        progress(end)
                    }
                } finally {
                    activeStatement.compareAndSet(statement, null)
                }
            }
        }
    }

    /** Capture one MongoDB document for an insert, update or delete by exact ID. */
    public suspend fun previewDocument(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        collection: String,
        operation: String,
        id: String,
        fields: String,
        objectId: Boolean,
    ): NativeChange {
        require(profile.dialect == DatabaseDialect.MONGODB && !profile.readOnly)
        return withNative(profile, credential) {
            (it as MongoDatabaseClient).preview(collection, operation, id, fields, objectId)
        }
    }

    /** Preview a string or hash field change. A missing [expected] means create only. */
    public suspend fun previewRedis(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        key: String,
        field: String?,
        value: String?,
        expected: String?,
    ): NativeChange {
        require(profile.dialect == DatabaseDialect.REDIS && !profile.readOnly)
        return withNative(profile, credential) {
            (it as RedisDatabaseClient).previewChange(key, field, value, expected)
        }
    }

    /** Execute a preview once against the same target. False means the snapshot no longer matches. */
    public suspend fun applyNative(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        change: NativeChange,
    ): Boolean {
        require(profile == change.profile && !profile.readOnly && change.consumed.compareAndSet(false, true))
        return withNative(profile, credential, change.apply)
    }

    private fun nativeClient(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): NativeDatabase {
        require(profile.sslMode in profile.dialect.sslModes) { "Choose Disable or Verify Full for TLS" }
        return when (profile.dialect) {
            DatabaseDialect.MONGODB -> MongoDatabaseClient(profile, credential)
            DatabaseDialect.REDIS -> RedisDatabaseClient(profile, credential)
            else -> error("Expected native profile")
        }
    }

    private suspend fun <T> withNative(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        block: (NativeDatabase) -> T,
    ): T {
        val errors = profile.validationErrors()
        require(errors.isEmpty()) { errors.joinToString(". ") }
        return operationMutex.withLock {
            runInterruptible(Dispatchers.IO) {
                val client = nativeClient(profile, credential)
                activeNative.set(client)
                try {
                    block(client)
                } finally {
                    if (activeNative.compareAndSet(client, null)) client.close()
                }
            }
        }
    }

    override fun cancel() {
        activeNative.getAndSet(null)?.let { client ->
            runCatching { client.close() }.onFailure { /* Best effort cancellation. */ }
        }
        activeStatement.getAndSet(null)?.closeAfterCancel()
        activeExplorer.getAndSet(null)?.let { client ->
            runCatching { client.close() }.onFailure { /* Best effort cancellation. */ }
        }
        activeConnection.getAndSet(null)?.let { connection ->
            // Some drivers commit on close. Cancel the transaction explicitly before releasing its connection.
            if (manual.get()?.connection === connection) abort() else connection.closeQuietly()
        }
    }

    private fun PreparedStatement.bind(
        parameters: SqlParameters,
        values: Map<String, String>,
        dialect: DatabaseDialect,
    ) {
        parameters.names.forEachIndexed { index, name ->
            val value = values.getValue(name)
            if (dialect ==
                DatabaseDialect.POSTGRESQL
            ) {
                setObject(index + 1, value, Types.OTHER)
            } else {
                setString(index + 1, value)
            }
        }
    }

    override fun dispose() {
        cancel()
        abort()
    }

    private fun Connection.applyReadOnly(profile: DatabaseConnectionProfile) {
        if (profile.readOnly && profile.dialect !in setOf(DatabaseDialect.SQLITE, DatabaseDialect.CLICKHOUSE)) {
            isReadOnly = true
        }
    }

    private suspend fun <T> withConnection(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
        token: String? = null,
        block: suspend (Connection) -> T,
    ): T {
        val validationErrors = profile.validationErrors()
        require(validationErrors.isEmpty()) { validationErrors.joinToString(". ") }
        return operationMutex.withLock {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val connection =
                    if (token != null) {
                        val session = checkNotNull(manual.get()) { "Transaction closed" }
                        check(session.token == token && session.profile == profile) { "Transaction target changed" }
                        session.connection
                    } else {
                        runInterruptible { connectionFactory.open(profile, credential) }
                    }
                activeConnection.set(connection)
                try {
                    connection.applyReadOnly(profile)
                    block(connection)
                } catch (error: SQLException) {
                    if (!currentCoroutineContext().isActive) {
                        throw CancellationException("Database operation cancelled", error)
                    }
                    throw error
                } finally {
                    activeStatement.set(null)
                    activeConnection.compareAndSet(connection, null)
                    if (token == null) connection.closeQuietly()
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
                    jdbcSchemaPattern = metadata.literalPattern(schema.name),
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
        val databases = readStarRocksDatabases(connection, profile, includeSystemSchemas)
        var remainingTableCount = MAX_TOTAL_TABLES
        return databases.map { databaseSchema ->
            currentCoroutineContext().ensureActive()
            // StarRocks Connector/J exposes the catalog and database as distinct metadata dimensions.
            val tables =
                readTablesWithBatchedColumns(
                    metadata = metadata,
                    jdbcCatalog = databaseSchema.catalog,
                    jdbcSchemaPattern = databaseSchema.name,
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
                if (profile.includedSchemas.isNotEmpty() && name !in profile.includedSchemas) continue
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
        if (schemas.isEmpty() && profile.includedSchemas.isEmpty()) {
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
        profile: DatabaseConnectionProfile,
        includeSystemSchemas: Boolean,
    ): List<DatabaseSchema> {
        val catalogName = profile.catalog.ifBlank { DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG }
        val names =
            if (profile.database.isNotBlank()) {
                listOf(profile.database)
            } else {
                queryStarRocksDatabases(connection, catalogName, profile.includedSchemas)
            }
        return names
            .distinct()
            .filter { profile.includedSchemas.isEmpty() || it in profile.includedSchemas }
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
        scope: Set<String>,
    ): List<String> {
        val quotedCatalog = DatabaseDialect.STARROCKS.quoteIdentifier(catalogName)
        return connection.createStatement().use { statement ->
            activeStatement.set(statement)
            try {
                statement.executeQuery("SHOW DATABASES FROM $quotedCatalog").use { resultSet ->
                    buildList {
                        while (resultSet.next() && size < MAX_SCHEMAS) {
                            resultSet
                                .getString(
                                    1,
                                )?.takeIf { it.isNotBlank() && (scope.isEmpty() || it in scope) }
                                ?.let(::add)
                        }
                    }
                }
            } finally {
                activeStatement.compareAndSet(statement, null)
            }
        }
    }

    // JDBC treats underscores and percent signs as wildcards even in a schema selected by exact name.
    private fun DatabaseMetaData.literalPattern(name: String): String {
        val escape = searchStringEscape
        return name.replace(escape, escape + escape).replace("_", escape + "_").replace("%", escape + "%")
    }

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
                    if (resultSet.getString("TABLE_NAME") != tableName) continue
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
        var clipped = false
        while (resultSet.next()) {
            currentCoroutineContext().ensureActive()
            if (rows.size == rowLimit) {
                truncated = true
                break
            }
            rows +=
                (1..metadata.columnCount).map { index ->
                    resultSet.getObject(index).renderCellValue { clipped = true }
                }
        }
        return DatabaseQueryResult(
            columns = columns,
            rows = rows,
            affectedRows = null,
            elapsedMillis = elapsedMillis(startedAt),
            truncated = truncated,
            warnings =
                statement.collectWarnings() +
                    if (clipped) {
                        listOf("Long values were shortened. CSV and cell copy use the displayed data.")
                    } else {
                        emptyList()
                    },
        )
    }

    private companion object {
        val TRANSACTION_CONTROL =
            Regex(
                """^[\s;]*(BEGIN|START|COMMIT|END|ABORT|ROLLBACK|PREPARE|SAVEPOINT|RELEASE)\b""",
                RegexOption.IGNORE_CASE,
            )
        val POSTGRES_TABLE_TYPES =
            arrayOf("TABLE", "PARTITIONED TABLE", "VIEW", "MATERIALIZED VIEW", "FOREIGN TABLE")
        val STARROCKS_TABLE_TYPES = arrayOf("TABLE", "VIEW", "MATERIALIZED VIEW")
        const val MAX_SCHEMAS = 100
        const val MAX_TABLES_PER_SCHEMA = 500
        const val MAX_TOTAL_TABLES = 2_000
        const val MAX_COLUMNS_PER_TABLE = 500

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

/** Opens a dedicated connection owned and closed by the database execution service. */
public fun interface JdbcConnectionFactory {
    /** Use the supplied target and session credential for this operation. */
    public fun open(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): Connection
}

private class DriverManagerJdbcConnectionFactory(
    private val timeoutSeconds: Int? = null,
) : JdbcConnectionFactory {
    override fun open(
        profile: DatabaseConnectionProfile,
        credential: DatabaseCredential,
    ): Connection {
        val properties =
            Properties().apply {
                setProperty("user", profile.username)
                setProperty("password", credential.value)
                when (profile.dialect) {
                    DatabaseDialect.MONGODB, DatabaseDialect.REDIS -> {
                        error("Expected JDBC profile")
                    }

                    DatabaseDialect.SQLSERVER -> {
                        setProperty("databaseName", profile.database)
                        setProperty("encrypt", "true")
                        setProperty("trustServerCertificate", (profile.sslMode == DatabaseSslMode.REQUIRE).toString())
                        setProperty("loginTimeout", profile.connectTimeoutSeconds.toString())
                        timeoutSeconds?.let { setProperty("socketTimeout", (it * MILLIS_PER_SECOND).toString()) }
                    }

                    DatabaseDialect.ORACLE -> {
                        setProperty(
                            "oracle.net.CONNECT_TIMEOUT",
                            (profile.connectTimeoutSeconds * MILLIS_PER_SECOND).toString(),
                        )
                        setProperty("oracle.net.ssl_server_dn_match", "true")
                        timeoutSeconds?.let {
                            setProperty(
                                "oracle.jdbc.ReadTimeout",
                                (it * MILLIS_PER_SECOND)
                                    .toString(),
                            )
                        }
                    }

                    DatabaseDialect.CLICKHOUSE -> {
                        setProperty(
                            "connection_timeout",
                            (profile.connectTimeoutSeconds * MILLIS_PER_SECOND)
                                .toString(),
                        )
                        timeoutSeconds?.let { setProperty("socket_timeout", (it * MILLIS_PER_SECOND).toString()) }
                        if (profile.readOnly) setProperty("default_query_settings", "readonly=1")
                    }

                    DatabaseDialect.POSTGRESQL -> {
                        setProperty("connectTimeout", profile.connectTimeoutSeconds.toString())
                        setProperty("sslmode", profile.sslMode.postgresValue)
                        timeoutSeconds?.let {
                            setProperty("socketTimeout", it.toString())
                            setProperty("options", "-c statement_timeout=${it * MILLIS_PER_SECOND}")
                            if (profile.readOnly) setProperty("readOnlyMode", "always")
                        }
                        if (profile.defaultSchema.isNotBlank()) {
                            setProperty("currentSchema", profile.defaultSchema)
                        }
                        if (profile.readOnly) {
                            setProperty("readOnly", "true")
                        }
                    }

                    DatabaseDialect.SQLITE -> {
                        require(java.io.File(profile.database).isFile) { "Select an existing SQLite file" }
                        remove("user")
                        remove("password")
                        setProperty("foreign_keys", "true")
                        setProperty("busy_timeout", (profile.connectTimeoutSeconds * MILLIS_PER_SECOND).toString())
                        setProperty("enable_load_extension", "false")
                    }

                    DatabaseDialect.MYSQL, DatabaseDialect.MARIADB -> {
                        val ssl =
                            when (profile.sslMode) {
                                DatabaseSslMode.DISABLE -> "disable"
                                DatabaseSslMode.REQUIRE -> "trust"
                                DatabaseSslMode.VERIFY_FULL -> "verify-full"
                                else -> error("Unsupported TLS mode")
                            }
                        setProperty("sslMode", ssl)
                        setProperty("allowLocalInfile", "false")
                        setProperty("connectTimeout", (profile.connectTimeoutSeconds * MILLIS_PER_SECOND).toString())
                        timeoutSeconds?.let { setProperty("socketTimeout", (it * MILLIS_PER_SECOND).toString()) }
                    }

                    DatabaseDialect.STARROCKS -> {
                        setProperty("connectTimeout", (profile.connectTimeoutSeconds * MILLIS_PER_SECOND).toString())
                        setProperty("sslMode", profile.sslMode.starRocksValue)
                        timeoutSeconds?.let { setProperty("socketTimeout", (it * MILLIS_PER_SECOND).toString()) }
                    }
                }
            }
        val connection = DriverManager.getConnection(profile.jdbcUrl(), properties)
        if (profile.dialect == DatabaseDialect.SQLITE || profile.dialect == DatabaseDialect.MYSQL ||
            profile.dialect == DatabaseDialect.MARIADB
        ) {
            try {
                connection.createStatement().use { statement ->
                    if (profile.dialect == DatabaseDialect.SQLITE) {
                        statement.execute("PRAGMA trusted_schema = OFF")
                        if (profile.readOnly) statement.execute("PRAGMA query_only = ON")
                    } else if (profile.readOnly) {
                        statement.execute("SET SESSION TRANSACTION READ ONLY")
                    }
                }
            } catch (error: SQLException) {
                connection.close()
                throw error
            }
        }
        if (profile.dialect == DatabaseDialect.STARROCKS && profile.database.isBlank() &&
            profile.catalog != DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG
        ) {
            try {
                connection.createStatement().use { statement ->
                    statement.execute("SET CATALOG ${profile.dialect.quoteIdentifier(profile.catalog)}")
                }
            } catch (failure: SQLException) {
                connection.close()
                throw failure
            }
        }
        return connection
    }
}

private const val MILLIS_PER_SECOND = 1_000
