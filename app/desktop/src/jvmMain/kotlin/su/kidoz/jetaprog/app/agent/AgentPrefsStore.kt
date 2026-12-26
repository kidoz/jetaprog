package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.platform.filesystem.FileSystem

/**
 * The persisted agent preferences for a project.
 *
 * @property permissions Per-kind authorization policies.
 * @property modelId The model last chosen before models were stored per agent.
 *   It belongs to [agentId], or to Claude when the agent was not saved.
 * @property docked Whether the surface was last docked.
 * @property agentId The agent a new chat launches. Null for preferences saved before the picker.
 * @property modelIds The model last chosen for each agent id. Empty for older preference files.
 * @property configModelIds Confirmed ACP model choices for new chats, keyed by agent.
 * @property desktopAlerts Whether the project may show agent alerts outside JetaProg.
 * @property taskPanelVisible Whether the perspective showed its task panel beside the transcript.
 */
public data class AgentPrefs(
    val permissions: Map<PermissionKind, PermissionPolicy>,
    val modelId: String?,
    val docked: Boolean,
    val agentId: String? = null,
    val modelIds: Map<String, String> = emptyMap(),
    val taskPanelVisible: Boolean = true,
    val configModelIds: Map<String, String> = emptyMap(),
    val desktopAlerts: Boolean = false,
)

@Serializable
private data class AgentPrefsDto(
    val read: String = PermissionPolicy.AUTO.name,
    val edit: String = PermissionPolicy.ASK.name,
    val run: String = PermissionPolicy.ASK.name,
    val modelId: String? = null,
    val docked: Boolean = false,
    val agentId: String? = null,
    val modelIds: Map<String, String> = emptyMap(),
    val taskPanelVisible: Boolean = true,
    val configModelIds: Map<String, String> = emptyMap(),
    val desktopAlerts: Boolean = false,
)

/**
 * Persists preferences under the IDE user directory. Legacy checkout files may supply
 * presentation defaults but cannot grant permissions or choose an executable agent.
 *
 * @param fileSystem The file system used to read and write the prefs file.
 * @param projectPath The project root.
 */
public class AgentPrefsStore(
    fileSystem: FileSystem,
    private val projectPath: String,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }
    private val fileSystem = fileSystem.forUserData()
    private val dir = projectUserData(projectPath).path
    private val file = "$dir/agent-prefs.json"

    /** Loads preferences, falling back to defaults when absent or unreadable. */
    public suspend fun load(): AgentPrefs {
        val dto =
            try {
                if (fileSystem.exists(file)) {
                    json.decodeFromString(AgentPrefsDto.serializer(), fileSystem.readText(file).getOrThrow())
                } else {
                    legacyDefaults()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AgentPrefsDto(read = PermissionPolicy.ASK.name)
            }
        return AgentPrefs(
            permissions =
                mapOf(
                    PermissionKind.READ to policyOf(dto.read),
                    PermissionKind.EDIT to policyOf(dto.edit),
                    PermissionKind.RUN to policyOf(dto.run),
                ),
            modelId = dto.modelId,
            docked = dto.docked,
            agentId = dto.agentId,
            modelIds = dto.modelIds,
            configModelIds = dto.configModelIds,
            taskPanelVisible = dto.taskPanelVisible,
            desktopAlerts = dto.desktopAlerts,
        )
    }

    private suspend fun legacyDefaults(): AgentPrefsDto {
        val legacy = "$projectPath/.jetaprog/agent-prefs.json"
        if (!fileSystem.exists(legacy)) return AgentPrefsDto()
        val previous = json.decodeFromString(AgentPrefsDto.serializer(), fileSystem.readText(legacy).getOrThrow())
        return AgentPrefsDto(
            modelId = previous.modelId,
            modelIds = previous.modelIds,
            docked = previous.docked,
            taskPanelVisible = previous.taskPanelVisible,
            read = previous.read,
            edit = if (policyOf(previous.edit) == PermissionPolicy.NEVER) previous.edit else PermissionPolicy.ASK.name,
            run = if (policyOf(previous.run) == PermissionPolicy.NEVER) previous.run else PermissionPolicy.ASK.name,
        )
    }

    /** Persists [prefs], ignoring any I/O failure. */
    public suspend fun save(prefs: AgentPrefs) {
        try {
            if (!fileSystem.exists(dir)) fileSystem.createDirectory(dir).getOrThrow()
            val dto =
                AgentPrefsDto(
                    read = prefs.permissions.policyName(PermissionKind.READ),
                    edit = prefs.permissions.policyName(PermissionKind.EDIT),
                    run = prefs.permissions.policyName(PermissionKind.RUN),
                    modelId = prefs.modelId,
                    docked = prefs.docked,
                    agentId = prefs.agentId,
                    modelIds = prefs.modelIds,
                    configModelIds = prefs.configModelIds,
                    taskPanelVisible = prefs.taskPanelVisible,
                    desktopAlerts = prefs.desktopAlerts,
                )
            fileSystem.writeText(file, json.encodeToString(AgentPrefsDto.serializer(), dto)).getOrThrow()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the current in-memory selection when preference storage is unavailable.
        }
    }

    private fun Map<PermissionKind, PermissionPolicy>.policyName(kind: PermissionKind): String =
        (this[kind] ?: PermissionPolicy.ASK).name

    private fun policyOf(name: String): PermissionPolicy =
        runCatching { PermissionPolicy.valueOf(name) }.getOrDefault(PermissionPolicy.ASK)
}
