package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.database.SqlCommand
import java.security.MessageDigest

internal class MigrationChange(
    args: JsonObject,
    val script: JsonObject,
    val metadata: SqlCommand,
    val version: String,
    val target: String,
) : DatabasePreview(args) {
    var appliedSchema: String? = null
}

internal fun DatabaseRequest.offerMigration(change: MigrationChange): JsonObject {
    if (!grant.scope.migrations) return change.script
    require(change.fresh())
    grant.previews.entries.removeIf { !it.value.fresh() }
    require(grant.previews.size < MAX_BATCH)
    val id = databaseId()
    grant.previews[id] = change
    return buildJsonObject {
        change.script.forEach { (k, v) -> put(k, v) }
        put("previewId", id)
        put("expiresInSeconds", 180)
    }
}

internal suspend fun DatabaseRequest.schemaVersion(
    metadata: SqlCommand,
    token: String?,
): String {
    val target = if (token == null) read else profile

    suspend fun query(sql: String): List<List<String?>> {
        val result = service.executeCommand(target, credential, SqlCommand(sql, metadata.values, token), 1000)
        require(!result.truncated && result.warnings.isEmpty() && result.rows.isNotEmpty())
        return result.rows
    }
    val version = query(metadata.sql) + query(STRUCTURE)
    return MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(version).encodeToByteArray()).toHexString()
}

internal suspend fun DatabaseRequest.applyMigration(
    change: MigrationChange,
    committing: () -> Unit,
): String {
    require(grant.scope.migrations)
    val token = databaseId()
    service.begin(profile, credential, token)
    try {
        suspend fun execute(sql: String) {
            service.executeCommand(profile, credential, SqlCommand(sql, transaction = token), 1)
        }
        execute("LOCK TABLE ONLY ${change.target} IN ACCESS EXCLUSIVE MODE NOWAIT")
        require(schemaVersion(change.metadata, token) == change.version)
        checkAccess()
        require(change.fresh())
        execute(change.script.text("up"))
        change.appliedSchema = schemaVersion(change.metadata, token)
        checkAccess()
        committing()
        service.finish(token, true)
        return "applied"
    } finally {
        service.abort()
    }
}
