package su.kidoz.jetaprog.settings.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.SettingsScope
import su.kidoz.jetaprog.settings.model.AllSettings
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * JVM implementation of [SettingsStorage] using JSON files.
 */
public class JvmSettingsStorage : SettingsStorage {
    private val json =
        Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

    override suspend fun load(
        scope: SettingsScope,
        projectPath: String?,
    ): Result<AllSettings?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = getFile(scope, projectPath)
                if (Files.notExists(file.toPath())) {
                    return@runCatching null
                }
                val content = file.readText()
                json.decodeFromString<AllSettings>(content)
            }.onFailure { if (it is CancellationException) throw it }
        }

    override suspend fun save(
        scope: SettingsScope,
        settings: AllSettings,
        projectPath: String?,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = getFile(scope, projectPath)
                val target = file.canonicalFile.toPath()
                writeSettingsAtomically(target) { temp ->
                    Files.writeString(temp, json.encodeToString(settings))
                    ensureActive()
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    override suspend fun exists(
        scope: SettingsScope,
        projectPath: String?,
    ): Boolean =
        withContext(Dispatchers.IO) {
            getFile(scope, projectPath).exists()
        }

    override suspend fun delete(
        scope: SettingsScope,
        projectPath: String?,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            val unreadable = load(scope, projectPath).isFailure
            runCatching {
                val file = getFile(scope, projectPath).toPath()
                if (unreadable) {
                    val backup = file.resolveSibling("settings.json.broken-${System.currentTimeMillis()}")
                    Files.copy(file, backup)
                }
                Files.deleteIfExists(file)
                Unit
            }.onFailure { if (it is CancellationException) throw it }
        }

    override fun getPath(
        scope: SettingsScope,
        projectPath: String?,
    ): String = getFile(scope, projectPath).absolutePath

    private fun getFile(
        scope: SettingsScope,
        projectPath: String?,
    ): File =
        when (scope) {
            SettingsScope.IDE -> {
                getIdeSettingsFile()
            }

            SettingsScope.USER -> {
                getUserSettingsFile()
            }

            SettingsScope.WORKSPACE -> {
                requireNotNull(projectPath) { "Project path is required for WORKSPACE scope" }
                getWorkspaceSettingsFile(projectPath)
            }
        }

    private fun getIdeSettingsFile(): File = File(JvmIdeHome.current(), IDE_SETTINGS_PATH)

    private fun getUserSettingsFile(): File {
        val userHome = System.getProperty("user.home")
        return File(userHome, USER_SETTINGS_PATH)
    }

    private fun getWorkspaceSettingsFile(projectPath: String): File = File(projectPath, WORKSPACE_SETTINGS_PATH)

    private companion object {
        const val IDE_SETTINGS_PATH = "config/settings.json"
        const val USER_SETTINGS_PATH = ".jetaprog/settings.json"
        const val WORKSPACE_SETTINGS_PATH = ".jetaprog/settings.json"
    }
}

/** Leave the last complete file in place until the replacement is ready. */
internal fun writeSettingsAtomically(
    target: Path,
    write: (Path) -> Unit,
) {
    Files.createDirectories(target.parent)
    val temp = Files.createTempFile(target.parent, "settings-", ".tmp")
    try {
        write(temp)
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}
