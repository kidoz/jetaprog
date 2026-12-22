package su.kidoz.jetaprog.plugins.java.spring

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * A configuration property published by a Spring Boot dependency.
 */
public data class SpringConfigProperty(
    /** Full dotted key, e.g. `spring.datasource.url`. */
    val name: String,
    /** Declared Java type of the value, when known. */
    val type: String? = null,
    /** Human-readable description from the configuration metadata. */
    val description: String? = null,
    /** Default value rendered as text, when declared. */
    val defaultValue: String? = null,
    val deprecation: String? = null,
    val hints: Map<String, String?> = emptyMap(),
)

/**
 * Index of Spring Boot configuration keys.
 *
 * Keys come from `META-INF/spring-configuration-metadata.json` files inside the
 * dependency jars on the workspace classpath — the same source Spring's own tooling
 * uses — plus a small built-in set of common keys so completion works before the
 * build import provides a classpath.
 */
public class SpringConfigMetadataIndex(
    private val boot: Boolean = true,
    private val micronaut: Boolean = false,
) {
    private fun defaults(): Map<String, SpringConfigProperty> =
        buildMap {
            if (boot) putAll(builtinProperties())
            if (micronaut) {
                put(
                    "micronaut.application.name",
                    SpringConfigProperty("micronaut.application.name", "java.lang.String"),
                )
                put("micronaut.server.port", SpringConfigProperty("micronaut.server.port", "int"))
            }
        }

    private val mutex = Mutex()

    @Volatile
    private var properties: Map<String, SpringConfigProperty> = defaults()
    private var loadedFiles = emptyList<Triple<String, Long, Long>>()

    /**
     * Loads metadata from any classpath jars not read yet. Cheap when the classpath
     * is unchanged.
     */
    public suspend fun ensureLoaded(classpathJars: List<String>): Unit =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val files =
                    classpathJars.distinct().flatMap { path ->
                        val file = File(path)
                        if (file.isDirectory) METADATA_ENTRIES.map(file::resolve) else listOf(file)
                    }
                val stamps = files.map { Triple(it.path, it.lastModified(), it.length()) }
                if (stamps == loadedFiles) return@withLock
                val collected = mutableMapOf<String, SpringConfigProperty>()
                files.forEach { file ->
                    if (file.name.endsWith(".json") && file.isFile && file.length() <= MAX_BYTES) {
                        runCatching { file.readText() }.getOrNull()?.let { parseMetadata(it, collected) }
                    } else {
                        collectFromJar(file.path, collected)
                    }
                }
                properties = defaults() + collected
                loadedFiles = stamps
            }
        }

    /**
     * All known configuration properties.
     */
    public fun allProperties(): List<SpringConfigProperty> = properties.values.toList()

    /**
     * The property with the exact dotted key, or null.
     */
    public fun find(name: String): SpringConfigProperty? = properties[name]

    /**
     * Properties whose key starts with the given text.
     */
    public fun withPrefix(prefix: String): List<SpringConfigProperty> =
        properties.values.filter { it.name.startsWith(prefix) }.sortedBy { it.name }

    private fun collectFromJar(
        jarPath: String,
        into: MutableMap<String, SpringConfigProperty>,
    ) {
        val file = File(jarPath)
        if (!file.isFile || !jarPath.endsWith(".jar")) return
        try {
            ZipFile(file).use { zip ->
                for (entryName in METADATA_ENTRIES) {
                    val entry = zip.getEntry(entryName) ?: continue
                    if (entry.size !in 0..MAX_BYTES) continue
                    val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                    parseMetadata(text, into)
                }
            }
        } catch (_: IOException) {
            // Unreadable or malformed jar: skip, other jars still contribute keys
        }
    }

    private fun parseMetadata(
        text: String,
        into: MutableMap<String, SpringConfigProperty>,
    ) {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return
        val declared = (root["properties"] as? JsonArray).orEmpty()
        for (element in declared) {
            val property = element as? JsonObject ?: continue
            val name = property.string("name") ?: continue
            if (name !in into) {
                into[name] =
                    SpringConfigProperty(
                        name = name,
                        deprecation =
                            (property["deprecation"] as? JsonObject)?.let {
                                listOfNotNull(
                                    it.string("reason"),
                                    it.string("replacement"),
                                ).joinToString(" ").ifBlank { "Deprecated" }
                            },
                        type = property.string("type"),
                        description = property.string("description"),
                        defaultValue = (property["defaultValue"] as? JsonPrimitive)?.content,
                    )
            }
        }
        for (element in (root["hints"] as? JsonArray).orEmpty()) {
            val hint = element as? JsonObject ?: continue
            val key = hint.string("name") ?: continue
            val property = into[key] ?: continue
            val values =
                (hint["values"] as? JsonArray).orEmpty().mapNotNull { item ->
                    val value = item as? JsonObject ?: return@mapNotNull null
                    value.string("value")?.let { it to value.string("description") }
                }
            if (values.isNotEmpty()) into[key] = property.copy(hints = property.hints + values)
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.content

    private companion object {
        const val MAX_BYTES = 8_388_608L
        val METADATA_ENTRIES =
            listOf(
                "META-INF/spring-configuration-metadata.json",
                "META-INF/additional-spring-configuration-metadata.json",
            )

        fun builtinProperties(): Map<String, SpringConfigProperty> =
            listOf(
                SpringConfigProperty("server.port", "java.lang.Integer", "Server HTTP port.", "8080"),
                SpringConfigProperty(
                    "server.servlet.context-path",
                    "java.lang.String",
                    "Context path of the application.",
                ),
                SpringConfigProperty("spring.application.name", "java.lang.String", "Application name."),
                SpringConfigProperty(
                    "spring.profiles.active",
                    "java.util.List",
                    "Comma-separated list of active profiles.",
                ),
                SpringConfigProperty("spring.config.import", "java.util.List", "Import additional config data."),
                SpringConfigProperty("spring.datasource.url", "java.lang.String", "JDBC URL of the database."),
                SpringConfigProperty(
                    "spring.datasource.username",
                    "java.lang.String",
                    "Login username of the database.",
                ),
                SpringConfigProperty(
                    "spring.datasource.password",
                    "java.lang.String",
                    "Login password of the database.",
                ),
                SpringConfigProperty(
                    "spring.datasource.driver-class-name",
                    "java.lang.String",
                    "Fully qualified name of the JDBC driver.",
                ),
                SpringConfigProperty(
                    "spring.jpa.hibernate.ddl-auto",
                    "java.lang.String",
                    "DDL mode (none, validate, update, create, create-drop).",
                ),
                SpringConfigProperty(
                    "spring.jpa.show-sql",
                    "java.lang.Boolean",
                    "Whether to enable SQL logging.",
                    "false",
                ),
                SpringConfigProperty("logging.level.root", "java.lang.String", "Root logging level."),
                SpringConfigProperty(
                    "management.endpoints.web.exposure.include",
                    "java.util.Set",
                    "Endpoint IDs that should be exposed, or '*' for all.",
                ),
            ).associateBy { it.name }
    }
}
