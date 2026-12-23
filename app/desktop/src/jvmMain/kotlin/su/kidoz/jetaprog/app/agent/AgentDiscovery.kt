package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.platform.PlatformType
import su.kidoz.jetaprog.platform.currentPlatform
import su.kidoz.jetaprog.settings.storage.ideHomeDirectory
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

/** Second line when Claude launches through the adapter because `claude` was not found. */
internal const val CLAUDE_FALLBACK_DETAIL: String = "Adapter only. The claude CLI was not found."

/** Second line when the Codex CLI is not on the search path. */
internal const val CODEX_MISSING_DETAIL: String = "codex was not found."

/** Second line when a CLI is present and `npx` is not. */
internal const val NPX_MISSING_DETAIL: String = "Needs npx."

/** Second line when the Grok CLI is not on the search path. */
internal const val GROK_MISSING_DETAIL: String = "grok was not found."

/** Second line when the Kimi CLI is not on the search path. */
internal const val KIMI_MISSING_DETAIL: String = "kimi was not found."

/** Second line when the ZCode app is present and the ACP bridge is not. */
internal const val ZCODE_BRIDGE_DETAIL: String = "App found. Needs zcode-acp-server."

/** Second line when the ZCode app is not installed. */
internal const val ZCODE_APP_MISSING_DETAIL: String = "The ZCode app was not found."

/** Command copied for the ZCode bridge. The IDE does not run it. */
internal const val ZCODE_INSTALL_COMMAND: String = "npm install -g zcode-acp-server"

/** Shown after the ZCode install command is copied. */
internal const val ZCODE_INSTALL_COPIED_NOTICE: String = "Copied the ZCode bridge install command."

/** Shown when the ZCode install command could not be copied. */
internal const val ZCODE_INSTALL_COPY_FAILED_NOTICE: String = "Could not copy the install command."

private const val CLAUDE_ACP_PACKAGE: String = "@agentclientprotocol/claude-agent-acp@0.119.2"
private const val CLAUDE_ALLOW_BYPASS_ENV: String = "ALLOW_BYPASS"
private const val CODEX_ACP_PACKAGE: String = "@agentclientprotocol/codex-acp@2.17.0"
private const val REGISTRY = "--registry=https://registry.npmjs.org/"
internal const val DEFAULT_CLAUDE_ADAPTER = "npx -y $REGISTRY $CLAUDE_ACP_PACKAGE"

internal fun AgentLaunch.stdioConfig(projectPath: String): StdioAgentConfig {
    if (File(command.first()).nameWithoutExtension.lowercase() != "npx") {
        return StdioAgentConfig(command, projectPath, environment)
    }
    val directory = ideHomeDirectory().resolve("adapters/npm").canonicalFile
    check(
        !directory.startsWith(File(projectPath).canonicalFile),
    ) { "The adapter directory must be outside the workspace." }
    check(
        directory.isDirectory || directory.mkdirs() || directory.isDirectory,
    ) { "Cannot prepare the adapter directory." }
    val config = directory.resolve("user.npmrc")
    if (!config.exists()) config.createNewFile()
    return StdioAgentConfig(command, directory.path, environment + ("NPM_CONFIG_USERCONFIG" to config.path))
}

private const val ZCODE_BUNDLE: String = "/Applications/ZCode.app/Contents/Resources/glm/zcode.cjs"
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
}

/**
 * One installed agent the panel can launch over ACP.
 *
 * @property id Stable id stored with the chat.
 * @property label Name shown on the agent chip.
 * @property command Program and arguments. Paths are absolute when discovery found them.
 * @property environment Variables for this process, such as the installed CLI the adapter should run.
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
    launch: AgentLaunch,
) {
    private class Preference(
        val id: String?,
    )

    private var pending: Preference? = null

    /** Last resolved launch, or the configured fallback before discovery. */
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
        pending?.let { launch = defaultLaunch(it.id, installed, launch) }
        return launch
    }
}

/**
 * The fallback Claude launch used when `claude` is not installed.
 *
 * [command] is split on whitespace. Discovery replaces this when the binary is present.
 */
internal fun legacyClaudeLaunch(command: String = DEFAULT_CLAUDE_ADAPTER): AgentLaunch =
    AgentLaunch(
        id = CLAUDE_AGENT_ID,
        label = "Claude",
        command = command.split(Regex("\\s+")).filter { it.isNotBlank() },
        environment = mapOf(CLAUDE_ALLOW_BYPASS_ENV to "1"),
    )

/**
 * One row of the agent catalog, including an agent that cannot launch yet.
 *
 * @property id Stable id stored with the chat.
 * @property label Name shown on the menu row.
 * @property detail The discovered path, or the reason this agent cannot launch.
 * @property launch Process to start when the row is chosen. Null when the row cannot switch.
 * @property countsAsInstalled When true, [launch] is an installation the scan found on disk.
 * @property installCommand Command the Install action copies. Null when the row has no install action.
 * @property warning When true, [detail] is the Claude adapter fallback.
 */
public data class AgentCatalogEntry(
    val id: String,
    val label: String,
    val detail: String,
    val launch: AgentLaunch? = null,
    val countsAsInstalled: Boolean = false,
    val installCommand: String? = null,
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
    )

internal fun List<AgentCatalogEntry>.installedLaunches(): List<AgentLaunch> =
    mapNotNull { entry -> if (entry.countsAsInstalled) entry.launch else null }

/**
 * Agents whose launch files exist.
 *
 * The search walks [path], then [extraDirectories]. Both built-in adapters
 * work without npm. ZCode is included when its bundled CLI and `zcode-acp-server` both exist.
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
 * A missing `claude` stays selectable through the npx adapter. Other missing tools stay visible
 * and cannot launch. Nothing is downloaded and no process is started.
 */
internal fun discoverAgentCatalog(
    path: String? = System.getenv("PATH"),
    pathSeparator: String = File.pathSeparator,
    extraDirectories: List<String> = EXTRA_AGENT_DIRECTORIES,
    fileExists: (String) -> Boolean = { candidate -> File(candidate).isFile },
    zcodeBin: String? = System.getenv("ZCODE_BIN"),
    claudeAdapter: String? = null,
    codexAdapter: String? = null,
): List<AgentCatalogEntry> {
    val directories = agentSearchDirectories(path, pathSeparator, extraDirectories)
    val npx = resolveExecutable("npx", directories, fileExists)
    val claude = resolveExecutable("claude", directories, fileExists)
    val standalone = resolveExecutable("claude-agent-acp", directories, fileExists)
    val codex = resolveExecutable("codex", directories, fileExists)
    val grok = resolveExecutable("grok", directories, fileExists)
    val kimi = resolveExecutable("kimi", directories, fileExists)
    val zcodeCli =
        zcodeBin?.takeIf { it.isNotBlank() && fileExists(it) }
            ?: ZCODE_BUNDLE.takeIf(fileExists)
    val bridge = resolveExecutable("zcode-acp-server", directories, fileExists)
    return listOf(
        claudeCatalogEntry(npx, claude, standalone, claudeAdapter),
        codexCatalogEntry(npx, codex, codexAdapter),
        commandCatalogEntry(GROK_AGENT_ID, "Grok", grok, listOf("agent", "stdio"), GROK_MISSING_DETAIL),
        commandCatalogEntry(KIMI_AGENT_ID, "Kimi", kimi, listOf("acp"), KIMI_MISSING_DETAIL),
        zcodeCatalogEntry(zcodeCli, bridge),
    )
}

private fun claudeCatalogEntry(
    npx: String?,
    claude: String?,
    standalone: String?,
    preference: String?,
): AgentCatalogEntry {
    if (claude == null && (preference == "text" || preference == "native")) {
        return AgentCatalogEntry(CLAUDE_AGENT_ID, "Claude", "The requested adapter requires the claude CLI.")
    }
    if (preference == "text" && claude != null) {
        return AgentCatalogEntry(
            id = CLAUDE_AGENT_ID,
            label = "Claude",
            detail = "Text preview · $claude",
            launch = AgentLaunch(CLAUDE_AGENT_ID, "Claude", listOf(claude), backend = AgentBackend.CLAUDE_TEXT),
            countsAsInstalled = true,
            warning = true,
        )
    }
    if (standalone != null && preference != "npm" && preference != "native") {
        val env = claude?.let { mapOf("CLAUDE_CODE_EXECUTABLE" to it) }.orEmpty()
        return AgentCatalogEntry(
            id = CLAUDE_AGENT_ID,
            label = "Claude",
            detail = standalone,
            launch = AgentLaunch(CLAUDE_AGENT_ID, "Claude", listOf(standalone), env),
            countsAsInstalled = true,
        )
    }
    if (claude != null && preference != "npm") {
        return AgentCatalogEntry(
            id = CLAUDE_AGENT_ID,
            label = "Claude",
            detail = claude,
            launch = AgentLaunch(CLAUDE_AGENT_ID, "Claude", listOf(claude), backend = AgentBackend.CLAUDE_NATIVE),
            countsAsInstalled = true,
        )
    }
    if (npx != null && claude != null) {
        return AgentCatalogEntry(
            id = CLAUDE_AGENT_ID,
            label = "Claude",
            detail = claude,
            launch =
                AgentLaunch(
                    id = CLAUDE_AGENT_ID,
                    label = "Claude",
                    command = listOf(npx, "-y", REGISTRY, CLAUDE_ACP_PACKAGE),
                    environment =
                        mapOf(
                            "CLAUDE_CODE_EXECUTABLE" to claude,
                            CLAUDE_ALLOW_BYPASS_ENV to "1",
                        ),
                ),
            countsAsInstalled = true,
        )
    }
    if (claude == null) {
        return AgentCatalogEntry(
            id = CLAUDE_AGENT_ID,
            label = "Claude",
            detail = CLAUDE_FALLBACK_DETAIL,
            launch = legacyClaudeLaunch(),
            warning = true,
        )
    }
    return AgentCatalogEntry(id = CLAUDE_AGENT_ID, label = "Claude", detail = NPX_MISSING_DETAIL)
}

private fun codexCatalogEntry(
    npx: String?,
    codex: String?,
    preference: String?,
): AgentCatalogEntry {
    if (codex != null && preference != "npm") {
        return AgentCatalogEntry(
            id = CODEX_AGENT_ID,
            label = "Codex",
            detail = "App Server · $codex",
            launch = AgentLaunch(CODEX_AGENT_ID, "Codex", listOf(codex), backend = AgentBackend.CODEX_APP_SERVER),
            countsAsInstalled = true,
        )
    }
    if (npx != null && codex != null) {
        return AgentCatalogEntry(
            id = CODEX_AGENT_ID,
            label = "Codex",
            detail = codex,
            launch =
                AgentLaunch(
                    id = CODEX_AGENT_ID,
                    label = "Codex",
                    command = listOf(npx, "-y", REGISTRY, CODEX_ACP_PACKAGE),
                    environment = mapOf("CODEX_PATH" to codex),
                ),
            countsAsInstalled = true,
        )
    }
    val detail = if (codex == null) CODEX_MISSING_DETAIL else NPX_MISSING_DETAIL
    return AgentCatalogEntry(id = CODEX_AGENT_ID, label = "Codex", detail = detail)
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
    zcodeCli: String?,
    bridge: String?,
): AgentCatalogEntry {
    if (zcodeCli != null && bridge != null) {
        return AgentCatalogEntry(
            id = ZCODE_AGENT_ID,
            label = "ZCode",
            detail = bridge,
            launch =
                AgentLaunch(
                    id = ZCODE_AGENT_ID,
                    label = "ZCode",
                    command = listOf(bridge),
                    environment = mapOf("ZCODE_BIN" to zcodeCli),
                ),
            countsAsInstalled = true,
        )
    }
    if (zcodeCli != null) {
        return AgentCatalogEntry(
            id = ZCODE_AGENT_ID,
            label = "ZCode",
            detail = ZCODE_BRIDGE_DETAIL,
            installCommand = ZCODE_INSTALL_COMMAND,
        )
    }
    return AgentCatalogEntry(id = ZCODE_AGENT_ID, label = "ZCode", detail = ZCODE_APP_MISSING_DETAIL)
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
    fallback: AgentLaunch,
): AgentLaunch? {
    if (agentId.isNullOrBlank() || agentId == CLAUDE_AGENT_ID) {
        return installed.firstOrNull { it.id == CLAUDE_AGENT_ID } ?: fallback
    }
    return installed.firstOrNull { it.id == agentId }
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
 * A desktop launch can omit user and package manager directories from PATH. Even an absolute npx needs
 * the discovery directories on its PATH for the `#!/usr/bin/env node` shebang.
 */
internal fun StdioAgentConfig.withAgentSearchPath(
    path: String? = System.getenv("PATH"),
    extraDirectories: List<String> = EXTRA_AGENT_DIRECTORIES,
): StdioAgentConfig {
    if (File.pathSeparatorChar != ':' || "PATH" in environment) return this
    val directories = agentSearchDirectories(path, File.pathSeparator, extraDirectories)
    // ProcessBuilder looks up the bare npx in the Claude fallback using the parent's PATH.
    val executable =
        if (command.firstOrNull() == "npx") resolveExecutable("npx", directories) { File(it).isFile } else null
    return copy(
        command = if (executable == null) command else listOf(executable) + command.drop(1),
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
