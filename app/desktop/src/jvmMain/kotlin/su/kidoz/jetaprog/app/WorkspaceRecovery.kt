package su.kidoz.jetaprog.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.agent.forUserData
import su.kidoz.jetaprog.app.agent.projectUserData
import su.kidoz.jetaprog.app.terminal.PersistentShell
import su.kidoz.jetaprog.app.terminal.localPath
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.project.state.PanelLayout
import java.io.File

internal enum class SplitTool(
    val label: String,
) {
    AGENT("Agent"),
    TERMINAL("Terminal"),
    DIFF("Diff"),
    BROWSER("Browser"),
}

@Serializable
internal data class WorkspaceSplit(
    val tool: SplitTool? = null,
    val below: Boolean = false,
    val percent: Int = 50,
    val group: ToolPair? = null,
) {
    // Older layouts carry just the first tool. Keep that representation for single tools.
    val panes: ToolPane? get() = group ?: tool?.let(::ToolLeaf)

    operator fun contains(item: SplitTool): Boolean = item in panes?.tools.orEmpty()

    fun withPanes(panes: ToolPane?): WorkspaceSplit =
        copy(tool = panes?.tools?.firstOrNull(), group = panes as? ToolPair)
}

@Serializable
internal data class SavedLayout(
    val name: String,
    val split: WorkspaceSplit,
    val panels: PanelLayout,
    val docked: Boolean,
)

@Serializable
internal data class TerminalLocation(
    val directory: String,
    val label: String? = null,
    val persistentId: String? = null,
    val navigationId: String =
        java.util.UUID
            .randomUUID()
            .toString(),
)

@Serializable
internal data class TerminalLocations(
    val tabs: List<TerminalLocation> = emptyList(),
    val active: Int = 0,
)

@Serializable
internal data class WorkspaceRecovery(
    val split: WorkspaceSplit = WorkspaceSplit(),
    val layouts: List<SavedLayout> = emptyList(),
    val terminals: TerminalLocations = TerminalLocations(),
    val diffRoot: String? = null,
    val diffPath: String? = null,
    val diffStaged: Boolean = false,
    val jumps: JumpHistory = JumpHistory(),
    val templates: List<WorkflowTemplate> = emptyList(),
    val workflowHistory: List<WorkflowRun> = emptyList(),
) {
    fun saveLayout(layout: SavedLayout): WorkspaceRecovery =
        copy(layouts = layouts.filterNot { it.name.equals(layout.name, true) } + layout)
}

/** A terminal snapshot is a list of places, never a sequence of instructions or captured output. */
internal fun TerminalState.locations(): TerminalLocations =
    TerminalLocations(
        tabs.filterNot { it.remote }.map { tab ->
            TerminalLocation(
                tab.directorySource ?: tab.reportedDirectory ?: tab.workingDirectory,
                tab.customName,
                tab.persistentId,
                tab.navigationId,
            )
        },
        activeTabIndex - tabs.take(activeTabIndex.coerceAtLeast(0)).count { it.remote },
    )

/** Only restore existing local directories. A missing worktree falls back to the project. */
internal suspend fun TerminalLocations.validated(projectPath: String): TerminalLocations =
    withContext(Dispatchers.IO) {
        val safe =
            tabs.map { tab ->
                val folder =
                    runCatching {
                        localPath(tab.directory)?.toFile()?.takeIf { it.isAbsolute && it.isDirectory }?.canonicalPath
                    }.getOrNull()
                TerminalLocation(
                    folder ?: projectPath,
                    tab.label?.take(128),
                    tab.persistentId?.takeIf(PersistentShell::valid),
                    tab.navigationId,
                )
            }
        TerminalLocations(safe, active.coerceIn(0, safe.lastIndex.coerceAtLeast(0)))
    }

/** Kept in private user storage. A repository cannot supply restored shell paths or saved layouts. */
internal class WorkspaceRecoveryStore(
    private val projectPath: String,
    fileSystem: FileSystem,
    private val folder: File = projectUserData(projectPath),
) {
    private val files = fileSystem.forUserData()
    private val path = folder.resolve("workspace-recovery.json").path
    private val json =
        Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    private val mutex = Mutex()
    val state = MutableStateFlow(WorkspaceRecovery())

    suspend fun load() {
        if (!files.exists(path)) return
        try {
            val saved = json.decodeFromString<WorkspaceRecovery>(files.readText(path).getOrThrow())
            state.value = saved.copy(terminals = saved.terminals.validated(projectPath))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Recover editor and agent state independently of a missing or damaged sidecar.
        }
    }

    suspend fun save(): Boolean =
        mutex.withLock {
            val snapshot = state.value
            if (snapshot == WorkspaceRecovery() && !files.exists(path)) return@withLock true
            if (!files.exists(folder.path) && files.createDirectory(folder.path).isFailure) return@withLock false
            files.writeText(path, json.encodeToString(snapshot)).isSuccess
        }
}
