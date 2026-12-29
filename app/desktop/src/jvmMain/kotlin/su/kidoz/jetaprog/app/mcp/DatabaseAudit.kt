package su.kidoz.jetaprog.app.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.security.MessageDigest
import java.time.Instant

@Serializable
private data class DatabaseEvent(
    val time: String,
    val tool: String,
    val outcome: String,
    val elapsedMillis: Long,
    val version: String? = null,
    val appliedSchema: String? = null,
    val queryMillis: Long? = null,
    val queryId: String? = null,
)

// Store only fixed event fields, outside the project. Never serialize requests, results or exceptions.
internal class DatabaseAudit(
    directory: File?,
    profile: DatabaseConnectionProfile,
) {
    private val file =
        directory?.let {
            val key = listOf(profile.id, profile.dialect.name, profile.targetSummary(), profile.username)
            val digest = MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(key).encodeToByteArray())
            it.resolve("${digest.toHexString()}.json")
        }
    private var recent = emptyList<DatabaseEvent>()
    private var failed = false

    private suspend fun read(): List<DatabaseEvent> {
        if (file == null || failed) return recent
        if (!file.exists()) return emptyList()
        require(file.length() <= 65536)
        return Json.decodeFromString<List<DatabaseEvent>>(storage.readText(file.path).getOrThrow()).take(100)
    }

    suspend fun record(
        tool: String,
        status: String,
        started: Long,
        version: String? = null,
        appliedSchema: String? = null,
        queryMillis: Long? = null,
        queryId: String? = null,
    ) {
        val event =
            DatabaseEvent(
                Instant.now().toString(),
                tool,
                status,
                (System.nanoTime() - started) / 1_000_000,
                version,
                appliedSchema,
                queryMillis,
                queryId,
            )
        withContext(NonCancellable + Dispatchers.IO) {
            lock.withLock {
                try {
                    recent = listOf(event) + read().take(99)
                    if (file != null && !failed) storage.writeText(file.path, Json.encodeToString(recent)).getOrThrow()
                } catch (_: Exception) {
                    // An unavailable log must never turn a committed operation into a retryable failure.
                    failed = true
                    if (recent.firstOrNull() != event) recent = listOf(event) + recent.take(99)
                }
            }
        }
    }

    suspend fun matchesMigration(
        version: String,
        schema: String,
    ): Boolean =
        withContext(Dispatchers.IO) {
            lock.withLock {
                read()
                    .firstOrNull {
                        it.tool == "db_apply_migration" && it.outcome == "applied" && it.version == version
                    }?.appliedSchema == schema
            }
        }

    suspend fun history(): List<JsonObject> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                read().map {
                    Json.encodeToJsonElement(DatabaseEvent.serializer(), it.copy(appliedSchema = null)).jsonObject
                }
            }
        }

    val persistent: Boolean get() = file != null && !failed

    private companion object {
        val lock = Mutex()
        val storage = JvmFileSystem(privateStorage = true)
    }
}
