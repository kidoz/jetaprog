package su.kidoz.jetaprog.app.database

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.mcp.canShare
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseKeychain
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/** Local project preference. A fresh grant is required for every project session. */
@Serializable
public data class DatabaseStartup(
    /** Metadata, bounded reads or individually reviewed changes. */
    val access: DatabaseAccess,
    /** Explicit objects and execution limits reviewed in the IDE. */
    val scope: DatabaseScope,
    /** Keep sharing paused until a session password is present. */
    val needsPassword: Boolean,
    /** Random reference for this project and target. Contains no password. */
    val keychainId: String? = null,
) {
    internal fun allowed(profile: DatabaseConnectionProfile): Boolean =
        (keychainId == null || (needsPassword && keychainId.length == 36)) &&
            profile.canShare() && !profile.production && !access.sql && !scope.migrations &&
            scope.objects.isNotBlank() && scope.valid(profile, access)
}

@Serializable
private data class SavedSharing(
    val target: String,
    val startup: DatabaseStartup,
    // Legacy keychain accounts included folder and favorite in their digest.
    val accountTarget: String? = null,
)

/** Only the IDE user directory is authoritative. Never read permissions from project files. */
internal class DatabaseSharingStore(
    private val directory: File,
) {
    private val storage = JvmFileSystem(privateStorage = true)
    private val json =
        Json {
            encodeDefaults = true
            explicitNulls = false
        }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

    private fun target(profile: DatabaseConnectionProfile): String =
        digest(json.encodeToString(profile.copy(includedSchemas = profile.includedSchemas.toSortedSet())))

    private val legacyAccounts = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, String>()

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
                    if (saved == null || !saved.startup.allowed(profile) ||
                        profiles.count { it.id == profile.id } != 1
                    ) {
                        continue
                    }
                    val canonical = target(profile.grantTarget())
                    if (saved.target == canonical || saved.target == target(profile)) {
                        val original = saved.accountTarget ?: saved.target
                        if (original != canonical) {
                            saved.startup.keychainId?.let { legacyAccounts[canonical to it] = original }
                        }
                        if (saved.target != canonical) {
                            // Upgrade a previously exact match before its folder can change.
                            if (!save(profile, saved.startup)) continue
                        }
                        put(profile.id, saved.startup)
                    }
                }
            }
        }

    private fun account(
        profile: DatabaseConnectionProfile,
        key: String,
    ): String {
        val canonical = target(profile.grantTarget())
        val account = legacyAccounts[canonical to key] ?: canonical
        return digest("${directory.absolutePath}/$account/$key")
    }

    suspend fun password(
        profile: DatabaseConnectionProfile,
        key: String,
    ): DatabaseCredential? = withContext(Dispatchers.IO) { DatabaseKeychain.read(account(profile, key)) }

    suspend fun removePassword(
        profile: DatabaseConnectionProfile,
        key: String,
    ): Boolean = withContext(Dispatchers.IO) { DatabaseKeychain.remove(account(profile, key)) }

    /** Publish the new reference only after Keychain confirms the write. */
    suspend fun remember(
        profile: DatabaseConnectionProfile,
        startup: DatabaseStartup,
        credential: DatabaseCredential,
    ): DatabaseStartup? =
        withContext(NonCancellable + Dispatchers.IO) {
            if (!startup.allowed(profile) || !startup.needsPassword) return@withContext null
            val key = UUID.randomUUID().toString()
            val account = account(profile, key)
            if (!DatabaseKeychain.add(account, credential)) return@withContext null
            val saved = startup.copy(keychainId = key)
            var published = false
            try {
                published = save(profile, saved)
                saved.takeIf { published }
            } finally {
                if (!published) DatabaseKeychain.remove(account)
            }
        }

    suspend fun save(
        profile: DatabaseConnectionProfile,
        startup: DatabaseStartup,
    ): Boolean {
        require(startup.allowed(profile))
        val canonical = target(profile.grantTarget())
        val account = startup.keychainId?.let { legacyAccounts[canonical to it] }
        val content = json.encodeToString(SavedSharing(canonical, startup, account))
        return storage.writeText(file(profile.id).path, content).isSuccess
    }

    suspend fun forget(id: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { Files.deleteIfExists(file(id).toPath()) }.isSuccess
        }
}
