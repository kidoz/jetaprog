package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.JvmFileSystem
import java.io.File
import java.nio.file.Files
import java.util.UUID

/** Role of a persisted conversation message. */
public enum class AgentHistoryRole {
    USER,
    AGENT,
}

/**
 * One text message of a persisted agent conversation.
 *
 * @property role Who sent the message.
 * @property text The message text.
 * @property id The user-turn id when [role] is USER, so a checkpoint can find the message again.
 *   Null for agent text and for records saved before turn ids were stored.
 */
@Serializable
public data class AgentHistoryMessage(
    val role: AgentHistoryRole,
    val text: String,
    val id: String? = null,
)

/**
 * One file captured for a message checkpoint.
 *
 * @property path Absolute path inside the project.
 * @property existed Whether the file was on disk.
 * @property content The file text, or null when [existed] is false.
 */
@Serializable
public data class AgentCheckpointFile(
    val path: String,
    val existed: Boolean,
    val content: String? = null,
)

/**
 * File baselines for one user message.
 *
 * @property turnId The user turn this checkpoint belongs to.
 * @property files The first recorded contents of files written at this message.
 * @property commandRan Whether a command ran during this message.
 */
@Serializable
public data class AgentMessageCheckpoint(
    val turnId: String,
    val files: List<AgentCheckpointFile> = emptyList(),
    val commandRan: Boolean = false,
)

/** Pending file review metadata. File contents and executable approvals are not replayed. */
@Serializable
public data class AgentPendingReview(
    /** Absolute file path used to open the review. */
    val path: String,
    /** File name shown in the review. */
    val fileName: String,
    /** Parent path shown under the file name. */
    val parent: String,
)

/**
 * A persisted agent conversation.
 *
 * The file stores the conversation text and the message checkpoints Restore uses.
 * Tool cards, diff cards, and approvals stay out of the file.
 *
 * @property id Stable identifier (also the file name).
 * @property title Short display title, derived from the first user message.
 * @property projectPath Workspace root the conversation belonged to.
 * @property savedAtEpochMillis Last update time.
 * @property agentSessionId The ACP session identifier, used to reload the agent's
 *   conversation context. Null for records saved before this was tracked.
 * @property messages The transcript, oldest first.
 * @property addedLines Lines added across the session's diffs at the last save.
 * @property removedLines Lines removed across the session's diffs at the last save.
 * @property status Settled outcome of the last save. The open chat overlays a live status.
 * @property goal The session objective, when one was set. Null for older records.
 * @property checkpoints File baselines for each user message, oldest first.
 * @property checkpointDisk File states a later restore still recognizes as the agent's writes.
 * @property agentId The agent that owned this conversation. Null for records saved before the
 *   agent picker. Those chats launch Claude.
 */
@Serializable
public data class AgentSessionRecord(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Agent session",
    val projectPath: String = "",
    val savedAtEpochMillis: Long = 0,
    val agentSessionId: String? = null,
    val messages: List<AgentHistoryMessage> = emptyList(),
    val addedLines: Int = 0,
    val removedLines: Int = 0,
    val status: AgentSessionStatus = AgentSessionStatus.IDLE,
    val goal: AgentGoal? = null,
    val checkpoints: List<AgentMessageCheckpoint> = emptyList(),
    val checkpointDisk: List<AgentCheckpointFile> = emptyList(),
    val agentId: String? = null,
    /** Files still requiring review; empty for records predating persistent review. */
    val pendingReviews: List<AgentPendingReview> = emptyList(),
    /** Last visible failure, retained when reopening the conversation. */
    val failure: String? = null,
    /** Whether execution stopped before normal completion, independently of pending review. */
    val interrupted: Boolean = false,
    /** File decisions and references to this record's existing checkpoint disk entries. */
    val reviewRevisions: Map<String, AgentReviewBookmark> = emptyMap(),
    /** Most recent provider usage report. Older or unsupported conversations have none. */
    val usage: AgentUsageReport? = null,
    /** Local branch awaiting its first independent agent session. */
    val branch: Boolean = false,
)

/**
 * Display-only progress for a single file. Indices always refer to the same conversation record.
 *
 * @property kept True after Keep, false after Revert, absent before the first decision.
 * @property reviewed Checkpoint after the last file decision.
 * @property feedback Checkpoint at submission of the latest feedback on the file.
 * @property latest Pending revision at save time.
 * @property previous Previous edit when its text matches a recorded checkpoint.
 */
@Serializable
public data class AgentReviewBookmark(
    val kept: Boolean? = null,
    val reviewed: Int? = null,
    val feedback: Int? = null,
    val latest: Int? = null,
    val previous: Int? = null,
)

/**
 * Settled outcome stored with a saved session.
 *
 * Running and waiting-for-approval are live states. Saved rows retain pending review,
 * interruption, and failure; they never imply that an old permission request is still executable.
 */
@Serializable
public enum class AgentSessionStatus {
    /** The chat is saved and nothing is waiting. */
    IDLE,

    /** The open chat has a turn in flight. */
    RUNNING,

    /** The open chat is waiting for an approval or a diff review. */
    NEEDS_YOU,

    /** A live permission request requires a user decision. */
    WAITING_APPROVAL,

    /** Execution has ended and files still need review. */
    REVIEW_READY,

    /** The turn stopped before normal completion. */
    INTERRUPTED,

    /** The last turn failed. */
    FAILED,
}

/**
 * Persists agent conversations as one JSON file per session under the
 * IDE user directory, separate from the project's versioned files.
 */
public class AgentHistoryStore(
    fileSystem: FileSystem,
    private val projectPath: String,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }
    private val fileSystem = fileSystem.forUserData()
    private val dir = "${projectUserData(projectPath).path}/agent-history"

    private fun validId(id: String): Boolean = id.isNotBlank() && id.none { it in "/\\:" }

    /** Import older records once. A failed or conflicting migration leaves the source intact. */
    private suspend fun migrateLegacyHistory() {
        if (fileSystem !is JvmFileSystem) return
        withContext(Dispatchers.IO) {
            val parent = File(projectPath, ".jetaprog")
            val legacy = File(parent, "agent-history")
            if (Files.isSymbolicLink(parent.toPath()) || Files.isSymbolicLink(legacy.toPath())) return@withContext
            legacy.listFiles()?.forEach { source ->
                if (!source.isFile || Files.isSymbolicLink(source.toPath())) return@forEach
                if (!source.name.endsWith(".json") && !source.name.endsWith(".json.bak")) return@forEach
                val destination = "$dir/${source.name}"
                if (fileSystem.exists(destination)) return@forEach
                ignoringIoFailure {
                    val text = source.readText()
                    val record = json.decodeFromString(AgentSessionRecord.serializer(), text)
                    if (source.name.removeSuffix(".bak") != "${record.id}.json") return@ignoringIoFailure
                    fileSystem.writeText(destination, text).getOrThrow()
                    if (source.readText() == text) Files.delete(source.toPath())
                }
            }
        }
    }

    /** Saves [record], retaining the previous valid version if an overwrite is interrupted. Returns false on failure. */
    public suspend fun save(record: AgentSessionRecord): Boolean =
        ignoringIoFailure {
            require(validId(record.id))
            if (!fileSystem.exists(dir)) fileSystem.createDirectory(dir).getOrThrow()
            val path = "$dir/${record.id}.json"
            val previous = readRecord(path)
            if (previous != null) {
                fileSystem
                    .writeText("$path.bak", json.encodeToString(AgentSessionRecord.serializer(), previous))
                    .getOrThrow()
            }
            fileSystem
                .writeText(
                    path,
                    json.encodeToString(AgentSessionRecord.serializer(), record),
                ).getOrThrow()
            true
        } ?: false

    /** Lists sessions, recovering a backup only when the current record cannot be read. */
    public suspend fun list(): List<AgentSessionRecord> =
        ignoringIoFailure {
            migrateLegacyHistory()
            if (!fileSystem.exists(dir)) return@ignoringIoFailure emptyList()
            fileSystem
                .listDirectory(dir)
                .getOrThrow()
                .filter {
                    it.isFile && !it.isSymbolicLink &&
                        (it.name.endsWith(".json") || it.name.endsWith(".json.bak"))
                }.sortedBy { it.name.endsWith(".bak") }
                .mapNotNull { readRecord(it.path) }
                .filter { validId(it.id) }
                .distinctBy { it.id }
                .sortedByDescending { it.savedAtEpochMillis }
        } ?: emptyList()

    /** Deletes the session with [id]. Returns false on I/O failure. */
    public suspend fun remove(id: String): Boolean =
        ignoringIoFailure {
            require(validId(id))
            val backup = "$dir/$id.json.bak"
            // Remove the fallback first so a failed delete cannot resurrect an older version.
            if (fileSystem.exists(backup)) fileSystem.delete(backup).getOrThrow()
            fileSystem.delete("$dir/$id.json").getOrThrow()
            true
        } ?: false

    private suspend fun readRecord(path: String): AgentSessionRecord? =
        ignoringIoFailure {
            json.decodeFromString(AgentSessionRecord.serializer(), fileSystem.readText(path).getOrThrow())
        }

    private suspend fun <T> ignoringIoFailure(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
}
