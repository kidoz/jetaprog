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
import java.io.File

@Serializable
internal data class TerminalLocation(
    val directory: String,
    val label: String? = null,
    val persistentId: String? = null,
)

@Serializable
internal data class TerminalLocations(
    val tabs: List<TerminalLocation> = emptyList(),
    val active: Int = 0,
)

@Serializable
internal data class WorkspaceRecovery(
    val terminals: TerminalLocations = TerminalLocations(),
)

/** A terminal snapshot is a list of places, never a sequence of instructions or captured output. */
internal fun TerminalState.locations(): TerminalLocations =
    TerminalLocations(
        tabs.map { tab ->
            TerminalLocation(
                tab.directorySource ?: tab.reportedDirectory ?: tab.workingDirectory,
                tab.customName,
                tab.persistentId,
            )
        },
        activeTabIndex,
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
