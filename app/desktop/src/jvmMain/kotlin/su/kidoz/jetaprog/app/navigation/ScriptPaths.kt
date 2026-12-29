package su.kidoz.jetaprog.app.navigation

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

@Serializable
private data class ScriptConfig(
    val compilerOptions: Options = Options(),
    val extends: String? = null,
) {
    @Serializable
    data class Options(
        val baseUrl: String? = null,
        val paths: Map<String, List<String>> = emptyMap(),
    )
}

/** Resolve explicit aliases only. Complex configuration and package lookup belong to the language service. */
internal class ScriptPaths(
    private val root: File,
) {
    private val config by lazy { read() }
    val fingerprint by lazy {
        navigationDigest((root.path + "\u0000" + Json.encodeToString(config)).encodeToByteArray())
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun read(): ScriptConfig.Options? {
        val path =
            listOf("tsconfig.json", "jsconfig.json")
                .map { root.resolve(it).toPath() }
                .firstOrNull { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) } ?: return null
        return try {
            val bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(262145) }
            if (bytes.size > 262144) return null
            val json =
                Json {
                    ignoreUnknownKeys = true
                    allowComments = true
                    allowTrailingComma = true
                }
            val model = json.decodeFromString<ScriptConfig>(bytes.decodeToString().removePrefix("\uFEFF"))
            model.compilerOptions.takeIf { model.extends == null }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun resolve(module: String): File? {
        val options = config ?: return null
        val paths = options.paths
        val pattern =
            paths.keys.firstOrNull { it == module } ?: paths.keys
                .filter { key ->
                    key.count { it == '*' } == 1 && module.length >= key.length - 1 &&
                        module.startsWith(key.substringBefore('*')) && module.endsWith(key.substringAfter('*'))
                }.maxByOrNull { it.indexOf('*') } ?: return null
        val part =
            if ('*' in pattern) {
                module.removePrefix(pattern.substringBefore('*')).removeSuffix(pattern.substringAfter('*'))
            } else {
                ""
            }
        val value = paths.getValue(pattern).singleOrNull() ?: return null
        val mapped = root.resolve(options.baseUrl ?: ".").resolve(value.replace("*", part)).normalize()
        return mapped.takeIf { it.toPath().startsWith(root.toPath().normalize()) }
    }
}
