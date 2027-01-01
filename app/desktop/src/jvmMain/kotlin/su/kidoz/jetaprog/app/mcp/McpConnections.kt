package su.kidoz.jetaprog.app.mcp

import su.kidoz.jetaprog.acp.protocol.EnvVariable
import su.kidoz.jetaprog.acp.protocol.HttpHeader
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.settings.model.McpServerConfig
import su.kidoz.jetaprog.settings.model.McpTransport
import java.net.URI

internal val mcpInspection =
    setOf(
        LANGUAGE_BATCH,
        "read_file",
        "list_directory",
        "project_info",
        "git_status",
        "get_diagnostics",
        "run_inspection",
        "search_text",
        "search_symbol",
        "build_status",
    ) + navigationTools.keys + languageTools.keys + insightTools.keys
internal val mcpJava = setOf("validate_java", "java_quick_fix", "java_quick_fix_batch")
internal val mcpMandatoryReviews = setOf("rename_symbol", "edit_files", RESTART) + languageEdits.keys
internal val mcpActions = setOf("write_file", "debug", "run_configurations", "run_gradle_task") + mcpMandatoryReviews
internal val mcpResources =
    setOf("jetaprog://project/context", "jetaprog://editor/active", JAVA_SKILL_URI) + databaseContext
internal val mcpEntries = mcpInspection + mcpJava + mcpActions + mcpResources + mcpDatabaseTools

internal fun McpServerConfig.issue(): String? =
    when {
        name.isBlank() || name != name.trim() || name.equals("jetaprog", true) -> {
            "Choose a unique, non-reserved name."
        }

        workingDirectory != null || autoStart -> {
            "Remove legacy working directory and auto-start options."
        }

        transport == McpTransport.STDIO -> {
            if (command.isBlank()) "Enter an executable." else null
        }

        transport != McpTransport.HTTP -> {
            "Unsupported transport. Choose stdio or HTTP."
        }

        !validEndpoint(url) -> {
            "Use HTTPS or loopback HTTP without user info, query or fragment."
        }

        tokenVariable.isNotEmpty() && !tokenVariable.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) -> {
            "Enter an environment variable name."
        }

        else -> {
            null
        }
    }

private fun validEndpoint(url: String): Boolean {
    val endpoint = runCatching { URI(url) }.getOrNull() ?: return false
    return endpoint.host != null && endpoint.rawUserInfo == null && endpoint.rawQuery == null &&
        endpoint.rawFragment == null && (
            endpoint.scheme == "https" ||
                (endpoint.scheme == "http" && endpoint.host in setOf("localhost", "127.0.0.1", "[::1]"))
        )
}

/** In-memory approvals for one open checkout. No setting can grant itself permission. */
public class McpConnections internal constructor(
    private val effective: () -> Map<String, McpServerConfig>,
    private val environment: (String) -> String? = System::getenv,
) {
    private val trusted = mutableMapOf<String, McpServerConfig>()
    private var sent = emptyMap<String, McpServerConfig>()
    private var pending = emptyMap<String, McpServerConfig>()
    private var http: Boolean? = null

    @Synchronized
    internal fun approve(
        id: String,
        config: McpServerConfig,
        allow: Boolean,
    ) {
        if (allow && config == effective()[id] && config.enabled && config.issue() == null) {
            trusted[id] = config
        } else {
            trusted.remove(id)
        }
        sent = sent - id
        pending = pending - id
    }

    @Synchronized
    internal fun status(
        id: String,
        config: McpServerConfig,
    ): String {
        val entries = effective()
        if (!config.enabled) return "Disabled"
        if (entries[id] != config) return "Apply changes or review the overriding scope"
        config.issue()?.let { return it }
        if (entries.values.count { it.enabled && it.name.equals(config.name, true) } != 1) return "Duplicate name"
        if (trusted[id] != config) return "Needs approval"
        if (config.transport == McpTransport.HTTP) {
            if (http == false) return "HTTP unsupported by agent"
            if (config.tokenVariable.isNotBlank() && token(config) == null) return "Token unavailable"
        }
        return if (sent[id] == config) "Sent to agent" else "Approved for next session"
    }

    private fun token(config: McpServerConfig): String? =
        environment(config.tokenVariable)?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }

    @Synchronized
    internal fun isTrusted(
        id: String,
        config: McpServerConfig,
    ): Boolean = trusted[id] == config

    @Synchronized
    internal fun sessionReady() {
        sent = pending
        pending = emptyMap()
    }

    @Synchronized
    internal fun resolve(supportsHttp: Boolean): List<McpServer> {
        val entries = effective()
        http = supportsHttp
        sent = emptyMap()
        pending = emptyMap()
        trusted.entries.removeIf { (id, value) -> entries[id] != value }
        val servers = mutableListOf<McpServer>()
        for ((id, config) in entries) {
            if (trusted[id] != config || !config.enabled || config.issue() != null) continue
            if (entries.values.count { it.enabled && it.name.equals(config.name, true) } != 1) continue
            when (config.transport) {
                McpTransport.STDIO -> {
                    servers +=
                        McpServer.Stdio(
                            config.name,
                            config.command,
                            config.args,
                            config.env.map { EnvVariable(it.key, it.value) },
                        )
                }

                McpTransport.HTTP -> {
                    if (!supportsHttp) continue
                    val headers =
                        if (config.tokenVariable.isBlank()) {
                            emptyList()
                        } else {
                            val secret = token(config) ?: continue
                            listOf(HttpHeader("Authorization", "Bearer $secret"))
                        }
                    servers += McpServer.Http(config.name, config.url, headers)
                }

                else -> {
                    continue
                }
            }
            pending = pending + (id to config)
        }
        return servers
    }
}
