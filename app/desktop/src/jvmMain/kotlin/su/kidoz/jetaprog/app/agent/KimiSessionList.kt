package su.kidoz.jetaprog.app.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.SessionInfo
import su.kidoz.jetaprog.platform.process.ProcessConfig
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import java.time.Instant

private const val KIMI_LIST_TIMEOUT_MS = 10_000L
private val kimiJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class KimiSummary(
    val id: String,
    val workDir: String,
    val title: String? = null,
    val updatedAt: Long? = null,
    val archived: Boolean = false,
)

/**
 * Kimi 2.10 lists CLI and ACP sessions separately but loads either ID over ACP.
 * Only query the selected Kimi executable and checkout. Null indicates an unavailable CLI listing.
 */
internal suspend fun AgentLaunch.kimiCliSessions(
    cwd: String,
    processes: ProcessExecutor,
): List<SessionInfo>? {
    if (id != KIMI_AGENT_ID || command.size != 2 || command.last() != "acp") return emptyList()
    val cli = StdioAgentConfig(command, cwd, environment).withAgentSearchPath()
    val config =
        ProcessConfig(
            command = listOf(cli.command.first(), "session", "list", "--cwd", cwd, "--json"),
            workingDirectory = cwd,
            environment = cli.environment,
            timeoutMillis = KIMI_LIST_TIMEOUT_MS,
        )
    val result = processes.executeRaw(config).getOrNull()?.takeIf { it.isSuccess } ?: return null
    val summaries =
        try {
            kimiJson.decodeFromString<List<KimiSummary>>(result.stdout)
        } catch (_: SerializationException) {
            return null
        }
    return summaries.filterNot { it.archived }.map { item ->
        SessionInfo(
            sessionId = item.id,
            cwd = item.workDir,
            title = item.title?.takeIf { it.isNotBlank() } ?: "Kimi CLI · ${item.id.takeLast(8)}",
            updatedAt = item.updatedAt?.let { Instant.ofEpochMilli(it).toString() },
        )
    }
}
