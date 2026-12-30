package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.platform.filesystem.FileSystem

@Serializable
private data class SavedParallelWorkspace(
    val project: String,
    val batch: ParallelBatch?,
)

/** Local metadata only. The session host independently verifies membership of every checkout with Git. */
internal class ParallelWorkspaceStore(
    private val files: FileSystem,
    private val project: String,
) {
    private val directory = "$project/.jetaprog"
    private val path = "$directory/agent-parallel.json"
    private val json = Json { ignoreUnknownKeys = true }
    private val writes = Mutex()

    suspend fun load(): ParallelBatch? {
        return try {
            if (!files.exists(path)) return null
            val saved = json.decodeFromString<SavedParallelWorkspace>(files.readText(path).getOrThrow())
            val group = saved.batch ?: return null
            val slots = group.slots
            group.takeIf {
                saved.project == project && group.prompt.isNotBlank() && group.commit.isNotBlank() &&
                    slots.size in 2..3 && slots.distinctBy { it.tree.path }.size == slots.size &&
                    slots.all { it.tree.path.isNotBlank() && it.option.approach.isNotBlank() && it.attempt > 0 }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    /** Read the latest state under the lock so a late autosave cannot undo a reset. */
    suspend fun save(latest: () -> ParallelBatch?): Boolean =
        writes.withLock {
            try {
                val value = SavedParallelWorkspace(project, latest())
                if (!files.exists(directory)) files.createDirectory(directory).getOrThrow()
                files.writeText(path, json.encodeToString(value)).getOrThrow()
                true
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                false
            }
        }
}

/** Rebind only the original single prompt. A later turn can share a record id. */
internal fun ParallelBatch.reconnect(host: AgentSessionHost): ParallelBatch {
    val restored =
        slots.map { slot ->
            val entry =
                host.worktrees.value.singleOrNull {
                    it.tree.path == slot.tree.path && it.tree.branch == slot.tree.branch
                }
            val owner = entry?.session
            val current = owner?.state?.value
            val user = current?.turns?.filterIsInstance<Turn.User>()?.singleOrNull()
            val phase = if (slot.phase.busy) RunPhase.STOPPED else slot.phase
            when {
                owner == null || current == null -> {
                    if (slot.record != null) slot.copy(phase = RunPhase.CLOSED) else slot.copy(phase = phase)
                }

                slot.record == null || slot.record != current.activeRecordId || user?.id != slot.userId ||
                    user == null || user.text != slot.prompt(prompt) || current.agent?.id != slot.option.agent.id -> {
                    slot.copy(phase = RunPhase.CLOSED, problem = "Original conversation unavailable.")
                }

                else -> {
                    slot.copy(phase = phase, identity = owner.parallelIdentity, generation = owner.workflowGeneration)
                }
            }
        }
    val choice =
        preferred?.takeIf { path ->
            restored.any { it.tree.path == path && it.phase == RunPhase.DONE && it.identity != null }
        }
    return copy(slots = restored, preferred = choice)
}
