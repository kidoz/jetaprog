package su.kidoz.jetaprog.app.agent

import java.io.File

private const val MAC_ENTRY = "Contents/Resources/glm/zcode.cjs"
private const val DESKTOP_ENTRY = "resources/glm/zcode.cjs"
private const val BUILTIN_CONFIG = "ZCODE_BUILTIN_PROVIDER_CONFIG_FILE"

/** Resolve the application as a complete installation. Never run its graphical launcher as a CLI. */
internal fun zcodeCatalogEntry(
    explicitCli: String?,
    preference: String?,
    find: (String) -> String?,
    exists: (String) -> Boolean,
): AgentCatalogEntry {
    fun missing(detail: String) = AgentCatalogEntry(ZCODE_AGENT_ID, "ZCode", detail)
    val desktopOnly = preference == "desktop"
    if (!preference.isNullOrBlank() && preference !in setOf("native", "bridge", "desktop")) {
        return missing("Unknown JETAPROG_ZCODE_ADAPTER.")
    }
    val cli =
        if (!explicitCli.isNullOrBlank()) {
            resolveEntry(explicitCli, exists)
                ?: return missing("Set ZCODE_BIN to an absolute path to ZCode Desktop or its CLI.")
        } else {
            val installed = zcodeBundles().firstOrNull(exists)
            val path = find("zcode")?.let { resolveEntry(it, exists) }
            when {
                desktopOnly -> installed ?: path?.takeIf { it.endsWith("zcode.cjs") }
                preference.isNullOrBlank() && installed?.let { desktopRuntime(File(it), exists) } != null -> installed
                else -> path ?: installed
            } ?: return missing(ZCODE_APP_MISSING_DETAIL)
        }
    if (preference == "bridge") {
        val bridge = find("zcode-acp-server") ?: return missing("Unset JETAPROG_ZCODE_ADAPTER to use built-in ZCode.")
        val launch = AgentLaunch(ZCODE_AGENT_ID, "ZCode", listOf(bridge), mapOf("ZCODE_BIN" to cli))
        return AgentCatalogEntry(launch.id, launch.label, bridge, launch, countsAsInstalled = true)
    }
    val entry = File(cli)
    val script = entry.extension.lowercase() in setOf("js", "cjs", "mjs")
    val runtime = if (script) desktopRuntime(entry, exists) else null
    if (desktopOnly && runtime == null) return missing("ZCode Desktop runtime not found. Check ZCODE_BIN.")
    val environment = mutableMapOf<String, String>()
    val command =
        if (script) {
            val executable = runtime ?: find("node") ?: return missing(ZCODE_NODE_MISSING_DETAIL)
            val directory = entry.absoluteFile.parentFile
            val config =
                listOfNotNull(
                    directory.resolve("provider/zcode-builtin.json"),
                    directory.parentFile?.resolve("config/provider/zcode-builtin.json"),
                ).firstOrNull { exists(it.path) }
                    ?: return missing("ZCode provider configuration was not found beside the CLI.")
            environment[BUILTIN_CONFIG] = config.path
            if (runtime != null) environment["ELECTRON_RUN_AS_NODE"] = "1"
            listOf(executable, cli)
        } else {
            listOf(cli)
        }
    val launch = AgentLaunch(ZCODE_AGENT_ID, "ZCode", command, environment, AgentBackend.ZCODE_APP_SERVER)
    val detail = if (runtime == null) "ZCode CLI · $cli" else "ZCode Desktop · $runtime"
    return AgentCatalogEntry(launch.id, launch.label, detail, launch, countsAsInstalled = true)
}

private fun resolveEntry(
    path: String,
    exists: (String) -> Boolean,
): String? {
    val file = File(path)
    if (!file.isAbsolute) return null
    if (file.extension.equals("app", true)) return file.resolve(MAC_ENTRY).path.takeIf(exists)
    if (!exists(path)) return null
    val directory = file.parentFile ?: return null
    if (directory.name == "MacOS" && file.name == "ZCode") {
        val contents = directory.parentFile ?: return null
        return contents.resolve("Resources/glm/zcode.cjs").path.takeIf(exists)
    }
    if (file.name.lowercase() in setOf("zcode", "zcode.exe")) {
        val script = directory.resolve(DESKTOP_ENTRY).path
        if (exists(script)) return script
        if (exists(directory.resolve("resources/app.asar").path)) return null
    }
    return path
}

private fun desktopRuntime(
    entry: File,
    exists: (String) -> Boolean,
): String? {
    if (entry.name != "zcode.cjs") return null
    val directory = entry.parentFile ?: return null
    val resources = directory.parentFile ?: return null
    val root = resources.parentFile ?: return null
    if (directory.name != "glm" || !exists(directory.resolve(".node-bundle-meta.json").path)) return null
    val names =
        when (resources.name) {
            // The main executable registers the CLI and every MCP child as a foreground app.
            "Resources" -> listOf("Frameworks/ZCode Helper.app/Contents/MacOS/ZCode Helper", "MacOS/ZCode")

            "resources" -> listOf("ZCode.exe", "zcode.exe", "zcode", "ZCode")

            else -> return null
        }
    return names.map { root.resolve(it).path }.firstOrNull(exists)
}

private fun zcodeBundles(): List<String> =
    buildList {
        add("/Applications/ZCode.app/$MAC_ENTRY")
        System.getProperty("user.home")?.let { add(File(it, "Applications/ZCode.app/$MAC_ENTRY").path) }
        add("/opt/ZCode/$DESKTOP_ENTRY")
        add("/opt/zcode/$DESKTOP_ENTRY")
        System.getenv("LOCALAPPDATA")?.let { add(File(it, "Programs/ZCode/$DESKTOP_ENTRY").path) }
        System.getenv("ProgramFiles")?.let { add(File(it, "ZCode/$DESKTOP_ENTRY").path) }
    }
