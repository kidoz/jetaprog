package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.app.database.DatabaseScope
import su.kidoz.jetaprog.app.database.grantTarget
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal const val DB_TIMEOUT = 15

internal fun databaseId(): String = UUID.randomUUID().toString()

internal class DatabaseGrant(
    val profile: DatabaseConnectionProfile,
    val generation: Long,
    val access: DatabaseAccess,
    val scope: DatabaseScope,
    directory: File?,
    val restoredPassword: DatabaseCredential? = null,
) {
    val handle = databaseId()
    val transactional =
        profile.dialect in
            setOf(
                DatabaseDialect.POSTGRESQL,
                DatabaseDialect.SQLSERVER,
                DatabaseDialect.ORACLE,
                DatabaseDialect.MYSQL,
                DatabaseDialect.MARIADB,
                DatabaseDialect.SQLITE,
            )
    val transfers = ConcurrentHashMap<String, DatabaseTransfer>()
    val previews = ConcurrentHashMap<String, DatabasePreview>()
    val pages = ConcurrentHashMap<String, DatabasePage>()
    val operations = ConcurrentHashMap<String, String>()
    val counts = ConcurrentHashMap<String, Int>()
    val audit = DatabaseAudit(directory, profile)

    fun accepts(
        schema: String,
        table: String,
    ): Boolean =
        scope.includes(profile.dialect, schema, table) &&
            (
                profile.dialect != DatabaseDialect.ORACLE || profile.includedSchemas.isNotEmpty() ||
                    schema == profile.username.uppercase()
            ) &&
            (profile.dialect != DatabaseDialect.CLICKHOUSE || schema == profile.database) &&
            (!profile.dialect.isSql || profile.includedSchemas.isEmpty() || schema in profile.includedSchemas)

    fun permits(tool: String): Boolean =
        when (tool) {
            "db_connections", "db_test", "db_audit" -> true
            DATABASE_SCHEMA -> profile.dialect.isSql
            DATABASE_QUERY -> access.rows && profile.dialect.isSql
            DATABASE_CHANGE -> access.writes && profile.dialect.isSql
            "db_schema", "db_compare" -> profile.dialect.isSql
            "db_export" -> access.rows && profile.dialect.isSql
            "db_batch", "db_import", "db_transaction" -> access.writes && transactional
            "db_transfer" -> access.rows && profile.dialect.isSql
            "db_sql" -> access.sql && profile.dialect.isSql
            "db_apply_migration" -> scope.migrations && access.writes && profile.dialect == DatabaseDialect.POSTGRESQL
            "db_migration", "db_rollback_preview" -> access.writes && profile.dialect == DatabaseDialect.POSTGRESQL
            "db_describe" -> profile.dialect != DatabaseDialect.REDIS || access.rows
            "db_read" -> access.rows
            "db_explain" -> access.rows && profile.dialect.supportsExplain
            "db_slow_queries" -> access.rows && profile.dialect.isSql
            "db_analyze" -> access.rows && profile.dialect.isSql
            "db_preview_change", "db_apply_change", "db_change_status" -> access.writes
            else -> false
        }
}

internal fun DatabaseConnectionProfile.canShare(): Boolean =
    validationErrors().isEmpty() && (
        dialect == DatabaseDialect.SQLITE || sslMode == DatabaseSslMode.VERIFY_FULL ||
            host.lowercase() in setOf("localhost", "127.0.0.1", "::1", "[::1]")
    )

/** Owned by one project. No editor connections, transaction tokens or history are shared. */
internal class McpDatabase(
    private val profiles: DatabaseProfileStore,
    private val credentials: SessionDatabaseCredentialStore,
    private val auditDirectory: File? = null,
    private val create: (Int) -> DatabaseSessionService = { JvmDatabaseExecutionService(it) },
) {
    private val grants = ConcurrentHashMap<String, DatabaseGrant>()
    private val busy = Mutex()

    private class Running(
        val grants: List<DatabaseGrant>,
        val job: Job,
        val service: DatabaseSessionService,
    )

    @Volatile private var running: Running? = null

    @Volatile private var closed = false

    @Synchronized
    fun share(
        profile: DatabaseConnectionProfile,
        access: DatabaseAccess?,
        scope: DatabaseScope = DatabaseScope(),
        restoredPassword: DatabaseCredential? = null,
    ) {
        revoke(profile.id)
        if (closed || access == null || !profile.canShare()) return
        if (!scope.valid(profile, access)) return
        grants[profile.id] =
            DatabaseGrant(profile, credentials.generation(profile.id), access, scope, auditDirectory, restoredPassword)
    }

    // A restored password belongs only to the project grant, never to the window's other projects.
    fun restoredPassword(profile: DatabaseConnectionProfile): DatabaseCredential? =
        grants[profile.id]
            ?.takeIf {
                it.profile.grantTarget() == profile.grantTarget() &&
                    current(
                        it,
                    )
            }?.restoredPassword

    @Synchronized
    fun revoke(id: String) {
        val grant = grants.remove(id) ?: return
        running?.takeIf { grant in it.grants }?.let {
            it.job.cancel()
            it.service.cancel()
        }
        grant.transfers.clear()
        grant.pages.clear()
        grant.previews.clear()
        grant.operations.clear()
    }

    @Synchronized
    fun close() {
        closed = true
        grants.keys.toList().forEach(::revoke)
    }

    fun visible(name: String): Boolean = !closed && grants.values.any { it.permits(name) && current(it) }

    suspend fun schemaContext(enabled: () -> Boolean): JsonObject {
        val targets = grants.values.filter { it.permits(DATABASE_SCHEMA) && current(it) }.sortedBy { it.handle }
        val selected = targets.take(4)
        require(selected.isNotEmpty())
        val entries =
            selected.map { grant ->
                val args =
                    buildJsonObject {
                        put("connection", grant.handle)
                        put("detail", "sample")
                        put("pageSize", "preview")
                    }
                val result = call("db_describe", args, true, enabled) { false }
                val data = (result as? ToolResult.Success)?.structuredContent
                buildJsonObject {
                    put("connection", grant.handle)
                    put("engine", grant.profile.dialect.name)
                    put("access", grant.access.name)
                    if (data != null) put("schema", data) else put("unavailable", true)
                }
            }
        require(selected.all { valid(it) } && enabled())
        return buildJsonObject {
            put("connections", kotlinx.serialization.json.JsonArray(entries))
            put("truncated", targets.size > entries.size)
        }
    }

    suspend fun activity(profile: DatabaseConnectionProfile): List<String> {
        val log =
            grants[profile.id]?.takeIf { it.profile.grantTarget() == profile.grantTarget() }?.audit
                ?: DatabaseAudit(auditDirectory, profile)
        return log.history().map { event ->
            val version = event["version"]?.let { " · " + it.jsonPrimitive.content }.orEmpty()
            "${event.text(
                "time",
            )} · ${event.text("tool")} · ${event.text("outcome")} · ${event["elapsedMillis"]} ms$version"
        }
    }

    private fun current(grant: DatabaseGrant): Boolean =
        !closed && grants[grant.profile.id] === grant && credentials.generation(grant.profile.id) == grant.generation

    private suspend fun valid(grant: DatabaseGrant): Boolean =
        current(grant) && profiles
            .load()
            .getOrNull()
            ?.singleOrNull { it.id == grant.profile.id }
            ?.grantTarget() ==
            grant.profile.grantTarget() &&
            current(grant)

    suspend fun call(
        name: String,
        args: JsonObject,
        compact: Boolean,
        enabled: () -> Boolean,
        review: suspend (String) -> Boolean,
    ): ToolResult {
        val exclusive = name !in setOf("db_connections", "db_change_status", "db_transfer")
        if (exclusive && !busy.tryLock()) return ToolResult.Error("Another database request is active.")
        var audited: DatabaseGrant? = null
        var secondary: DatabaseGrant? = null
        var migrationVersion: String? = null
        var applied: MigrationChange? = null
        var status = "failed"
        var queryMillis: Long? = null
        var queryId: String? = null
        val start = System.nanoTime()
        try {
            require(enabled())
            validateDatabaseArguments(name, args)
            val allowed = grants.values.filter { it.permits(name) && current(it) }
            if (name == "db_connections") {
                val saved = profiles.load().getOrThrow().groupBy { it.id }
                val connections =
                    allowed.filter {
                        saved[it.profile.id]?.singleOrNull()?.grantTarget() == it.profile.grantTarget()
                    }
                require(enabled())
                return structured(
                    buildJsonObject {
                        putJsonArray("connections") {
                            connections.filter(::current).forEach { grant ->
                                addJsonObject {
                                    put("connection", grant.handle)
                                    put("alias", grant.profile.name.bytePreview(128))
                                    put("engine", grant.profile.dialect.name)
                                    put("access", grant.access.name)
                                    val scope = grant.scope
                                    if (scope.maxRows != PAGE_ROWS || scope.maxKiB != 32 ||
                                        scope.timeoutSeconds != 30
                                    ) {
                                        put("maxRows", scope.maxRows)
                                        put("maxKiB", scope.maxKiB)
                                        put("timeoutSeconds", scope.timeoutSeconds)
                                    }
                                }
                            }
                        }
                    },
                )
            }
            val grant =
                allowed.single { g ->
                    when (name) {
                        "db_apply_change", "db_apply_migration" -> g.previews.containsKey(args.text("previewId"))
                        "db_change_status" -> g.operations.containsKey(args.text("operationId"))
                        else -> g.handle == args.text("connection")
                    }
                }
            if (name == "db_change_status") {
                require(valid(grant) && enabled())
                val id = args.text("operationId")
                return outcome(grant.operations.getValue(id), grant.counts[id])
            }
            if (name !in setOf("db_audit", "db_slow_queries") &&
                !(name == "db_transfer" && args.text("action") == "status")
            ) {
                audited = grant
            }
            if (name == "db_transfer") {
                require(valid(grant) && enabled())
                val result = grant.transferStatus(args)
                status = "success"
                return result
            }
            if ("otherConnection" in args) {
                secondary = allowed.single { it.handle == args.text("otherConnection") && it !== grant }
            }
            val targets = listOfNotNull(grant, secondary)
            val deadline = targets.minOf { it.scope.timeoutSeconds } * 1000L
            val driverTimeout = minOf(DB_TIMEOUT, (deadline / 1000).toInt())
            if ("table" in args && name != "db_describe") {
                val schema = if (grant.profile.dialect.isSql) args.text("schema") else grant.profile.database
                require(grant.accepts(schema, args.text("table")))
            }
            val service = create(driverTimeout)
            try {
                running = Running(targets, checkNotNull(currentCoroutineContext()[Job]), service)

                fun requestFor(target: DatabaseGrant) =
                    DatabaseRequest(
                        target,
                        service,
                        target.restoredPassword ?: credentials.get(target.profile.id) ?: DatabaseCredential.Empty,
                    ) { targets.all { valid(it) } && enabled() }
                val request = requestFor(grant)
                request.other = secondary?.let(::requestFor)
                request.checkAccess()
                if (name == "db_apply_change" || name == "db_transaction" || name == "db_apply_migration") {
                    if (name == "db_apply_migration") {
                        applied = grant.previews[args.text("previewId")] as? MigrationChange
                        migrationVersion = applied?.script?.text("version")
                    }
                    return apply(request, args, review, name == "db_apply_migration") { status = it }
                }
                if (name == "db_sql" && "cursor" !in args) {
                    val message = request.sqlReview(args)
                    if (!review(message)) {
                        status = "denied"
                        return ToolResult.Error("SQL request denied.")
                    }
                    request.checkAccess()
                }
                if (name == "db_migration" || name == "db_rollback_preview") {
                    val migration =
                        request.bounded(deadline) { request.migration(args) }
                            ?: return ToolResult.Error("Database request timed out.")
                    migrationVersion = migration.script.text("version")
                    request.checkAccess()
                    if (!review(
                            "Review SQL for ${grant.profile.targetSummary()}. No DDL will run.\n${migration.script}",
                        )
                    ) {
                        status = "denied"
                        return ToolResult.Error("Migration review denied.")
                    }
                    request.checkAccess()
                    status = "reviewed"
                    if (name == "db_rollback_preview") return structured(migration.script)
                    return structured(request.offerMigration(migration))
                }
                val result =
                    request.bounded(deadline) { request.runQuery(name, args, compact) }
                        ?: return ToolResult.Error("Database request timed out.")
                request.checkAccess()
                if (result is ToolResult.Success) {
                    status = "success"
                    if (name in setOf("db_read", "db_sql") && "cursor" !in args && grant.profile.dialect.isSql) {
                        queryId = result.structuredContent?.text("queryId")
                        queryMillis =
                            result.structuredContent
                                ?.get("elapsedMillis")
                                ?.jsonPrimitive
                                ?.long
                    }
                }
                return result
            } finally {
                running = null
                service.dispose()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalArgumentException) {
            return ToolResult.Error("Invalid arguments, unavailable connection or stale database request.")
        } catch (_: Exception) {
            return ToolResult
                .Error(
                    "Database request failed. Check access in the IDE. Check change status before retrying.",
                )
        } finally {
            audited?.audit?.record(name, status, start, migrationVersion, applied?.appliedSchema, queryMillis, queryId)
            secondary?.audit?.record(name, status, start)
            if (exclusive) busy.unlock()
        }
    }

    private suspend fun apply(
        request: DatabaseRequest,
        args: JsonObject,
        review: suspend (String) -> Boolean,
        migration: Boolean,
        recorded: (String) -> Unit,
    ): ToolResult {
        val grant = request.grant
        val id = args.text("operationId")
        require(id.matches(Regex("[A-Za-z0-9_-]{1,96}")))
        require(grants.values.none { it.operations.containsKey(id) } && grant.operations.size < 256)
        val transaction = "previewIds" in args
        val ids = args["previewIds"]?.jsonArray?.map { it.jsonPrimitive.content } ?: listOf(args.text("previewId"))
        val changes = ids.map { grant.previews.getValue(it) }
        require(changes.size <= grant.scope.maxRows)
        require(changes.all { (it is MigrationChange) == migration })
        require(changes.all { it.fresh() && (!transaction || it is PostgresChange || it is JdbcChange) })
        val message =
            if (transaction) {
                val action = args.text("action")
                val body = changes.joinToString("\n") { JsonObject(it.args - "connection").toString() }
                require(body.length <= 16384)
                "Run and $action ${changes.size} changes on ${grant.profile.targetSummary()} " +
                    "as ${grant.profile.username}?\n" +
                    "Rollback still runs the statements and may advance sequences.\n$body"
            } else {
                changes.single().message(grant.profile)
            }
        synchronized(grant.transfers) {
            require(ids.all { it in grant.previews.keys })
            ids.forEach { grant.previews.remove(it) }
        }
        grant.counts[id] = changes.size
        grant.operations[id] = "pending"
        try {
            if (!review(message)) {
                grant.operations[id] = "denied"
                return outcome("denied")
            }
            request.checkAccess()
            require(changes.all { it.fresh() })
            val committing: () -> Unit = { grant.operations[id] = "unknown" }
            request.bounded(grant.scope.timeoutSeconds * 1000L) {
                grant.operations[id] =
                    if (transaction) {
                        request
                            .transact(
                                changes,
                                args.text("action") == "commit",
                                committing,
                            )
                    } else {
                        request.applyChange(changes.single(), committing)
                    }
            }
        } finally {
            grant.operations.replace(id, "pending", "aborted")
            recorded(grant.operations[id] ?: "revoked")
        }
        return outcome(grant.operations.getValue(id), changes.size)
    }
}

internal class DatabaseRequest(
    val grant: DatabaseGrant,
    val service: DatabaseSessionService,
    val credential: DatabaseCredential,
    private val valid: suspend () -> Boolean,
) {
    var other: DatabaseRequest? = null
    var transfer: DatabaseTransfer? = null
    val maxRows get() = minOf(grant.scope.maxRows, other?.grant?.scope?.maxRows ?: PAGE_ROWS)
    val maxBytes get() = 1024 * minOf(grant.scope.maxKiB, other?.grant?.scope?.maxKiB ?: 32)
    val profile =
        grant.profile
            .copy(
                connectTimeoutSeconds =
                    minOf(
                        DB_TIMEOUT,
                        grant.scope.timeoutSeconds,
                        grant.profile.connectTimeoutSeconds,
                    ),
            )

    fun rowLimit(args: JsonObject): Int =
        args["limit"]?.jsonPrimitive?.int?.also { require(it <= maxRows) } ?: minOf(50, maxRows)

    val read = profile.copy(readOnly = true)

    // Cancel blocking JDBC calls as well as cooperative coroutine work on timeout.
    suspend fun <T : Any> bounded(
        deadline: Long,
        work: suspend () -> T,
    ): T? =
        supervisorScope {
            val task = async { work() }
            try {
                withTimeoutOrNull(deadline) { task.await() }
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (transfer?.cancelled != true) throw cancelled
                throw IllegalArgumentException("Transfer cancelled")
            } finally {
                if (!task.isCompleted) {
                    task.cancel()
                    service.cancel()
                }
            }
        }

    suspend fun checkAccess() {
        currentCoroutineContext().ensureActive()
        require(valid() && transfer?.cancelled != true)
    }
}

private fun outcome(
    status: String,
    count: Int? = null,
) = structured(
    buildJsonObject {
        put("status", status)
        if (status == "committed") put("affectedRows", count ?: 1)
    },
)
