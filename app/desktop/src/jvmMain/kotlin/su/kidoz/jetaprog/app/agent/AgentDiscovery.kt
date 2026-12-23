package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.platform.PlatformType
import su.kidoz.jetaprog.platform.currentPlatform
import java.io.File

/** Id stored for a Claude chat. Older records leave this blank and still launch Claude. */
internal const val CLAUDE_AGENT_ID: String = "claude"

/** Id stored for a Codex chat. */
internal const val CODEX_AGENT_ID: String = "codex"

/** Id stored for a Grok chat. */
internal const val GROK_AGENT_ID: String = "grok"

/** Id stored for a Kimi chat. */
internal const val KIMI_AGENT_ID: String = "kimi"

/** Id stored for a ZCode chat. */
internal const val ZCODE_AGENT_ID: String = "zcode"

/** Shown when a turn is running in the chat being switched. */
internal const val AGENT_BUSY_NOTICE: String = "Finish the running task before changing the agent."

/** Shown when the other checkout still has a turn running. */
internal const val AGENT_OTHER_BUSY_NOTICE: String =
    "Finish the running task in the other checkout before changing the agent."

internal const val CLAUDE_MISSING_DETAIL = "claude was not found."
internal const val CODEX_MISSING_DETAIL = "codex was not found."
internal const val GROK_MISSING_DETAIL = "grok was not found."
internal const val KIMI_MISSING_DETAIL = "kimi was not found."
internal const val ZCODE_APP_MISSING_DETAIL = "Install ZCode or set ZCODE_BIN to its CLI."
internal const val ZCODE_NODE_MISSING_DETAIL = "The ZCode bundle requires Node.js on PATH."

private val EXTRA_AGENT_DIRECTORIES =
    extraAgentDirectories(currentPlatform().type, System.getProperty("user.home"), System.getenv("APPDATA"))

/** Desktop launchers can omit the native Claude installer and package manager directories from PATH. */
internal fun extraAgentDirectories(
    platform: PlatformType,
    home: String?,
    appData: String?,
): List<String> =
    buildList {
        home?.let(::File)?.takeIf { it.isAbsolute }?.let { add(it.resolve(".local/bin").path) }
        if (platform == PlatformType.WINDOWS) {
            appData?.let(::File)?.takeIf { it.isAbsolute }?.let { add(it.resolve("npm").path) }
        } else {
            add("/opt/homebrew/bin")
            add("/usr/local/bin")
            if (platform == PlatformType.LINUX) add("/home/linuxbrew/.linuxbrew/bin")
        }
    }

/** Transport selected by discovery. Provider CLI commands are never interpreted as ACP servers. */
public enum class AgentBackend {
    EXTERNAL_ACP,
    CODEX_APP_SERVER,
    CLAUDE_NATIVE,
    CLAUDE_TEXT,
    ZCODE_APP_SERVER,
}

/**
 * One installed agent the panel can launch over ACP.
 *
 * @property id Stable id stored with the chat.
 * @property label Name shown on the agent chip.
 * @property command Program and arguments. Paths are absolute when discovery found them.
 * @property environment Variables for this process, such as the installed CLI the adapter should run.
 * @property backend Protocol used to communicate with this executable.
 */
public data class AgentLaunch(
    val id: String,
    val label: String,
    val command: List<String>,
    val environment: Map<String, String> = emptyMap(),
    val backend: AgentBackend = AgentBackend.EXTERNAL_ACP,
)

/**
 * The agent a new chat uses. A linked checkout can inherit the choice before discovery.
 */
public class AgentChoice(
    launch: AgentLaunch = AgentLaunch(CLAUDE_AGENT_ID, "Claude", emptyList()),
) {
    private class Preference(
        val id: String?,
    )

    private var pending: Preference? = null

    /** Last resolved launch. An empty command stays idle until discovery succeeds. */
    public var launch: AgentLaunch = launch
        set(value) {
            pending = null
            field = value
        }

    /** Preserve the preference while the project opens without looking for executables. */
    internal fun prefer(id: String?) {
        pending = Preference(id)
    }

    /** A worktree may open before Main has ever shown the agent menu. */
    internal fun forWorktree(): AgentChoice = AgentChoice(launch).also { it.pending = pending }

    internal fun resolve(installed: List<AgentLaunch>): AgentLaunch {
        if (pending != null || launch.command.isEmpty()) {
            val selected = defaultLaunch(pending?.id, installed, launch)
            if (selected.command.isNotEmpty()) launch = selected
        }
        return launch
    }
}

/**
 * One row of the agent catalog, including an agent that cannot launch yet.
 *
 * @property id Stable id stored with the chat.
 * @property label Name shown on the menu row.
 * @property detail The discovered path, or the reason this agent cannot launch.
 * @property launch Process to start when the row is chosen. Null when the row cannot switch.
 * @property countsAsInstalled When true, [launch] is an installation the scan found on disk.
 * @property warning Whether to highlight a preview or restricted profile.
 */
public data class AgentCatalogEntry(
    val id: String,
    val label: String,
    val detail: String,
    val launch: AgentLaunch? = null,
    val countsAsInstalled: Boolean = false,
    val warning: Boolean = false,
)

/** Desktop discovery may touch network-mounted directories on the search path. */
internal suspend fun scanAgentCatalog(): List<AgentCatalogEntry> =
    withContext(Dispatchers.IO) {
        configuredAgentCatalog()
    }

internal fun configuredAgentCatalog(): List<AgentCatalogEntry> =
    discoverAgentCatalog(
        claudeAdapter = System.getenv("JETAPROG_CLAUDE_ADAPTER"),
        codexAdapter = System.getenv("JETAPROG_CODEX_ADAPTER"),
        zcodeAdapter = System.getenv("JETAPROG_ZCODE_ADAPTER"),
    )

internal fun List<AgentCatalogEntry>.installedLaunches(): List<AgentLaunch> =
    mapNotNull { entry -> if (entry.countsAsInstalled) entry.launch else null }

/**
 * Agents whose launch files exist.
 *
 * The search walks [path], then [extraDirectories].
 * Nothing is downloaded and no process is started.
 */
internal fun discoverInstalledAgents(
    path: String? = System.getenv("PATH"),
    pathSeparator: String = File.pathSeparator,
    extraDirectories: List<String> = EXTRA_AGENT_DIRECTORIES,
    fileExists: (String) -> Boolean = { candidate -> File(candidate).isFile },
    zcodeBin: String? = System.getenv("ZCODE_BIN"),
): List<AgentLaunch> =
    discoverAgentCatalog(path, pathSeparator, extraDirectories, fileExists, zcodeBin).installedLaunches()

/**
 * Claude, Codex, Grok, Kimi, and ZCode, in that order, with a detail for every row.
 *
 * Discovery only examines paths. Missing tools stay visible and disabled.
 */
internal fun discoverAgentCatalog(
    path: String? = System.getenv("PATH"),
    pathSeparator: String = File.pathSeparator,
    extraDirectories: List<String> = EXTRA_AGENT_DIRECTORIES,
    fileExists: (String) -> Boolean = { candidate -> File(candidate).isFile },
    zcodeBin: String? = System.getenv("ZCODE_BIN"),
    claudeAdapter: String? = null,
    codexAdapter: String? = null,
    zcodeAdapter: String? = null,
): List<AgentCatalogEntry> {
    val directories = agentSearchDirectories(path, pathSeparator, extraDirectories)

    fun find(name: String) = resolveExecutable(name, directories, fileExists)
    val claude = find("claude")
    val codex = find("codex")
    val grok = find("grok")
    val kimi = find("kimi")
    return listOf(
        claudeCatalogEntry(claude, find("claude-agent-acp"), claudeAdapter),
        if (codexAdapter.isNullOrBlank() || codexAdapter == "native") {
            embeddedEntry(CODEX_AGENT_ID, "Codex", codex, AgentBackend.CODEX_APP_SERVER, CODEX_MISSING_DETAIL)
        } else {
            AgentCatalogEntry(CODEX_AGENT_ID, "Codex", "Unset JETAPROG_CODEX_ADAPTER to use App Server.")
        },
        commandCatalogEntry(GROK_AGENT_ID, "Grok", grok, listOf("agent", "stdio"), GROK_MISSING_DETAIL),
        commandCatalogEntry(KIMI_AGENT_ID, "Kimi", kimi, listOf("acp"), KIMI_MISSING_DETAIL),
        zcodeCatalogEntry(zcodeBin, zcodeAdapter, ::find, fileExists),
    )
}

private fun claudeCatalogEntry(
    claude: String?,
    standalone: String?,
    preference: String?,
): AgentCatalogEntry {
    if (preference == "standalone") {
        if (standalone == null) return AgentCatalogEntry(CLAUDE_AGENT_ID, "Claude", "claude-agent-acp was not found.")
        val env = claude?.let { mapOf("CLAUDE_CODE_EXECUTABLE" to it) }.orEmpty()
        val launch = AgentLaunch(CLAUDE_AGENT_ID, "Claude", listOf(standalone), env)
        return AgentCatalogEntry(launch.id, launch.label, standalone, launch, countsAsInstalled = true)
    }
    val backend =
        when (preference) {
            null, "", "native" -> AgentBackend.CLAUDE_NATIVE

            "text" -> AgentBackend.CLAUDE_TEXT

            else -> return AgentCatalogEntry(
                CLAUDE_AGENT_ID,
                "Claude",
                "Unset JETAPROG_CLAUDE_ADAPTER to use Claude Code.",
            )
        }
    return embeddedEntry(CLAUDE_AGENT_ID, "Claude", claude, backend, CLAUDE_MISSING_DETAIL)
}

private fun embeddedEntry(
    id: String,
    label: String,
    executable: String?,
    backend: AgentBackend,
    missing: String,
): AgentCatalogEntry {
    if (executable == null) return AgentCatalogEntry(id, label, missing)
    val detail =
        when (backend) {
            AgentBackend.CLAUDE_TEXT -> "Text preview · $executable"
            AgentBackend.CODEX_APP_SERVER -> "App Server · $executable"
            else -> executable
        }
    return AgentCatalogEntry(
        id,
        label,
        detail,
        AgentLaunch(id, label, listOf(executable), backend = backend),
        countsAsInstalled = true,
        warning = backend == AgentBackend.CLAUDE_TEXT,
    )
}

private fun commandCatalogEntry(
    id: String,
    label: String,
    executable: String?,
    arguments: List<String>,
    missingDetail: String,
): AgentCatalogEntry {
    if (executable == null) {
        return AgentCatalogEntry(id = id, label = label, detail = missingDetail)
    }
    val command = listOf(executable) + arguments
    return AgentCatalogEntry(
        id = id,
        label = label,
        detail = command.joinToString(" "),
        launch = AgentLaunch(id = id, label = label, command = command),
        countsAsInstalled = true,
    )
}

private fun zcodeCatalogEntry(
    explicitCli: String?,
    preference: String?,
    find: (String) -> String?,
    exists: (String) -> Boolean,
): AgentCatalogEntry {
    fun missing(detail: String) = AgentCatalogEntry(ZCODE_AGENT_ID, "ZCode", detail)
    val cli =
        if (!explicitCli.isNullOrBlank()) {
            if (!File(explicitCli).isAbsolute || !exists(explicitCli)) {
                return missing("Set ZCODE_BIN to an absolute path to the installed CLI.")
            }
            explicitCli
        } else {
            val executable = find("zcode")
            val bundle =
                executable
                    ?.takeIf {
                        it.endsWith(".exe", true)
                    }?.let { File(File(it).parentFile, "resources/glm/zcode.cjs").path }
            bundle?.takeIf(exists) ?: executable ?: zcodeBundles().firstOrNull(exists)
                ?: return missing(ZCODE_APP_MISSING_DETAIL)
        }
    if (preference == "bridge") {
        val bridge = find("zcode-acp-server") ?: return missing("Unset JETAPROG_ZCODE_ADAPTER to use built-in ZCode.")
        val launch = AgentLaunch(ZCODE_AGENT_ID, "ZCode", listOf(bridge), mapOf("ZCODE_BIN" to cli))
        return AgentCatalogEntry(launch.id, launch.label, bridge, launch, countsAsInstalled = true)
    }
    if (!preference.isNullOrBlank() && preference != "native") return missing("Unknown JETAPROG_ZCODE_ADAPTER.")
    val entry = File(cli)
    val command =
        if (entry.extension.lowercase() in setOf("js", "cjs", "mjs")) {
            listOf(find("node") ?: return missing(ZCODE_NODE_MISSING_DETAIL), cli)
        } else {
            listOf(cli)
        }
    val environment = mutableMapOf<String, String>()
    if (command.size == 2) {
        val directory = entry.absoluteFile.parentFile
        val config =
            listOf(
                directory.resolve("provider/zcode-builtin.json"),
                directory.parentFile?.resolve("config/provider/zcode-builtin.json"),
            ).filterNotNull().firstOrNull { exists(it.path) }
                ?: return missing("ZCode provider configuration was not found beside the CLI.")
        environment["ZCODE_BUILTIN_PROVIDER_CONFIG_FILE"] = config.path
    }
    val launch = AgentLaunch(ZCODE_AGENT_ID, "ZCode", command, environment, AgentBackend.ZCODE_APP_SERVER)
    return AgentCatalogEntry(
        launch.id,
        launch.label,
        "Built-in preview · $cli",
        launch,
        countsAsInstalled = true,
        warning = true,
    )
}

private fun zcodeBundles(): List<String> =
    buildList {
        add("/Applications/ZCode.app/Contents/Resources/glm/zcode.cjs")
        add("/opt/ZCode/resources/glm/zcode.cjs")
        System.getenv("LOCALAPPDATA")?.let { add(File(it, "Programs/ZCode/resources/glm/zcode.cjs").path) }
        System.getenv("ProgramFiles")?.let { add(File(it, "ZCode/resources/glm/zcode.cjs").path) }
    }

/**
 * The launch for a new chat.
 *
 * A saved id that is installed wins. Otherwise Claude wins when it is installed. Otherwise the
 * first installed agent wins, then [fallback].
 */
internal fun defaultLaunch(
    agentId: String?,
    installed: List<AgentLaunch>,
    fallback: AgentLaunch,
): AgentLaunch {
    val saved = agentId?.takeIf { it.isNotBlank() }
    if (saved != null) {
        installed.firstOrNull { it.id == saved }?.let { return it }
    }
    return installed.firstOrNull { it.id == CLAUDE_AGENT_ID } ?: installed.firstOrNull() ?: fallback
}

/**
 * The launch for a saved chat.
 *
 * A blank id means Claude. An explicit id that is not installed returns null so the chat is not
 * opened on a different agent.
 */
internal fun restoredLaunch(
    agentId: String?,
    installed: List<AgentLaunch>,
): AgentLaunch? {
    val owner = agentId?.takeIf { it.isNotBlank() } ?: CLAUDE_AGENT_ID
    return installed.firstOrNull { it.id == owner }
}

/** The chip label for a stored agent id, including one that is no longer installed. */
internal fun agentLabel(agentId: String?): String =
    when (agentId) {
        null, "", CLAUDE_AGENT_ID -> "Claude"
        CODEX_AGENT_ID -> "Codex"
        GROK_AGENT_ID -> "Grok"
        KIMI_AGENT_ID -> "Kimi"
        ZCODE_AGENT_ID -> "ZCode"
        else -> agentId
    }

/** Notice shown when a saved chat's agent is no longer installed. */
internal fun agentUnavailableNotice(label: String): String = "$label is not installed."

/**
 * Scripts may need an interpreter outside the desktop launcher PATH.
 */
internal fun StdioAgentConfig.withAgentSearchPath(
    path: String? = System.getenv("PATH"),
    extraDirectories: List<String> = EXTRA_AGENT_DIRECTORIES,
): StdioAgentConfig {
    if (File.pathSeparatorChar != ':' || "PATH" in environment) return this
    val directories = agentSearchDirectories(path, File.pathSeparator, extraDirectories)
    return copy(
        environment = environment + ("PATH" to directories.joinToString(File.pathSeparator)),
    )
}

internal fun agentSearchDirectories(
    path: String?,
    separator: String,
    extras: List<String>,
): List<String> {
    val listed =
        path
            .orEmpty()
            .split(separator)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    return (listed + extras).distinct()
}

internal fun resolveExecutable(
    name: String,
    directories: List<String>,
    fileExists: (String) -> Boolean,
): String? {
    // npm can put a POSIX script alongside the Windows command wrapper.
    val fileNames =
        if (File.separatorChar == '\\') {
            listOf("$name.exe", "$name.cmd", name)
        } else {
            listOf(name, "$name.exe", "$name.cmd")
        }
    for (directory in directories) {
        for (fileName in fileNames) {
            val candidate = File(directory, fileName).path
            if (fileExists(candidate)) return candidate
        }
    }
    return null
}
