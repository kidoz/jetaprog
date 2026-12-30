package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextRange
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.agent.AgentConversationView
import su.kidoz.jetaprog.app.agent.AgentGoal
import su.kidoz.jetaprog.app.agent.AgentNavigationState
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import su.kidoz.jetaprog.app.agent.CheckDraft

/** Lifecycle of the connection to the backing ACP agent. */
public enum class AgentConnection {
    /** No agent process is running. */
    DISCONNECTED,

    /** A connection attempt is in progress. */
    CONNECTING,

    /** A session is established and ready for prompts. */
    CONNECTED,

    /** The last connection attempt failed. */
    ERROR,
}

/** Whether a saved conversation's agent context has been restored. */
public sealed interface SessionRestoration {
    /** Saved transcript is open locally; the user has not requested agent reconnection. */
    public data object Pending : SessionRestoration

    /** Connecting to the agent or loading its saved context. */
    public data object Loading : SessionRestoration

    /** The original agent session is ready to continue. */
    public data object Resumed : SessionRestoration

    /** Only the saved transcript is available; the next prompt starts a separate chat. */
    public data class TranscriptOnly(
        /** Why the agent context could not be restored. */
        val reason: String,
        /** Include recent visible text once when sending to a fresh session. */
        val includeTranscript: Boolean = false,
        /** Agent eligible to receive this transcript, or null if unavailable. */
        val agentId: String? = null,
        /** Continue in this independent local record on first send. */
        val branch: Boolean = false,
    ) : SessionRestoration
}

/** Visual status of a tool call card. */
public enum class ToolStatus {
    /** The tool call is still running. */
    RUNNING,

    /** The tool call finished successfully. */
    OK,

    /** The tool call failed. */
    FAILED,

    /** The tool call was interrupted before it finished. */
    INTERRUPTED,
}

/** The user's decision on a proposed diff. */
public enum class DiffDecision {
    /** Awaiting the user's accept/reject. */
    PROPOSED,

    /** The user accepted the change. */
    ACCEPTED,

    /** The user rejected (and reverted) the change. */
    REJECTED,
}

/** A category of action the agent may perform, gated by a [PermissionPolicy]. */
public enum class PermissionKind {
    /** Reading files. */
    READ,

    /** Editing or creating files. */
    EDIT,

    /** Running shell commands. */
    RUN,
}

/** How a [PermissionKind] is authorized. */
public enum class PermissionPolicy {
    /** Allow automatically without prompting. */
    AUTO,

    /** Surface an approval card and wait for the user. */
    ASK,

    /** Always refuse. */
    NEVER,
}

/**
 * A selectable model reported by the connected agent.
 *
 * @property id Stable identifier passed to `session/set_model`.
 * @property displayName Full name shown in the picker.
 * @property shortName Compact name shown in the composer / docked header.
 */
@Immutable
public data class ModelOption(
    val id: String,
    val displayName: String,
    val shortName: String,
)

/**
 * A session mode reported by the connected agent, such as Ask or Code.
 *
 * @property id Stable identifier passed to `session/set_mode`.
 * @property name Human-readable name shown on the composer chip.
 */
@Immutable
public data class ModeOption(
    val id: String,
    val name: String,
)

/**
 * An agent the composer can launch.
 *
 * @property id Stable id stored with the chat and the project preference.
 * @property name Label shown on the agent chip.
 */
@Immutable
@Serializable
public data class AgentOption(
    val id: String,
    val name: String,
)

/**
 * One agent in the picker menu.
 *
 * Ready rows are [selectable]. Other rows
 * show why the scan could not launch the agent.
 *
 * @property id Stable id stored with the chat.
 * @property name Label shown on the row.
 * @property detail Discovered path, command, or the reason this agent cannot launch.
 * @property selectable When true, choosing the row switches to this agent.
 * @property warning When true, [detail] uses the warning color.
 */
@Immutable
public data class AgentMenuRow(
    val id: String,
    val name: String,
    val detail: String,
    val selectable: Boolean,
    val warning: Boolean = false,
)

/** Footer under the agent menu. */
internal const val AGENT_SCAN_FOOTER: String = "Scanned PATH, ~/.local/bin and package manager directories."

/**
 * Ready rows first, then rows that cannot launch.
 *
 * Order inside each group stays as given.
 */
internal fun splitAgentMenu(rows: List<AgentMenuRow>): Pair<List<AgentMenuRow>, List<AgentMenuRow>> {
    val ready = mutableListOf<AgentMenuRow>()
    val blocked = mutableListOf<AgentMenuRow>()
    for (row in rows) {
        if (row.selectable) ready += row else blocked += row
    }
    return ready to blocked
}

/**
 * One step of the agent's current plan.
 *
 * A later plan update replaces the whole list. The step is not editable.
 *
 * @property content The human-readable step.
 * @property status The agent's progress on this step.
 * @property priority The agent's priority hint, such as `high`. Presentation only.
 */
@Immutable
public data class PlanStep(
    val content: String,
    val status: PlanStepStatus,
    val priority: String? = null,
)

/** Progress of one [PlanStep], as reported by the agent. */
public enum class PlanStepStatus {
    /** The step has not started. */
    PENDING,

    /** The agent is working on this step. */
    IN_PROGRESS,

    /** The agent marked the step finished. */
    COMPLETED,

    /** The agent reported a status this surface does not recognize. */
    UNKNOWN,
}

/**
 * A slash command the connected agent is currently advertising.
 *
 * @property name Command name without the leading slash.
 * @property description Optional explanation shown in the slash menu.
 */
@Immutable
public data class AgentCommand(
    val name: String,
    val description: String?,
)

/**
 * Returns the slash-command name being typed, or null when the composer is not
 * choosing a command.
 *
 * The menu stays open only while the trimmed input is a single `/name` token
 * with no arguments yet. `/` yields an empty query, which matches every command.
 */
internal fun slashCommandQuery(input: String): String? {
    val trimmed = input.trimStart()
    if (!trimmed.startsWith("/")) return null
    val token = trimmed.substringBefore(' ').substringBefore('\n')
    if (trimmed.length > token.length) return null
    return token.removePrefix("/")
}

/**
 * A file, directory or selection attached to the composer draft.
 *
 * @property label Chip text, usually the file name.
 * @property path Workspace path sent to the agent. Directory references end with a slash.
 * @property excerpt Selected text, or null for a path reference.
 */
@Immutable
public data class ComposerAttachment(
    val label: String,
    val path: String,
    val excerpt: String? = null,
) {
    /** Directory references keep their trailing slash through draft saves and queued turns. */
    public val isDirectory: Boolean get() = excerpt == null && path.endsWith('/')
}

/** Chip text for [attachment], distinguishing a selection from the whole file. */
internal fun chipLabel(attachment: ComposerAttachment): String =
    if (attachment.excerpt == null) attachment.label else "${attachment.label} (selection)"

/**
 * An image or screenshot attached to the composer draft for ACP `ContentBlock.Image`.
 *
 * Kept in memory rather than written to disk drafts so megabytes of Base64 are never serialized into
 * navigation preferences.
 *
 * @property id Stable identifier for removing this chip.
 * @property label Display name such as `screenshot.png` or `Clipboard image.png`.
 * @property mimeType Normalized MIME type (`image/png`, `image/jpeg`, `image/webp`, or `image/gif`).
 * @property base64Data Base64-encoded image bytes ready for ACP `ContentBlock.Image`.
 * @property byteSize Raw decoded byte length for size display and validation.
 */
@Immutable
public data class ComposerImageAttachment(
    val id: String,
    val label: String,
    val mimeType: String,
    val base64Data: String,
    val byteSize: Int,
)

/**
 * One project file or directory that matches the `@` token being typed.
 *
 * @property label Name shown in the mention menu.
 * @property path Checkout path. Directories use a relative path ending in a slash.
 */
@Immutable
public data class MentionMatch(
    val label: String,
    val path: String,
)

/**
 * The editor file and selection available for attachment.
 *
 * @property label File name shown on the chip.
 * @property path Workspace-relative path, or the absolute path when the file is outside the project.
 * @property selection The selected text, capped, or null when the caret has no selection.
 */
@Immutable
public data class EditorSnippet(
    val label: String,
    val path: String,
    val selection: String? = null,
)

/** Editor actions available to the active checkout without copying editor contents into UI state. */
public enum class AgentEditorAvailability { NONE, FILE, SELECTION }

internal const val FILE_TEST_PROMPT = "Write tests for the selected file"
internal const val SELECTION_TEST_PROMPT = "Write tests for the selected code"

/**
 * One follow-up waiting to be sent after the running turn.
 *
 * @property prompt The trimmed follow-up text.
 * @property attachments Context captured when the follow-up was queued.
 * @property steer Whether the running turn should be cancelled at the next tool boundary.
 * @property restoreComposerOnFailure Whether an unsent submission should restore the cleared draft.
 */
@Immutable
public data class QueuedFollowUp(
    val prompt: String,
    val attachments: List<ComposerAttachment>,
    val steer: Boolean = false,
    /** Stable identity for queue actions, independent of the prompt text or position. */
    val id: String,
    val restoreComposerOnFailure: Boolean = false,
    /** Local delivery progress; never implies agent acknowledgement. */
    val delivery: FollowUpDelivery = FollowUpDelivery.QUEUED,
    /** In-memory image attachments captured when this follow-up was queued. */
    val images: List<ComposerImageAttachment> = emptyList(),
)

/** Local progress of an unsent follow-up. */
public enum class FollowUpDelivery(
    public val label: String,
) {
    QUEUED("Queued for next turn"),
    WAITING_FOR_TOOL("Waiting for current tool"),
    STOPPING("Stopping current turn"),
    SENDING("Preparing to send"),
}

/** Result of a user-requested cancellation, distinct from ordinary interruption. */
public enum class AgentStopState {
    NONE,
    STOPPING,
    CONFIRMED,
    DISCONNECTED,
}

/** Start of the trailing mention. Escaped spaces keep browsed folder names in one token. */
private fun mentionStart(input: String): Int? {
    var start = input.length
    while (start > 0) {
        val char = input[start - 1]
        if (char.isWhitespace() && !(char == ' ' && input.getOrNull(start - 2) == '\\')) break
        start--
    }
    return start.takeIf { input.getOrNull(it) == '@' }
}

/** A bare `@` opens the checkout root. An unescaped trailing space closes the menu. */
internal fun mentionQuery(input: String): String? =
    mentionStart(input)?.let { input.substring(it + 1).replace("\\ ", " ") }

/** Replace only the trailing mention, retaining the exact prompt prefix and line breaks. */
internal fun browseMentionInput(
    input: String,
    directory: String,
): String {
    val start = mentionStart(input) ?: return input
    return input.take(start) + "@" + directory.replace(" ", "\\ ")
}

/** Remove just the active mention when its context chip is attached. */
internal fun withoutMentionToken(input: String): String {
    val start = mentionStart(input) ?: return input
    return input.take(start).trimEnd(' ', '\t')
}

/**
 * Builds the ACP prompt, prepending attached paths and selections so the agent can see them.
 *
 * Chip labels stay on the user turn. This text is what `session/prompt` receives.
 */
internal fun promptWithContext(
    prompt: String,
    attachments: List<ComposerAttachment>,
    javaContext: String? = null,
): String {
    if (attachments.isEmpty() && javaContext == null) return prompt
    val preamble =
        buildString {
            append("Context:\n")
            javaContext?.let { appendLine(it).appendLine() }
            attachments.forEach { attachment ->
                val excerpt = attachment.excerpt
                if (excerpt == null) {
                    append(if (attachment.isDirectory) "Directory: " else "File: ")
                    append(attachment.path)
                    append("\n\n")
                } else {
                    append("Selection in ")
                    append(attachment.path)
                    append(":\n")
                    append(excerpt)
                    append("\n\n")
                }
            }
        }
    return preamble + prompt
}

/** The kind of a single rendered diff line. */
public enum class DiffLineKind {
    /** Unchanged context line. */
    CONTEXT,

    /** Added line. */
    ADDED,

    /** Removed line. */
    REMOVED,
}

/**
 * One rendered line of an inline diff.
 *
 * @property number The line number to show in the gutter, or null for none.
 * @property sign The leading sign character (`+`, `-` or a space).
 * @property text The line text.
 * @property kind Whether the line was added, removed or is context.
 */
@Immutable
public data class DiffLine(
    val number: Int?,
    val sign: Char,
    val text: String,
    val kind: DiffLineKind,
)

/** A typed block within an agent turn. */
public sealed interface Block {
    /** A unique identifier, stable across streaming updates. */
    public val id: String

    /**
     * Streamed agent text (or internal reasoning when [thought] is true).
     *
     * @property text The accumulated text.
     * @property thought Whether this is internal reasoning rather than a reply.
     * @property streaming Whether more text is still arriving for this block.
     */
    @Immutable
    public data class Text(
        override val id: String,
        val text: String,
        val thought: Boolean = false,
        val streaming: Boolean = false,
    ) : Block

    /**
     * A tool call surfaced during the turn.
     *
     * @property name Human-readable title.
     * @property kind The ACP tool kind wire value (drives the icon).
     * @property args A short one-line summary of the arguments.
     * @property status Current visual status.
     * @property result The result body shown when expanded, if any.
     * @property expanded Whether the result body is shown.
     * @property command Full command when supplied as a structured input, for evidence inspection.
     * @property exitCode Structured process exit code reported by the adapter, when available.
     * @property checkRevision Workspace revision at command start; null for replayed or legacy tools.
     * @property startedAtEpochMillis Local time the command was first observed.
     * @property locations Files the tool touched, as reported by the agent. Display only.
     * @property durationMillis Time from the first report to the first non-running status; null while
     *     still running or when the start time is unknown.
     * @property terminalId Linked ACP managed terminal id when the tool streams terminal output.
     * @property terminalRunning Whether the linked managed terminal process is still executing.
     * @property terminalOutputTruncated Whether earlier terminal output bytes were discarded to stay within limit.
     */
    @Immutable
    public data class Tool(
        override val id: String,
        val name: String,
        val kind: String,
        val args: String,
        val status: ToolStatus,
        val result: String?,
        val expanded: Boolean,
        val command: String? = null,
        val exitCode: Int? = null,
        val checkRevision: Long? = null,
        val startedAtEpochMillis: Long? = null,
        val locations: List<ToolLocation> = emptyList(),
        val durationMillis: Long? = null,
        val terminalId: String? = null,
        val terminalRunning: Boolean = false,
        val terminalOutputTruncated: Boolean = false,
    ) : Block

    /**
     * A file location associated with a tool call.
     *
     * @property path Absolute path as reported by the agent.
     * @property line Optional one-based line number.
     */
    @Immutable
    public data class ToolLocation(
        val path: String,
        val line: Int? = null,
    )

    /**
     * A proposed file change the agent wants to (or did) make.
     *
     * @property fileName The file's display name.
     * @property path The file's parent path.
     * @property added Count of added lines.
     * @property removed Count of removed lines.
     * @property lines The rendered diff hunk.
     * @property decision The user's decision.
     * @property absolutePath The absolute path used to apply/revert the change.
     * @property newText The latest agent-supplied fragment, used to reopen review when an edit changes.
     * @property oldText The agent-supplied prior text for this hunk. Display only:
     *   reverts restore an IDE-side snapshot because ACP diffs are not whole files.
     */
    @Immutable
    public data class Diff(
        override val id: String,
        val fileName: String,
        val path: String,
        val added: Int,
        val removed: Int,
        val lines: List<DiffLine>,
        val decision: DiffDecision,
        val absolutePath: String,
        val oldText: String?,
        val newText: String? = null,
        /** False for restored review metadata with no saved diff contents. */
        val previewAvailable: Boolean = true,
        /** This IDE recorded a successful write of this change. A provider diff alone is not proof. */
        val writeConfirmed: Boolean = false,
    ) : Block

    /**
     * A permission gate awaiting the user's approval.
     *
     * @property title What the agent wants to do.
     * @property command The actual shell command, if supplied.
     * @property filePath The file targeted by the request, independent of its title.
     * @property kind The permission category used for this request, if known.
     * @property decisionLabel The offered option chosen or the cancellation status for this turn.
     * @property resolved Whether the user has already decided.
     * @property choices The outcomes the user can pick. Each one keeps the option id to send back.
     */
    @Immutable
    public data class Approval(
        override val id: String,
        val title: String,
        val command: String?,
        val resolved: Boolean = false,
        val choices: List<ApprovalChoice> = emptyList(),
        val kind: PermissionKind? = null,
        val filePath: String? = null,
        val decisionLabel: String? = null,
        /** Build-level findings for a complete proposed Java source file, when supplied. */
        val javaWarning: String? = null,
        /** Source offsets and one-based coordinates for this request only. */
        val javaFixLocations: Map<Int, String> = emptyMap(),
        /** Local preview discarded when the approval resolves. */
        val javaFixPreview: JavaFixPreview? = null,
        /** Only IDE-owned file writes can substitute the verified content. */
        val canWriteJavaFix: Boolean = false,
        /** Current page of a pending proposal with more than five findings. */
        val javaFindingPage: JavaFindingPage? = null,
        /** Navigable findings on the current page while the proposal is pending. */
        val javaFindings: JavaFindings? = null,
    ) : Block {
        /** Most specific detail to preview when the request is collapsed. */
        internal val preview: String
            get() = command?.takeIf { it.isNotBlank() } ?: filePath?.takeIf { it.isNotBlank() } ?: title
    }
}

/**
 * How an approval choice is drawn.
 */
public enum class ApprovalChoiceRole {
    /** Allow this single request. Drawn as the primary action. */
    ALLOW_ONCE,

    /** Allow this request and later ones of the same kind. */
    ALLOW_ALWAYS,

    /** Decline the request. */
    REJECT,

    /** Decline this request and future requests of this kind. */
    REJECT_ALWAYS,
}

/**
 * One button on an approval card.
 *
 * @property optionId The ACP option id sent when the user picks this button.
 * @property label The button text.
 * @property role How the button is drawn.
 */
@Immutable
public data class ApprovalChoice(
    val optionId: String,
    val label: String,
    val role: ApprovalChoiceRole,
)

/** One conversation turn. */
public sealed interface Turn {
    /** A unique identifier. */
    public val id: String

    /**
     * A message from the user.
     *
     * @property text The message text.
     * @property timeLabel A relative time label.
     * @property context Names of any attached context files.
     * @property canRestore Whether this message has a file checkpoint that can be restored.
     * @property restoreNotice What the last restore of this message changed or skipped.
     */
    @Immutable
    public data class User(
        override val id: String,
        val text: String,
        val timeLabel: String,
        val context: List<String> = emptyList(),
        val canRestore: Boolean = false,
        val restoreNotice: String? = null,
    ) : Turn

    /**
     * A turn produced by the agent.
     *
     * @property timeLabel A relative time label.
     * @property blocks The typed content blocks, in order.
     */
    @Immutable
    public data class Agent(
        override val id: String,
        val timeLabel: String,
        val blocks: List<Block>,
    ) : Turn
}

/** State of a file the agent touched in the current session. */
public enum class FileChangeState {
    /** The change was accepted. */
    ACCEPTED,

    /** The file is being edited right now. */
    EDITING,

    /** The change is awaiting a decision. */
    PENDING,

    /** The change was rejected and the file was restored. */
    REJECTED,

    /** All changes were reviewed, with some kept and some reverted. */
    REVIEWED,
}

/**
 * A file the agent changed this session, shown in the perspective rail.
 *
 * @property name The file's display name.
 * @property added Count of added lines.
 * @property removed Count of removed lines.
 * @property state The change state.
 */
@Immutable
public data class SessionFileChange(
    val name: String,
    val added: Int?,
    val removed: Int?,
    val state: FileChangeState,
    /** Absolute file key for focused navigation, independent of the displayed name. */
    val path: String = name,
)

/**
 * Live presence shown while the agent is acting on the workspace.
 *
 * @property action A short verb, e.g. "Editing" or "Running".
 * @property fileName The file currently being touched, if any.
 * @property startedAtEpochMillis When the turn started, for the elapsed timer.
 */
@Immutable
public data class Presence(
    val action: String,
    val fileName: String?,
    val startedAtEpochMillis: Long,
)

/**
 * A session switch that waits for the user to decide what happens to the running agent.
 *
 * @property recordId The saved conversation that will open, or null for a new chat.
 * @property worktreeAvailable Whether the switch can start in a new Git worktree instead,
 *   which leaves the agent running. False in a worktree checkout or without a launcher.
 */
@Immutable
public data class AgentSwitchPrompt(
    val recordId: String? = null,
    val worktreeAvailable: Boolean = false,
)

/**
 * Immutable state of the agent surface.
 *
 * @property hasUnsavedEdits Whether this checkout has editor changes absent from the command input on disk.
 * @property workspacePath Checkout whose command evidence is displayed.
 * @property workspaceRevision Monotonic revision used to invalidate command evidence after edits.
 * @property connection The agent connection lifecycle.
 * @property agentName The connected agent's reported name, if any.
 * @property turns The conversation, oldest first.
 * @property isStreaming Whether a turn is currently in flight.
 * @property presence Live presence while acting, or null.
 * @property permissions Per-kind authorization policies.
 * @property availableModels Models reported by the connected agent, if any.
 * @property model The model currently active in the agent's session, if known.
 * @property availableModes Modes the agent can switch to, if it reported any.
 * @property mode The mode currently active in the agent's session, if known.
 * @property plan The agent's current plan. A new plan replaces this list.
 * @property commands Slash commands the agent is currently advertising.
 * @property docked Whether the surface is docked beside the editor (vs full perspective).
 * @property error The most recent error message, if any.
 * @property composerInput The current text in the composer input field.
 * @property composerAttachments Path and selection chips above the composer.
 * @property queuedPrompts Follow-ups in delivery order, each retaining its attached context.
 * @property mentionFiles Files and directories matching the `@` token being typed.
 * @property restoration The outcome or progress of restoring a saved conversation.
 * @property activeRecordId Id of the conversation open in this surface, when one has been claimed.
 *   The session list uses it to overlay live status and diff counts.
 * @property goal The one objective for this session, or null when none is set.
 * @property goalNotice Why the latest goal command was refused or the loop paused, if any.
 * @property reviewVisible Whether the read-only review of this session's diffs is open.
 * @property reviewNotice Why `/review` or a review action could not be applied, if any.
 * @property worktreeNotice Why `/worktree` could not open a second session, if any.
 * @property availableAgents Agents whose launch command exists on this machine.
 * @property agentMenu Every catalog agent, with the path or the reason it cannot launch.
 * @property agent The agent this chat is using, when one has been chosen.
 * @property agentNotice Why the latest agent change was refused, or why a saved agent is missing.
 */
@Immutable
public data class AgentUiState(
    /** Local, read-only snapshot awaiting an explicit file selection. */
    val checkpointPreview: CheckpointPreview? = null,
    val workspaceRevision: Long = 0,
    val workspacePath: String = "",
    val hasUnsavedEdits: Boolean = false,
    val connection: AgentConnection = AgentConnection.DISCONNECTED,
    val agentName: String? = null,
    /** Session-scoped information reported by the agent. */
    val telemetry: AgentSessionTelemetry = AgentSessionTelemetry(),
    /** Last known provider report for this conversation, retained across disconnects. */
    val lastUsage: AgentUsageReport? = null,
    /** Negotiated support, shown in the context inspector. */
    val capabilitySummary: List<String> = emptyList(),
    /** Count of malformed or unsupported notifications, without their payloads. */
    val protocolIssues: Int = 0,
    /** Payload-free connection counters captured when the inspector is refreshed. */
    val trafficSummary: String? = null,
    /** Pending structured input, separate from tool authorization. */
    val questions: List<AgentQuestion> = emptyList(),
    val turns: List<Turn> = emptyList(),
    val isStreaming: Boolean = false,
    /** The latest turn stopped before normal completion. Cleared when a new turn starts. */
    val interrupted: Boolean = false,
    /** Whether cancellation is pending, confirmed, or required a disconnect. */
    val stopState: AgentStopState = AgentStopState.NONE,
    val presence: Presence? = null,
    val permissions: Map<PermissionKind, PermissionPolicy> =
        mapOf(
            PermissionKind.READ to PermissionPolicy.AUTO,
            PermissionKind.EDIT to PermissionPolicy.ASK,
            PermissionKind.RUN to PermissionPolicy.ASK,
        ),
    /** Session-only opt-in that auto-approves all agent tool calls, fs callbacks, and MCP actions. */
    val fullAccess: Boolean = false,
    /** A session has been created or resumed on the connected transport. */
    val sessionReady: Boolean = false,
    /** Null selects legacy model/mode controls; an empty list is authoritative. */
    val configOptions: List<AgentConfigOption>? = null,
    /** Identifier of the configuration request awaiting confirmation. */
    val changingConfigId: String? = null,
    /** Configuration failure kept separate from execution failures. */
    val configError: String? = null,
    val availableModels: List<ModelOption> = emptyList(),
    val model: ModelOption? = null,
    val availableModes: List<ModeOption> = emptyList(),
    val mode: ModeOption? = null,
    val plan: List<PlanStep> = emptyList(),
    val commands: List<AgentCommand> = emptyList(),
    val docked: Boolean = false,
    val error: String? = null,
    val composerInput: String = "",
    /** Selection in [composerSelectionText]; ignored after a programmatic text replacement. */
    val composerSelection: TextRange = TextRange.Zero,
    /** Text version to which the composer selection belongs. */
    val composerSelectionText: String = "",
    /** Transient native edit receipt; distinguishes delayed echoes even when text repeats. */
    val composerEditId: Long? = null,
    val composerAttachments: List<ComposerAttachment> = emptyList(),
    /** In-memory image attachments ready to send with the next prompt. */
    val composerImages: List<ComposerImageAttachment> = emptyList(),
    /** Whether the connected agent advertised `promptCapabilities.image = true`. */
    val imageAttachmentsSupported: Boolean = false,
    val queuedPrompts: List<QueuedFollowUp> = emptyList(),
    /** Delivery is paused after Stop, failure, or an explicit pause. */
    val queuePaused: Boolean = false,
    val mentionFiles: List<MentionMatch> = emptyList(),
    /** Search progress or an explanation when no path can be selected. */
    val mentionStatus: String? = null,
    /** Display name of the current file when it belongs to this checkout. */
    val editorFileName: String? = null,
    /** Whether this checkout can use the current editor file or selection. */
    val editorAvailability: AgentEditorAvailability = AgentEditorAvailability.NONE,
    val restoration: SessionRestoration? = null,
    /** Persisted conversations, most recent first (loaded on History). */
    val sessionHistory: List<AgentSessionRecord> = emptyList(),
    /** External session metadata is held only while its History tab is open. */
    val externalHistory: ExternalHistory? = null,
    /** Local storage failure shown in the History popup. */
    val historyError: String? = null,
    /** Whether the History popup is shown. */
    val historyVisible: Boolean = false,
    /** A session switch waiting for the user to decide what happens to the running agent. */
    val switchPrompt: AgentSwitchPrompt? = null,
    /** Whether the next-message context inspector is open. */
    val contextVisible: Boolean = false,
    /** Latest checkout-local instruction snapshot for inspection. */
    val instructionPreview: ProjectInstructionPreview = ProjectInstructionPreview(),
    /** Checkout-local Java compatibility metadata for the outgoing text preview. */
    val javaContextPreview: String? = null,
    /** Per-checkout task organization and unsent drafts, independent of transcript saves. */
    val taskNavigation: AgentNavigationState = AgentNavigationState(),
    /** Id of the open conversation, when one has been claimed. */
    val activeRecordId: String? = null,
    /** The session objective. A saved active goal is paused when the chat is reopened. */
    val goal: AgentGoal? = null,
    /** A short explanation for a refused goal command or a paused loop. */
    val goalNotice: String? = null,
    /** Whether `/review` is showing this session's files. */
    val reviewVisible: Boolean = false,
    /** File chosen in the task panel or conversation, shown first on entry to review. */
    val reviewTarget: String? = null,
    /** One-shot navigation from the open-session picker. */
    val revealChecks: Boolean = false,
    /** Local command evidence referenced in the composer. */
    val checkDrafts: List<CheckDraft> = emptyList(),
    /** Open and resolved notes for the current conversation. */
    val reviewComments: List<ReviewComment> = emptyList(),
    /** Which review source is currently selected. */
    val reviewScope: ReviewScope = ReviewScope.AGENT,
    /** Read-only Git review of the active checkout. */
    val workspaceReview: WorkspaceReviewState = WorkspaceReviewState(),
    /** Per-file progress and revision checkpoints in this conversation. */
    val reviewRevisions: Map<String, ReviewRevision> = emptyMap(),
    /** Latest IDE-observed file contents, including null for a deletion. */
    val reviewContents: Map<String, String?> = emptyMap(),
    /** First observed contents in a continuous chain of edits, for read-only task comparison. */
    val reviewOriginals: Map<String, String?> = emptyMap(),
    /** Text before the remaining pending edits, including prior hunk decisions. */
    val reviewPending: Map<String, String> = emptyMap(),
    /** Exact net counts for files with complete IDE-observed baselines. */
    val reviewCounts: Map<String, ReviewDelta> = emptyMap(),
    /** Compatibility findings for pending full-file Java writes in this checkout. */
    val javaReviewWarnings: Map<String, String> = emptyMap(),
    /** Candidate offsets and one-based locations for each pending Java file. */
    val javaFixLocations: Map<String, Map<Int, String>> = emptyMap(),
    /** Independent navigation for pending files with multiple pages of findings. */
    val javaReviewPages: Map<String, JavaFindingPage> = emptyMap(),
    /** Visible findings for each reviewed snapshot, including those without a fix. */
    val javaReviewFindings: Map<String, JavaFindings> = emptyMap(),
    /** The one local correction currently being reviewed. */
    val javaFixPreview: JavaFixPreview? = null,
    /**
     * Per-hunk review for pending files, keyed by absolute path.
     *
     * A file appears here only while it is an uninterrupted chain of existing text files whose
     * current contents match what the IDE last recorded; otherwise it offers file-level review only.
     */
    val reviewFileHunks: Map<String, List<AgentReviewHunk>> = emptyMap(),
    /** File-specific reasons a revert could not safely proceed. */
    val reviewConflicts: Map<String, String> = emptyMap(),
    /** A short explanation for a refused review command or action. */
    val reviewNotice: String? = null,
    /** A short explanation for a refused worktree command. */
    val worktreeNotice: String? = null,
    /** Agents whose launch command exists on this machine. */
    val availableAgents: List<AgentOption> = emptyList(),
    /** Every catalog agent, ready rows and rows that cannot launch. */
    val agentMenu: List<AgentMenuRow> = emptyList(),
    /** The agent launching this chat. */
    val agent: AgentOption? = null,
    /** A short explanation for a refused agent change, or a missing saved agent. */
    val agentNotice: String? = null,
    /** Whether the perspective shows its task panel beside the transcript. */
    val taskPanelVisible: Boolean = true,
    /** Main checkout preference for project-wide desktop alerts. */
    val desktopAlerts: Boolean = false,
    /** Whether [error] came from the saved transcript and should stay visible without raising an alert. */
    val errorFromHistory: Boolean = false,
) {
    /** Whether Full Access is actively bypassing approval prompts (paused in Plan mode). */
    public val effectiveFullAccess: Boolean
        get() = fullAccess && !isPlanMode(mode, configOptions)

    /** Files the agent changed in this session, for the session rail. */
    val sessionChanges: List<SessionFileChange>
        get() =
            reviewFiles(turns, reviewCounts).map { file ->
                SessionFileChange(
                    name = file.fileName,
                    path = file.key,
                    added = file.added,
                    removed = file.removed,
                    state =
                        when (file.statusLabel) {
                            "Kept" -> FileChangeState.ACCEPTED
                            "Reviewed" -> FileChangeState.REVIEWED
                            "Reverted" -> FileChangeState.REJECTED
                            else -> FileChangeState.PENDING
                        },
                )
            }
}

/**
 * One reviewable change in a pending file, offered for per-hunk Keep / Revert.
 *
 * Derived only from full-file snapshots the IDE observed around agent writes, never from
 * agent-supplied diff text.
 *
 * @property index Stable position within the file's hunk list, used by hunk decisions.
 * @property header Unified-diff hunk header, for example `@@ -10,3 +10,4 @@`.
 * @property oldLines Lines this hunk replaced; a revert restores them.
 * @property newLines Lines this hunk currently holds; a keep accepts them.
 */
@Immutable
public data class AgentReviewHunk(
    val index: Int,
    val header: String,
    val oldLines: List<String>,
    val newLines: List<String>,
)

/** Build-level summary and the currently visible diagnostics, without the source text. */
@Immutable
public data class JavaFindings(
    val header: String,
    val entries: List<JavaFindingLink>,
)

/** One-based source coordinates for display and the original UTF-16 offset for navigation. */
@Immutable
public data class JavaFindingLink(
    val offset: Int,
    val line: Int,
    val column: Int,
    val message: String,
)

/** One-based page and total finding count for a single Java source snapshot. */
@Immutable
public data class JavaFindingPage(
    val number: Int,
    val totalFindings: Int,
)

/**
 * One Java compatibility check in review or approval. Only verified changes have [diffs].
 * [id] identifies this preview, so a delayed click cannot approve a different change.
 */
@Immutable
public data class JavaFixPreview(
    val path: String,
    val id: Long,
    val title: String,
    val diffs: List<JavaFixDiff> = emptyList(),
    /** Other compatibility findings in the corrected draft. */
    val remainingWarning: String? = null,
    /** Original source offsets selected for a combined preview. Empty for individual previews. */
    val selectedOffsets: Set<Int> = emptySet(),
) {
    /** Number of verified fixes, including changes sharing a source line. */
    public val fixCount: Int get() = diffs.sumOf { it.labels.size }
}

/** Complete affected lines in the pending snapshot and the verified replacement. */
@Immutable
public data class JavaFixDiff(
    val before: String,
    val after: String,
    /** Location and description of each fix represented in these lines. */
    val labels: List<String>,
)

/** User intents for the agent surface. */
public sealed interface AgentIntent {
    /** Browse findings for one pending file without changing the file. */
    public data class ShowJavaReviewPage(
        val path: String,
        val page: Int,
    ) : AgentIntent

    /** Visit a visible finding without changing the source or resolving the request. */
    public data class OpenJavaReviewFinding(
        val path: String,
        val offset: Int,
    ) : AgentIntent

    /** Check one finding against the recorded Java source, without writing. */
    public data class PreviewJavaFix(
        val path: String,
        val offset: Int,
    ) : AgentIntent

    /** Check the selected findings together against one pending Java file. */
    public data class PreviewJavaFixes(
        val path: String,
        val offsets: Set<Int>,
    ) : AgentIntent

    /** Apply exactly the preview the user approved. */
    public data class ApplyJavaFix(
        val id: Long,
    ) : AgentIntent

    /** Discard a preview or cancel its pending analysis. */
    public data class CancelJavaFix(
        val id: Long,
    ) : AgentIntent

    /** Requests a new value for an advertised boolean setting. */
    public data class SetBooleanConfigOption(
        /** Setting identifier. */
        val configId: String,
        /** Desired boolean value. */
        val value: Boolean,
    ) : AgentIntent

    /** Requests one of the agent's advertised select values. */
    public data class SetConfigOption(
        /** Setting identifier. */
        val configId: String,
        /** Advertised choice identifier. */
        val value: String,
    ) : AgentIntent

    /**
     * Send a prompt, optionally with attached context file names.
     *
     * While a turn is streaming or a queue exists, append a follow-up with its current context.
     * Active queues deliver in order. Stop pauses delivery and retains all unsent items.
     *
     * @property prompt The user's message.
     * @property context Names of attached context files, used when the composer has no chips.
     */
    public data class Send(
        val prompt: String,
        val context: List<String> = emptyList(),
    ) : AgentIntent

    /**
     * Send [prompt] now, or interrupt the running turn so it is delivered at the next tool boundary.
     *
     * When a tool call is running, the turn is cancelled once that call finishes. When none is
     * running, the turn is cancelled immediately. The conversation stays. Stop leaves the
     * follow-up unsent. Steering puts this message first and retains the previous queue.
     */
    public data class Steer(
        val prompt: String,
    ) : AgentIntent

    /** Ensure the agent is connected (no-op if already connected/connecting). */
    public data object EnsureConnected : AgentIntent

    /** Cancel the in-flight turn. */
    public data object Stop : AgentIntent

    /**
     * Start a fresh conversation, archiving the current one.
     *
     * While a turn is in flight, this only raises [AgentUiState.switchPrompt].
     */
    public data object NewChat : AgentIntent

    /** Open the session History popup (loads persisted conversations). */
    public data object ShowHistory : AgentIntent

    /** Inspect context attached to the current composer draft. */
    public data object ShowContext : AgentIntent

    /** Close the context inspector. */
    public data object HideContext : AgentIntent

    /** Reload root instructions from this checkout for the context inspector. */
    public data object RefreshContext : AgentIntent

    /** Provider history requests serialized with chat switches and prompts. */
    public sealed interface ExternalHistoryRequest : AgentIntent {
        /** Provider displayed when this action was selected. */
        public val agentId: String
    }

    /** Browse external sessions for this checkout, starting over unless requesting another page. */
    public data class BrowseExternal(
        override val agentId: String,
        val more: Boolean = false,
    ) : ExternalHistoryRequest

    /** Leave the agent’s history without changing the open conversation. */
    public data object ShowLocalHistory : AgentIntent

    /** Replay a listed conversation and save it locally. */
    public data class ResumeExternal(
        override val agentId: String,
        val sessionId: String,
    ) : ExternalHistoryRequest

    /** Remove a listed, inactive session after confirmation. */
    public data class DeleteExternal(
        override val agentId: String,
        val sessionId: String,
    ) : ExternalHistoryRequest

    /** Close the session History popup. */
    public data object HideHistory : AgentIntent

    /** Pins or unpins a saved task without changing its conversation. */
    public data class SetSessionPinned(
        val recordId: String,
        val pinned: Boolean,
    ) : AgentIntent

    /** Moves a task between Recent and Archived without stopping or deleting it. */
    public data class SetSessionArchived(
        val recordId: String,
        val archived: Boolean,
    ) : AgentIntent

    /**
     * Restore the persisted conversation with [recordId] into the surface.
     *
     * While a turn is in flight, this only raises [AgentUiState.switchPrompt].
     */
    public data class RestoreSession(
        val recordId: String,
    ) : AgentIntent

    /** Choose whether to include recent text from this record in the next new chat. */
    public data class SetTranscriptContext(
        val recordId: String,
        val include: Boolean,
    ) : AgentIntent

    /** Stop the running agent and continue the switch described by [AgentUiState.switchPrompt]. */
    public data object StopAndSwitch : AgentIntent

    /**
     * Continue the switch described by [AgentUiState.switchPrompt] in a new Git worktree.
     *
     * The agent keeps running in the current checkout.
     */
    public data object SwitchInWorktree : AgentIntent

    /** Forget the switch described by [AgentUiState.switchPrompt] and leave the agent running. */
    public data object CancelSwitch : AgentIntent

    /** Delete the persisted conversation with [recordId]. */
    public data class DeleteSession(
        val recordId: String,
    ) : AgentIntent

    /** Toggle the expanded state of a tool-call card. */
    public data class ToggleToolCall(
        val blockId: String,
    ) : AgentIntent

    /** Keep all pending changes in the file identified by this diff block. */
    public data class AcceptDiff(
        val blockId: String,
    ) : AgentIntent

    /** Revert all pending changes in the file identified by this diff block, when safe. */
    public data class RejectDiff(
        val blockId: String,
    ) : AgentIntent

    /**
     * Open the diff with [blockId] in the IDE's version-control diff viewer.
     *
     * The inline card stays a short summary. The viewer shows the working tree against HEAD.
     */
    public data class OpenDiff(
        val blockId: String,
    ) : AgentIntent

    /**
     * Open [path] in the IDE code editor, optionally navigating to the one-based [line].
     *
     * Paths outside the active checkout are refused.
     */
    public data class OpenFileLocation(
        val path: String,
        val line: Int? = null,
    ) : AgentIntent

    /**
     * Start a session in a new Git worktree without altering the composer draft.
     *
     * Each call adds another linked checkout. A running turn keeps going in this checkout.
     */
    public data object OpenWorktree : AgentIntent

    /**
     * Copy undismissed worktree file changes into the main checkout for review without altering the draft.
     */
    public data object BringWorktreeChanges : AgentIntent

    /**
     * Terminate a running ACP managed terminal process by its [terminalId].
     */
    public data class KillTerminal(
        val terminalId: String,
    ) : AgentIntent

    /**
     * Attach a validated Base64 image to the composer draft for ACP `ContentBlock.Image`.
     */
    public data class AttachImage(
        val label: String,
        val mimeType: String,
        val base64Data: String,
        val byteSize: Int,
    ) : AgentIntent

    /** Remove a previously attached image chip from the composer draft by [id]. */
    public data class RemoveImage(
        val id: String,
    ) : AgentIntent

    /** Report a local image attachment error (unsupported format, size limit, or capability mismatch). */
    public data class ReportImageError(
        val message: String,
    ) : AgentIntent

    /**
     * Accept a single hunk in the pending file at [path], leaving its other hunks pending.
     *
     * No disk write happens; the hunk is folded into the file's pending baseline.
     */
    public data class KeepReviewHunk(
        val path: String,
        val hunkIndex: Int,
    ) : AgentIntent

    /**
     * Restore a single hunk in the pending file at [path] to its pre-edit lines.
     *
     * Refused while the agent is running, when the file has unsaved editor changes, or when the
     * file on disk no longer matches the snapshot the hunk was computed from.
     */
    public data class RevertReviewHunk(
        val path: String,
        val hunkIndex: Int,
    ) : AgentIntent

    /**
     * Preview rolling files back to the user message [turnId].
     *
     * The transcript stays. Files edited by hand after the agent wrote them, files
     * whose contents cannot be read, and files a command changed are left in place.
     * The turn's restore notice names what was restored and what was skipped.
     */
    public data class RestoreCheckpoint(
        val turnId: String,
    ) : AgentIntent

    /** Restore only files selected from this exact preview. */
    public data class ApplyCheckpoint(
        val preview: CheckpointPreview,
        val paths: Set<String>,
    ) : AgentIntent

    /** Discard a pending restore without writing. */
    public data object CancelCheckpoint : AgentIntent

    /** Start a separate conversation through this visible message. */
    public data class BranchFrom(
        val turnId: String,
        val recordId: String?,
    ) : AgentIntent

    /** Append local path references without rewriting the draft. */
    public data class AttachPaths(
        val paths: List<String>,
        val recordId: String?,
    ) : AgentIntent

    /** Keep all pending file changes in this session. */
    public data object AcceptAll : AgentIntent

    /** Revert all pending diffs in the current turn. */
    public data object RevertAll : AgentIntent

    /**
     * Pick one offered outcome for the approval card [callId].
     *
     * An option id the card did not offer completes the request as cancelled.
     *
     * @property callId The approval block id, matching the tool call id.
     * @property optionId The ACP option id of the chosen outcome.
     */
    public data class SelectApproval(
        val callId: String,
        val optionId: String,
    ) : AgentIntent

    /** Browse findings without answering the pending permission request. */
    public data class ShowJavaApprovalPage(
        val callId: String,
        val page: Int,
    ) : AgentIntent

    /** Visit a visible finding without changing the source or resolving the request. */
    public data class OpenJavaApprovalFinding(
        val callId: String,
        val offset: Int,
    ) : AgentIntent

    /** Check one finding in a pending full-file approval. */
    public data class PreviewApprovalFix(
        val callId: String,
        val offset: Int,
    ) : AgentIntent

    /** Preview the selected Java findings together using the original pending source offsets. */
    public data class PreviewApprovalFixes(
        val callId: String,
        val offsets: Set<Int>,
    ) : AgentIntent

    /** Discard this preview without answering the permission request. */
    public data class CancelApprovalFix(
        val callId: String,
        val previewId: Long,
    ) : AgentIntent

    /** Authorize one IDE-owned write of the exact corrected draft shown in the approval. */
    public data class WriteWithJavaFix(
        val callId: String,
        val previewId: Long,
    ) : AgentIntent

    /** Change a permission kind's policy. */
    public data class SetPermission(
        val kind: PermissionKind,
        val policy: PermissionPolicy,
    ) : AgentIntent

    /**
     * Enable or disable session-only Full Access (YOLO) mode.
     *
     * When enabled outside Plan mode, all ACP permission requests, workspace file callbacks,
     * and embedded MCP actions are auto-approved, and supported agents are switched to their
     * advertised native full-access mode.
     *
     * @property enabled Whether Full Access should be active for this session.
     */
    public data class SetFullAccess(
        val enabled: Boolean,
    ) : AgentIntent

    /** Select the agent-reported model with [modelId]. */
    public data class SetModel(
        val modelId: String,
    ) : AgentIntent

    /**
     * Switch the active session mode to [modeId].
     *
     * The conversation is kept. The agent's permission policies are unchanged.
     */
    public data class SetMode(
        val modeId: String,
    ) : AgentIntent

    /**
     * Launch [agentId] for a new chat.
     *
     * An idle chat is archived first. The composer draft, permission policies, and dock stay.
     * A running turn keeps the current agent.
     */
    public data class SelectAgent(
        val agentId: String,
    ) : AgentIntent

    /** Look again for installed agents. The open chat stays on its current agent. */
    public data object RefreshAgents : AgentIntent

    /** Expand the docked surface to the full perspective. */
    public data object ExpandToPerspective : AgentIntent

    /** Dock the perspective back to a tool window. */
    public data object DockToToolWindow : AgentIntent

    /** Show or hide the task panel beside the transcript in the perspective. */
    public data object ToggleTaskPanel : AgentIntent

    /** Enable or mute background alerts for the project. */
    public data class SetDesktopAlerts(
        val enabled: Boolean,
    ) : AgentIntent

    /** Update the composer input text. */
    public data class SetComposerInput(
        val text: String,
        /** Selection anchor; defaults to the end for programmatic insertion. */
        val selectionStart: Int = text.length,
        /** Selection focus, including reversed selections. */
        val selectionEnd: Int = selectionStart,
        /** Native edit receipt; null for programmatic replacements. Never persisted. */
        val editId: Long? = null,
    ) : AgentIntent

    /** Save a reading position for its explicit task, even if another task is now open. */
    public data class SaveConversationView(
        val recordId: String,
        val view: AgentConversationView,
    ) : AgentIntent

    /** Prepare a test prompt with its target visible before the user sends it. */
    public data object PrepareFileTests : AgentIntent

    /** Stage a copy of the active editor selection with an editable test request. */
    public data object PrepareSelectionTests : AgentIntent

    /** Attach the editor's current file if it belongs to this checkout. */
    public data object AttachCurrentFile : AgentIntent

    /** Attach the current selection when available. */
    public data object AttachCurrentSelection : AgentIntent

    /**
     * Attach the file or directory chosen from the `@` menu.
     *
     * @property path Workspace path included in the prompt.
     * @property label Chip text, usually the file name.
     */
    public data class AttachMention(
        val path: String,
        val label: String,
    ) : AgentIntent

    /**
     * Remove one composer chip.
     *
     * @property path Path of the attachment to remove.
     * @property selection True to remove the selection chip, false to remove the whole-file chip.
     */
    public data class RemoveAttachment(
        val path: String,
        val selection: Boolean,
    ) : AgentIntent

    /** Drop the queued follow-up so a later turn end does not send it. */
    public data class RemoveQueuedPrompt(
        val id: String,
    ) : AgentIntent

    /** Pauses automatic delivery without stopping the current turn. */
    public data object PauseQueue : AgentIntent

    /** Resumes queued delivery, starting immediately when no turn is running. */
    public data object ResumeQueue : AgentIntent

    /** Replaces queued text while retaining its identity and attached context. */
    public data class UpdateQueuedPrompt(
        val id: String,
        val prompt: String,
    ) : AgentIntent

    /** Moves a queued prompt by one position in the requested direction. */
    public data class MoveQueuedPrompt(
        val id: String,
        val earlier: Boolean,
    ) : AgentIntent

    /** Hold the session goal. A running turn is stopped so the loop does not continue. */
    public data object PauseGoal : AgentIntent

    /** Continue a paused goal with another work round. */
    public data object ResumeGoal : AgentIntent

    /** Remove the session goal. A running turn is stopped. */
    public data object ClearGoal : AgentIntent

    /** Put `/goal ` in the composer so the next send replaces the objective. */
    public data object ReplaceGoal : AgentIntent

    /** Hide the session review card. */
    public data object HideReview : AgentIntent

    /** Opens local file review without sending or clearing the composer. */
    public data object ShowReview : AgentIntent

    /** Remember the file selected in this conversation without making a review decision. */
    public data class SelectReviewFile(
        val owner: String?,
        val path: String,
    ) : AgentIntent

    /** Open the recorded changes for [path] without sending a message. */
    public data class ReviewPath(
        val path: String,
    ) : AgentIntent

    /** Validate the current snapshot again after a blocked revert. Never writes to disk. */
    public data class RecheckRevert(
        val path: String,
    ) : AgentIntent

    /** Apply the confirmed [pending] file-to-block selection only while it is still current. */
    public data class DecideReviewedFiles(
        val pending: Map<String, List<String>>,
        val keep: Boolean,
    ) : AgentIntent

    /** Collect a file or line-range review comment without sending it. */
    public data class AddReviewComment(
        val path: String,
        val lines: String,
        val text: String,
    ) : AgentIntent

    /** Request or acknowledge navigation to local check evidence. */
    public data class RevealChecks(
        val requested: Boolean,
    ) : AgentIntent

    /** Prepare a local failed command for review without sending anything. */
    public data class DraftCheckFix(
        val owner: String?,
        val workspace: String,
        val turnId: String,
        val toolId: String,
        val revision: Long?,
        val includeOutput: Boolean,
    ) : AgentIntent

    /** Change only the review checklist, leaving the diff and composer untouched. */
    public data class ResolveNote(
        val id: String,
        val resolved: Boolean,
    ) : AgentIntent

    /** Bind a note to the newly selected file and after-side lines. */
    public data class ReattachNote(
        val id: String,
        val path: String,
        val lines: String,
    ) : AgentIntent

    /** Remove a review comment. */
    public data class RemoveReviewComment(
        val id: String,
    ) : AgentIntent

    /** Move collected feedback into the editable composer for final review. */
    public data object ComposeReviewFeedback : AgentIntent

    /** Edit one field without transmitting the answer. */
    public data class AnswerQuestion(
        val id: String,
        val field: String,
        val values: List<String>,
    ) : AgentIntent

    /** Explicitly accept, decline, or cancel a structured question. */
    public data class ResolveQuestion(
        val id: String,
        val action: String,
    ) : AgentIntent

    /** Switches between agent-reported edits and all local Git changes. */
    public data class SetReviewScope(
        val scope: ReviewScope,
    ) : AgentIntent

    /** Rescans the checkout without modifying files or the Git index. */
    public data object RefreshWorkspaceReview : AgentIntent

    /** Loads a read-only preview for a path in the latest workspace scan. */
    public data class PreviewWorkspaceChange(
        val path: String,
    ) : AgentIntent

    /**
     * Keep all pending changes of the reviewed file [key].
     *
     * Keep acknowledges the edits already on disk without writing to the file.
     */
    public data class AcceptReviewFile(
        val key: String,
    ) : AgentIntent

    /**
     * Revert all pending changes of the reviewed file [key].
     *
     * Restoration requires saved original contents and no subsequent external or unsaved edits.
     */
    public data class DismissReviewFile(
        val key: String,
    ) : AgentIntent
}
