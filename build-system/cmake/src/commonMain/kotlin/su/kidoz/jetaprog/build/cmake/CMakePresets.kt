package su.kidoz.jetaprog.build.cmake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

public data class CMakeConfigurePreset(
    val name: String,
    val displayName: String? = null,
    val generator: String? = null,
    val binaryDir: String? = null,
    val cacheVariables: Map<String, String> = emptyMap(),
    val environment: Map<String, String> = emptyMap(),
    val toolchainFile: String? = null,
    val inherits: List<String> = emptyList(),
    val hidden: Boolean = false,
    val conditionSatisfied: Boolean = true,
)

public data class CMakeBuildPreset(
    val name: String,
    val displayName: String? = null,
    val configurePreset: String? = null,
    val configuration: String? = null,
    val targets: List<String> = emptyList(),
    val inherits: List<String> = emptyList(),
    val hidden: Boolean = false,
)

public data class CMakeTestPreset(
    val name: String,
    val displayName: String? = null,
    val configurePreset: String? = null,
    val configuration: String? = null,
    val inherits: List<String> = emptyList(),
    val hidden: Boolean = false,
)

public data class CMakePresetCatalog(
    val configurePresets: Map<String, CMakeConfigurePreset> = emptyMap(),
    val buildPresets: Map<String, CMakeBuildPreset> = emptyMap(),
    val testPresets: Map<String, CMakeTestPreset> = emptyMap(),
) {
    public val availableConfigurePresets: List<CMakeConfigurePreset>
        get() = configurePresets.values.filter { !it.hidden && it.conditionSatisfied }.sortedBy { it.name }

    public fun resolveConfigure(name: String): CMakeConfigurePreset? =
        resolveChain(name, { configurePresets[it] }, { it.inherits }, { child, parent ->
            child.copy(
                displayName = child.displayName ?: parent.displayName,
                generator = child.generator ?: parent.generator,
                binaryDir = child.binaryDir ?: parent.binaryDir,
                cacheVariables = parent.cacheVariables + child.cacheVariables,
                environment = parent.environment + child.environment,
                toolchainFile = child.toolchainFile ?: parent.toolchainFile,
                conditionSatisfied = child.conditionSatisfied && parent.conditionSatisfied,
            )
        })

    public fun resolveBuild(name: String): CMakeBuildPreset? =
        resolveChain(name, { buildPresets[it] }, { it.inherits }, { child, parent ->
            child.copy(
                displayName = child.displayName ?: parent.displayName,
                configurePreset = child.configurePreset ?: parent.configurePreset,
                configuration = child.configuration ?: parent.configuration,
                targets = child.targets.ifEmpty { parent.targets },
            )
        })

    public fun resolveTest(name: String): CMakeTestPreset? =
        resolveChain(name, { testPresets[it] }, { it.inherits }, { child, parent ->
            child.copy(
                displayName = child.displayName ?: parent.displayName,
                configurePreset = child.configurePreset ?: parent.configurePreset,
                configuration = child.configuration ?: parent.configuration,
            )
        })

    public fun configureBinaryDir(
        preset: CMakeConfigurePreset,
        sourceDir: String,
        environment: Map<String, String> = emptyMap(),
    ): String {
        val raw = preset.binaryDir ?: "\${sourceDir}"
        val env = preset.environment + environment
        val expanded =
            raw
                .replace("\${sourceDir}", sourceDir)
                .replace("\${sourceDirName}", File(sourceDir).name)
                .replace("\${presetName}", preset.name)
                .replace(Regex("""${'$'}penv\{([^}]+)\}""")) { match -> System.getenv(match.groupValues[1]).orEmpty() }
                .replace(Regex("""${'$'}env\{([^}]+)\}""")) { match -> env[match.groupValues[1]].orEmpty() }
        return File(expanded).let { if (it.isAbsolute) it else File(sourceDir, it.path) }.normalize().path
    }

    private fun <T> resolveChain(
        name: String,
        lookup: (String) -> T?,
        parentsOf: (T) -> List<String>,
        merge: (T, T) -> T,
        visiting: MutableSet<String> = mutableSetOf(),
    ): T? {
        if (!visiting.add(name)) return null
        val value = lookup(name)
        if (value == null) {
            visiting.remove(name)
            return null
        }
        val resolvedParents = mutableListOf<T>()
        for (parent in parentsOf(value)) {
            if (parent in visiting) {
                visiting.remove(name)
                return null
            }
            val resolved = resolveChain(parent, lookup, parentsOf, merge, visiting)
            if (resolved == null && lookup(parent) != null) {
                visiting.remove(name)
                return null
            }
            if (resolved != null) resolvedParents.add(resolved)
        }
        visiting.remove(name)
        var current: T = value
        for (parent in resolvedParents) current = merge(current, parent)
        return current
    }
}

public object CMakePresets {
    private val json = Json { ignoreUnknownKeys = true }

    private fun JsonObject.stringOrNull(key: String): String? = get(key).stringOrNull()

    /** Parse preset documents ordered from lowest to highest precedence (Presets before UserPresets). */
    public fun parse(
        documents: List<String>,
        sourceDir: String,
    ): CMakePresetCatalog {
        var catalog = CMakePresetCatalog()
        val visited = mutableSetOf<String>()
        for (document in documents) {
            catalog = merge(catalog, parseDocument(document, sourceDir, visited))
        }
        return catalog
    }

    private fun parseDocument(
        document: String,
        sourceDir: String,
        visited: MutableSet<String>,
    ): CMakePresetCatalog {
        val root =
            runCatching { json.parseToJsonElement(document).jsonObject }.getOrNull() ?: return CMakePresetCatalog()
        val key = root.hashCode().toString() + sourceDir + document.length
        if (!visited.add(key)) return CMakePresetCatalog()
        val included =
            root.arrayOrNull("include").orEmpty().mapNotNull { element ->
                val relative = element.stringOrNull() ?: return@mapNotNull null
                val file = File(relative).let { if (it.isAbsolute) it else File(sourceDir, it.path) }
                if (!file.isFile) return@mapNotNull null
                runCatching { parseDocument(file.readText(), sourceDir, visited) }.getOrNull()
            }
        val base = included.fold(CMakePresetCatalog(), ::merge)
        return merge(
            base,
            CMakePresetCatalog(
                configurePresets = parseList(root, "configurePresets", ::parseConfigure).associateBy { it.name },
                buildPresets = parseList(root, "buildPresets", ::parseBuild).associateBy { it.name },
                testPresets = parseList(root, "testPresets", ::parseTest).associateBy { it.name },
            ),
        )
    }

    private fun merge(
        a: CMakePresetCatalog,
        b: CMakePresetCatalog,
    ): CMakePresetCatalog =
        CMakePresetCatalog(
            configurePresets = a.configurePresets + b.configurePresets,
            buildPresets = a.buildPresets + b.buildPresets,
            testPresets = a.testPresets + b.testPresets,
        )

    private fun <T> parseList(
        root: JsonObject,
        key: String,
        parser: (JsonObject) -> T?,
    ): List<T> = root.arrayOrNull(key).orEmpty().mapNotNull { (it as? JsonObject)?.let(parser) }

    private fun parseConfigure(obj: JsonObject): CMakeConfigurePreset? {
        val name = obj.stringOrNull("name") ?: return null
        val cache =
            (obj["cacheVariables"] as? JsonObject)
                .orEmpty()
                .mapNotNull { (key, value) ->
                    when (value) {
                        is JsonObject -> value["value"]?.stringOrNull()?.let { key to it }
                        is JsonPrimitive -> value.stringOrNull()?.let { key to it }
                        else -> null
                    }
                }.toMap()
        val env =
            (obj["environment"] as? JsonObject)
                .orEmpty()
                .mapNotNull { (key, value) ->
                    value.stringOrNull()?.let { key to it }
                }.toMap()
        val condition = obj["condition"] as? JsonObject
        val conditionOk =
            condition?.let { cond ->
                when (val type = cond.stringOrNull("type")) {
                    "equals", "notEquals" -> {
                        val lhs = expandSimple(cond.stringOrNull("lhs").orEmpty())
                        val rhs = expandSimple(cond.stringOrNull("rhs").orEmpty())
                        if (type == "equals") lhs == rhs else lhs != rhs
                    }

                    else -> {
                        true
                    }
                }
            } ?: true
        return CMakeConfigurePreset(
            name = name,
            displayName = obj.stringOrNull("displayName"),
            generator = obj.stringOrNull("generator"),
            binaryDir = obj.stringOrNull("binaryDir"),
            cacheVariables = cache,
            environment = env,
            toolchainFile = obj.stringOrNull("toolchainFile"),
            inherits = stringList(obj["inherits"]),
            hidden = (obj["hidden"] as? JsonPrimitive)?.contentOrNull.toBoolean(),
            conditionSatisfied = conditionOk,
        )
    }

    private fun parseBuild(obj: JsonObject): CMakeBuildPreset? {
        val name = obj.stringOrNull("name") ?: return null
        return CMakeBuildPreset(
            name = name,
            displayName = obj.stringOrNull("displayName"),
            configurePreset = obj.stringOrNull("configurePreset"),
            configuration = obj.stringOrNull("configuration"),
            targets = stringList(obj["targets"]),
            inherits = stringList(obj["inherits"]),
            hidden = (obj["hidden"] as? JsonPrimitive)?.contentOrNull.toBoolean(),
        )
    }

    private fun parseTest(obj: JsonObject): CMakeTestPreset? {
        val name = obj.stringOrNull("name") ?: return null
        return CMakeTestPreset(
            name = name,
            displayName = obj.stringOrNull("displayName"),
            configurePreset = obj.stringOrNull("configurePreset"),
            configuration = obj.stringOrNull("configuration"),
            inherits = stringList(obj["inherits"]),
            hidden = (obj["hidden"] as? JsonPrimitive)?.contentOrNull.toBoolean(),
        )
    }

    private fun stringList(element: JsonElement?): List<String> =
        when (element) {
            is JsonArray -> element.mapNotNull { it.stringOrNull() }
            is JsonPrimitive -> element.stringOrNull()?.let(::listOf).orEmpty()
            else -> emptyList()
        }

    private fun JsonObject.arrayOrNull(key: String): JsonArray? = get(key) as? JsonArray

    private fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun expandSimple(value: String): String =
        value.replace("\${hostSystemName}", System.getProperty("os.name").orEmpty())
}
