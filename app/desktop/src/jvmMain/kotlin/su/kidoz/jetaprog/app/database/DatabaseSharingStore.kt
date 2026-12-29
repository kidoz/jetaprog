package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.mcp.canShare
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** Local project preference. A fresh grant is required for every project session. */
@Serializable
public data class DatabaseStartup(
    /** Metadata, bounded reads or individually reviewed changes. */
    val access: DatabaseAccess,
    /** Explicit objects and execution limits reviewed in the IDE. */
    val scope: DatabaseScope,
    /** Keep sharing paused until a session password is present. */
    val needsPassword: Boolean,
) {
    internal fun allowed(profile: DatabaseConnectionProfile): Boolean =
        profile.canShare() && !profile.production && !access.sql && !scope.migrations &&
            scope.objects.isNotBlank() && scope.valid(profile, access)
}

@Serializable
private data class SavedSharing(
    val target: String,
    val startup: DatabaseStartup,
)

/** Only the IDE user directory is authoritative. Never read permissions from project files. */
internal class DatabaseSharingStore(
    private val directory: File,
) {
    private val storage = JvmFileSystem(privateStorage = true)
    private val json = Json { encodeDefaults = true }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

    private fun target(profile: DatabaseConnectionProfile): String =
        digest(json.encodeToString(profile.copy(includedSchemas = profile.includedSchemas.toSortedSet())))

    private fun file(id: String): File = directory.resolve(digest(id) + ".json")

    suspend fun hasSettings(): Boolean =
        withContext(Dispatchers.IO) { directory.list()?.any { it.endsWith(".json") } == true }

    suspend fun load(profiles: List<DatabaseConnectionProfile>): Map<String, DatabaseStartup> =
        withContext(Dispatchers.IO) {
            buildMap {
                for (profile in profiles) {
                    val source = file(profile.id)
                    if (!source.isFile || Files.isSymbolicLink(source.toPath())) continue
                    if (source.length() > 262144) continue
                    val saved = runCatching { json.decodeFromString<SavedSharing>(source.readText()) }.getOrNull()
                    if (saved != null && saved.target == target(profile) && saved.startup.allowed(profile) &&
                        profiles.count { it.id == profile.id } == 1
                    ) {
                        put(profile.id, saved.startup)
                    }
                }
            }
        }

    suspend fun save(
        profile: DatabaseConnectionProfile,
        startup: DatabaseStartup,
    ): Boolean {
        require(startup.allowed(profile))
        val content = json.encodeToString(SavedSharing(target(profile), startup))
        return storage.writeText(file(profile.id).path, content).isSuccess
    }

    suspend fun forget(id: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { Files.deleteIfExists(file(id).toPath()) }.isSuccess
        }
}
