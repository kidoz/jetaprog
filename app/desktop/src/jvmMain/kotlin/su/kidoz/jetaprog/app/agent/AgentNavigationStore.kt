package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.platform.filesystem.FileSystem

/** An attached path or selection retained with an unsent prompt. */
@Serializable
public data class AgentDraftAttachment(
    /** Chip label. */
    val label: String,
    /** Workspace path, with a trailing slash for directories. */
    val path: String,
    /** Selected text snapshot, or null for a path reference. */
    val excerpt: String? = null,
)

/** Unsent text and context; never replayed automatically to an agent. */
@Serializable
public data class AgentDraft(
    /** Composer text. */
    val text: String = "",
    /** Attached paths and selections. */
    val attachments: List<AgentDraftAttachment> = emptyList(),
    /** Caret or selection anchor in the draft, in UTF-16 offsets. */
    val selectionStart: Int = text.length,
    /** Selection focus, preserving reverse selections. */
    val selectionEnd: Int = selectionStart,
    /** Collected review feedback, restored without sending it. */
    val reviewComments: List<AgentDraftReviewComment> = emptyList(),
    /** Evidence associated with a draft, rechecked when reopened. */
    val checkDrafts: List<CheckDraft> = emptyList(),
)

/** Identifies one failed command referenced by an editable draft. */
@Serializable
public data class CheckDraft(
    val turnId: String,
    val toolId: String,
    val heading: String,
)

/** Durable review feedback kept with its conversation draft. */
@Serializable
public data class AgentDraftReviewComment(
    val id: String,
    val path: String,
    val lines: String,
    val text: String,
    val workspace: Boolean = false,
    val resolved: Boolean = false,
    val anchor: ReviewAnchor? = null,
)

/** Original after-side text for rechecking a line note after another revision. */
@Serializable
public data class ReviewAnchor(
    val side: String,
    val lines: String,
    val context: List<String>,
)

/** A durable reading position; message identity takes priority over its fallback index. */
@Serializable
public data class AgentConversationView(
    /** First visible turn, when available in the restored transcript. */
    val turnId: String? = null,
    /** Fallback when transcript reconstruction removes the anchor. */
    val index: Int = 0,
    /** Pixel offset into the first visible turn. */
    val offset: Int = 0,
    /** Whether new output should keep the viewport at the end. */
    val followOutput: Boolean = true,
)

/** Organization and draft state for a saved conversation. */
@Serializable
public data class AgentTaskNavigation(
    /** Whether the task sorts ahead of other saved tasks. */
    val pinned: Boolean = false,
    /** Whether the task appears in Archived instead of Recent. */
    val archived: Boolean = false,
    /** Unsent prompt for this task. */
    val draft: AgentDraft = AgentDraft(),
    /** Last reading position and follow-output choice for this conversation. */
    val view: AgentConversationView = AgentConversationView(),
    /** Last selected file in the recorded diff, validated against this conversation on return. */
    val reviewPath: String? = null,
)

/** Project layout saved independently of individual task drafts. */
@Serializable
public data class AgentLayoutPreferences(
    val pinned: Boolean?,
    val tasks: Float,
    val inspector: Float,
    val page: String,
    val filter: String,
    val inbox: Boolean,
)

/** Navigation state belonging only to one checkout. */
@Serializable
public data class AgentNavigationState(
    /** Organization and drafts keyed by conversation record id. */
    val tasks: Map<String, AgentTaskNavigation> = emptyMap(),
    /** Draft for the new, not-yet-submitted conversation. */
    val newChatDraft: AgentDraft = AgentDraft(),
    /** Selected conversation in this checkout; null explicitly selects a new chat. */
    val selectedRecordId: String? = null,
    /** Main checkout only. Search text stays transient. */
    val layout: AgentLayoutPreferences? = null,
)

/** Stores navigation separately so transcript snapshots cannot overwrite organization or drafts. */
internal class AgentNavigationStore(
    private val fileSystem: FileSystem,
    projectPath: String,
) {
    private val directory = "$projectPath/.jetaprog"
    private val path = "$directory/agent-navigation.json"
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): AgentNavigationState = read(path) ?: read("$path.bak") ?: AgentNavigationState()

    suspend fun save(state: AgentNavigationState) {
        tolerateIo {
            if (!fileSystem.exists(directory)) fileSystem.createDirectory(directory).getOrThrow()
            read(path)?.let { previous ->
                fileSystem.writeText("$path.bak", json.encodeToString(previous)).getOrThrow()
            }
            fileSystem.writeText(path, json.encodeToString(state)).getOrThrow()
        }
    }

    private suspend fun read(file: String): AgentNavigationState? =
        tolerateIo {
            json.decodeFromString<AgentNavigationState>(fileSystem.readText(file).getOrThrow())
        }

    private suspend fun <T> tolerateIo(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
}
