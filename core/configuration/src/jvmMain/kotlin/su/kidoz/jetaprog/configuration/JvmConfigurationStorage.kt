package su.kidoz.jetaprog.configuration

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * JVM implementation of configuration storage using file system.
 */
public class JvmConfigurationStorage(
    private val ideHome: File? = null,
) : ConfigurationStorage {
    override suspend fun load(projectPath: String): Result<ConfigurationStorageData> =
        withContext(Dispatchers.IO) {
            runCatching {
                val shared = getStorageFile(projectPath).readData()
                val local = getLocalFile(projectPath)
                if (!local.exists()) return@runCatching shared
                val personal = local.readData()
                val combined = (personal.configurations + shared.configurations).distinctBy { it.id }
                val homes = personal.servers
                personal.copy(
                    configurations =
                        combined.map { config ->
                            val settings = config.settings as? TomcatLocalSettings
                            val path = homes[settings?.serverName]
                            if (settings == null ||
                                path == null
                            ) {
                                config
                            } else {
                                config.copy(settings = settings.copy(tomcatHome = path))
                            }
                        },
                )
            }
        }

    override suspend fun save(
        projectPath: String,
        data: ConfigurationStorageData,
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (shared, personal) = data.configurations.partition { it.storeAsProjectFile }
                val servers =
                    data.configurations
                        .mapNotNull { it.settings as? TomcatLocalSettings }
                        .filter { it.serverName.isNotBlank() && it.tomcatHome.isNotBlank() }
                        .associate { it.serverName to it.tomcatHome }
                val exported =
                    shared.map { config ->
                        val local = config.settings as? TomcatLocalSettings
                        if (local == null ||
                            local.serverName.isBlank()
                        ) {
                            config
                        } else {
                            config.copy(settings = local.copy(tomcatHome = ""))
                        }
                    }
                getLocalFile(projectPath).writeData(data.copy(configurations = personal, servers = servers))
                val file = getStorageFile(projectPath)
                if (exported.isNotEmpty() || file.exists()) {
                    file.writeData(ConfigurationStorageData(configurations = exported))
                }
            }
        }

    override suspend fun exists(projectPath: String): Boolean =
        withContext(Dispatchers.IO) {
            getStorageFile(projectPath).exists() || getLocalFile(projectPath).exists()
        }

    override suspend fun delete(projectPath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = getStorageFile(projectPath)
                Files.deleteIfExists(file.toPath())
                Files.deleteIfExists(getLocalFile(projectPath).toPath())
                Unit
            }
        }

    private fun File.readData(): ConfigurationStorageData =
        if (exists()) readText().toConfigurationStorageData() else ConfigurationStorageData()

    private fun File.writeData(data: ConfigurationStorageData) {
        val content = data.toJson()
        if (exists() && readText() == content) return
        parentFile.mkdirs()
        val temp = Files.createTempFile(parentFile.toPath(), "runs", ".tmp")
        try {
            Files.writeString(temp, content)
            Files.move(temp, toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun getLocalFile(projectPath: String): File {
        val key = UUID.nameUUIDFromBytes(File(projectPath).canonicalPath.toByteArray())
        val home = ideHome ?: File(System.getProperty("jetaprog.home") ?: System.getProperty("user.home"), ".jetaprog")
        return File(home, "runConfigurations/$key.json")
    }

    private fun getStorageFile(projectPath: String): File = File(projectPath, CONFIGURATION_STORAGE_PATH)
}
