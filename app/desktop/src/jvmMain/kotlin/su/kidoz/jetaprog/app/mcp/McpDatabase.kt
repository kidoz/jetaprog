package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import su.kidoz.jetaprog.app.database.DatabaseAccess
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileStore
import su.kidoz.jetaprog.database.DatabaseSessionService
import su.kidoz.jetaprog.database.DatabaseSslMode
import su.kidoz.jetaprog.database.JvmDatabaseExecutionService
import su.kidoz.jetaprog.database.SessionDatabaseCredentialStore
import su.kidoz.jetaprog.mcp.server.tools.ToolResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal const val DB_TIMEOUT = 15

internal fun databaseId(): String = UUID.randomUUID().toString()

internal class DatabaseGrant(
    val profile: DatabaseConnectionProfile,
    val generation: Long,
    val access: DatabaseAccess,
) {
    val handle = databaseId()
    val previews = ConcurrentHashMap<String, DatabasePreview>()
    val pages = ConcurrentHashMap<String, DatabasePage>()
    val operations = ConcurrentHashMap<String, String>()

    fun permits(tool: String): Boolean =
        when (tool) {
            "db_connections", "db_test" -> true
            "db_describe" -> profile.dialect != DatabaseDialect.REDIS || access.rows
            "db_read" -> access.rows
            "db_explain" -> access.rows && profile.dialect.isSql
            "db_preview_change", "db_apply_change", "db_change_status" -> access.writes
            else -> false
        }
}

internal fun DatabaseConnectionProfile.canShare(): Boolean =
    validationErrors().isEmpty() && (
        sslMode == DatabaseSslMode.VERIFY_FULL ||
            host.lowercase() in setOf("localhost", "127.0.0.1", "::1", "[::1]")
    )

/** Owned by one project. No editor connections, transaction tokens or history are shared. */
internal class McpDatabase(
    private val profiles: DatabaseProfileStore,
    private val credentials: SessionDatabaseCredentialStore,
    private val create: () -> DatabaseSessionService = { JvmDatabaseExecutionService(DB_TIMEOUT) },
) {
    private val grants = ConcurrentHashMap<String, DatabaseGrant>()
    private val busy = Mutex()

    private class Running(
        val grant: DatabaseGrant,
        val job: Job,
        val service: DatabaseSessionService,
    )

    @Volatile private var running: Running? = null

    @Volatile private var closed = false

    @Synchronized
    fun share(
        profile: DatabaseConnectionProfile,
        access: DatabaseAccess?,
    ) {
        revoke(profile.id)
        if (closed || access == null || !profile.canShare()) return
        if (access.writes && (profile.readOnly || profile.dialect != DatabaseDialect.POSTGRESQL)) return
        grants[profile.id] = DatabaseGrant(profile, credentials.generation(profile.id), access)
    }

    @Synchronized
    fun revoke(id: String) {
        val grant = grants.remove(id) ?: return
        running?.takeIf { it.grant === grant }?.let {
            it.job.cancel()
            it.service.cancel()
        }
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

    private fun current(grant: DatabaseGrant): Boolean =
        !closed && grants[grant.profile.id] === grant && credentials.generation(grant.profile.id) == grant.generation

    private suspend fun valid(grant: DatabaseGrant): Boolean =
        current(grant) && profiles.load().getOrNull()?.singleOrNull { it.id == grant.profile.id } == grant.profile &&
            current(grant)

    suspend fun call(
        name: String,
        args: JsonObject,
        compact: Boolean,
        enabled: () -> Boolean,
        review: suspend (String) -> Boolean,
    ): ToolResult {
        val exclusive = name != "db_connections" && name != "db_change_status"
        if (exclusive && !busy.tryLock()) return ToolResult.Error("Another database request is active.")
        try {
            require(enabled())
            validateDatabaseArguments(name, args)
            val allowed = grants.values.filter { it.permits(name) && current(it) }
            if (name == "db_connections") {
                val saved = profiles.load().getOrThrow().groupBy { it.id }
                val connections = allowed.filter { saved[it.profile.id]?.singleOrNull() == it.profile }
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
                                }
                            }
                        }
                    },
                )
            }
            val grant =
                allowed.single { g ->
                    when (name) {
                        "db_apply_change" -> g.previews.containsKey(args.text("previewId"))
                        "db_change_status" -> g.operations.containsKey(args.text("operationId"))
                        else -> g.handle == args.text("connection")
                    }
                }
            if (name == "db_change_status") {
                require(valid(grant) && enabled())
                return outcome(grant.operations.getValue(args.text("operationId")))
            }
            val service = create()
            try {
                running = Running(grant, checkNotNull(currentCoroutineContext()[Job]), service)
                val credential = credentials.get(grant.profile.id) ?: DatabaseCredential.Empty
                val request = DatabaseRequest(grant, service, credential) { valid(grant) && enabled() }
                request.checkAccess()
                if (name == "db_apply_change") return apply(request, args, review)
                val result =
                    withTimeoutOrNull(30_000) { request.query(name, args, compact) }
                        ?: return ToolResult.Error("Database request timed out.")
                request.checkAccess()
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
            if (exclusive) busy.unlock()
        }
    }

    private suspend fun apply(
        request: DatabaseRequest,
        args: JsonObject,
        review: suspend (String) -> Boolean,
    ): ToolResult {
        val grant = request.grant
        val id = args.text("operationId")
        require(id.matches(Regex("[A-Za-z0-9_-]{1,96}")))
        require(grants.values.none { it.operations.containsKey(id) } && grant.operations.size < 256)
        val preview = checkNotNull(grant.previews.remove(args.text("previewId")))
        require(preview.fresh())
        grant.operations[id] = "pending"
        try {
            if (!review(preview.message(grant.profile))) {
                grant.operations[id] = "denied"
                return outcome("denied")
            }
            request.checkAccess()
            require(preview.fresh())
            withTimeoutOrNull(30_000) {
                request.applyChange(preview) { grant.operations[id] = "unknown" }
                grant.operations[id] = "committed"
            }
        } finally {
            grant.operations.replace(id, "pending", "aborted")
        }
        return outcome(grant.operations.getValue(id))
    }
}

internal class DatabaseRequest(
    val grant: DatabaseGrant,
    val service: DatabaseSessionService,
    val credential: DatabaseCredential,
    private val valid: suspend () -> Boolean,
) {
    val profile = grant.profile.copy(connectTimeoutSeconds = minOf(DB_TIMEOUT, grant.profile.connectTimeoutSeconds))
    val read = profile.copy(readOnly = true)

    suspend fun checkAccess() {
        currentCoroutineContext().ensureActive()
        require(valid())
    }
}

private fun outcome(status: String) =
    structured(
        buildJsonObject {
            put("status", status)
            if (status == "committed") put("affectedRows", 1)
        },
    )
