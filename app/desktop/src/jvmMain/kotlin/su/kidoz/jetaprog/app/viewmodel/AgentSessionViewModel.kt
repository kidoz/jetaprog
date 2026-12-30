package su.kidoz.jetaprog.app.viewmodel

import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import su.kidoz.jetaprog.acp.adapters.claude.openClaudeAdapter
import su.kidoz.jetaprog.acp.adapters.codex.openCodexAdapter
import su.kidoz.jetaprog.acp.adapters.common.launchProvider
import su.kidoz.jetaprog.acp.adapters.zcode.ZCODE_MODEL_REQUIRED
import su.kidoz.jetaprog.acp.adapters.zcode.openZCodeAdapter
import su.kidoz.jetaprog.acp.client.AcpClient
import su.kidoz.jetaprog.acp.client.AcpClientHandler
import su.kidoz.jetaprog.acp.client.StdioAgentConfig
import su.kidoz.jetaprog.acp.protocol.AcpDiagnostic
import su.kidoz.jetaprog.acp.protocol.AcpError
import su.kidoz.jetaprog.acp.protocol.AcpRequestException
import su.kidoz.jetaprog.acp.protocol.AcpTransport
import su.kidoz.jetaprog.acp.protocol.AvailableCommand
import su.kidoz.jetaprog.acp.protocol.ClientCapabilities
import su.kidoz.jetaprog.acp.protocol.ClientSessionCapabilities
import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.CreateElicitationRequest
import su.kidoz.jetaprog.acp.protocol.CreateElicitationResponse
import su.kidoz.jetaprog.acp.protocol.CreateTerminalRequest
import su.kidoz.jetaprog.acp.protocol.CreateTerminalResponse
import su.kidoz.jetaprog.acp.protocol.ElicitationCapabilities
import su.kidoz.jetaprog.acp.protocol.FileSystemCapability
import su.kidoz.jetaprog.acp.protocol.HttpHeader
import su.kidoz.jetaprog.acp.protocol.Implementation
import su.kidoz.jetaprog.acp.protocol.KillTerminalRequest
import su.kidoz.jetaprog.acp.protocol.LoadSessionResponse
import su.kidoz.jetaprog.acp.protocol.McpServer
import su.kidoz.jetaprog.acp.protocol.PermissionOption
import su.kidoz.jetaprog.acp.protocol.PermissionOptionKind
import su.kidoz.jetaprog.acp.protocol.PermissionOutcome
import su.kidoz.jetaprog.acp.protocol.PermissionToolCall
import su.kidoz.jetaprog.acp.protocol.PlanEntry
import su.kidoz.jetaprog.acp.protocol.ReadTextFileRequest
import su.kidoz.jetaprog.acp.protocol.ReadTextFileResponse
import su.kidoz.jetaprog.acp.protocol.ReleaseTerminalRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionRequest
import su.kidoz.jetaprog.acp.protocol.RequestPermissionResponse
import su.kidoz.jetaprog.acp.protocol.SessionConfigBooleanCapability
import su.kidoz.jetaprog.acp.protocol.SessionConfigCapabilities
import su.kidoz.jetaprog.acp.protocol.SessionConfigOption
import su.kidoz.jetaprog.acp.protocol.SessionFeatureCapability
import su.kidoz.jetaprog.acp.protocol.SessionMode
import su.kidoz.jetaprog.acp.protocol.SessionModeState
import su.kidoz.jetaprog.acp.protocol.SessionModelState
import su.kidoz.jetaprog.acp.protocol.SessionNotification
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.acp.protocol.StopReason
import su.kidoz.jetaprog.acp.protocol.TerminalOutputRequest
import su.kidoz.jetaprog.acp.protocol.TerminalOutputResponse
import su.kidoz.jetaprog.acp.protocol.ToolCallContent
import su.kidoz.jetaprog.acp.protocol.ToolCallLocation
import su.kidoz.jetaprog.acp.protocol.ToolCallStatus
import su.kidoz.jetaprog.acp.protocol.ToolKind
import su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitRequest
import su.kidoz.jetaprog.acp.protocol.WaitForTerminalExitResponse
import su.kidoz.jetaprog.acp.protocol.WriteTextFileRequest
import su.kidoz.jetaprog.app.AppVersion
import su.kidoz.jetaprog.app.WorkflowBinding
import su.kidoz.jetaprog.app.agent.AGENT_BUSY_NOTICE
import su.kidoz.jetaprog.app.agent.AgentApprovals
import su.kidoz.jetaprog.app.agent.AgentBackend
import su.kidoz.jetaprog.app.agent.AgentBringOutcome
import su.kidoz.jetaprog.app.agent.AgentBroughtChange
import su.kidoz.jetaprog.app.agent.AgentCatalogEntry
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentChoice
import su.kidoz.jetaprog.app.agent.AgentDraft
import su.kidoz.jetaprog.app.agent.AgentDraftAttachment
import su.kidoz.jetaprog.app.agent.AgentDraftReviewComment
import su.kidoz.jetaprog.app.agent.AgentFileReview
import su.kidoz.jetaprog.app.agent.AgentGoal
import su.kidoz.jetaprog.app.agent.AgentGoalStatus
import su.kidoz.jetaprog.app.agent.AgentHistoryMessage
import su.kidoz.jetaprog.app.agent.AgentHistoryRole
import su.kidoz.jetaprog.app.agent.AgentHistoryStore
import su.kidoz.jetaprog.app.agent.AgentJavaApproval
import su.kidoz.jetaprog.app.agent.AgentJavaReview
import su.kidoz.jetaprog.app.agent.AgentLaunch
import su.kidoz.jetaprog.app.agent.AgentLayoutPreferences
import su.kidoz.jetaprog.app.agent.AgentMessageCheckpoints
import su.kidoz.jetaprog.app.agent.AgentNavigationStore
import su.kidoz.jetaprog.app.agent.AgentPendingReview
import su.kidoz.jetaprog.app.agent.AgentPrefs
import su.kidoz.jetaprog.app.agent.AgentPrefsStore
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentTaskNavigation
import su.kidoz.jetaprog.app.agent.AgentTerminalRunner
import su.kidoz.jetaprog.app.agent.AgentTerminalSnapshot
import su.kidoz.jetaprog.app.agent.AgentWorkspaceReviewSource
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.AgentWorktreeLauncher
import su.kidoz.jetaprog.app.agent.ApprovedCommand
import su.kidoz.jetaprog.app.agent.CLAUDE_AGENT_ID
import su.kidoz.jetaprog.app.agent.CheckpointSkip
import su.kidoz.jetaprog.app.agent.FULL_ACCESS_IDE_ONLY_NOTICE
import su.kidoz.jetaprog.app.agent.FileSnapshot
import su.kidoz.jetaprog.app.agent.JavaFixCandidate
import su.kidoz.jetaprog.app.agent.JvmAgentTerminalManager
import su.kidoz.jetaprog.app.agent.MAX_IMAGE_ATTACHMENTS_PER_MESSAGE
import su.kidoz.jetaprog.app.agent.MAX_IMAGE_ATTACHMENT_BYTES
import su.kidoz.jetaprog.app.agent.agentLabel
import su.kidoz.jetaprog.app.agent.agentUnavailableNotice
import su.kidoz.jetaprog.app.agent.approvalText
import su.kidoz.jetaprog.app.agent.checkpointNotice
import su.kidoz.jetaprog.app.agent.commandForApproval
import su.kidoz.jetaprog.app.agent.fileScope
import su.kidoz.jetaprog.app.agent.findFullAccessBooleanConfigId
import su.kidoz.jetaprog.app.agent.findFullAccessModeId
import su.kidoz.jetaprog.app.agent.formatImageByteSize
import su.kidoz.jetaprog.app.agent.installedLaunches
import su.kidoz.jetaprog.app.agent.isFullAccessModeId
import su.kidoz.jetaprog.app.agent.kimiCliSessions
import su.kidoz.jetaprog.app.agent.loadProjectInstructions
import su.kidoz.jetaprog.app.agent.normalizeImageMimeType
import su.kidoz.jetaprog.app.agent.prepareJavaFixes
import su.kidoz.jetaprog.app.agent.requiresFileReview
import su.kidoz.jetaprog.app.agent.restoredLaunch
import su.kidoz.jetaprog.app.agent.scanAgentCatalog
import su.kidoz.jetaprog.app.agent.selectJavaFixes
import su.kidoz.jetaprog.app.agent.toModelOption
import su.kidoz.jetaprog.app.agent.uniqueTranscriptIds
import su.kidoz.jetaprog.app.agent.withAgentSearchPath
import su.kidoz.jetaprog.app.build.java.JavaAgentDiagnostic
import su.kidoz.jetaprog.app.build.java.JavaAgentValidation
import su.kidoz.jetaprog.app.build.java.MAX_JAVA_FINDINGS
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.app.mcp.McpConnections
import su.kidoz.jetaprog.app.ui.agent.AgentCommand
import su.kidoz.jetaprog.app.ui.agent.AgentConnection
import su.kidoz.jetaprog.app.ui.agent.AgentEditorAvailability
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentMenuRow
import su.kidoz.jetaprog.app.ui.agent.AgentOption
import su.kidoz.jetaprog.app.ui.agent.AgentReviewHunk
import su.kidoz.jetaprog.app.ui.agent.AgentSessionTelemetry
import su.kidoz.jetaprog.app.ui.agent.AgentStopState
import su.kidoz.jetaprog.app.ui.agent.AgentSwitchPrompt
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.ApprovalChoice
import su.kidoz.jetaprog.app.ui.agent.ApprovalChoiceRole
import su.kidoz.jetaprog.app.ui.agent.BRING_BUSY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_DIRTY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_EMPTY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_FAILED_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_FROM_WORKTREE_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_MAIN_BUSY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_PENDING_NOTICE
import su.kidoz.jetaprog.app.ui.agent.BRING_UNAVAILABLE_NOTICE
import su.kidoz.jetaprog.app.ui.agent.Block
import su.kidoz.jetaprog.app.ui.agent.CheckpointPreview
import su.kidoz.jetaprog.app.ui.agent.ComposerAttachment
import su.kidoz.jetaprog.app.ui.agent.ComposerImageAttachment
import su.kidoz.jetaprog.app.ui.agent.DiffDecision
import su.kidoz.jetaprog.app.ui.agent.DiffLine
import su.kidoz.jetaprog.app.ui.agent.DiffLineKind
import su.kidoz.jetaprog.app.ui.agent.EditorSnippet
import su.kidoz.jetaprog.app.ui.agent.ExternalHistory
import su.kidoz.jetaprog.app.ui.agent.ExternalSession
import su.kidoz.jetaprog.app.ui.agent.FILE_TEST_PROMPT
import su.kidoz.jetaprog.app.ui.agent.FollowUpDelivery
import su.kidoz.jetaprog.app.ui.agent.GOAL_BUSY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.GOAL_CAP_NOTICE
import su.kidoz.jetaprog.app.ui.agent.GOAL_EMPTY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.GOAL_FAILED_NOTICE
import su.kidoz.jetaprog.app.ui.agent.GOAL_PLAN_NOTICE
import su.kidoz.jetaprog.app.ui.agent.GOAL_ROUND_LIMIT
import su.kidoz.jetaprog.app.ui.agent.GoalCommand
import su.kidoz.jetaprog.app.ui.agent.JavaFindingLink
import su.kidoz.jetaprog.app.ui.agent.JavaFindingPage
import su.kidoz.jetaprog.app.ui.agent.JavaFindings
import su.kidoz.jetaprog.app.ui.agent.JavaFixPreview
import su.kidoz.jetaprog.app.ui.agent.MentionMatch
import su.kidoz.jetaprog.app.ui.agent.ModeOption
import su.kidoz.jetaprog.app.ui.agent.ModelOption
import su.kidoz.jetaprog.app.ui.agent.PermissionKind
import su.kidoz.jetaprog.app.ui.agent.PermissionPolicy
import su.kidoz.jetaprog.app.ui.agent.PlanStep
import su.kidoz.jetaprog.app.ui.agent.PlanStepStatus
import su.kidoz.jetaprog.app.ui.agent.Presence
import su.kidoz.jetaprog.app.ui.agent.QueuedFollowUp
import su.kidoz.jetaprog.app.ui.agent.REVIEW_BUSY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.ReviewComment
import su.kidoz.jetaprog.app.ui.agent.ReviewRevision
import su.kidoz.jetaprog.app.ui.agent.ReviewScope
import su.kidoz.jetaprog.app.ui.agent.ReviewVersion
import su.kidoz.jetaprog.app.ui.agent.SELECTION_TEST_PROMPT
import su.kidoz.jetaprog.app.ui.agent.SessionRestoration
import su.kidoz.jetaprog.app.ui.agent.ToolStatus
import su.kidoz.jetaprog.app.ui.agent.Turn
import su.kidoz.jetaprog.app.ui.agent.UsageRow
import su.kidoz.jetaprog.app.ui.agent.WORKTREE_ALREADY_NOTICE
import su.kidoz.jetaprog.app.ui.agent.WORKTREE_OPENING_NOTICE
import su.kidoz.jetaprog.app.ui.agent.WORKTREE_UNAVAILABLE_NOTICE
import su.kidoz.jetaprog.app.ui.agent.WorkspaceReviewState
import su.kidoz.jetaprog.app.ui.agent.attachNote
import su.kidoz.jetaprog.app.ui.agent.bringableRelativePaths
import su.kidoz.jetaprog.app.ui.agent.captureFeedback
import su.kidoz.jetaprog.app.ui.agent.chipLabel
import su.kidoz.jetaprog.app.ui.agent.commandExitCode
import su.kidoz.jetaprog.app.ui.agent.composeFeedback
import su.kidoz.jetaprog.app.ui.agent.draftCheckFix
import su.kidoz.jetaprog.app.ui.agent.elapsedMillis
import su.kidoz.jetaprog.app.ui.agent.goalCheckLabel
import su.kidoz.jetaprog.app.ui.agent.goalCheckPrompt
import su.kidoz.jetaprog.app.ui.agent.goalContinueLabel
import su.kidoz.jetaprog.app.ui.agent.goalContinuePrompt
import su.kidoz.jetaprog.app.ui.agent.goalEvidence
import su.kidoz.jetaprog.app.ui.agent.goalRefusal
import su.kidoz.jetaprog.app.ui.agent.goalResumeLabel
import su.kidoz.jetaprog.app.ui.agent.goalResumePrompt
import su.kidoz.jetaprog.app.ui.agent.goalWorkPrompt
import su.kidoz.jetaprog.app.ui.agent.historyAvailable
import su.kidoz.jetaprog.app.ui.agent.instructionChip
import su.kidoz.jetaprog.app.ui.agent.isPlanMode
import su.kidoz.jetaprog.app.ui.agent.isSafeRelative
import su.kidoz.jetaprog.app.ui.agent.judgeGoal
import su.kidoz.jetaprog.app.ui.agent.latestDiffs
import su.kidoz.jetaprog.app.ui.agent.mentionQuery
import su.kidoz.jetaprog.app.ui.agent.parseBringCommand
import su.kidoz.jetaprog.app.ui.agent.parseGoalCommand
import su.kidoz.jetaprog.app.ui.agent.parseReviewCommand
import su.kidoz.jetaprog.app.ui.agent.parseReviewLineRange
import su.kidoz.jetaprog.app.ui.agent.parseWorktreeCommand
import su.kidoz.jetaprog.app.ui.agent.persistedGoal
import su.kidoz.jetaprog.app.ui.agent.promptWithContext
import su.kidoz.jetaprog.app.ui.agent.promptWithInstructions
import su.kidoz.jetaprog.app.ui.agent.recheckNotes
import su.kidoz.jetaprog.app.ui.agent.recordUsage
import su.kidoz.jetaprog.app.ui.agent.relativeCheckoutPath
import su.kidoz.jetaprog.app.ui.agent.restoreRevisions
import su.kidoz.jetaprog.app.ui.agent.restoredGoal
import su.kidoz.jetaprog.app.ui.agent.restoredGoalNotice
import su.kidoz.jetaprog.app.ui.agent.reviewFiles
import su.kidoz.jetaprog.app.ui.agent.reviewRows
import su.kidoz.jetaprog.app.ui.agent.reviewVersion
import su.kidoz.jetaprog.app.ui.agent.savedRevisions
import su.kidoz.jetaprog.app.ui.agent.savedUsage
import su.kidoz.jetaprog.app.ui.agent.sessionTitle
import su.kidoz.jetaprog.app.ui.agent.summarizeSession
import su.kidoz.jetaprog.app.ui.agent.toAgentConfigOption
import su.kidoz.jetaprog.app.ui.agent.validReviewLines
import su.kidoz.jetaprog.app.ui.agent.withoutMentionToken
import su.kidoz.jetaprog.common.Disposable
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.document.LanguageId
import su.kidoz.jetaprog.editor.state.EditorIntent
import su.kidoz.jetaprog.editor.state.EditorState
import su.kidoz.jetaprog.editor.state.NavigationHighlight
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathException
import su.kidoz.jetaprog.platform.filesystem.WorkspacePathGuard
import su.kidoz.jetaprog.platform.process.ProcessExecutor
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Drives the AI agent surface from a single Agent Client Protocol session.
 *
 * Connects to an external coding agent on demand, maps its streamed updates into
 * the surface's [Block] model (text, tool-call, inline-diff and approval cards),
 * services the agent's file-system and permission callbacks via [AcpClientHandler],
 * and persists per-project preferences.
 *
 * @param projectPath the workspace root used as the session working directory.
 * @param fileSystem the file system used to satisfy the agent's file requests.
 * @param ideMcpEndpoint supplies the IDE's embedded MCP server so the agent can use the
 *   IDE's own tools; returns null when the server is not running.
 * @param transportFactory launches the configured agent transport; injectable for protocol testing.
 * @param editorContext reads the active editor file and selection when the user attaches context.
 * @param mentionSearch Finds project-wide file matches for a non-empty name without path separators.
 * @param mentionDispatcher Runs directory listings, path resolution and file searches off the UI thread.
 * @param openInIdeDiff opens an absolute project path in the version-control diff viewer.
 * @param openInEditor opens an absolute project path in the code editor, optionally at a one-based line.
 * @param isEditorDirty reports an unsaved editor buffer for an absolute path. Those files are skipped
 *   by a checkpoint restore.
 * @param onWorkspaceFilesChanged tells the editor and Git panel that these absolute paths were rewritten.
 * @param checkout Whether this session edits the main checkout or a linked worktree.
 * @param worktreeLauncher Creates the linked checkout for `/worktree`. Null refuses the command.
 * @param onWorktreeReady Tells the host to show the second session. Called again to switch back to it.
 * @param onBringBack Copies this worktree's files into the main checkout. Null refuses `/bring`.
 * @param discoverAgents Optional override for installed launches. By default these come from the same catalog scan.
 * @param discoverCatalog Reads the menu. Injected transports default to one local endpoint without scanning PATH.
 * @param agentChoice The agent a new chat launches. Linked worktrees inherit the initial choice.
 * @param onAgentSwitch Tells the other checkout to adopt [AgentLaunch]. Returns a notice to refuse
 *   the change, or null when this chat may switch.
 * @param remembersAgentChoice When true, the selected agent is saved as the project default.
 * @param workspaceReviewSource Read-only Git inspection for this checkout; null reports unavailable.
 * @param terminalRunner Manages ACP terminal commands; defaults to a JVM process runner.
 * @param openJavaFinding Dispatches navigation to a reviewed file or a separate proposal tab.
 * @param openDocumentContent Reads a live editor buffer, including background tabs.
 * @param javaBuildLevel Compiler source level for generated code in this checkout, excluding editor overrides.
 * @param awaitJavaBuildLevel Waits for the initial build settings before assessing a proposed Java write.
 * @param historyProcesses Runs optional provider CLI history queries for the selected checkout.
 * @param javaContext Resolves Java levels for checkout-local attachment paths, or the project when empty.
 */
public class AgentSessionViewModel(
    private val projectPath: String,
    private val fileSystem: FileSystem,
    private val ideMcpEndpoint: () -> IdeMcpEndpoint? = { null },
    private val transportFactory: (suspend (StdioAgentConfig) -> AcpTransport)? = null,
    private val editorContext: () -> EditorSnippet? = { null },
    private val mentionSearch: suspend (String) -> List<MentionMatch> = { emptyList() },
    private val openInIdeDiff: (String) -> Unit = {},
    private val openInEditor: (path: String, line: Int?) -> Unit = { _, _ -> },
    private val isEditorDirty: (String) -> Boolean = { false },
    private val onWorkspaceFilesChanged: (List<String>) -> Unit = {},
    private val checkout: AgentCheckout = AgentCheckout.MAIN,
    private val worktreeLauncher: AgentWorktreeLauncher? = null,
    private val onWorktreeReady: (AgentWorktree) -> Unit = {},
    private val onBringBack: (suspend (List<AgentBroughtChange>) -> AgentBringOutcome)? = null,
    private val discoverAgents: (() -> List<AgentLaunch>)? = null,
    private val discoverCatalog: suspend () -> List<AgentCatalogEntry> = {
        if (transportFactory == null) {
            scanAgentCatalog()
        } else {
            val endpoint = AgentLaunch(CLAUDE_AGENT_ID, "Claude", listOf("claude"))
            listOf(AgentCatalogEntry(endpoint.id, endpoint.label, "Injected ACP", endpoint, countsAsInstalled = true))
        }
    },
    private val agentChoice: AgentChoice = AgentChoice(),
    private val onAgentSwitch: (suspend (AgentLaunch) -> String?)? = null,
    private val remembersAgentChoice: Boolean = true,
    private val workspaceReviewSource: AgentWorkspaceReviewSource? = null,
    terminalRunner: AgentTerminalRunner? = null,
    private val javaContext: suspend (List<String>) -> String? = { null },
    private val javaBuildLevel: (String) -> LanguageLevel? = { null },
    private val openJavaFinding: (EditorIntent) -> Unit = {},
    private val openDocumentContent: (String) -> String? = { null },
    private val mcpConnections: McpConnections? = null,
    private val awaitJavaBuildLevel: suspend (String) -> LanguageLevel? = { javaBuildLevel(it) },
    private val historyProcesses: ProcessExecutor? = null,
    private val mentionDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Disposable,
    AcpClientHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val terminals: AgentTerminalRunner = terminalRunner ?: JvmAgentTerminalManager(scope)
    private val pendingTerminalSnapshots = ConcurrentHashMap<String, AgentTerminalSnapshot>()
    private var terminalFlushJob: Job? = null
    private var activeLaunch: AgentLaunch = agentChoice.launch
    private var chosenAgentId: String? = null

    private data class AgentCatalog(
        val installed: List<AgentLaunch>,
    )

    private var agents: AgentCatalog? = null
    private val prefsStore = AgentPrefsStore(fileSystem, projectPath)
    private val historyStore = AgentHistoryStore(fileSystem, projectPath)
    private val navigationStore = AgentNavigationStore(fileSystem, projectPath)
    private val navigationLoaded = CompletableDeferred<Unit>()
    private val navigationMutex = Mutex()
    private var navigationSaveJob: Job? = null
    private var contextReadJob: Job? = null
    private var contextGeneration: Long = 0
    private val pathGuard = WorkspacePathGuard { projectPath }

    private val pendingQuestions =
        mutableMapOf<String, Pair<AgentQuestionForm, CompletableDeferred<CreateElicitationResponse>>>()
    private val textBatcher = AgentTextBatcher(scope, ::appendText)
    private val _state = MutableStateFlow(AgentUiState(workspacePath = projectPath))

    /** The observable agent surface state. */
    public val state: StateFlow<AgentUiState> = _state.asStateFlow()

    private var client: AcpClient? = null
    private var sessionId: String? = null

    /**
     * Plan, mode, and commands that arrived before [sessionId] was known.
     * Flushed once `session/new` returns that session.
     */
    private var pendingSurface: PendingSurface? = null
    private var configRevision = 0L
    private var surfaceGeneration = 0L
    private var configMutex = Mutex()

    /** The transcript's agent session, retained when its connection closes. */
    private var conversationSessionId: String? = null
    private var recordId: String? = null
    private var externalPages: ExternalSessionPages? = null
    private var externalReplay: ExternalSessionReplay? = null
    private var historyJob: Job? = null
    private var sessionChangeJob: Job? = null
    private var approvalPreviewId = 0L
    private val writeMutex = Mutex()
    private val pendingApprovals = mutableMapOf<String, PendingApproval>()

    /** Serializes the claim of a new turn without blocking cancellation intents. */
    private val sendMutex = Mutex()

    /** Keeps overlapping history writes in the order they were captured. */
    private val historyMutex = Mutex()

    /** Coalesces streaming updates without postponing the save on every token. */
    private var recoverySaveJob: Job? = null
    private var recoverySaveDirty = false

    /** Invalidates completions belonging to an abandoned turn. */
    @Volatile
    private var turnGeneration = 0
    internal val parallelIdentity = Any()

    internal val workflowGeneration: Int get() = turnGeneration
    internal val workflow = MutableStateFlow<WorkflowBinding?>(null)

    internal fun showWorkflowReview(
        generation: Int,
        summary: String,
    ) {
        scope.launch {
            if (generation == turnGeneration && !state.value.isStreaming) {
                showReview(clearComposer = false)
                if (generation == turnGeneration) _state.update { it.copy(reviewNotice = summary) }
            }
        }
    }

    /** Drops mention results that belong to an older `@` query. */
    private var mentionSearchJob: Job? = null
    private var mentionGeneration = 0

    /** When true, [endTurn] sends the queued follow-up. Stop clears this. */
    private var deliverQueuedPrompt = false
    private var queueVersion = 0L
    private var queueSession = 0L
    private var queueDeliveryJob: Job? = null

    /** When true, the turn that just ended was the goal check rather than a work round. */
    private var goalChecking = false

    /** Automatic continuation rounds since the goal was set or resumed. */
    private var goalAutoRounds = 0

    /** Turns before this index are not evidence for the current objective. */
    private var goalBaseline = 0

    /** The linked checkout this main session already opened. */
    private var linkedWorktree: AgentWorktree? = null

    /** True while [worktreeLauncher] is creating the checkout. */
    private var worktreeOpening = false

    /** When true, cancel the running turn once no tool call is still running. */
    private var steerArmed = false

    /** Ends a stopped turn if the agent never answers the cancellation. */
    private var stopFallbackJob: Job? = null

    /** Full-file baselines and expected contents used by Keep and Revert. */
    private val fileReview = AgentFileReview()
    private val javaReview =
        AgentJavaReview(scope, javaBuildLevel) { reports, preview ->
            _state.update { state ->
                state.copy(
                    javaReviewWarnings = reports.mapValues { it.value.panelText },
                    javaReviewFindings = reports.mapValues { it.value.visibleFindings() },
                    javaReviewPages =
                        reports.mapNotNull { (path, report) -> report.findingPage()?.let { path to it } }.toMap(),
                    javaFixLocations = reports.mapValues { it.value.fixLocations },
                    javaFixPreview = preview,
                )
            }
        }
    private var workspaceReviewEpoch = 0
    private var workspaceRequest = 0
    private var workspaceBaselineAttempted = false

    /** File baselines taken at each user message. Not persisted. */
    private val checkpoints = AgentMessageCheckpoints()

    private val approvals = AgentApprovals()

    /** Full-file diffs can arrive on either side of the write callback during this turn. */
    private val correctedDrafts = mutableMapOf<String, CorrectedDraft>()

    /** Session mode active before Full Access bridged the agent to a native full-access mode. */
    private var modeBeforeFullAccess: String? = null

    /** Boolean ACP config option toggled on when Full Access bridged the agent. */
    private var bridgedBooleanConfigId: String? = null

    /** Runs process teardown off the UI thread after [dispose]. */
    private val shutdownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The model last chosen for each agent id. */
    private val modelIds = mutableMapOf<String, String>()

    // Keep confirmed ACP choices separate from legacy preferences imported from checkout files.
    private val configModelIds = mutableMapOf<String, String>()

    /** The single model from a preference file written before per-agent models. */
    private var legacyModelId: String? = null

    /** Completes once the on-disk preferences have been applied. */
    private val prefsLoaded = CompletableDeferred<AgentPrefs>()

    init {
        scope.launch {
            val navigation = navigationStore.load()
            _state.update { it.copy(taskNavigation = navigation) }
            applyDraft(navigation.newChatDraft)
            val selected = navigation.selectedRecordId
            if (selected != null) {
                val history = historyStore.list()
                _state.update { it.copy(sessionHistory = history) }
                val record = history.firstOrNull { it.id == selected }
                if (record != null) {
                    restoreTranscript(record, SessionRestoration.Pending)
                } else {
                    _state.update {
                        it.copy(agentNotice = "Saved conversation is unavailable. New chat is open.")
                    }
                }
            }
            val prefs = prefsStore.load()
            legacyModelId = prefs.modelId
            modelIds.putAll(prefs.modelIds)
            configModelIds.putAll(prefs.configModelIds)
            val legacyOwner = prefs.agentId?.takeIf { it.isNotBlank() } ?: CLAUDE_AGENT_ID
            val legacyModel = prefs.modelId
            if (legacyModel != null) modelIds.putIfAbsent(legacyOwner, legacyModel)
            if (remembersAgentChoice) {
                chosenAgentId = prefs.agentId
                agentChoice.prefer(prefs.agentId)
            }
            val savedChat = _state.value.sessionHistory.firstOrNull { it.id == recordId }
            val displayId =
                if (savedChat != null) {
                    savedChat.agentId?.takeIf { it.isNotBlank() } ?: CLAUDE_AGENT_ID
                } else {
                    chosenAgentId
                }
            _state.update {
                it.copy(
                    permissions = prefs.permissions,
                    docked = prefs.docked,
                    taskPanelVisible = prefs.taskPanelVisible,
                    desktopAlerts = prefs.desktopAlerts,
                    agent = displayId?.let { id -> AgentOption(id, agentLabel(id)) },
                )
            }
            prefsLoaded.complete(prefs)
            navigationLoaded.complete(Unit)
        }
    }

    /** Waits for checkout-local drafts and agent preferences without starting an agent process. */
    internal suspend fun awaitInitialization() {
        prefsLoaded.await()
    }

    /** Seed only a new checkout. Never replace a draft typed while its storage was loading. */
    internal fun seedTaskDraft(text: String) {
        scope.launch {
            awaitInitialization()
            val current = state.value
            if (current.activeRecordId == null && current.composerInput.isEmpty() && current.turns.isEmpty()) {
                handle(AgentIntent.SetComposerInput(text))
            }
        }
    }

    /** Start one literal task in a new linked checkout. Never interpret a task as a local slash command. */
    internal fun startAlternative(
        request: ParallelRequest,
        finished: (String?) -> Unit,
    ): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var failure: String? = null
            try {
                awaitInitialization()
                val sent = handleSend(request.prompt, emptyList(), clearComposer = false, parallel = request)
                failure = state.value.error ?: if (sent) null else "Task did not start. Check the session."
            } catch (cancelled: CancellationException) {
                failure = "Session closed."
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: "Agent unavailable."
            } finally {
                finished(failure)
            }
        }

    /** A delayed stop must never disarm the next turn or a replacement conversation. */
    internal fun stopAlternative(generation: Int) {
        scope.launch {
            if (generation == turnGeneration && state.value.isStreaming) requestStop()
        }
    }

    private fun canStartAlternative(request: ParallelRequest): Boolean =
        with(state.value) {
            checkout == AgentCheckout.WORKTREE && request.valid() && activeRecordId == null &&
                turns.isEmpty() && queuedPrompts.isEmpty() && composerInput.isEmpty() &&
                composerAttachments.isEmpty() && composerImages.isEmpty() && !isStreaming &&
                !fullAccess && restoration == null
        }

    /** Reuses a validated linked checkout for later `/worktree` commands. */
    internal fun rememberLinkedWorktree(tree: AgentWorktree) {
        linkedWorktree = tree
    }

    /** Explains why a saved checkout pair could not be reopened. */
    internal fun reportCheckoutRestoreFailure(message: String) {
        _state.update { it.copy(worktreeNotice = message) }
    }

    /** Dispatches a user [intent]. */
    public fun dispatch(intent: AgentIntent) {
        if (
            intent is AgentIntent.RestoreSession ||
            intent == AgentIntent.NewChat ||
            intent == AgentIntent.StopAndSwitch ||
            intent is AgentIntent.SelectAgent
        ) {
            dismissExternalHistory()
            sessionChangeJob?.cancel()
            sessionChangeJob = scope.launch { sendMutex.withLock { handle(intent) } }
        } else if (intent is AgentIntent.ExternalHistoryRequest) {
            if (historyJob?.isActive != true) {
                historyJob = scope.launch { sendMutex.withLock { handle(intent) } }
            }
        } else if (intent.isReviewDecision()) {
            // Serialize snapshot writes with other review decisions, new turns and session changes.
            scope.launch { sendMutex.withLock { handle(intent) } }
        } else {
            scope.launch { handle(intent) }
        }
    }

    private fun AgentIntent.isReviewDecision(): Boolean =
        this is AgentIntent.ApplyJavaFix || this is AgentIntent.RestoreCheckpoint ||
            this is AgentIntent.ApplyCheckpoint || this is AgentIntent.BranchFrom ||
            this is AgentIntent.AttachPaths || this == AgentIntent.CancelCheckpoint ||
            this is AgentIntent.RecheckRevert || this is AgentIntent.DecideReviewedFiles ||
            this is AgentIntent.AcceptReviewFile || this is AgentIntent.DismissReviewFile ||
            this is AgentIntent.KeepReviewHunk || this is AgentIntent.RevertReviewHunk ||
            this is AgentIntent.AcceptDiff || this is AgentIntent.RejectDiff ||
            this == AgentIntent.AcceptAll || this == AgentIntent.RevertAll

    private suspend fun handle(intent: AgentIntent) {
        navigationLoaded.await()
        when (intent) {
            AgentIntent.EnsureConnected -> {
                sendMutex.withLock {
                    prefsLoaded.await()
                    if (_state.value.restoration == SessionRestoration.Pending) return@withLock
                    if (ensureConnected() && _state.value.restoration !is SessionRestoration.TranscriptOnly) {
                        client?.let { ensureSession(it) }
                    }
                }
            }

            is AgentIntent.Send -> {
                submit(intent.prompt, intent.context, steer = false)
            }

            is AgentIntent.Steer -> {
                submit(intent.prompt, emptyList(), steer = true)
            }

            is AgentIntent.ReviewPath -> {
                showReview(clearComposer = false, target = intent.path)
            }

            is AgentIntent.DecideReviewedFiles -> {
                decideReviewedFiles(intent)
            }

            is AgentIntent.RecheckRevert -> {
                val file = reviewFiles(_state.value.turns).firstOrNull { it.key == intent.path }
                file?.pendingBlockIds?.firstOrNull()?.let { decideDiff(it, accept = false, checkOnly = true) }
            }

            is AgentIntent.SelectReviewFile -> {
                val state = _state.value
                if (state.reviewVisible && state.activeRecordId == intent.owner &&
                    state.reviewRows().any { it.key == intent.path }
                ) {
                    _state.update { it.copy(reviewTarget = intent.path) }
                    intent.owner?.let { id ->
                        if (state.taskNavigation.tasks[id]?.reviewPath != intent.path) {
                            _state.update { current ->
                                val navigation = current.taskNavigation
                                val task = navigation.tasks[id] ?: AgentTaskNavigation()
                                val updated = navigation.tasks + (id to task.copy(reviewPath = intent.path))
                                current.copy(taskNavigation = navigation.copy(tasks = updated))
                            }
                            scheduleNavigationSave()
                        }
                    }
                }
            }

            AgentIntent.ShowReview -> {
                showReview(clearComposer = false)
            }

            is AgentIntent.OpenJavaReviewFinding -> {
                openReviewFinding(intent.path, intent.offset)
            }

            is AgentIntent.ShowJavaReviewPage -> {
                if (canNavigateJavaReview()) javaReview.showPage(intent.path, intent.page)
            }

            is AgentIntent.PreviewJavaFix -> {
                previewReviewFixes(intent.path, setOf(intent.offset), together = false)
            }

            is AgentIntent.PreviewJavaFixes -> {
                previewReviewFixes(intent.path, intent.offsets, together = true)
            }

            is AgentIntent.CancelJavaFix -> {
                javaReview.cancel(intent.id)
            }

            is AgentIntent.ApplyJavaFix -> {
                applyJavaFix(intent.id)
            }

            is AgentIntent.SetReviewScope -> {
                if (intent.scope != ReviewScope.AGENT) javaReview.cancel()
                _state.update { it.copy(reviewScope = intent.scope) }
                if (intent.scope == ReviewScope.WORKSPACE) refreshWorkspaceReview()
            }

            AgentIntent.RefreshWorkspaceReview -> {
                refreshWorkspaceReview()
            }

            is AgentIntent.PreviewWorkspaceChange -> {
                previewWorkspaceChange(intent.path)
            }

            AgentIntent.Stop -> {
                handleStop()
            }

            AgentIntent.NewChat -> {
                leaveRunningChat(AgentSwitchPrompt(worktreeAvailable = canOpenWorktree())) { startNewChat() }
            }

            AgentIntent.StopAndSwitch -> {
                val prompt = _state.value.switchPrompt ?: return
                _state.update { it.copy(switchPrompt = null) }
                if (prompt.recordId == null) startNewChat() else restoreSession(prompt.recordId)
            }

            AgentIntent.CancelSwitch -> {
                _state.update { it.copy(switchPrompt = null) }
            }

            AgentIntent.SwitchInWorktree -> {
                _state.update { it.copy(switchPrompt = null) }
                openWorktree(clearComposer = false)
            }

            AgentIntent.ShowContext -> {
                _state.update { it.copy(contextVisible = true) }
                refreshContextPreview()
            }

            AgentIntent.RefreshContext -> {
                if (_state.value.contextVisible) refreshContextPreview()
            }

            AgentIntent.HideContext -> {
                contextGeneration++
                contextReadJob?.cancel()
                _state.update { it.copy(contextVisible = false) }
            }

            AgentIntent.ShowHistory -> {
                rememberDraft()
                archiveConversation()
                val records = historyStore.list()
                _state.update { it.copy(sessionHistory = records, historyVisible = true, historyError = null) }
            }

            is AgentIntent.ExternalHistoryRequest -> {
                manageExternalHistory(intent)
            }

            AgentIntent.ShowLocalHistory -> {
                dismissExternalHistory()
            }

            AgentIntent.HideHistory -> {
                dismissExternalHistory()
                _state.update { it.copy(historyVisible = false) }
            }

            is AgentIntent.SetSessionPinned -> {
                organizeTask(intent.recordId) { it.copy(pinned = intent.pinned) }
            }

            is AgentIntent.SetSessionArchived -> {
                organizeTask(intent.recordId) { it.copy(archived = intent.archived) }
            }

            is AgentIntent.SetTranscriptContext -> {
                sendMutex.withLock {
                    _state.update { state ->
                        val saved = state.restoration as? SessionRestoration.TranscriptOnly ?: return@update state
                        if (state.activeRecordId != intent.recordId || saved.agentId != activeLaunch.id) {
                            return@update state
                        }
                        state.copy(restoration = saved.copy(includeTranscript = intent.include))
                    }
                }
            }

            is AgentIntent.RestoreSession -> {
                val recordId = intent.recordId
                leaveRunningChat(AgentSwitchPrompt(recordId, canOpenWorktree())) { restoreSession(recordId) }
            }

            is AgentIntent.DeleteSession -> {
                deleteSession(intent.recordId)
            }

            is AgentIntent.ToggleToolCall -> {
                toggleTool(intent.blockId)
            }

            is AgentIntent.AcceptDiff -> {
                decideDiff(intent.blockId, accept = true)
            }

            is AgentIntent.RejectDiff -> {
                decideDiff(intent.blockId, accept = false)
            }

            is AgentIntent.AnswerQuestion -> {
                _state.update {
                    it.copy(
                        questions =
                            it.questions.map { question ->
                                if (question.id == intent.id &&
                                    question.fields.any { field -> field.id == intent.field }
                                ) {
                                    question.copy(
                                        answers = question.answers + (intent.field to intent.values),
                                        error = null,
                                    )
                                } else {
                                    question
                                }
                            },
                    )
                }
            }

            is AgentIntent.ResolveQuestion -> {
                resolveQuestion(intent.id, intent.action)
            }

            is AgentIntent.RevealChecks -> {
                _state.update {
                    it.copy(
                        revealChecks = intent.requested,
                        reviewVisible = !intent.requested && it.reviewVisible,
                    )
                }
            }

            is AgentIntent.DraftCheckFix -> {
                _state.update { it.draftCheckFix(intent) }
                rememberDraft()
            }

            is AgentIntent.AddReviewComment -> {
                if (intent.path.isNotBlank() && intent.text.isNotBlank() && validReviewLines(intent.lines)) {
                    _state.update {
                        it.copy(
                            reviewComments =
                                it.reviewComments +
                                    it.attachNote(
                                        ReviewComment(
                                            UUID.randomUUID().toString(),
                                            intent.path,
                                            intent.lines,
                                            intent.text.trim(),
                                            it.reviewScope,
                                        ),
                                    ),
                        )
                    }
                }
                rememberDraft()
            }

            is AgentIntent.RemoveReviewComment -> {
                _state.update {
                    it.copy(
                        reviewComments =
                            it.reviewComments.filterNot { comment ->
                                comment.id ==
                                    intent.id
                            },
                    )
                }
                rememberDraft()
            }

            AgentIntent.ComposeReviewFeedback -> {
                _state.update { it.composeFeedback() }
                rememberDraft()
            }

            is AgentIntent.ResolveNote -> {
                _state.update { state ->
                    state.copy(
                        reviewComments =
                            state.reviewComments.map {
                                if (it.id == intent.id) {
                                    it.copy(resolved = intent.resolved)
                                } else {
                                    it
                                }
                            },
                    )
                }
                rememberDraft()
            }

            is AgentIntent.ReattachNote -> {
                _state.update { state ->
                    state.copy(
                        reviewComments =
                            state.reviewComments.map { note ->
                                if (note.id == intent.id && note.scope == state.reviewScope &&
                                    parseReviewLineRange(intent.lines) != null
                                ) {
                                    val updated = state.attachNote(note.copy(path = intent.path, lines = intent.lines))
                                    if (updated.needsRecheck) note.copy(needsRecheck = true) else updated
                                } else {
                                    note
                                }
                            },
                    )
                }
                rememberDraft()
            }

            is AgentIntent.OpenDiff -> {
                openDiff(intent.blockId)
            }

            is AgentIntent.OpenFileLocation -> {
                openFileLocation(intent.path, intent.line)
            }

            AgentIntent.OpenWorktree -> {
                openWorktree(clearComposer = false)
            }

            AgentIntent.BringWorktreeChanges -> {
                bringChanges(clearComposer = false)
            }

            is AgentIntent.KillTerminal -> {
                killUserTerminal(intent.terminalId)
            }

            is AgentIntent.RestoreCheckpoint -> {
                previewCheckpoint(intent.turnId)
            }

            AgentIntent.CancelCheckpoint -> {
                _state.update { it.copy(checkpointPreview = null) }
            }

            is AgentIntent.ApplyCheckpoint -> {
                applyCheckpoint(intent)
            }

            is AgentIntent.AttachPaths -> {
                attachPaths(intent)
            }

            is AgentIntent.BranchFrom -> {
                branchFrom(intent)
            }

            AgentIntent.AcceptAll -> {
                decideAll(accept = true)
            }

            AgentIntent.RevertAll -> {
                decideAll(accept = false)
            }

            is AgentIntent.OpenJavaApprovalFinding -> {
                val draft = pendingApprovals[intent.callId]?.java ?: return
                val target = draft.report.diagnosticAt(intent.offset) ?: return
                openJavaFinding(
                    EditorIntent.OpenVirtualDocument(
                        uri = DocumentUri("agent-proposal://${draft.previewId}"),
                        name = "Proposed ${draft.path.substringAfterLast('/').substringAfterLast('\\')}",
                        content = draft.source,
                        languageId = LanguageId.JAVA,
                        position = target.position,
                        highlight = target.highlight,
                    ),
                )
            }

            is AgentIntent.ShowJavaApprovalPage -> {
                val report = pendingApprovals[intent.callId]?.java?.showPage(intent.page) ?: return
                mutateBlock(intent.callId) { block ->
                    if (block is Block.Approval && !block.resolved) {
                        block.copy(
                            javaWarning = report.panelText,
                            javaFindings = report.visibleFindings(),
                            javaFindingPage = report.findingPage(),
                            javaFixLocations = report.fixLocations,
                            javaFixPreview = null,
                        )
                    } else {
                        block
                    }
                }
            }

            is AgentIntent.PreviewApprovalFix -> {
                previewApprovalFix(intent.callId, setOf(intent.offset), together = false)
            }

            is AgentIntent.PreviewApprovalFixes -> {
                previewApprovalFix(intent.callId, intent.offsets)
            }

            is AgentIntent.CancelApprovalFix -> {
                val draft = pendingApprovals[intent.callId]?.java
                if (draft?.candidate?.preview?.id == intent.previewId) {
                    draft.clearPreview()
                    publishApprovalPreview(intent.callId, null)
                }
            }

            is AgentIntent.WriteWithJavaFix -> {
                approveJavaFix(intent.callId, intent.previewId)
            }

            is AgentIntent.SelectApproval -> {
                resolveApproval(intent.callId, intent.optionId)
            }

            is AgentIntent.SetPermission -> {
                approvals.clear()
                _state.update { it.copy(permissions = it.permissions + (intent.kind to intent.policy)) }
                persist()
            }

            is AgentIntent.SetFullAccess -> {
                approvals.clear()
                setFullAccess(intent.enabled)
            }

            is AgentIntent.SetBooleanConfigOption -> {
                if (intent.configId == bridgedBooleanConfigId) bridgedBooleanConfigId = null
                setSessionConfig(intent.configId, JsonPrimitive(intent.value))
            }

            is AgentIntent.SetConfigOption -> {
                val isModeOption =
                    _state.value.configOptions?.any {
                        it.id == intent.configId && it.category == "mode" && it.booleanValue == null
                    } == true
                if (isModeOption && !isFullAccessModeId(intent.value)) {
                    modeBeforeFullAccess = null
                }
                setConfigOption(intent.configId, intent.value)
            }

            is AgentIntent.SetModel -> {
                setModel(intent.modelId)
            }

            is AgentIntent.SetMode -> {
                setMode(intent.modeId, userInitiated = true)
            }

            is AgentIntent.SelectAgent -> {
                selectAgent(intent.agentId)
            }

            AgentIntent.RefreshAgents -> {
                sendMutex.withLock { catalog(refresh = true) }
            }

            AgentIntent.ExpandToPerspective -> {
                _state.update { it.copy(docked = false) }
                persist()
            }

            AgentIntent.DockToToolWindow -> {
                _state.update { it.copy(docked = true) }
                persist()
            }

            is AgentIntent.SetDesktopAlerts -> {
                _state.update { it.copy(desktopAlerts = intent.enabled) }
                persist()
            }

            AgentIntent.ToggleTaskPanel -> {
                _state.update { it.copy(taskPanelVisible = !it.taskPanelVisible) }
                persist()
            }

            is AgentIntent.SaveConversationView -> {
                val navigation = _state.value.taskNavigation
                if (intent.recordId == recordId || intent.recordId in navigation.tasks) {
                    val task = navigation.tasks[intent.recordId] ?: AgentTaskNavigation()
                    val view =
                        intent.view.copy(
                            index = intent.view.index.coerceAtLeast(0),
                            offset = intent.view.offset.coerceAtLeast(0),
                        )
                    if (view != task.view) {
                        _state.update {
                            it.copy(
                                taskNavigation =
                                    it.taskNavigation.copy(
                                        tasks =
                                            it.taskNavigation.tasks + (intent.recordId to task.copy(view = view)),
                                    ),
                            )
                        }
                        scheduleNavigationSave()
                    }
                }
            }

            is AgentIntent.SetComposerInput -> {
                updateComposerInput(intent.text, intent.selectionStart, intent.selectionEnd, intent.editId)
            }

            AgentIntent.PrepareFileTests -> {
                prepareFileTests()
            }

            AgentIntent.PrepareSelectionTests -> {
                prepareFileTests(selection = true)
            }

            AgentIntent.AttachCurrentFile -> {
                attachFromEditor(selection = false)
            }

            AgentIntent.AttachCurrentSelection -> {
                attachFromEditor(selection = true)
            }

            is AgentIntent.AttachMention -> {
                attachMention(intent.path, intent.label)
            }

            is AgentIntent.RemoveAttachment -> {
                removeAttachment(intent.path, intent.selection)
            }

            is AgentIntent.AttachImage -> {
                attachImage(intent.label, intent.mimeType, intent.base64Data, intent.byteSize)
            }

            is AgentIntent.RemoveImage -> {
                removeImage(intent.id)
            }

            is AgentIntent.ReportImageError -> {
                _state.update { it.withLiveError(intent.message) }
            }

            is AgentIntent.RemoveQueuedPrompt -> {
                changeQueue { queue -> queue.filterNot { it.id == intent.id } }
            }

            AgentIntent.PauseQueue -> {
                disarmQueue()
            }

            AgentIntent.ResumeQueue -> {
                deliverQueuedPrompt = true
                _state.update { it.copy(queuePaused = false) }
                startQueueDelivery()
            }

            is AgentIntent.UpdateQueuedPrompt -> {
                val text = intent.prompt.trim()
                if (text.isNotEmpty()) {
                    changeQueue { queue ->
                        queue.map { if (it.id == intent.id) it.copy(prompt = text) else it }
                    }
                }
            }

            is AgentIntent.MoveQueuedPrompt -> {
                changeQueue { queue ->
                    val index = queue.indexOfFirst { it.id == intent.id }
                    val target = index + if (intent.earlier) -1 else 1
                    if (index < 0 || target !in queue.indices) {
                        queue
                    } else {
                        queue.toMutableList().apply {
                            add(target, removeAt(index))
                        }
                    }
                }
            }

            AgentIntent.PauseGoal -> {
                pauseGoal()
            }

            AgentIntent.ResumeGoal -> {
                resumeGoal(clearComposer = false)
            }

            AgentIntent.ClearGoal -> {
                clearGoal(clearComposer = false)
            }

            AgentIntent.ReplaceGoal -> {
                _state.update { it.copy(composerInput = "/goal ", goalNotice = null) }
            }

            AgentIntent.HideReview -> {
                javaReview.cancel()
                _state.update { it.copy(reviewVisible = false) }
            }

            is AgentIntent.AcceptReviewFile -> {
                decideReviewFile(intent.key, accept = true)
            }

            is AgentIntent.DismissReviewFile -> {
                decideReviewFile(intent.key, accept = false)
            }

            is AgentIntent.KeepReviewHunk -> {
                keepReviewHunk(intent.path, intent.hunkIndex)
            }

            is AgentIntent.RevertReviewHunk -> {
                revertReviewHunk(intent.path, intent.hunkIndex)
            }
        }
        rememberDraft()
    }

    private fun previewReviewFixes(
        path: String,
        offsets: Set<Int>,
        together: Boolean,
    ) {
        val state = _state.value
        if (!state.reviewVisible || state.reviewScope != ReviewScope.AGENT || state.isStreaming) return
        _state.update { it.copy(reviewNotice = null) }
        javaReview.request(path, offsets, together)
    }

    /** Apply only the reviewed replacement while preserving the original Keep/Revert baseline. */
    private suspend fun applyJavaFix(id: Long) {
        val state = _state.value
        val preview = state.javaFixPreview?.takeIf { it.id == id && it.diffs.isNotEmpty() } ?: return
        if (!state.reviewVisible || state.reviewScope != ReviewScope.AGENT || state.isStreaming) return
        val path = preview.path

        fun blocked(reason: String) {
            javaReview.cancel(id)
            _state.update { it.copy(reviewNotice = "Java fix blocked. $reason") }
        }
        if (resolvedPath(path) != path) return blocked("The file is no longer in this project.")
        val current = currentSnapshot(path)
        if (_state.value.javaFixPreview != preview) return
        if (isEditorDirty(path)) return blocked("Save or revert unsaved editor changes first.")
        if (resolvedPath(path) != path || current?.content == null) return blocked("Cannot verify the current file.")
        val baseline =
            fileReview.revertTarget(path, current)
                ?: return blocked("The file changed outside the pending agent edits.")
        val updated =
            javaReview.verifiedReplacement(id, path, current.content)
                ?: return blocked("The file or build level changed. Review it again.")
        javaReview.cancel(id)
        fileSystem.writeText(path, updated).getOrElse {
            return blocked(it.message ?: "Could not write the file.")
        }
        val after = FileSnapshot(existed = true, content = updated)
        fileReview.record(path, current, after)
        checkpoints.noteDisk(path, after)
        invalidateCheckEvidence()
        if (baseline.existed) {
            refreshDiffPreview(path)
        } else {
            val (lines, added, removed) = computeDiff(null, updated)
            updateDiffPreview(path, lines, added, removed)
        }
        _state.update {
            it.copy(
                reviewConflicts = it.reviewConflicts - path,
                reviewNotice =
                    if (preview.selectedOffsets.isEmpty()) {
                        "Applied ${preview.title}"
                    } else {
                        val changes = if (preview.fixCount == 1) "1 Java fix" else "${preview.fixCount} Java fixes"
                        "Applied $changes to ${File(path).name}."
                    },
            )
        }
        publishReviewCounts()
        persistReviewDecision()
        onWorkspaceFilesChanged(listOf(path))
    }

    /**
     * Accepts a single hunk by folding it into the file's pending baseline. No disk write happens.
     *
     * When that was the last pending hunk the file completes as kept.
     */
    private suspend fun keepReviewHunk(
        rawPath: String,
        hunkIndex: Int,
    ) {
        if (_state.value.isStreaming) {
            _state.update { it.copy(reviewNotice = REVIEW_BUSY_NOTICE) }
            return
        }
        val path = runCatching { pathGuard.resolve(rawPath) }.getOrNull()
        if (path == null) {
            reviewConflict(rawPath, "Cannot review this path outside the project.")
            return
        }
        if (!fileReview.keepHunk(path, hunkIndex)) {
            reviewConflict(path, "This change is no longer pending. Refresh review and try again.")
            return
        }
        invalidateCheckEvidence()
        if (!fileReview.hasHunks(path)) {
            fileReview.keep(path)
            finishFileReview(path, DiffDecision.ACCEPTED)
        } else {
            refreshDiffPreview(path)
            publishReviewCounts()
            persistReviewDecision()
        }
    }

    /**
     * Restores a single hunk to its pre-edit lines, leaving the file's other hunks pending.
     *
     * The same guards as a file-level revert apply: the agent must be idle, the editor must have no
     * unsaved buffer, and the file on disk must still match the recorded snapshot.
     */
    private suspend fun revertReviewHunk(
        rawPath: String,
        hunkIndex: Int,
    ) {
        if (_state.value.isStreaming) {
            _state.update { it.copy(reviewNotice = REVIEW_BUSY_NOTICE) }
            return
        }
        val path = runCatching { pathGuard.resolve(rawPath) }.getOrNull()
        if (path == null) {
            reviewConflict(rawPath, "Cannot review this path outside the project.")
            return
        }
        if (isEditorDirty(path)) {
            reviewConflict(path, "Revert blocked: this file has unsaved editor changes.")
            return
        }
        val current = currentSnapshot(path)
        if (current == null || !fileReview.matchesRecorded(path, current)) {
            reviewConflict(
                path,
                "Revert blocked: this file changed outside the pending agent edits. Review it manually.",
            )
            return
        }
        val restored = fileReview.revertedHunkText(path, hunkIndex)
        if (restored == null) {
            reviewConflict(path, "This change is no longer pending. Refresh review and try again.")
            return
        }
        val result = fileSystem.writeText(path, restored)
        if (result.isFailure) {
            reviewConflict(path, "Revert failed: ${result.exceptionOrNull()?.message ?: "file operation failed"}")
            return
        }
        fileReview.revertedHunk(path, restored)
        checkpoints.noteDisk(path, FileSnapshot(existed = true, content = restored))
        invalidateCheckEvidence()
        if (!fileReview.hasHunks(path)) {
            fileReview.keep(path)
            finishFileReview(path, DiffDecision.REJECTED)
        } else {
            refreshDiffPreview(path)
            publishReviewCounts()
            persistReviewDecision()
        }
        onWorkspaceFilesChanged(listOf(path))
    }

    // ------------------------------------------------------------------------
    // Agent picker
    // ------------------------------------------------------------------------

    /**
     * Archives this chat and launches [launch] on the other checkout when that checkout is idle.
     *
     * Returns a notice when the other checkout is busy. The caller's own process stays up until
     * the caller switches too.
     */
    internal suspend fun acceptSharedAgent(launch: AgentLaunch) {
        sendMutex.withLock {
            agentChoice.launch = launch
            if (remembersAgentChoice) {
                chosenAgentId = launch.id
                persist()
            }
            if (launch != activeLaunch) switchOnto(launch, reconnect = client != null)
        }
    }

    /**
     * Points this checkout at [launch].
     *
     * A connected process is replaced. A checkout that has not connected yet keeps the launch
     * for its next connection.
     */
    internal suspend fun applySharedAgent(launch: AgentLaunch) {
        sendMutex.withLock {
            if (launch == activeLaunch) return@withLock
            switchOnto(launch, reconnect = client != null)
        }
    }

    private suspend fun selectAgent(agentId: String) {
        prefsLoaded.await()
        val menu = catalog(refresh = true)
        val launch =
            menu.installed.firstOrNull { it.id == agentId } ?: return
        if (launch == activeLaunch && _state.value.agent?.id == launch.id) {
            _state.update { it.copy(agentNotice = null) }
            return
        }
        if (_state.value.isStreaming) {
            _state.update { it.copy(agentNotice = AGENT_BUSY_NOTICE) }
            return
        }
        val previous = agentChoice.launch
        agentChoice.launch = launch
        val refusal = onAgentSwitch?.invoke(launch)
        if (refusal != null) {
            agentChoice.launch = previous
            _state.update { it.copy(agentNotice = refusal) }
            return
        }
        if (remembersAgentChoice) {
            chosenAgentId = launch.id
            persist()
        }
        switchOnto(launch, reconnect = true)
    }

    private suspend fun switchOnto(
        launch: AgentLaunch,
        reconnect: Boolean,
    ) {
        dismissExternalHistory()
        rememberDraft()
        saveNavigation()
        clearQueuedPrompt()
        freezeGoalPaused(notice = null, keepNotice = true)
        archiveConversation()
        clearFileMemory()
        sessionId = null
        conversationSessionId = null
        recordId = null
        resetGoalLoop()
        activeLaunch = launch
        if (client != null) resetConnection()
        _state.update {
            it.copy(
                turns = emptyList(),
                interrupted = false,
                stopState = AgentStopState.NONE,
                isStreaming = false,
                presence = null,
                error = null,
                errorFromHistory = false,
                restoration = null,
                activeRecordId = null,
                goal = null,
                goalNotice = null,
                reviewVisible = false,
                revealChecks = false,
                checkDrafts = emptyList(),
                reviewComments = emptyList(),
                reviewNotice = null,
                agentNotice = null,
                switchPrompt = null,
                connection = if (client == null) AgentConnection.DISCONNECTED else it.connection,
                agent = AgentOption(launch.id, launch.label),
            )
        }
        // Changing providers carries the visible prompt into the new provider's chat.
        rememberDraft()
        if (reconnect && ensureConnected()) {
            client?.let { ensureSession(it) }
        }
    }

    /** Returns a new chat to the saved agent after a restored chat used a different one. */
    private suspend fun alignWithChosenAgent() {
        val chosen = agentChoice.launch
        if (chosen != activeLaunch) {
            activeLaunch = chosen
            if (client != null) resetConnection()
        }
        val display =
            if (agents == null) {
                chosenAgentId?.let { AgentOption(it, agentLabel(it)) }
            } else {
                AgentOption(chosen.id, chosen.label)
            }
        _state.update {
            it.copy(
                connection = if (client == null) AgentConnection.DISCONNECTED else it.connection,
                agent = display,
                agentNotice = null,
            )
        }
    }

    /**
     * Selects the agent stored on [record] before `session/load`.
     *
     * Returns false when that agent is not installed. The current process is closed so a later
     * message cannot resume the chat on a different agent.
     */
    private suspend fun prepareRestoredAgent(record: AgentSessionRecord): Boolean {
        val target = restoredLaunch(record.agentId, catalog(refresh = true).installed)
        if (target == null) {
            if (client != null) resetConnection()
            val notice = agentUnavailableNotice(agentLabel(record.agentId))
            _state.update {
                it.copy(
                    connection = AgentConnection.DISCONNECTED,
                    agentNotice = notice,
                )
            }
            return false
        }
        if (target != activeLaunch) {
            if (client != null) resetConnection()
            activeLaunch = target
        }
        _state.update { it.copy(agent = AgentOption(target.id, target.label), agentNotice = null) }
        return true
    }

    /** Populate either Agent surface without starting a transport or resuming a saved conversation. */
    internal suspend fun loadAgents() {
        navigationLoaded.await()
        sendMutex.withLock { catalog() }
    }

    /** Called under sendMutex so the first connection and a window opening share one scan. */
    private suspend fun catalog(refresh: Boolean = false): AgentCatalog {
        if (!refresh) agents?.let { return it }
        val entries = discoverCatalog()
        val installed = discoverAgents?.invoke() ?: entries.installedLaunches()
        if (agents == null || activeLaunch.command.isEmpty()) {
            activeLaunch = agentChoice.resolve(installed)
            if (remembersAgentChoice && activeLaunch.command.isNotEmpty()) chosenAgentId = activeLaunch.id
        }
        val pending =
            if (_state.value.restoration == SessionRestoration.Pending) {
                _state.value.sessionHistory.firstOrNull { it.id == recordId }
            } else {
                null
            }
        var notice: String? = null
        if (pending != null) {
            val target = restoredLaunch(pending.agentId, installed)
            if (target == null) {
                notice = agentUnavailableNotice(agentLabel(pending.agentId))
            } else {
                activeLaunch = target
            }
        }
        val result = AgentCatalog(installed)
        agents = result
        _state.update {
            it.copy(
                availableAgents = installed.map { launch -> AgentOption(launch.id, launch.label) },
                agentMenu = entries.map { entry -> entry.toMenuRow() },
                agent = if (notice == null) AgentOption(activeLaunch.id, activeLaunch.label) else it.agent,
                agentNotice = if (pending != null) notice else it.agentNotice,
            )
        }
        return result
    }

    private fun AgentCatalogEntry.toMenuRow(): AgentMenuRow =
        AgentMenuRow(
            id = id,
            name = label,
            detail = detail,
            selectable = launch != null,
            warning = warning,
        )

    // ------------------------------------------------------------------------
    // Connection
    // ------------------------------------------------------------------------

    // A live failure may have the same message as the one saved with the transcript.
    private fun AgentUiState.withLiveError(
        message: String,
        connection: AgentConnection = this.connection,
    ): AgentUiState = copy(connection = connection, error = message, errorFromHistory = false)

    private val connectionMutex = Mutex()

    private suspend fun ensureConnected(forHistory: Boolean = false): Boolean =
        connectionMutex.withLock {
            if (!forHistory && _state.value.restoration == SessionRestoration.Pending) return false
            val current = client
            if (current != null && current.isOpen && _state.value.connection == AgentConnection.CONNECTED) return true
            if (current != null) resetConnection()
            catalog()
            if (activeLaunch.command.isEmpty()) {
                _state.update {
                    it.withLiveError("Install a supported agent and refresh the agent menu.", AgentConnection.ERROR)
                }
                return false
            }
            _state.update { it.copy(connection = AgentConnection.CONNECTING, error = null, errorFromHistory = false) }
            try {
                openConnection()
                true
            } catch (e: CancellationException) {
                withContext(NonCancellable) { resetConnection() }
                _state.update { it.copy(connection = AgentConnection.DISCONNECTED) }
                throw e
            } catch (e: Exception) {
                // Keep the connection failure visible even if shutting down the transport also fails.
                resetConnection()
                _state.update {
                    it.withLiveError(e.message ?: "Failed to connect to agent", AgentConnection.ERROR)
                }
                false
            }
        }

    private suspend fun resetConnection() {
        val openClient = client
        externalPages = null
        client = null
        sessionId = null
        releaseTerminals()
        clearSessionSurface()
        if (openClient != null) runCatching { openClient.close() }.onFailure { /* Best effort cleanup. */ }
    }

    private suspend fun openConnection() {
        val config = StdioAgentConfig(activeLaunch.command, projectPath, activeLaunch.environment)
        val transport =
            transportFactory?.invoke(config) ?: when (activeLaunch.backend) {
                AgentBackend.EXTERNAL_ACP -> launchProvider(config.withAgentSearchPath())
                AgentBackend.ZCODE_APP_SERVER -> openZCodeAdapter(config.withAgentSearchPath())
                AgentBackend.CODEX_APP_SERVER -> openCodexAdapter(config.withAgentSearchPath())
                AgentBackend.CLAUDE_NATIVE -> openClaudeAdapter(config.withAgentSearchPath())
                AgentBackend.CLAUDE_TEXT -> openClaudeAdapter(config.withAgentSearchPath(), textOnly = true)
            }

        val acpClient =
            AcpClient(
                transport = transport,
                scope = scope,
                capabilities =
                    ClientCapabilities(
                        fs = FileSystemCapability(readTextFile = true, writeTextFile = true),
                        terminal = true,
                        elicitation = ElicitationCapabilities(form = SessionFeatureCapability),
                        session =
                            ClientSessionCapabilities(
                                configOptions = SessionConfigCapabilities(boolean = SessionConfigBooleanCapability),
                                notices = SessionFeatureCapability,
                                compaction = SessionFeatureCapability,
                            ),
                    ),
                clientInfo = Implementation("JetaProg", AppVersion.current),
                handler = this,
            )
        client = acpClient

        val initialize =
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { acpClient.initialize() }
                ?: throw IllegalStateException("The agent did not respond to initialize")
        val supportsImages = initialize.agentCapabilities.promptCapabilities.image
        _state.update {
            it.copy(
                connection = AgentConnection.CONNECTED,
                agentName = initialize.agentInfo?.name,
                protocolIssues = 0,
                imageAttachmentsSupported = supportsImages,
                capabilitySummary =
                    listOf(
                        "ACP v${initialize.protocolVersion}",
                        "Resume: ${if (initialize.agentCapabilities.loadSession) "supported" else "transcript only"}",
                        "Attachments: ${if (supportsImages) "text, file links, and images" else "text and file links"}",
                        "Embedded context: ${initialize.agentCapabilities.promptCapabilities.embeddedContext}",
                        "Structured questions: forms supported; URL mode unavailable",
                        "Notices and compaction: supported by JetaProg",
                    ),
                error = null,
                errorFromHistory = false,
            )
        }
    }

    /** Returns the active session, creating one after a chat reset or restore. */
    private suspend fun ensureSession(acpClient: AcpClient): String? {
        sessionId?.let { return it }
        if (_state.value.turns.isNotEmpty() && _state.value.restoration !is SessionRestoration.TranscriptOnly) {
            val record = conversationRecord()
            if (record != null) restoreAgentSession(acpClient, record)
            return sessionId
        }
        return try {
            val session =
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                    acpClient.newSession(
                        cwd = projectPath,
                        mcpServers =
                            ideMcpServers(
                                acpClient.initializeResponse
                                    ?.agentCapabilities
                                    ?.mcpCapabilities
                                    ?.http == true,
                            ),
                    )
                } ?: throw IllegalStateException("The agent did not create a session")
            mcpConnections?.sessionReady()
            sessionId = session.sessionId
            conversationSessionId = session.sessionId
            val saved = _state.value.restoration as? SessionRestoration.TranscriptOnly
            if (saved?.branch == true && saved.includeTranscript && saved.agentId == activeLaunch.id) {
                _state.update { it.copy(restoration = null) }
            } else if (saved != null) {
                // A fresh agent context must have its own transcript and saved record.
                recordId = null
                clearFileMemory()
                _state.update { it.copy(turns = emptyList(), restoration = null, activeRecordId = null) }
            }
            applySessionModels(session.models)
            applySessionModes(session.modes)
            applySessionConfig(session.configOptions)
            flushPendingSurface(
                session.sessionId,
                applyMode = session.modes == null,
                applyConfig =
                    session.configOptions == null,
            )
            _state.update { it.copy(sessionReady = true) }
            applyPreferredModel(acpClient, session.sessionId)
            if (_state.value.effectiveFullAccess) {
                bridgeFullAccessToAgent()
            }
            session.sessionId
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val closed = !acpClient.isOpen
            if (closed) resetConnection()
            _state.update {
                it.withLiveError(
                    e.message ?: "Could not start an agent session",
                    connection = if (closed) AgentConnection.ERROR else it.connection,
                )
            }
            null
        }
    }

    // ------------------------------------------------------------------------
    // Turns
    // ------------------------------------------------------------------------

    /**
     * Serializes [prompt] through the follow-up queue so connection and instruction
     * preparation cannot reorder concurrent submissions.
     *
     * [steer] cancels that turn at the next tool boundary so the follow-up is delivered sooner.
     * Composer chips are included only when [prompt] is the current draft.
     */
    private suspend fun submit(
        prompt: String,
        contextLabels: List<String>,
        steer: Boolean,
    ) {
        val text = prompt.trim()
        val clearComposer = _state.value.composerInput.trim() == text
        val images = if (clearComposer) _state.value.composerImages else emptyList()
        if (text.isEmpty() && images.isEmpty()) return
        if (_state.value.externalHistory?.progress != null || _state.value.restoration is SessionRestoration.Loading ||
            _state.value.restoration == SessionRestoration.Pending
        ) {
            return
        }
        val goalCommand = parseGoalCommand(text)
        if (goalCommand != null) {
            applyGoalCommand(goalCommand, clearComposer = clearComposer)
            return
        }
        if (parseReviewCommand(text)) {
            showReview(clearComposer)
            return
        }
        if (parseWorktreeCommand(text)) {
            openWorktree(clearComposer)
            return
        }
        if (parseBringCommand(text)) {
            bringChanges(clearComposer)
            return
        }
        val attachments = attachmentsFor(text, contextLabels)
        queueFollowUp(text, attachments, images, steer, clearComposer)
    }

    private fun attachmentsFor(
        text: String,
        contextLabels: List<String>,
    ): List<ComposerAttachment> {
        val current = _state.value
        if (current.composerInput.trim() == text && current.composerAttachments.isNotEmpty()) {
            return current.composerAttachments
        }
        return contextLabels.filter { it.isNotBlank() }.map { label ->
            ComposerAttachment(
                label = label.substringAfterLast('/').substringAfterLast('\\').ifBlank { label },
                path = label,
            )
        }
    }

    /**
     * @return false when the turn could not be claimed, so a queued follow-up can be put back.
     */
    private suspend fun handleSend(
        prompt: String,
        attachments: List<ComposerAttachment>,
        clearComposer: Boolean,
        wirePrompt: String? = null,
        queued: QueuedFollowUp? = null,
        expectedQueueVersion: Long = 0,
        images: List<ComposerImageAttachment> = emptyList(),
        parallel: ParallelRequest? = null,
    ): Boolean {
        val text = prompt.trim()
        if (text.isEmpty() && images.isEmpty()) return false
        val instructions = readProjectInstructions()
        val javaLevels = javaContextFor(attachments)
        val claim =
            claimTurn(
                text,
                attachments,
                images,
                clearComposer,
                includeInstructions = instructions != null,
                includeJavaLevels = javaLevels != null,
                queuedId = queued?.id,
                expectedQueueVersion = expectedQueueVersion,
                parallel = parallel,
            )
                ?: return false
        val binding = workflow.value
        try {
            val body = promptWithContext(wirePrompt ?: text, attachments, javaLevels)
            val wireText = promptWithInstructions(instructions, claim.transcript + body)
            val result =
                if (images.isEmpty()) {
                    claim.client.promptText(claim.sessionId, wireText)
                } else {
                    val blocks =
                        buildList<ContentBlock> {
                            if (wireText.isNotBlank()) add(ContentBlock.Text(wireText))
                            images.forEach { image ->
                                add(ContentBlock.Image(data = image.base64Data, mimeType = image.mimeType))
                            }
                        }
                    claim.client.prompt(claim.sessionId, blocks)
                }
            if (claim.generation == turnGeneration) {
                if (result.stopReason != StopReason.END_TURN) {
                    _state.update { it.copy(interrupted = true) }
                }
                if (_state.value.stopState == AgentStopState.STOPPING) {
                    _state.update { it.copy(stopState = AgentStopState.CONFIRMED) }
                }
                endTurn()
                val finished = state.value
                if (binding != null && binding === workflow.value && claim.generation == turnGeneration &&
                    result.stopReason == StopReason.END_TURN && !finished.interrupted && finished.error == null &&
                    !finished.isStreaming && finished.questions.isEmpty() &&
                    finished.stopState == AgentStopState.NONE && finished.queuedPrompts.isEmpty()
                ) {
                    binding.verify()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AcpRequestException) {
            if (claim.generation != turnGeneration) return true
            if (queued != null && activeLaunch.backend == AgentBackend.ZCODE_APP_SERVER &&
                e.code == AcpError.INVALID_PARAMS && e.data == JsonPrimitive(ZCODE_MODEL_REQUIRED)
            ) {
                restoreUnsentPrompt(queued, claim.userId)
            }
            failTurn(claim, e)
        } catch (e: Exception) {
            if (claim.generation == turnGeneration) failTurn(claim, e)
        }
        return true
    }

    private suspend fun failTurn(
        claim: TurnClaim,
        error: Exception,
    ) {
        val closed = !claim.client.isOpen
        if (closed) resetConnection()
        _state.update {
            it.withLiveError(
                error.message ?: "The agent run failed",
                connection = if (closed) AgentConnection.ERROR else it.connection,
            )
        }
        endTurn()
    }

    // The adapter rejected the prompt before sending it. Keep newer edits and pause queued work in endTurn.
    private fun restoreUnsentPrompt(
        queued: QueuedFollowUp,
        userId: String,
    ) {
        checkpoints.discardUnsent(userId)
        _state.update { state ->
            val turns = state.turns.takeWhile { it.id != userId }
            if (queued.restoreComposerOnFailure && state.queuedPrompts.isEmpty() && state.composerInput.isEmpty() &&
                state.composerAttachments.isEmpty() && state.composerImages.isEmpty()
            ) {
                state.copy(
                    turns = turns,
                    composerInput = queued.prompt,
                    composerAttachments = queued.attachments,
                    composerImages = queued.images,
                )
            } else {
                state.copy(turns = turns, queuedPrompts = listOf(queued) + state.queuedPrompts)
            }
        }
        rememberDraft()
    }

    /**
     * Performs [switchAway] once the running agent is no longer in the way.
     *
     * A running turn is never cut short unasked: the switch waits in [AgentUiState.switchPrompt]
     * until the user decides between stopping the agent and starting elsewhere.
     */
    private suspend fun leaveRunningChat(
        prompt: AgentSwitchPrompt,
        switchAway: suspend () -> Unit,
    ) {
        if (_state.value.isStreaming) {
            _state.update { it.copy(switchPrompt = prompt) }
        } else {
            switchAway()
        }
    }

    /** Whether a switch can start in a new Git worktree of the project instead. */
    private fun canOpenWorktree(): Boolean = checkout == AgentCheckout.MAIN && worktreeLauncher != null

    /**
     * Reads `AGENTS.md` from this checkout's root.
     *
     * Nested instruction files are not read, and `@import` lines are not expanded.
     * A missing or blank file adds nothing to the turn.
     */
    private suspend fun readProjectInstructions(): String? = loadProjectInstructions(fileSystem, projectPath).text

    private suspend fun javaContextFor(attachments: List<ComposerAttachment>): String? {
        val files = attachments.filterNot { it.isDirectory }.mapNotNull { resolvedPath(it.path) }
        if (attachments.isNotEmpty() && files.isEmpty()) return null
        return javaContext(files)
    }

    private fun refreshContextPreview() {
        client?.metrics?.let { metrics ->
            _state.update {
                it.copy(
                    trafficSummary =
                        "${metrics.receivedMessages} messages · ${metrics.receivedChars} characters received · " +
                            "${metrics.queuedNotifications} queued · peak ${metrics.peakQueuedNotifications}",
                )
            }
        }
        val generation = ++contextGeneration
        contextReadJob?.cancel()
        _state.update {
            it.copy(instructionPreview = it.instructionPreview.copy(loading = true), javaContextPreview = null)
        }
        contextReadJob =
            scope.launch {
                val preview = loadProjectInstructions(fileSystem, projectPath)
                if (generation != contextGeneration) return@launch
                val levels = javaContextFor(_state.value.composerAttachments)
                if (generation == contextGeneration) {
                    _state.update { it.copy(instructionPreview = preview, javaContextPreview = levels) }
                }
            }
    }

    /**
     * Claims the composer for a new turn and appends the user and agent turns.
     *
     * The mutex covers only the claim, so Stop and New chat stay dispatchable
     * while the prompt itself is in flight.
     */
    private suspend fun claimTurn(
        text: String,
        attachments: List<ComposerAttachment>,
        images: List<ComposerImageAttachment> = emptyList(),
        clearComposer: Boolean,
        includeInstructions: Boolean = false,
        includeJavaLevels: Boolean = false,
        queuedId: String? = null,
        expectedQueueVersion: Long = 0,
        parallel: ParallelRequest? = null,
    ): TurnClaim? {
        // Connection setup can still own the mutex after CONNECTED is published.
        // Keep the prompt queued until setup finishes; cancellation intents remain dispatchable.
        sendMutex.lock()
        try {
            if (_state.value.isStreaming || !canDeliverQueued(queuedId, expectedQueueVersion)) return null
            if (parallel != null) {
                val launch =
                    catalog().installed.singleOrNull { it.id == parallel.agentId }
                        ?: error("Selected agent is no longer installed.")
                check(client == null && canStartAlternative(parallel)) { "Checkout changed before launch." }
                activeLaunch = launch
                agentChoice.launch = launch
                _state.update { it.copy(agent = AgentOption(launch.id, launch.label)) }
            }
            if (!ensureConnected()) return null
            val acpClient = client ?: return null
            val draftOwner = recordId
            val transcript = _state.value.transcriptContext(activeLaunch.id)
            val activeSession = ensureSession(acpClient) ?: return null
            if (!canDeliverQueued(queuedId, expectedQueueVersion)) return null
            if (!captureWorkspaceBaseline() || !canDeliverQueued(queuedId, expectedQueueVersion)) return null
            if (_state.value.changingConfigId != null) return null
            if (parallel != null && !canStartAlternative(parallel)) return null
            val generation = ++turnGeneration
            if (clearComposer) mentionGeneration++
            val userId = nextId("usr")
            javaReview.cancel()
            checkpoints.begin(userId)
            // Until the server confirms a model, a send may only refresh the picker. Keep it out of history.
            val awaitingModel =
                activeLaunch.backend == AgentBackend.ZCODE_APP_SERVER &&
                    _state.value.configOptions
                        ?.firstOrNull { it.category == "model" }
                        ?.currentValue
                        .isNullOrEmpty()
            if (recordId == null && !awaitingModel) recordId = UUID.randomUUID().toString()
            val visibleText =
                text.ifEmpty {
                    if (images.size == 1) "Attached image" else "Attached ${images.size} images"
                }
            val context =
                attachments.map(::chipLabel) +
                    images.map { it.label } +
                    listOfNotNull(
                        "Transcript".takeIf { transcript.isNotEmpty() },
                        instructionChip(attachments, includeInstructions),
                        "Java levels".takeIf { includeJavaLevels },
                    )
            _state.update {
                it.copy(
                    activeRecordId = recordId,
                    checkpointPreview = null,
                    reviewRevisions = it.captureFeedback(text),
                    turns =
                        it.turns +
                            Turn.User(userId, visibleText, "now", context) +
                            Turn.Agent(nextId("agt"), "now", emptyList()),
                    isStreaming = true,
                    queuedPrompts = if (queuedId == null) it.queuedPrompts else it.queuedPrompts.drop(1),
                    interrupted = false,
                    stopState = AgentStopState.NONE,
                    error = null,
                    errorFromHistory = false,
                    goalNotice = null,
                    presence = Presence(action = "Thinking", fileName = null, startedAtEpochMillis = now()),
                    composerInput = if (clearComposer) "" else it.composerInput,
                    composerAttachments = if (clearComposer) emptyList() else it.composerAttachments,
                    composerImages = if (clearComposer) emptyList() else it.composerImages,
                    mentionFiles = if (clearComposer) emptyList() else it.mentionFiles,
                )
            }
            parallel?.claimed?.invoke(generation, recordId, userId)
            if (clearComposer) rememberDraft(draftOwner)
            if (draftOwner == null) {
                // Text typed during connection setup belongs to this newly claimed conversation.
                _state.update { it.copy(taskNavigation = it.taskNavigation.copy(newChatDraft = AgentDraft())) }
            }
            rememberDraft()
            if (!awaitingModel) persistConversation()
            return TurnClaim(acpClient, activeSession, generation, transcript, userId)
        } finally {
            sendMutex.unlock()
        }
    }

    private suspend fun handleStop() {
        requestStop()
    }

    /** Disarms the queue and pauses the goal loop, then asks the agent to stop the running turn. */
    private suspend fun requestStop() {
        disarmQueue()
        freezeGoalPaused(notice = null, keepNotice = true)
        requestTurnStop()
    }

    /**
     * Ends the running turn before the surface leaves its conversation.
     *
     * The agent confirms the cancel, or its connection is closed once [STOP_GRACE_PERIOD_MS]
     * passes. Either way the turn is over when this returns, so nothing keeps editing files for
     * a chat that is no longer shown.
     *
     * Call it before anything that cancels the queue, such as [clearQueuedPrompt]: that also
     * cancels the call awaiting the agent, and then only the fallback could end the turn.
     */
    private suspend fun stopRunningTurn() {
        if (!_state.value.isStreaming) return
        requestStop()
        state.first { !it.isStreaming }
    }

    /** Stop and steering share the same deadline and permission cancellation. */
    private suspend fun requestTurnStop() {
        val acpClient = client ?: return
        val activeSession = sessionId ?: return
        if (!_state.value.isStreaming || _state.value.stopState == AgentStopState.STOPPING) return
        val generation = turnGeneration
        _state.update {
            it.copy(
                interrupted = true,
                stopState = AgentStopState.STOPPING,
                presence = it.presence?.copy(action = "Stopping"),
            )
        }
        cancelPendingApprovals()
        // Arm before writing: even an unresponsive transport must not trap Stop.
        stopFallbackJob?.cancel()
        stopFallbackJob =
            scope.launch {
                delay(STOP_GRACE_PERIOD_MS)
                if (generation == turnGeneration && _state.value.isStreaming) {
                    stopFallbackJob = null
                    finishUnconfirmedStop()
                }
            }
        try {
            acpClient.cancel(activeSession)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (generation == turnGeneration && _state.value.isStreaming) finishUnconfirmedStop()
        }
    }

    private suspend fun finishUnconfirmedStop() {
        disarmQueue()
        invalidateTurn()
        resetConnection()
        _state.update {
            it.copy(connection = AgentConnection.DISCONNECTED, stopState = AgentStopState.DISCONNECTED)
        }
        endTurn()
    }

    /**
     * Invalidates the current turn so a late prompt completion cannot end or
     * archive a newer one, then resolves any outstanding approvals.
     */
    private fun invalidateTurn() {
        textBatcher.flush()
        turnGeneration++
        recoverySaveJob?.cancel()
        recoverySaveJob = null
        queueDeliveryJob?.cancel()
        queueDeliveryJob = null
        stopFallbackJob?.cancel()
        stopFallbackJob = null
        cancelPendingApprovals()
        approvals.clear()
        correctedDrafts.clear()
        releaseTerminals()
    }

    private suspend fun endTurn() {
        textBatcher.flush()
        flushTerminalSnapshots()
        recoverySaveJob?.cancel()
        recoverySaveJob = null
        stopFallbackJob?.cancel()
        stopFallbackJob = null
        cancelPendingApprovals()
        approvals.clear()
        correctedDrafts.clear()
        releaseTerminals()
        val state = _state.value
        if (!state.error.isNullOrBlank() || (state.interrupted && state.queuedPrompts.firstOrNull()?.steer != true)) {
            disarmQueue()
        }
        _state.update { st ->
            val turns =
                st.turns.map { turn ->
                    if (turn is Turn.Agent) {
                        turn.copy(
                            blocks =
                                turn.blocks.map { block ->
                                    when (block) {
                                        is Block.Text -> {
                                            block.copy(streaming = false)
                                        }

                                        is Block.Tool -> {
                                            if (block.status == ToolStatus.RUNNING) {
                                                block.copy(
                                                    status =
                                                        if (state.interrupted) {
                                                            ToolStatus.INTERRUPTED
                                                        } else {
                                                            ToolStatus.FAILED
                                                        },
                                                    terminalRunning = false,
                                                )
                                            } else if (block.terminalRunning) {
                                                block.copy(terminalRunning = false)
                                            } else {
                                                block
                                            }
                                        }

                                        else -> {
                                            block
                                        }
                                    }
                                },
                        )
                    } else {
                        turn
                    }
                }
            st.copy(
                isStreaming = false,
                presence = null,
                turns = turns,
            )
        }
        // Capture before another history action can replace the visible conversation.
        persistConversation()
        if (deliverQueuedPrompt && _state.value.queuedPrompts.isNotEmpty()) {
            startQueueDelivery()
            return
        }
        if (queueDeliveryJob?.isActive == true) return
        // The check can mark the goal met or paused after the snapshot above.
        continueAfterQueue()
        persistConversation()
    }

    /** Requested only by the usage dashboard. Keep transcripts and file snapshots out of UI state. */
    internal suspend fun usageHistory(): List<UsageRow> =
        withContext(Dispatchers.IO) {
            historyMutex.withLock { historyStore.list().map { it.savedUsage(projectPath) } }
        }

    /** Writes the visible conversation, including the goal, without blocking the turn. */
    private fun persistConversation() {
        val record = conversationRecord() ?: return
        scope.launch {
            historyMutex.withLock { historyStore.save(record) }
        }
    }

    /** Saves partial work after a bounded delay, even when the agent never finishes its turn. */
    private fun scheduleRecoverySave() {
        if (!_state.value.isStreaming) return
        recoverySaveDirty = true
        if (recoverySaveJob?.isActive == true) return
        val generation = turnGeneration
        recoverySaveJob =
            scope.launch {
                do {
                    delay(RECOVERY_SAVE_DELAY_MS)
                    if (generation != turnGeneration || !_state.value.isStreaming) return@launch
                    recoverySaveDirty = false
                    archiveConversation()
                } while (recoverySaveDirty)
            }
    }

    /** Claims queued input only if Stop, editing, or a session switch has not invalidated it. */
    private fun canDeliverQueued(
        id: String?,
        version: Long,
    ): Boolean =
        id == null ||
            (
                deliverQueuedPrompt && version == queueVersion && _state.value.queuedPrompts
                    .firstOrNull()
                    ?.id == id
            )

    /** One drain job serializes delivery; each item leaves the queue only after its turn is claimed. */
    private fun startQueueDelivery() {
        if (_state.value.isStreaming || !deliverQueuedPrompt || queueDeliveryJob?.isActive == true) return
        val session = queueSession
        queueDeliveryJob =
            scope.launch {
                while (session == queueSession && deliverQueuedPrompt && !_state.value.isStreaming) {
                    val queued = _state.value.queuedPrompts.firstOrNull() ?: break
                    val version = queueVersion
                    updateQueuedDelivery(FollowUpDelivery.SENDING)
                    val sent =
                        handleSend(
                            queued.prompt,
                            queued.attachments,
                            clearComposer = false,
                            queued = queued,
                            expectedQueueVersion = version,
                            images = queued.images,
                        )
                    if (!sent && version == queueVersion) {
                        if (queued.restoreComposerOnFailure && _state.value.composerInput.isBlank() &&
                            _state.value.composerImages.isEmpty()
                        ) {
                            _state.update {
                                it.copy(
                                    composerInput = queued.prompt,
                                    composerAttachments = queued.attachments,
                                    composerImages = queued.images,
                                    queuedPrompts =
                                        it.queuedPrompts.filterNot { item -> item.id == queued.id },
                                )
                            }
                        }
                        rememberDraft()
                        disarmQueue()
                        break
                    }
                }
                if (session == queueSession) {
                    queueDeliveryJob = null
                    if (!_state.value.isStreaming) continueAfterQueue()
                    persistConversation()
                }
            }
    }

    private suspend fun continueAfterQueue() {
        if (_state.value.queuedPrompts.isNotEmpty() && !deliverQueuedPrompt) {
            freezeGoalPaused(notice = "Follow-up queue paused. Resume when ready.", keepNotice = false)
        } else {
            continueGoal()
        }
    }

    private fun changeQueue(change: (List<QueuedFollowUp>) -> List<QueuedFollowUp>) {
        queueVersion++
        _state.update { state ->
            state.copy(
                queuedPrompts =
                    change(state.queuedPrompts).mapIndexed { index, item ->
                        if (index == 0) item else item.copy(steer = false, delivery = FollowUpDelivery.QUEUED)
                    },
            )
        }
        steerArmed = steerArmed && _state.value.queuedPrompts
            .firstOrNull()
            ?.steer == true
        if (_state.value.queuedPrompts.isEmpty()) disarmQueue()
    }

    private suspend fun queueFollowUp(
        text: String,
        attachments: List<ComposerAttachment>,
        images: List<ComposerImageAttachment>,
        steer: Boolean,
        clearComposer: Boolean,
    ) {
        val entry =
            QueuedFollowUp(
                text,
                attachments,
                steer,
                id = nextId("queued"),
                restoreComposerOnFailure = clearComposer,
                images = images,
            )
        val wasEmpty = _state.value.queuedPrompts.isEmpty()
        if (wasEmpty || steer) {
            deliverQueuedPrompt = true
            _state.update { it.copy(queuePaused = false) }
        }
        if (steer) {
            queueVersion++
            steerArmed = true
        }
        if (clearComposer) mentionGeneration++
        _state.update { st ->
            st.copy(
                queuedPrompts =
                    if (steer) {
                        listOf(entry) +
                            st.queuedPrompts.map { it.copy(steer = false, delivery = FollowUpDelivery.QUEUED) }
                    } else {
                        st.queuedPrompts + entry
                    },
                composerInput = if (clearComposer) "" else st.composerInput,
                composerAttachments = if (clearComposer) emptyList() else st.composerAttachments,
                composerImages = if (clearComposer) emptyList() else st.composerImages,
                mentionFiles = if (clearComposer) emptyList() else st.mentionFiles,
            )
        }
        rememberDraft()
        if (steer && _state.value.isStreaming) steerCancelIfIdle()
        startQueueDelivery()
    }

    /**
     * Cancels the running turn when steering and no tool call is still in progress.
     *
     * The prompt call stays in flight until the agent returns. [endTurn] then sends the queue.
     */
    private suspend fun steerCancelIfIdle() {
        if (!steerArmed || !deliverQueuedPrompt) return
        if (hasRunningTool()) {
            updateQueuedDelivery(FollowUpDelivery.WAITING_FOR_TOOL)
            return
        }
        steerArmed = false
        updateQueuedDelivery(FollowUpDelivery.STOPPING)
        requestTurnStop()
    }

    private fun updateQueuedDelivery(delivery: FollowUpDelivery) {
        _state.update { state ->
            state.copy(
                queuedPrompts =
                    state.queuedPrompts.mapIndexed { index, item ->
                        if (index == 0) item.copy(delivery = delivery) else item
                    },
            )
        }
    }

    private fun hasRunningTool(): Boolean {
        val turn = _state.value.turns.lastOrNull { it is Turn.Agent } as? Turn.Agent ?: return false
        return turn.blocks.any { it is Block.Tool && it.status == ToolStatus.RUNNING }
    }

    private fun disarmQueue() {
        queueVersion++
        deliverQueuedPrompt = false
        steerArmed = false
        _state.update { st ->
            st.copy(
                queuePaused = true,
                queuedPrompts =
                    st.queuedPrompts.map {
                        it.copy(steer = false, delivery = FollowUpDelivery.QUEUED)
                    },
            )
        }
    }

    private fun clearQueuedPrompt() {
        disarmQueue()
        queueSession++
        queueDeliveryJob?.cancel()
        queueDeliveryJob = null
        _state.update { it.copy(queuedPrompts = emptyList(), queuePaused = false) }
    }

    /**
     * Applies a `/goal` command locally.
     *
     * The command is not sent to the agent. Setting an objective starts a work round.
     * Pause, resume, and clear adjust the loop.
     */
    private suspend fun applyGoalCommand(
        command: GoalCommand,
        clearComposer: Boolean,
    ) {
        val refusal = goalRefusal(command, _state.value.isStreaming, _state.value.mode)
        if (refusal != null) {
            _state.update {
                it.copy(
                    goalNotice = refusal,
                    composerInput = if (clearComposer) "" else it.composerInput,
                )
            }
            return
        }
        when (command) {
            GoalCommand.Show -> {
                _state.update {
                    it.copy(
                        goalNotice = if (it.goal == null) GOAL_EMPTY_NOTICE else null,
                        composerInput = if (clearComposer) "" else it.composerInput,
                    )
                }
            }

            is GoalCommand.Set -> {
                beginGoal(command.objective, clearComposer)
            }

            GoalCommand.Pause -> {
                if (clearComposer) _state.update { it.copy(composerInput = "") }
                pauseGoal()
            }

            GoalCommand.Resume -> {
                resumeGoal(clearComposer)
            }

            GoalCommand.Clear -> {
                clearGoal(clearComposer)
            }
        }
    }

    /**
     * Opens the session review.
     *
     * The command is local. It does not send a prompt, so the agent cannot edit from the review.
     */
    private suspend fun showReview(
        clearComposer: Boolean,
        target: String? = null,
    ) {
        val files = _state.value.reviewRows()
        _state.update {
            it.copy(
                reviewVisible = true,
                reviewTarget =
                    (target ?: it.taskNavigation.tasks[it.activeRecordId]?.reviewPath)
                        ?.takeIf { path -> files.any { file -> file.key == path } },
                reviewScope =
                    if (files.isEmpty() &&
                        it.javaReviewWarnings.isEmpty()
                    ) {
                        ReviewScope.WORKSPACE
                    } else {
                        ReviewScope.AGENT
                    },
                reviewNotice = null,
                composerInput = if (clearComposer) "" else it.composerInput,
            )
        }
        _state.update { it.recheckNotes(ReviewScope.AGENT) }
        if (_state.value.reviewScope == ReviewScope.WORKSPACE) refreshWorkspaceReview()
    }

    private suspend fun captureWorkspaceBaseline(): Boolean {
        if (workspaceBaselineAttempted || _state.value.turns.isNotEmpty()) return true
        workspaceBaselineAttempted = true
        val epoch = workspaceReviewEpoch
        val baseline =
            workspaceRead { workspaceReviewSource?.changes() ?: unavailableWorkspaceReview() }
                .getOrNull()
                ?.map { it.path }
                ?.toSet()
        if (epoch != workspaceReviewEpoch) return false
        _state.update { it.copy(workspaceReview = it.workspaceReview.copy(preExistingPaths = baseline)) }
        return true
    }

    private suspend fun refreshWorkspaceReview() {
        val request = ++workspaceRequest
        val revision = _state.value.workspaceRevision
        _state.update {
            it.copy(
                workspaceReview =
                    it.workspaceReview.copy(
                        loading = true,
                        error = null,
                        preview = null,
                        previewPath = null,
                    ),
            )
        }
        val result = workspaceRead { workspaceReviewSource?.changes() ?: unavailableWorkspaceReview() }
        if (request != workspaceRequest) return
        _state.update {
            it.copy(
                workspaceReview =
                    it.workspaceReview.copy(
                        files = result.getOrNull().orEmpty(),
                        loading = false,
                        revision = revision,
                        error =
                            result.exceptionOrNull()?.let { error ->
                                error.message ?: "Workspace inspection failed."
                            },
                    ),
            )
        }
    }

    private suspend fun previewWorkspaceChange(path: String) {
        val change =
            _state.value.workspaceReview.files
                .firstOrNull { it.path == path } ?: return
        val request = ++workspaceRequest
        _state.update {
            it.copy(
                workspaceReview =
                    it.workspaceReview.copy(
                        loading = true,
                        error = null,
                        previewPath = path,
                        preview = null,
                    ),
            )
        }
        val result = workspaceRead { workspaceReviewSource?.preview(change) ?: unavailableWorkspaceReview() }
        if (request != workspaceRequest) return
        _state.update {
            it.copy(
                workspaceReview =
                    it.workspaceReview.copy(
                        loading = false,
                        preview = result.getOrNull(),
                        error =
                            result.exceptionOrNull()?.let { error ->
                                error.message ?: "Workspace inspection failed."
                            },
                    ),
            )
        }
        _state.update { it.recheckNotes(ReviewScope.WORKSPACE, path) }
        rememberDraft()
    }

    private fun <T> unavailableWorkspaceReview(): Result<T> =
        Result.failure(IllegalStateException("Workspace review is unavailable for this checkout."))

    private suspend fun <T> workspaceRead(read: suspend () -> Result<T>): Result<T> =
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    /** Accepts or dismisses every still-proposed hunk of the reviewed file [key]. */
    private suspend fun decideReviewFile(
        key: String,
        accept: Boolean,
    ) {
        if (_state.value.isStreaming) {
            _state.update { it.copy(reviewNotice = REVIEW_BUSY_NOTICE) }
            return
        }
        val file = reviewFiles(_state.value.turns).firstOrNull { it.key == key } ?: return
        file.pendingBlockIds.firstOrNull()?.let { blockId -> decideDiff(blockId, accept) }
    }

    /**
     * Opens another session in a new Git worktree.
     *
     * The main checkout stays as it is, so every call adds a linked checkout. A running turn
     * keeps going in the background: the new worktree gets a session of its own.
     */
    private suspend fun openWorktree(clearComposer: Boolean) {
        fun notice(message: String) {
            _state.update {
                it.copy(
                    worktreeNotice = message,
                    composerInput = if (clearComposer) "" else it.composerInput,
                )
            }
        }
        if (checkout == AgentCheckout.WORKTREE) {
            notice(WORKTREE_ALREADY_NOTICE)
            return
        }
        val launcher = worktreeLauncher
        if (launcher == null) {
            notice(WORKTREE_UNAVAILABLE_NOTICE)
            return
        }
        if (worktreeOpening) {
            notice(WORKTREE_OPENING_NOTICE)
            return
        }
        worktreeOpening = true
        val created = launcher.create(projectPath)
        created.onSuccess { tree -> linkedWorktree = tree }
        worktreeOpening = false
        created.fold(
            onSuccess = { tree ->
                _state.update {
                    it.copy(
                        worktreeNotice = null,
                        composerInput = if (clearComposer) "" else it.composerInput,
                    )
                }
                onWorktreeReady(tree)
            },
            onFailure = { error ->
                notice(error.message ?: "Could not create a worktree.")
            },
        )
    }

    /**
     * Copies this worktree's changes into the main checkout and opens them for review.
     *
     * The command is local. It does not send a prompt, commit, or merge.
     */
    private suspend fun bringChanges(clearComposer: Boolean) {
        fun notice(message: String) {
            _state.update {
                it.copy(
                    worktreeNotice = message,
                    composerInput = if (clearComposer) "" else it.composerInput,
                )
            }
        }
        if (checkout != AgentCheckout.WORKTREE) {
            notice(BRING_FROM_WORKTREE_NOTICE)
            return
        }
        if (_state.value.isStreaming) {
            notice(BRING_BUSY_NOTICE)
            return
        }
        val relatives = bringableRelativePaths(projectPath, _state.value.turns)
        if (relatives.isEmpty()) {
            notice(BRING_EMPTY_NOTICE)
            return
        }
        val importer = onBringBack
        if (importer == null) {
            notice(BRING_UNAVAILABLE_NOTICE)
            return
        }
        val changes = mutableListOf<AgentBroughtChange>()
        for (relative in relatives) {
            val path = runCatching { pathGuard.resolve(relative) }.getOrNull()
            if (path == null) {
                notice(BRING_FAILED_NOTICE)
                return
            }
            val exists = fileSystem.exists(path)
            val content =
                if (exists) {
                    fileSystem.readText(path).getOrElse { error ->
                        notice(error.message ?: BRING_FAILED_NOTICE)
                        return
                    }
                } else {
                    null
                }
            changes += AgentBroughtChange(relativePath = relative, exists = exists, content = content)
        }
        val outcome = importer(changes)
        val refusal = outcome.refusal
        if (refusal != null) {
            notice(refusal)
            return
        }
        if (outcome.imported == 0) {
            val message =
                if (outcome.skippedDirty > 0) {
                    BRING_DIRTY_NOTICE
                } else if (outcome.skippedPending > 0) {
                    BRING_PENDING_NOTICE
                } else {
                    BRING_EMPTY_NOTICE
                }
            notice(message)
            return
        }
        _state.update {
            it.copy(
                worktreeNotice = null,
                composerInput = if (clearComposer) "" else it.composerInput,
            )
        }
    }

    /** Only plain text under the checkout can enter the guided copy flow. */
    internal fun copyPath(relative: String): String {
        check(isSafeRelative(relative) && ':' !in relative)
        check(relative.split('/').none { it.lowercase() in setOf(".git", ".jetaprog") })
        val target = pathGuard.resolve(relative)
        val direct = File(File(projectPath).canonicalFile, relative).absolutePath
        check(direct == target) { "Linked paths are unavailable." }
        check(!isEditorDirty(target)) { BRING_DIRTY_NOTICE }
        return target
    }

    internal suspend fun copyText(relative: String): String? {
        check(!state.value.isStreaming) { BRING_BUSY_NOTICE }
        val path = copyPath(relative)
        if (checkout == AgentCheckout.MAIN) {
            check(
                allDiffs().none {
                    it.decision == DiffDecision.PROPOSED && resolvedPath(it.absolutePath) == path
                },
            ) { BRING_PENDING_NOTICE }
        }
        if (!fileSystem.exists(path)) return null
        val text = fileSystem.readText(path).getOrThrow()
        check('\u0000' !in text && '\uFFFD' !in text) { "Only UTF-8 text files can be copied." }
        return text
    }

    /**
     * Writes [changes] into this checkout and opens the review on the files that changed.
     *
     * A running turn refuses the copy. An unsaved editor, or a file already waiting in
     * this review, stays as it is. Accept keeps a copied file. Dismiss restores the text
     * this checkout had before the copy.
     */
    internal suspend fun importBroughtChanges(
        changes: List<AgentBroughtChange>,
        reviewed: MainCopy? = null,
        valid: () -> Boolean = { true },
    ): AgentBringOutcome {
        if (_state.value.isStreaming) {
            return AgentBringOutcome(refusal = BRING_MAIN_BUSY_NOTICE)
        }
        val proposed =
            allDiffs()
                .filter { it.decision == DiffDecision.PROPOSED }
                .mapNotNull { resolvedPath(it.absolutePath) }
                .toSet()
        val blocks = mutableListOf<Block>()
        val written = mutableListOf<String>()
        var skippedDirty = 0
        var skippedPending = 0
        var index = 0
        for (change in changes) {
            if (!isSafeRelative(change.relativePath)) continue
            val path = runCatching { pathGuard.resolve(change.relativePath) }.getOrNull() ?: continue
            if (isEditorDirty(path)) {
                skippedDirty++
                continue
            }
            if (path in proposed) {
                skippedPending++
                continue
            }
            val existed = fileSystem.exists(path)
            val current =
                if (!existed) {
                    null
                } else {
                    fileSystem.readText(path).getOrElse { error ->
                        return publishBroughtChanges(
                            blocks,
                            written,
                            skippedDirty,
                            skippedPending,
                            error.message ?: BRING_FAILED_NOTICE,
                        )
                    }
                }
            val incoming = if (change.exists) change.content.orEmpty() else null
            val unchanged = if (change.exists) existed && current == incoming else !existed
            if (unchanged) continue
            val result =
                if (reviewed != null) {
                    val turns = state.value.turns
                    check(
                        current == reviewed.before && incoming == reviewed.after &&
                            change.relativePath == reviewed.relative,
                    ) {
                        STALE_COPY
                    }
                    val copied =
                        fileSystem.writeReviewedText(path, reviewed.after, reviewed.before) {
                            valid() && !state.value.isStreaming && turns === state.value.turns &&
                                copyPath(change.relativePath) == path
                        }
                    copied.mapCatching { check(it) { STALE_COPY } }
                } else if (change.exists) {
                    fileSystem.writeText(path, incoming.orEmpty())
                } else {
                    fileSystem.delete(path)
                }
            if (result.isFailure) {
                return publishBroughtChanges(
                    blocks,
                    written,
                    skippedDirty,
                    skippedPending,
                    result.exceptionOrNull()?.message ?: BRING_FAILED_NOTICE,
                )
            }
            fileReview.record(path, FileSnapshot(existed, current), FileSnapshot(change.exists, incoming))
            val (lines, added, removed) = computeDiff(current, incoming.orEmpty())
            blocks +=
                Block.Diff(
                    id = "${nextId("bring-diff")}:diff:$index",
                    fileName = change.relativePath.substringAfterLast('/'),
                    path = change.relativePath.substringBeforeLast('/', missingDelimiterValue = ""),
                    added = added,
                    removed = removed,
                    lines = lines,
                    decision = DiffDecision.PROPOSED,
                    absolutePath = path,
                    oldText = current,
                    writeConfirmed = true,
                )
            written += path
            index++
        }
        return publishBroughtChanges(blocks, written, skippedDirty, skippedPending, failure = null)
    }

    private fun publishBroughtChanges(
        blocks: List<Block>,
        written: List<String>,
        skippedDirty: Int,
        skippedPending: Int,
        failure: String?,
    ): AgentBringOutcome {
        if (blocks.isEmpty()) {
            return AgentBringOutcome(
                skippedDirty = skippedDirty,
                skippedPending = skippedPending,
                refusal = failure,
            )
        }
        val notice =
            failure
                ?: if (skippedDirty > 0) {
                    BRING_DIRTY_NOTICE
                } else if (skippedPending > 0) {
                    BRING_PENDING_NOTICE
                } else {
                    null
                }
        val textId = nextId("bring-text")
        val turnId = nextId("bring")
        _state.update { state ->
            state.copy(
                turns =
                    state.turns +
                        Turn.Agent(
                            id = turnId,
                            timeLabel = "now",
                            blocks = listOf(Block.Text(id = textId, text = "Brought from the worktree.")) + blocks,
                        ),
                reviewVisible = true,
                reviewNotice = notice,
                error = null,
                errorFromHistory = false,
            )
        }
        if (written.isNotEmpty()) {
            invalidateCheckEvidence()
            onWorkspaceFilesChanged(written)
        }
        publishReviewCounts()
        return AgentBringOutcome(
            imported = blocks.size,
            skippedDirty = skippedDirty,
            skippedPending = skippedPending,
        )
    }

    /** Replaces any current objective and starts the first work round. */
    private suspend fun beginGoal(
        objective: String,
        clearComposer: Boolean,
    ) {
        val started = now()
        goalChecking = false
        goalAutoRounds = 0
        goalBaseline = _state.value.turns.size
        _state.update {
            it.copy(
                goal =
                    AgentGoal(
                        objective = objective,
                        status = AgentGoalStatus.ACTIVE,
                        startedAtEpochMillis = started,
                        elapsedMillis = 0,
                        runningSinceEpochMillis = started,
                        iteration = 1,
                    ),
                goalNotice = null,
                composerInput = if (clearComposer) "" else it.composerInput,
            )
        }
        runGoalPrompt(visible = objective, wire = goalWorkPrompt(objective), checking = false)
    }

    /** Holds the loop. A running turn is stopped so the next round does not start. */
    private suspend fun pauseGoal() {
        freezeGoalPaused(notice = null, keepNotice = false)
        if (_state.value.isStreaming) handleStop()
    }

    /** Continues a paused goal. Plan mode cannot resume the loop. */
    private suspend fun resumeGoal(clearComposer: Boolean) {
        if (_state.value.restoration == SessionRestoration.Pending) {
            _state.update { it.copy(goalNotice = "Resume the conversation before continuing the goal.") }
            return
        }
        val goal = _state.value.goal ?: return
        if (goal.status == AgentGoalStatus.MET) return
        if (_state.value.isStreaming) {
            _state.update {
                it.copy(
                    goalNotice = GOAL_BUSY_NOTICE,
                    composerInput = if (clearComposer) "" else it.composerInput,
                )
            }
            return
        }
        if (isPlanMode(_state.value.mode)) {
            _state.update {
                it.copy(
                    goalNotice = GOAL_PLAN_NOTICE,
                    composerInput = if (clearComposer) "" else it.composerInput,
                )
            }
            return
        }
        val resumedAt = now()
        goalAutoRounds = 0
        _state.update {
            it.copy(
                goal =
                    goal.copy(
                        status = AgentGoalStatus.ACTIVE,
                        runningSinceEpochMillis = resumedAt,
                    ),
                goalNotice = null,
                composerInput = if (clearComposer) "" else it.composerInput,
            )
        }
        runGoalPrompt(
            visible = goalResumeLabel(goal.iteration),
            wire = goalResumePrompt(goal.objective),
            checking = false,
        )
    }

    /** Drops the objective. A running turn is stopped with it. */
    private suspend fun clearGoal(clearComposer: Boolean) {
        resetGoalLoop()
        _state.update {
            it.copy(
                goal = null,
                goalNotice = null,
                composerInput = if (clearComposer) "" else it.composerInput,
            )
        }
        if (_state.value.isStreaming) handleStop()
    }

    /**
     * After a work round, asks for a separate check. After an unmet check, starts
     * the next round. A met check, a pause, or the round limit stops the loop.
     */
    private suspend fun continueGoal() {
        val goal = _state.value.goal ?: return
        if (goal.status != AgentGoalStatus.ACTIVE) return
        if (_state.value.interrupted) {
            freezeGoalPaused(
                notice = "The agent stopped before completing the turn. Resume when ready.",
                keepNotice = false,
            )
            return
        }
        if (!_state.value.error.isNullOrBlank()) {
            freezeGoalPaused(notice = GOAL_FAILED_NOTICE, keepNotice = false)
            return
        }
        if (goalChecking) {
            val evidence =
                goalEvidence(
                    _state.value.turns.drop(goalBaseline),
                    _state.value.plan,
                    _state.value.workspaceRevision,
                    _state.value.hasUnsavedEdits,
                )
            val reply = lastAgentReply()
            val claimsCompletion =
                reply
                    .lineSequence()
                    .lastOrNull { it.isNotBlank() }
                    ?.trim()
                    ?.startsWith("GOAL_MET:") == true
            if (claimsCompletion && evidence.commandOutputs.isEmpty()) {
                freezeGoalPaused(
                    notice = "Completion is unverified. Check the command evidence before resuming the goal.",
                    keepNotice = false,
                )
                return
            }
            val verdict = judgeGoal(reply, evidence)
            if (verdict.met) {
                markGoalMet()
                return
            }
            if (goalAutoRounds >= GOAL_ROUND_LIMIT) {
                freezeGoalPaused(notice = GOAL_CAP_NOTICE, keepNotice = false)
                return
            }
            goalAutoRounds++
            val iteration = goal.iteration + 1
            _state.update { st ->
                val current = st.goal ?: return@update st
                st.copy(goal = current.copy(iteration = iteration))
            }
            val objective = _state.value.goal?.objective ?: return
            runGoalPrompt(
                visible = goalContinueLabel(iteration),
                wire = goalContinuePrompt(objective, verdict.nextAction),
                checking = false,
            )
        } else {
            runGoalPrompt(
                visible = goalCheckLabel(goal.iteration),
                wire = goalCheckPrompt(goal.objective),
                checking = true,
            )
        }
    }

    private suspend fun runGoalPrompt(
        visible: String,
        wire: String,
        checking: Boolean,
    ) {
        goalChecking = checking
        val sent = handleSend(visible, emptyList(), clearComposer = false, wirePrompt = wire)
        val goal = _state.value.goal
        if (!sent && goal != null && goal.status == AgentGoalStatus.ACTIVE && !_state.value.isStreaming) {
            freezeGoalPaused(notice = GOAL_FAILED_NOTICE, keepNotice = false)
        }
    }

    private fun markGoalMet() {
        val markedAt = now()
        goalChecking = false
        _state.update { st ->
            val goal = st.goal ?: return@update st
            st.copy(
                goal =
                    goal.copy(
                        status = AgentGoalStatus.MET,
                        elapsedMillis = elapsedMillis(goal, markedAt),
                        runningSinceEpochMillis = null,
                    ),
                goalNotice = null,
            )
        }
    }

    /**
     * Freezes an active goal as paused.
     *
     * [keepNotice] leaves the current explanation in place. Stop uses that so a
     * refusal already on screen stays. A null [notice] clears it.
     */
    private fun freezeGoalPaused(
        notice: String?,
        keepNotice: Boolean,
    ) {
        goalChecking = false
        val frozenAt = now()
        _state.update { st ->
            val goal = st.goal ?: return@update st
            if (goal.status == AgentGoalStatus.MET) return@update st
            st.copy(
                goal =
                    goal.copy(
                        status = AgentGoalStatus.PAUSED,
                        elapsedMillis = elapsedMillis(goal, frozenAt),
                        runningSinceEpochMillis = null,
                    ),
                goalNotice = if (keepNotice) st.goalNotice else notice,
            )
        }
    }

    private fun resetGoalLoop() {
        goalChecking = false
        goalAutoRounds = 0
        goalBaseline = 0
    }

    private fun lastAgentReply(): String {
        val turn = _state.value.turns.lastOrNull { it is Turn.Agent } as? Turn.Agent ?: return ""
        return turn.blocks
            .filterIsInstance<Block.Text>()
            .filter { !it.thought }
            .joinToString("\n") { it.text }
    }

    private fun updateComposerInput(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        editId: Long?,
    ) {
        val textChanged = _state.value.composerInput != text
        val query = mentionQuery(text)
        _state.update { st ->
            st.copy(
                composerInput = text,
                composerSelection =
                    TextRange(
                        selectionStart.coerceIn(0, text.length),
                        selectionEnd.coerceIn(0, text.length),
                    ),
                composerSelectionText = text,
                composerEditId = editId,
                mentionFiles = if (textChanged) emptyList() else st.mentionFiles,
                mentionStatus =
                    when {
                        !textChanged -> st.mentionStatus
                        query == null -> null
                        else -> "Searching files and folders…"
                    },
            )
        }
        rememberDraft()
        if (textChanged) searchMentions(query)
    }

    internal suspend fun paletteFiles(query: String): List<MentionMatch> {
        if (query.isBlank()) return emptyList()
        val local = mentionResults { browseMentions(query, fileSystem, pathGuard) }.orEmpty()
        val indexed = mentionResults { mentionSearch(query) }.orEmpty()
        return (local + indexed)
            .asSequence()
            .filter { !it.path.endsWith('/') && resolvedPath(it.path) != null }
            .distinctBy { relativeCheckoutPath(projectPath, it.path) ?: it.path }
            .take(MENTION_RESULT_LIMIT)
            .toList()
    }

    private suspend fun attachPaths(intent: AgentIntent.AttachPaths) {
        if (intent.recordId != _state.value.activeRecordId) return
        val accepted =
            intent.paths.distinct().take(MENTION_RESULT_LIMIT).mapNotNull { raw ->
                val path = resolvedPath(raw) ?: return@mapNotNull null
                val relative =
                    relativeCheckoutPath(projectPath, path)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                if (!fileSystem.exists(path)) return@mapNotNull null
                val suffix = if (fileSystem.isDirectory(path)) "/" else ""
                ComposerAttachment(label = fileName(path) + suffix, path = relative + suffix)
            }
        _state.update { state ->
            val attachments = accepted.fold(state.composerAttachments, ::addAttachment)
            state.copy(
                composerAttachments = attachments,
                agentNotice =
                    if (accepted.size < intent.paths.distinct().size) {
                        "Some paths were unavailable, outside this checkout or over the attachment limit."
                    } else {
                        null
                    },
            )
        }
        rememberDraft()
    }

    private fun searchMentions(query: String?) {
        mentionSearchJob?.cancel()
        val generation = ++mentionGeneration
        if (query == null) return
        mentionSearchJob =
            scope.launch {
                val local = mentionResults { browseMentions(query, fileSystem, pathGuard) }
                if (generation != mentionGeneration || mentionQuery(_state.value.composerInput) != query) return@launch
                val searchFiles = query.isNotEmpty() && '/' !in query
                // A cold project index can be slow. Make matching repositories immediately navigable.
                if (searchFiles && !local.isNullOrEmpty()) {
                    _state.update { it.copy(mentionFiles = local, mentionStatus = null) }
                }
                val files =
                    if (searchFiles) {
                        mentionResults {
                            mentionSearch(query)
                                .filter { resolvedPath(it.path) != null }
                                .take(MENTION_RESULT_LIMIT)
                        }
                    } else {
                        emptyList()
                    }
                if (generation != mentionGeneration || mentionQuery(_state.value.composerInput) != query) return@launch
                val matches =
                    if (files.isNullOrEmpty()) {
                        local.orEmpty()
                    } else {
                        (local.orEmpty() + files).distinctBy { relativeCheckoutPath(projectPath, it.path) ?: it.path }
                    }
                _state.update { st ->
                    st.copy(
                        mentionFiles = matches,
                        mentionStatus =
                            when {
                                matches.isNotEmpty() -> null
                                local == null || files == null -> "Could not search this checkout."
                                else -> "No matching files or folders in this checkout."
                            },
                    )
                }
            }
    }

    private suspend fun mentionResults(search: suspend () -> List<MentionMatch>): List<MentionMatch>? =
        try {
            withContext(mentionDispatcher) { search() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    /** Observe only changes affecting the menu. Read the actual snippet again on attachment. */
    internal fun observeEditorAvailability(editor: StateFlow<EditorState>) {
        scope.launch {
            editor
                .map { it.activeDocumentUri to it.cursor.hasSelection }
                .distinctUntilChanged()
                .collect { (uri, selected) ->
                    val path = uri?.value?.takeIf { it.startsWith("file://") }?.filePath()
                    val availability =
                        when {
                            path == null || resolvedPath(path) == null -> AgentEditorAvailability.NONE
                            selected -> AgentEditorAvailability.SELECTION
                            else -> AgentEditorAvailability.FILE
                        }
                    _state.update {
                        it.copy(
                            editorAvailability = availability,
                            editorFileName =
                                path
                                    ?.substringAfterLast('/')
                                    ?.substringAfterLast('\\')
                                    ?.takeUnless { availability == AgentEditorAvailability.NONE },
                        )
                    }
                }
        }
    }

    private fun currentEditorFile(): EditorSnippet? =
        editorContext()?.takeIf { it.path.isNotBlank() && resolvedPath(it.path) != null }

    private fun prepareFileTests(selection: Boolean = false) {
        val state = _state.value
        val file = if (state.composerAttachments.isEmpty()) currentEditorFile() else null
        val excerpt = if (selection) file?.selection?.takeIf { it.isNotBlank() } else null
        if (selection && excerpt == null) {
            _state.update { it.copy(agentNotice = "Select text in this checkout.") }
            return
        }
        val draft =
            buildString {
                if (state.composerInput.isNotBlank()) appendLine(state.composerInput)
                append(if (selection) SELECTION_TEST_PROMPT else FILE_TEST_PROMPT)
                if (file == null && state.composerAttachments.isEmpty()) append(" @")
            }
        updateComposerInput(draft, draft.length, draft.length, null)
        if (file != null) acceptAttachment(ComposerAttachment(file.label, file.path, excerpt))
    }

    private fun attachFromEditor(selection: Boolean) {
        val snippet = currentEditorFile()
        val excerpt = if (selection) snippet?.selection?.takeIf { it.isNotBlank() } else null
        if (snippet == null || (selection && excerpt == null)) {
            _state.update {
                it.copy(
                    agentNotice = if (selection) "Select text in this checkout." else "Open a file in this checkout.",
                )
            }
            return
        }
        acceptAttachment(
            ComposerAttachment(
                label = snippet.label.ifBlank { snippet.path.substringAfterLast('/') },
                path = snippet.path,
                excerpt = excerpt,
            ),
        )
    }

    private fun attachMention(
        path: String,
        label: String,
    ) {
        if (path.isBlank() || resolvedPath(path) == null) {
            _state.update { it.copy(mentionStatus = "Choose a file or folder in this checkout.") }
            return
        }
        acceptAttachment(
            ComposerAttachment(
                label = label.ifBlank { path.substringAfterLast('/') },
                path = path,
            ),
        )
    }

    private fun acceptAttachment(attachment: ComposerAttachment) {
        mentionGeneration++
        _state.update { st ->
            st.copy(
                composerAttachments = addAttachment(st.composerAttachments, attachment),
                composerInput = withoutMentionToken(st.composerInput),
                mentionFiles = emptyList(),
                mentionStatus = null,
            )
        }
        rememberDraft()
    }

    private fun addAttachment(
        current: List<ComposerAttachment>,
        attachment: ComposerAttachment,
    ): List<ComposerAttachment> {
        val duplicate =
            current.any { it.path == attachment.path && (it.excerpt != null) == (attachment.excerpt != null) }
        return if (duplicate) current else current + attachment
    }

    private fun removeAttachment(
        path: String,
        selection: Boolean,
    ) {
        _state.update { st ->
            st.copy(
                composerAttachments =
                    st.composerAttachments.filterNot { it.path == path && (it.excerpt != null) == selection },
            )
        }
        if (_state.value.contextVisible) refreshContextPreview()
        rememberDraft()
    }

    private fun attachImage(
        label: String,
        mimeType: String,
        base64Data: String,
        byteSize: Int,
    ) {
        val current = _state.value
        if (!current.imageAttachmentsSupported) {
            _state.update { it.withLiveError("The connected agent does not support image attachments.") }
            return
        }
        val normalizedMime = normalizeImageMimeType(mimeType)
        if (normalizedMime == null) {
            _state.update { it.withLiveError("Unsupported image type: $mimeType") }
            return
        }
        if (byteSize <= 0 || base64Data.isBlank()) {
            _state.update { it.withLiveError("Image attachment is empty.") }
            return
        }
        if (byteSize > MAX_IMAGE_ATTACHMENT_BYTES) {
            val limit = formatImageByteSize(MAX_IMAGE_ATTACHMENT_BYTES)
            _state.update { it.withLiveError("Image exceeds the $limit limit.") }
            return
        }
        if (current.composerImages.size >= MAX_IMAGE_ATTACHMENTS_PER_MESSAGE) {
            _state.update {
                it.withLiveError("Attach up to $MAX_IMAGE_ATTACHMENTS_PER_MESSAGE images per message.")
            }
            return
        }
        val cleanLabel = label.trim().ifEmpty { "Image" }
        val item =
            ComposerImageAttachment(
                id = nextId("img"),
                label = cleanLabel,
                mimeType = normalizedMime,
                base64Data = base64Data,
                byteSize = byteSize,
            )
        // A successful attach leaves any existing error alone: `error` is shared across the surface,
        // so clearing it here would hide an unread failure that has nothing to do with this image.
        _state.update { it.copy(composerImages = it.composerImages + item) }
    }

    private fun removeImage(id: String) {
        _state.update { st -> st.copy(composerImages = st.composerImages.filterNot { it.id == id }) }
    }

    private fun cancelPendingApprovals() {
        pendingQuestions.values.forEach { it.second.complete(CreateElicitationResponse("cancel")) }
        pendingQuestions.clear()
        _state.update { it.copy(questions = emptyList()) }
        if (pendingApprovals.isEmpty()) return
        val pending = pendingApprovals.values.toList()
        pendingApprovals.clear()
        pending.forEach { approval ->
            approval.java?.clearPreview()
            approval.deferred.complete(RequestPermissionResponse(PermissionOutcome.Cancelled))
        }
        mutateBlocks { block ->
            if (block is Block.Approval && !block.resolved) {
                block.resolvedAs("Cancelled")
            } else {
                block
            }
        }
    }

    // ------------------------------------------------------------------------
    // Session history
    // ------------------------------------------------------------------------

    private fun rememberDraft(owner: String? = recordId) {
        val state = _state.value
        val draft =
            AgentDraft(
                state.composerInput,
                state.composerAttachments.map { AgentDraftAttachment(it.label, it.path, it.excerpt) },
                selectionStart =
                    state.composerSelection.takeIf { state.composerSelectionText == state.composerInput }?.start
                        ?: state.composerInput.length,
                checkDrafts = state.checkDrafts.filter { it.heading in state.composerInput },
                reviewComments =
                    state.reviewComments.map {
                        AgentDraftReviewComment(
                            it.id,
                            it.path,
                            it.lines,
                            it.text,
                            it.scope == ReviewScope.WORKSPACE,
                            it.resolved,
                            it.anchor,
                        )
                    },
                selectionEnd =
                    state.composerSelection.takeIf { state.composerSelectionText == state.composerInput }?.end
                        ?: state.composerInput.length,
            )
        val navigation = state.taskNavigation
        val updated =
            if (owner == null) {
                navigation.copy(newChatDraft = draft, selectedRecordId = recordId)
            } else {
                val task = navigation.tasks[owner] ?: AgentTaskNavigation()
                navigation.copy(
                    tasks = navigation.tasks + (owner to task.copy(draft = draft)),
                    selectedRecordId = recordId,
                )
            }
        if (navigation == updated) return
        _state.update { it.copy(taskNavigation = updated) }
        scheduleNavigationSave()
    }

    internal suspend fun savedLayout(): AgentLayoutPreferences? {
        navigationLoaded.await()
        return _state.value.taskNavigation.layout
    }

    internal fun rememberLayout(layout: AgentLayoutPreferences) {
        if (_state.value.taskNavigation.layout == layout) return
        _state.update { it.copy(taskNavigation = it.taskNavigation.copy(layout = layout)) }
        scheduleNavigationSave()
    }

    private fun scheduleNavigationSave() {
        navigationSaveJob?.cancel()
        navigationSaveJob =
            scope.launch {
                delay(RECOVERY_SAVE_DELAY_MS)
                saveNavigation()
            }
    }

    private fun applyDraft(draft: AgentDraft) {
        _state.update {
            it.copy(
                composerInput = draft.text,
                composerSelection =
                    TextRange(
                        draft.selectionStart.coerceIn(0, draft.text.length),
                        draft.selectionEnd.coerceIn(0, draft.text.length),
                    ),
                composerSelectionText = draft.text,
                composerAttachments =
                    draft.attachments.map { item ->
                        ComposerAttachment(item.label, item.path, item.excerpt)
                    },
                composerImages = emptyList(),
                checkDrafts = draft.checkDrafts,
                reviewComments =
                    draft.reviewComments.map {
                        ReviewComment(
                            it.id,
                            it.path,
                            it.lines,
                            it.text,
                            if (it.workspace) ReviewScope.WORKSPACE else ReviewScope.AGENT,
                            resolved = it.resolved,
                            anchor = it.anchor,
                            needsRecheck = it.lines.isNotBlank(),
                        )
                    },
                mentionFiles = emptyList(),
                mentionStatus = null,
            )
        }
        searchMentions(mentionQuery(draft.text))
    }

    private suspend fun saveNavigation() {
        navigationMutex.withLock { navigationStore.save(_state.value.taskNavigation) }
    }

    private suspend fun organizeTask(
        id: String,
        change: (AgentTaskNavigation) -> AgentTaskNavigation,
    ) {
        if (id != recordId && _state.value.sessionHistory.none { it.id == id }) return
        rememberDraft()
        _state.update {
            val navigation = it.taskNavigation
            it.copy(
                taskNavigation =
                    navigation.copy(
                        tasks =
                            navigation.tasks + (id to change(navigation.tasks[id] ?: AgentTaskNavigation())),
                    ),
            )
        }
        saveNavigation()
    }

    /**
     * Persists the conversation text and its message checkpoints.
     *
     * Tool cards, diff cards, and approvals are left out of the file.
     * Creates the record on first use and upserts afterwards.
     */
    private suspend fun archiveConversation() {
        conversationRecord()?.let { record -> historyMutex.withLock { historyStore.save(record) } }
    }

    /** Captures only live conversations; viewing saved history must not rewrite it. */
    private fun visibleMessages(turns: List<Turn>): List<AgentHistoryMessage> =
        turns
            .flatMap { turn ->
                when (turn) {
                    is Turn.User -> {
                        listOf(AgentHistoryMessage(AgentHistoryRole.USER, turn.text, id = turn.id))
                    }

                    is Turn.Agent -> {
                        turn.blocks
                            .filterIsInstance<Block.Text>()
                            .filter { !it.thought }
                            .map { AgentHistoryMessage(AgentHistoryRole.AGENT, it.text) }
                    }
                }
            }.filter { it.text.isNotBlank() }

    private suspend fun branchFrom(intent: AgentIntent.BranchFrom) {
        val state = _state.value
        val index = state.turns.indexOfFirst { it.id == intent.turnId }
        if (index < 0 || state.activeRecordId != intent.recordId || state.isStreaming) return
        if (state.queuedPrompts.isNotEmpty() || state.composerImages.isNotEmpty()) {
            _state.update { it.copy(agentNotice = "Resolve queued messages and draft images before branching.") }
            return
        }
        val prefix = state.turns.take(index + 1)
        val messages = visibleMessages(prefix)
        if (messages.none { it.role == AgentHistoryRole.USER }) return
        val branch =
            AgentSessionRecord(
                title = "Branch · " + (sessionTitle(prefix, TITLE_MAX_CHARS) ?: "Conversation"),
                projectPath = projectPath,
                savedAtEpochMillis = System.currentTimeMillis(),
                agentId = activeLaunch.id,
                messages = messages.map { it.copy(id = null) },
                branch = true,
            )
        val original = conversationRecord()
        val saved =
            historyMutex.withLock {
                (original == null || historyStore.save(original)) && historyStore.save(branch)
            }
        if (!saved) {
            _state.update { it.copy(agentNotice = "Could not save the branch. Your current chat is unchanged.") }
            return
        }
        rememberDraft()
        saveNavigation()
        invalidateTurn()
        clearFileMemory()
        sessionId = null
        clearSessionSurface()
        resetGoalLoop()
        restoreTranscript(branch, branchContext())
        _state.update { it.copy(sessionHistory = listOf(branch) + it.sessionHistory, switchPrompt = null) }
        rememberDraft()
        saveNavigation()
    }

    private fun branchContext(): SessionRestoration.TranscriptOnly =
        SessionRestoration.TranscriptOnly(
            "Local branch. Your next message starts a fresh session with the selected history.",
            includeTranscript = true,
            agentId = activeLaunch.id,
            branch = true,
        )

    private fun conversationRecord(): AgentSessionRecord? {
        textBatcher.flush()
        val restoration = _state.value.restoration
        if (restoration != null && restoration != SessionRestoration.Resumed) return null
        val messages = visibleMessages(_state.value.turns)
        if (messages.none { it.role == AgentHistoryRole.USER }) return null

        val id = recordId ?: UUID.randomUUID().toString().also { recordId = it }
        if (_state.value.activeRecordId != id) {
            _state.update { it.copy(activeRecordId = id) }
        }
        val summary =
            summarizeSession(
                turns = _state.value.turns,
                isStreaming = _state.value.isStreaming,
                error = _state.value.error,
                live = false,
                interrupted = _state.value.interrupted,
            )
        val disk = checkpoints.persistedDisk()
        return AgentSessionRecord(
            id = id,
            title =
                _state.value.telemetry.title
                    ?.takeIf { it.isNotBlank() }
                    ?.take(TITLE_MAX_CHARS)
                    ?: sessionTitle(_state.value.turns, TITLE_MAX_CHARS) ?: "Agent session",
            projectPath = projectPath,
            savedAtEpochMillis = System.currentTimeMillis(),
            agentSessionId = conversationSessionId,
            messages = messages,
            addedLines = summary.addedLines,
            removedLines = summary.removedLines,
            status = summary.status,
            goal = _state.value.goal?.let { persistedGoal(it, now()) },
            checkpoints = checkpoints.persistedCheckpoints(),
            checkpointDisk = disk,
            agentId = activeLaunch.id,
            pendingReviews = pendingReviewRecords(),
            reviewRevisions = _state.value.savedRevisions(disk),
            usage = _state.value.lastUsage,
            failure = _state.value.error,
            interrupted = _state.value.interrupted || _state.value.isStreaming,
        )
    }

    /** Starts a fresh chat, cancelling the current turn and abandoning its ACP session. */
    private suspend fun startNewChat() {
        stopRunningTurn()
        rememberDraft()
        saveNavigation()
        clearQueuedPrompt()
        freezeGoalPaused(notice = null, keepNotice = true)
        invalidateTurn()
        archiveConversation()
        clearFileMemory()
        sessionId = null
        conversationSessionId = null
        clearSessionSurface()
        recordId = null
        resetGoalLoop()
        _state.update {
            it.copy(
                turns = emptyList(),
                interrupted = false,
                stopState = AgentStopState.NONE,
                isStreaming = false,
                presence = null,
                error = null,
                errorFromHistory = false,
                restoration = null,
                activeRecordId = null,
                switchPrompt = null,
                goal = null,
                goalNotice = null,
                reviewVisible = false,
                revealChecks = false,
                checkDrafts = emptyList(),
                reviewComments = emptyList(),
                reviewNotice = null,
            )
        }
        applyDraft(_state.value.taskNavigation.newChatDraft)
        rememberDraft()
        alignWithChosenAgent()
    }

    private fun dismissExternalHistory() {
        historyJob?.cancel()
        externalPages = null
        _state.update { it.copy(externalHistory = null) }
    }

    private fun historyFailure(message: String) {
        _state.update { it.copy(externalHistory = it.externalHistory?.copy(progress = null, error = message)) }
    }

    /** Serialized with sends and checkout changes. Listing never calls ensureSession. */
    private suspend fun manageExternalHistory(intent: AgentIntent.ExternalHistoryRequest) {
        if (!_state.value.historyVisible) return
        catalog()
        val agent = _state.value.agent ?: return
        if (!agent.historyAvailable() || activeLaunch.id != intent.agentId || agent.id != intent.agentId) return
        val label = agent.name
        val refresh = intent is AgentIntent.BrowseExternal && !intent.more
        val history = if (refresh) ExternalHistory(agent) else _state.value.externalHistory ?: return
        if (history.agent.id != agent.id) return
        val progress =
            when (intent) {
                is AgentIntent.ResumeExternal -> "Resuming conversation…"
                is AgentIntent.DeleteExternal -> "Deleting from $label…"
                is AgentIntent.BrowseExternal -> "Loading $label sessions…"
            }
        _state.update { it.copy(externalHistory = history.copy(progress = progress, error = null)) }
        if (_state.value.isStreaming) return historyFailure("Finish the running turn before managing $label sessions.")
        try {
            if (refresh) {
                val connected = ensureConnected(forHistory = true)
                if (!connected) {
                    return historyFailure("Could not connect to $label. Try refreshing.")
                }
                externalPages = ExternalSessionPages(projectPath)
            }
            val connection =
                client?.takeIf { it.isOpen }
                    ?: return historyFailure("$label disconnected. Refresh to reconnect.")
            val caps = connection.initializeResponse?.agentCapabilities
            if (caps?.sessionCapabilities?.list == null) {
                return historyFailure("This $label adapter cannot list sessions.")
            }
            val pages = externalPages ?: return historyFailure("Refresh $label sessions to continue.")
            val completed =
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                    when (intent) {
                        is AgentIntent.BrowseExternal -> {
                            if (intent.more && !history.more) {
                                historyFailure("No further pages. Refresh to reload $label sessions.")
                                return@withTimeoutOrNull true
                            }
                            val page = connection.listSessions(projectPath, pages.cursor)
                            val cli =
                                if (refresh && historyProcesses != null) {
                                    activeLaunch.kimiCliSessions(projectPath, historyProcesses)
                                } else {
                                    emptyList()
                                }
                            val combined = page.copy(sessions = page.sessions + cli.orEmpty())
                            val updated = pages.append(history, combined, _state.value.sessionHistory)
                            _state.update {
                                it.copy(
                                    externalHistory =
                                        updated.copy(
                                            cliUnavailable = if (refresh) cli == null else history.cliUnavailable,
                                            canLoad = caps.loadSession,
                                            canDelete = caps.sessionCapabilities?.delete != null,
                                            activeId = sessionId,
                                            selectedId = conversationSessionId,
                                            progress = null,
                                        ),
                                )
                            }
                        }

                        is AgentIntent.ResumeExternal -> {
                            val row = history.rows.firstOrNull { it.id == intent.sessionId }
                            if (row == null || !caps.loadSession || row.id == sessionId) {
                                historyFailure("This session cannot be resumed.")
                            } else {
                                resumeExternal(connection, agent, row)
                            }
                        }

                        is AgentIntent.DeleteExternal -> {
                            val listed = history.rows.any { it.id == intent.sessionId }
                            if (!listed || intent.sessionId == conversationSessionId ||
                                caps.sessionCapabilities?.delete == null
                            ) {
                                historyFailure("This session cannot be deleted. Leave the conversation first.")
                            } else {
                                removeExternal(connection, agent, intent.sessionId)
                            }
                        }
                    }
                    true
                }
            if (completed == null) historyFailure("$label timed out. Refresh to check the session list.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: AcpRequestException) {
            historyFailure(
                when (e.code) {
                    AcpError.AUTH_REQUIRED -> "Sign in to $label, then refresh."
                    AcpError.RESOURCE_NOT_FOUND -> "$label could not find this session. Refresh to update the list."
                    else -> "$label rejected the request. Refresh to try again."
                },
            )
        } catch (_: Exception) {
            historyFailure("Could not finish the $label history request. Refresh to try again.")
        }
    }

    private suspend fun removeExternal(
        connection: AcpClient,
        agent: AgentOption,
        id: String,
    ) {
        connection.deleteSession(id)
        // Restart pagination after deletion so offset-based agents cannot skip the next unseen row.
        externalPages = ExternalSessionPages(projectPath)
        // The provider has already confirmed removal. Finish detaching any local copies even on dismissal.
        withContext(NonCancellable) {
            val detached =
                historyMutex.withLock {
                    historyStore
                        .list()
                        .filter { it.belongsToAgent(agent.id) && it.agentSessionId == id }
                        .map { historyStore.save(it.copy(agentSessionId = null)) }
                        .all { it }
                }
            val records = historyStore.list()
            _state.update { state ->
                state.copy(
                    sessionHistory = records,
                    externalHistory =
                        state.externalHistory?.let {
                            it.copy(
                                rows = it.rows.filterNot { row -> row.id == id },
                                progress = null,
                                error = if (detached) null else "Deleted from ${agent.name}. Local update failed.",
                            )
                        },
                )
            }
        }
    }

    private suspend fun resumeExternal(
        connection: AcpClient,
        agent: AgentOption,
        row: ExternalSession,
    ) {
        val replay = ExternalSessionReplay(row.id)
        externalReplay = replay
        val loaded =
            try {
                connection.loadSession(
                    row.id,
                    projectPath,
                    ideMcpServers(
                        connection.initializeResponse
                            ?.agentCapabilities
                            ?.mcpCapabilities
                            ?.http == true,
                    ),
                )
            } catch (e: CancellationException) {
                // A late replay has no request ID. Retire this transport before another attempt with the same ID.
                withContext(NonCancellable) { resetConnection() }
                _state.update { it.copy(connection = AgentConnection.DISCONNECTED) }
                throw e
            } finally {
                externalReplay = null
            }
        val record =
            replay.record(agent.id, row, projectPath, _state.value.sessionHistory)
                ?: return historyFailure("${agent.name} returned no conversation text. The current chat is unchanged.")
        rememberDraft()
        saveNavigation()
        if (!historyMutex.withLock { historyStore.save(record) }) {
            return historyFailure("Could not save this conversation locally.")
        }
        clearQueuedPrompt()
        invalidateTurn()
        clearFileMemory()
        clearSessionSurface()
        resetGoalLoop()
        restoreTranscript(record, SessionRestoration.Loading)
        externalPages = null
        _state.update { state ->
            state.copy(
                sessionHistory = listOf(record) + state.sessionHistory.filterNot { it.id == record.id },
                externalHistory = null,
                switchPrompt = null,
                stopState = AgentStopState.NONE,
            )
        }
        replay.surface.forEach { applyUpdate(it) }
        finishSessionLoad(row.id, loaded)
        rememberDraft()
        saveNavigation()
    }

    /** Deletes a persisted conversation, clearing it when it is the active one. */
    private suspend fun deleteSession(recordIdToDelete: String) {
        if (recordIdToDelete == recordId) sessionChangeJob?.cancelAndJoin()
        sendMutex.withLock { deleteSessionRecord(recordIdToDelete) }
    }

    private suspend fun deleteSessionRecord(recordIdToDelete: String) {
        if (!historyMutex.withLock { historyStore.remove(recordIdToDelete) }) {
            _state.update { it.copy(historyError = "Could not remove the local conversation.") }
            return
        }
        _state.update {
            it.copy(
                taskNavigation =
                    it.taskNavigation.copy(
                        tasks =
                            it.taskNavigation.tasks - recordIdToDelete,
                        selectedRecordId =
                            it.taskNavigation.selectedRecordId.takeUnless { id ->
                                id == recordIdToDelete
                            },
                    ),
            )
        }
        saveNavigation()
        if (recordIdToDelete != recordId) {
            _state.update { it.copy(sessionHistory = historyStore.list()) }
            return
        }

        stopRunningTurn()
        clearQueuedPrompt()
        invalidateTurn()
        clearFileMemory()
        sessionId = null
        conversationSessionId = null
        clearSessionSurface()
        recordId = null
        resetGoalLoop()
        _state.update {
            it.copy(
                turns = emptyList(),
                sessionHistory = historyStore.list(),
                interrupted = false,
                stopState = AgentStopState.NONE,
                error = null,
                errorFromHistory = false,
                isStreaming = false,
                presence = null,
                restoration = null,
                activeRecordId = null,
                switchPrompt = null,
                goal = null,
                goalNotice = null,
                reviewVisible = false,
                revealChecks = false,
                checkDrafts = emptyList(),
                reviewComments = emptyList(),
                reviewNotice = null,
            )
        }
        applyDraft(_state.value.taskNavigation.newChatDraft)
        rememberDraft()
        alignWithChosenAgent()
    }

    /**
     * Rebuilds the surface turns from a persisted transcript and reloads the
     * agent's session when the record carries its identifier.
     */
    private suspend fun restoreSession(recordIdToRestore: String) {
        val record = historyStore.list().firstOrNull { it.id == recordIdToRestore } ?: return
        stopRunningTurn()
        rememberDraft()
        saveNavigation()
        clearQueuedPrompt()
        invalidateTurn()
        // Archive while the outgoing chat still has its checkpoints.
        archiveConversation()
        clearFileMemory()
        _state.update { it.copy(isStreaming = false, presence = null, switchPrompt = null) }

        // Drop updates while loading so the replayed history cannot duplicate the
        // restored transcript.
        sessionId = null
        conversationSessionId = record.agentSessionId
        clearSessionSurface()
        recordId = record.id
        resetGoalLoop()

        restoreTranscript(record, SessionRestoration.Loading)
        rememberDraft()
        saveNavigation()
        if (!prepareRestoredAgent(record)) {
            transcriptOnly(agentUnavailableNotice(agentLabel(record.agentId)), agentId = null)
            return
        }
        if (record.branch && record.agentSessionId == null && record.agentId == activeLaunch.id) {
            _state.update { it.copy(restoration = branchContext()) }
        } else if (record.agentSessionId == null) {
            transcriptOnly("This saved conversation has no agent session to resume.")
        } else if (ensureConnected()) {
            client?.let { restoreAgentSession(it, record) }
        } else {
            transcriptOnly("Could not reconnect to the agent.")
        }
        _state.update {
            if (it.error == null && record.failure != null) {
                it.copy(error = record.failure, errorFromHistory = true)
            } else {
                it
            }
        }
    }

    /** Opens saved content without connecting, replaying prompts, or claiming restored agent context. */
    private fun restoreTranscript(
        record: AgentSessionRecord,
        restoration: SessionRestoration,
    ) {
        recordId = record.id
        conversationSessionId = record.agentSessionId
        val reviewTurns = restoredReviewTurns(record)
        val ids =
            uniqueTranscriptIds(record.messages.map { it.id } + reviewTurns.map { it.id }, "restored-${record.id}")
        val turns =
            record.messages.mapIndexed { index, message ->
                val id = ids[index]
                when (message.role) {
                    AgentHistoryRole.USER -> {
                        Turn.User(id = id, text = message.text, timeLabel = "")
                    }

                    AgentHistoryRole.AGENT -> {
                        Turn.Agent(
                            id = id,
                            timeLabel = "",
                            blocks = listOf(Block.Text(id = "$id-text", text = message.text)),
                        )
                    }
                }
            }
        _state.update {
            it.copy(
                turns =
                    turns + reviewTurns.mapIndexed { index, turn -> turn.copy(id = ids[record.messages.size + index]) },
                historyVisible = false,
                reviewRevisions = record.restoreRevisions(),
                lastUsage = record.usage,
                error = record.failure,
                errorFromHistory = record.failure != null,
                interrupted = record.interrupted,
                presence = null,
                isStreaming = false,
                restoration = restoration,
                activeRecordId = record.id,
                goal = record.goal?.let(::restoredGoal),
                goalNotice = restoredGoalNotice(record.goal),
                reviewVisible = false,
                revealChecks = false,
                checkDrafts = emptyList(),
                reviewComments = emptyList(),
                reviewNotice = null,
            )
        }
        applyDraft(
            _state.value.taskNavigation.tasks[record.id]
                ?.draft ?: AgentDraft(),
        )
        checkpoints.loadPersisted(record.checkpoints, record.checkpointDisk)
        publishCheckpointFlags()
    }

    /** Reloads context without creating an unrelated session or duplicating replayed messages. */
    private suspend fun restoreAgentSession(
        acpClient: AcpClient,
        record: AgentSessionRecord,
    ) {
        val savedSession = record.agentSessionId
        if (savedSession == null) {
            transcriptOnly("This saved conversation has no agent session to resume.")
            return
        }
        if (acpClient.initializeResponse?.agentCapabilities?.loadSession != true) {
            transcriptOnly("This agent does not support resuming saved conversations.")
            return
        }
        _state.update { it.copy(restoration = SessionRestoration.Loading) }
        try {
            val loaded =
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                    acpClient.loadSession(
                        sessionId = savedSession,
                        cwd = projectPath,
                        mcpServers =
                            ideMcpServers(
                                acpClient.initializeResponse
                                    ?.agentCapabilities
                                    ?.mcpCapabilities
                                    ?.http == true,
                            ),
                    )
                }
            if (loaded == null) {
                resetConnection()
                _state.update { it.copy(connection = AgentConnection.DISCONNECTED) }
                transcriptOnly("The agent did not finish restoring this conversation.")
                return
            }
            finishSessionLoad(savedSession, loaded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!acpClient.isOpen) {
                resetConnection()
                _state.update { it.copy(connection = AgentConnection.DISCONNECTED) }
            }
            transcriptOnly(
                "Could not resume this conversation: ${e.message ?: "the agent rejected the saved session"}.",
            )
        }
    }

    private suspend fun finishSessionLoad(
        savedSession: String,
        loaded: LoadSessionResponse,
    ) {
        mcpConnections?.sessionReady()
        sessionId = savedSession
        conversationSessionId = savedSession
        applySessionModels(loaded.models)
        applySessionModes(loaded.modes)
        applySessionConfig(loaded.configOptions)
        flushPendingSurface(
            savedSession,
            applyMode = loaded.modes == null,
            applyConfig =
                loaded.configOptions == null,
        )
        _state.update {
            it.copy(
                restoration = SessionRestoration.Resumed,
                error = null,
                errorFromHistory = false,
                sessionReady = true,
            )
        }
        if (_state.value.effectiveFullAccess) {
            bridgeFullAccessToAgent()
        }
    }

    private fun transcriptOnly(
        reason: String,
        agentId: String? = activeLaunch.id,
    ) {
        sessionId = null
        clearSessionSurface()
        _state.update { it.copy(restoration = SessionRestoration.TranscriptOnly(reason, agentId = agentId)) }
    }

    // ------------------------------------------------------------------------
    // ACP session updates -> blocks
    // ------------------------------------------------------------------------

    /** Invalidates command evidence when an agent, editor, or external process changes the workspace. */
    public fun invalidateCheckEvidence() {
        _state.update { state ->
            state.copy(
                workspaceRevision = state.workspaceRevision + 1,
                reviewComments =
                    state.reviewComments.map {
                        if (it.lines.isBlank()) {
                            it
                        } else {
                            it.copy(needsRecheck = true)
                        }
                    },
            )
        }
    }

    /** Marks unsaved editor content that cannot have been checked by a disk-based command. */
    public fun setCheckUnsavedEdits(dirty: Boolean) {
        _state.update { it.copy(hasUnsavedEdits = dirty) }
    }

    private fun applyUpdate(update: SessionUpdate) {
        if (update !is SessionUpdate.AgentMessageChunk && update !is SessionUpdate.AgentThoughtChunk) {
            textBatcher.flush()
        }
        when (update) {
            is SessionUpdate.AgentMessageChunk -> {
                textBatcher.offer(textOf(update.content), isThought = false)
            }

            is SessionUpdate.AgentThoughtChunk -> {
                textBatcher.offer(textOf(update.content), isThought = true)
            }

            is SessionUpdate.ToolCallStart -> {
                applyToolCall(
                    id = update.toolCallId,
                    title = update.title,
                    kind = update.kind,
                    status = update.status,
                    content = update.content,
                    location = update.locations.firstOrNull()?.path,
                    locations = update.locations,
                    rawInput = update.rawInput,
                    rawOutput = update.rawOutput,
                )
            }

            is SessionUpdate.ToolCallProgress -> {
                applyToolCall(
                    id = update.toolCallId,
                    title = update.title,
                    kind = update.kind,
                    status = update.status,
                    content = update.content.orEmpty(),
                    location = update.locations.firstOrNull()?.path,
                    locations = update.locations,
                    rawInput = update.rawInput,
                    rawOutput = update.rawOutput,
                )
            }

            is SessionUpdate.Plan -> {
                _state.update { it.copy(plan = update.entries.map(::toPlanStep)) }
            }

            is SessionUpdate.AvailableCommandsUpdate -> {
                _state.update { it.copy(commands = update.availableCommands.mapNotNull(::toAgentCommand)) }
            }

            is SessionUpdate.ConfigOptionUpdate -> {
                applySessionConfig(update.configOptions)
            }

            is SessionUpdate.CurrentModeUpdate -> {
                applyCurrentMode(update.currentModeId)
            }

            is SessionUpdate.SessionInfoUpdate,
            is SessionUpdate.UsageUpdate,
            is SessionUpdate.Notice,
            is SessionUpdate.CompactionUpdate,
            is SessionUpdate.CompactionSummaryChunk,
            -> {
                _state.update {
                    val updated = it.copy(telemetry = it.telemetry.applyTelemetry(update))
                    if (update is SessionUpdate.UsageUpdate) updated.recordUsage(now()) else updated
                }
            }

            is SessionUpdate.UserMessageChunk -> {
                // History replay echoes the user's own messages. The transcript already has them.
            }
        }
    }

    private fun appendText(
        text: String,
        thought: Boolean,
    ) {
        if (text.isEmpty()) return
        mutateAgentTurn { blocks ->
            val last = blocks.lastOrNull()
            if (last is Block.Text && last.thought == thought && last.streaming) {
                blocks.dropLast(1) + last.copy(text = last.text + text)
            } else {
                stopStreaming(blocks) + Block.Text(nextId("txt"), text, thought = thought, streaming = true)
            }
        }
    }

    private fun applyToolCall(
        id: String,
        title: String?,
        kind: ToolKind?,
        status: ToolCallStatus?,
        content: List<ToolCallContent>,
        location: String?,
        rawInput: JsonElement?,
        rawOutput: JsonElement?,
        locations: List<ToolCallLocation> = emptyList(),
    ) {
        val resultText =
            content
                .filter { it.type != "diff" }
                .mapNotNull {
                    it.content?.let(
                        ::textOf,
                    )
                }.joinToString("\n")
        if (kind in setOf(ToolKind.EDIT, ToolKind.DELETE, ToolKind.MOVE) || content.any { it.type == "diff" }) {
            invalidateCheckEvidence()
        }
        if (status == ToolCallStatus.COMPLETED || status == ToolCallStatus.FAILED) approvals.remove(id)
        val toolStatus = toolStatusOf(status)
        val reportedLocations =
            locations
                .filter { it.path.isNotBlank() }
                .map { Block.ToolLocation(path = it.path, line = it.line) }
        val linkedTerminalId =
            content
                .firstOrNull { it.type == "terminal" }
                ?.terminalId
                ?.takeIf { it.isNotBlank() }
        var createdExecute = false
        mutateAgentTurn { blocks ->
            val stopped = stopStreaming(blocks)
            val index = stopped.indexOfFirst { it is Block.Tool && it.id == id }
            val updated =
                if (index >= 0) {
                    val existing = stopped[index] as Block.Tool
                    val finished = existing.status == ToolStatus.RUNNING && toolStatus != ToolStatus.RUNNING
                    val effectiveTerminalId = linkedTerminalId ?: existing.terminalId
                    val termSnap = effectiveTerminalId?.let(terminals::snapshot)
                    val effectiveResult =
                        termSnap?.output?.takeIf { it.isNotEmpty() }?.let(::trimTerminalDisplay)
                            ?: mergeResult(existing.result, resultText)
                    stopped.toMutableList().also {
                        it[index] =
                            existing.copy(
                                name = title ?: existing.name,
                                kind = kind?.value ?: existing.kind,
                                args = rawInput?.let(::summarizeArgs) ?: existing.args,
                                status = if (status == null) existing.status else toolStatus,
                                command =
                                    stringField(
                                        rawInput,
                                        "command",
                                        "cmd",
                                    ) ?: termSnap?.commandLine ?: existing.command,
                                exitCode = commandExitCode(rawOutput) ?: termSnap?.exitCode ?: existing.exitCode,
                                result = effectiveResult,
                                locations = reportedLocations.ifEmpty { existing.locations },
                                durationMillis =
                                    when {
                                        !finished -> existing.durationMillis
                                        existing.startedAtEpochMillis == null -> null
                                        else -> (now() - existing.startedAtEpochMillis).coerceAtLeast(0L)
                                    },
                                terminalId = effectiveTerminalId,
                                terminalRunning = termSnap?.running ?: (existing.terminalRunning && !finished),
                                terminalOutputTruncated = termSnap?.truncated ?: existing.terminalOutputTruncated,
                            )
                    }
                } else {
                    val effectiveKind =
                        kind ?: if (linkedTerminalId != null) ToolKind.EXECUTE else ToolKind.OTHER
                    if (effectiveKind == ToolKind.EXECUTE) createdExecute = true
                    val termSnap = linkedTerminalId?.let(terminals::snapshot)
                    val initialResult =
                        termSnap?.output?.takeIf { it.isNotEmpty() }?.let(::trimTerminalDisplay)
                            ?: resultText.ifBlank { null }
                    stopped +
                        Block.Tool(
                            id = id,
                            name = title ?: id,
                            kind = effectiveKind.value,
                            args = summarizeArgs(rawInput),
                            status = toolStatus,
                            result = initialResult,
                            expanded = false,
                            command = stringField(rawInput, "command", "cmd") ?: termSnap?.commandLine,
                            exitCode = commandExitCode(rawOutput) ?: termSnap?.exitCode,
                            checkRevision =
                                if (effectiveKind == ToolKind.EXECUTE && toolStatus == ToolStatus.RUNNING &&
                                    _state.value.isStreaming && _state.value.restoration !is SessionRestoration.Loading
                                ) {
                                    _state.value.workspaceRevision
                                } else {
                                    null
                                },
                            startedAtEpochMillis = now(),
                            locations = reportedLocations,
                            terminalId = linkedTerminalId,
                            terminalRunning = termSnap?.running ?: false,
                            terminalOutputTruncated = termSnap?.truncated ?: false,
                        )
                }
            content.filter { it.type == "diff" }.foldIndexed(updated) { index, acc, diff ->
                upsertDiff(acc, id, index, diff)
            }
        }
        if (createdExecute) {
            checkpoints.noteCommand()
            publishCheckpointFlags()
        }
        updatePresence(kind, toolStatus, location)
    }

    /** Keep the provider's raw text for update identity. Only the displayed lines track the actual write. */
    private fun recordCorrectedDraft(
        path: String,
        proposed: String,
        saved: String,
    ) {
        correctedDrafts[path] = CorrectedDraft(proposed, saved)
        mutateAgentTurn { blocks ->
            blocks.map { block ->
                if (block is Block.Diff && block.absolutePath == path &&
                    block.newText == proposed && block.decision == DiffDecision.PROPOSED
                ) {
                    val (lines, added, removed) = computeDiff(block.oldText, saved)
                    block.copy(lines = lines, added = added, removed = removed, writeConfirmed = true)
                } else {
                    block
                }
            }
        }
    }

    private fun upsertDiff(
        blocks: List<Block>,
        toolCallId: String,
        index: Int,
        content: ToolCallContent,
    ): List<Block> {
        val rawPath = content.path ?: return blocks
        val path = resolvedPath(rawPath) ?: rawPath
        val diffId = "$toolCallId:diff:$index"
        val corrected = correctedDrafts[path]?.takeIf { it.proposed == content.newText }
        val (lines, added, removed) = computeDiff(content.oldText, corrected?.saved ?: content.newText.orEmpty())
        val blockIndex = blocks.indexOfFirst { it is Block.Diff && it.id == diffId }
        val existing = if (blockIndex >= 0) blocks[blockIndex] as Block.Diff else null
        val block =
            Block.Diff(
                id = diffId,
                fileName = path.substringAfterLast('/'),
                path = path.substringBeforeLast('/', missingDelimiterValue = ""),
                added = added,
                removed = removed,
                lines = lines,
                // Identical updates preserve decisions; changed content needs review again.
                decision =
                    if (existing != null && existing.absolutePath == path && existing.newText == content.newText &&
                        existing.oldText == content.oldText
                    ) {
                        existing.decision
                    } else {
                        DiffDecision.PROPOSED
                    },
                absolutePath = path,
                oldText = content.oldText,
                newText = content.newText,
                writeConfirmed =
                    corrected != null ||
                        (
                            content.newText != null &&
                                fileReview.matchesRecorded(path, FileSnapshot(true, content.newText))
                        ),
            )
        return if (blockIndex >= 0) {
            blocks.toMutableList().also { it[blockIndex] = block }
        } else {
            blocks + block
        }
    }

    private fun updatePresence(
        kind: ToolKind?,
        status: ToolStatus,
        location: String?,
    ) {
        if (status != ToolStatus.RUNNING) return
        _state.update { st ->
            if (!st.isStreaming) {
                st
            } else {
                st.copy(
                    presence =
                        Presence(
                            action = presenceAction(kind),
                            fileName = location?.substringAfterLast('/') ?: st.presence?.fileName,
                            startedAtEpochMillis = st.presence?.startedAtEpochMillis ?: now(),
                        ),
                )
            }
        }
    }

    // ------------------------------------------------------------------------
    // Card actions
    // ------------------------------------------------------------------------

    private fun toggleTool(blockId: String) {
        mutateBlock(blockId) { block ->
            if (block is Block.Tool) block.copy(expanded = !block.expanded) else block
        }
    }

    private suspend fun decideDiff(
        blockId: String,
        accept: Boolean,
        checkOnly: Boolean = false,
    ) {
        if (_state.value.isStreaming) {
            _state.update { it.copy(reviewNotice = REVIEW_BUSY_NOTICE) }
            return
        }
        val diff = allDiffs().firstOrNull { it.id == blockId && it.decision == DiffDecision.PROPOSED } ?: return
        val path = runCatching { pathGuard.resolve(diff.absolutePath) }.getOrNull()
        if (path == null) {
            reviewConflict(diff.absolutePath, "Cannot review this path outside the project.")
            return
        }
        if (accept) {
            fileReview.keep(path)
            finishFileReview(path, DiffDecision.ACCEPTED)
            return
        }
        if (!fileReview.hasPending(path)) {
            reviewConflict(
                path,
                "Revert unavailable: original file contents were not saved. Review this file manually.",
            )
            return
        }
        if (isEditorDirty(path)) {
            reviewConflict(path, "Revert blocked: this file has unsaved editor changes.")
            return
        }
        val current = currentSnapshot(path)
        if (current == null) {
            reviewConflict(path, "Revert blocked: the current file could not be read.")
            return
        }
        val target = fileReview.revertTarget(path, current)
        if (target == null) {
            reviewConflict(
                path,
                "Revert blocked: this file changed outside the pending agent edits. Review it manually.",
            )
            return
        }
        if (checkOnly) {
            _state.update {
                it.copy(
                    reviewConflicts = it.reviewConflicts - path,
                    reviewNotice = "File unchanged since the agent edit. Revert is available.",
                )
            }
            return
        }
        val result =
            if (target.existed) {
                fileSystem.writeText(
                    path,
                    target.content.orEmpty(),
                )
            } else {
                fileSystem.delete(path)
            }
        if (result.isFailure) {
            reviewConflict(path, "Revert failed: ${result.exceptionOrNull()?.message ?: "file operation failed"}")
            return
        }
        fileReview.reverted(path, target)
        checkpoints.noteDisk(path, target)
        invalidateCheckEvidence()
        finishFileReview(path, DiffDecision.REJECTED)
        onWorkspaceFilesChanged(listOf(path))
    }

    private fun reviewConflict(
        path: String,
        notice: String,
    ) {
        _state.update { it.copy(reviewVisible = true, reviewConflicts = it.reviewConflicts + (path to notice)) }
    }

    /**
     * Refreshes a pending diff card's preview so the transcript shows what is still unreviewed.
     *
     * After a single-hunk decision the file on disk is partly reverted or partly accepted, while the
     * agent's original diff would still show every change. Rebuilding the preview from the remaining
     * IDE-observed hunks keeps the card in step with the file.
     *
     * The lines come straight from each hunk's own old and new lines rather than from a fresh diff of
     * the concatenated text, which would pair lines that were never counterparts and could invent a
     * change that is not on disk. Only the display lines change: [Block.Diff.oldText] and
     * [Block.Diff.newText] drive decision continuity and are left alone.
     *
     * The preview is capped like [computeDiff] caps a fresh one, at [MAX_DIFF_BODY_LINES] lines of
     * each kind, while `added` and `removed` keep counting every remaining line.
     */
    private fun refreshDiffPreview(path: String) {
        val remaining = fileReview.hunks(path)
        val lines = mutableListOf<DiffLine>()
        var added = 0
        var removed = 0
        remaining.forEach { hunk ->
            hunk.oldLines.forEachIndexed { offset, text ->
                removed++
                if (removed <= MAX_DIFF_BODY_LINES) {
                    lines += DiffLine(hunk.oldStart + offset, '-', text, DiffLineKind.REMOVED)
                }
            }
            hunk.newLines.forEachIndexed { offset, text ->
                added++
                if (added <= MAX_DIFF_BODY_LINES) {
                    lines += DiffLine(hunk.newStart + offset, '+', text, DiffLineKind.ADDED)
                }
            }
        }
        updateDiffPreview(path, lines, added, removed)
    }

    private fun updateDiffPreview(
        path: String,
        lines: List<DiffLine>,
        added: Int,
        removed: Int,
    ) {
        mutateBlocks { block ->
            if (block is Block.Diff && block.decision == DiffDecision.PROPOSED &&
                resolvedPath(block.absolutePath) == path
            ) {
                block.copy(lines = lines, added = added, removed = removed)
            } else {
                block
            }
        }
    }

    private suspend fun finishFileReview(
        path: String,
        decision: DiffDecision,
    ) {
        val stateBefore = _state.value
        val reviewed =
            if (decision == DiffDecision.ACCEPTED) {
                stateBefore.reviewVersion(path, stateBefore.latestDiffs()[path])
            } else {
                fileReview.contents()[path]?.let { ReviewVersion(it) }
            }
        mutateBlocks { block ->
            if (block is Block.Diff && block.decision == DiffDecision.PROPOSED &&
                resolvedPath(block.absolutePath) == path
            ) {
                block.copy(decision = decision)
            } else {
                block
            }
        }
        _state.update { state ->
            state.copy(
                reviewRevisions =
                    state.reviewRevisions + (path to ReviewRevision(decision == DiffDecision.ACCEPTED, reviewed)),
                reviewConflicts = state.reviewConflicts - path,
                reviewNotice = null,
            )
        }
        publishReviewCounts()
        persistReviewDecision()
    }

    private fun pendingReviewRecords(): List<AgentPendingReview> =
        reviewFiles(_state.value.turns)
            .filter { it.pendingBlockIds.isNotEmpty() }
            .map { AgentPendingReview(it.key, it.fileName, it.pathLabel) }

    private fun restoredReviewTurns(record: AgentSessionRecord): List<Turn.Agent> {
        if (record.pendingReviews.isEmpty()) return emptyList()
        return listOf(
            Turn.Agent(
                id = "restored-review-${record.id}",
                timeLabel = "",
                blocks =
                    record.pendingReviews.mapIndexed { index, file ->
                        Block.Diff(
                            id = "restored-review-${record.id}:diff:$index",
                            fileName = file.fileName,
                            path = file.parent,
                            absolutePath = file.path,
                            added = 0,
                            removed = 0,
                            lines = emptyList(),
                            decision = DiffDecision.PROPOSED,
                            previewAvailable = false,
                            oldText = null,
                        )
                    },
            ),
        )
    }

    /** Review decisions also persist for transcript-only sessions, without rewriting their messages. */
    private suspend fun persistReviewDecision() {
        _state.update { it.copy(checkpointPreview = null) }
        if (_state.value.restoration == null || _state.value.restoration == SessionRestoration.Resumed) {
            persistConversation()
            return
        }
        val id = recordId ?: return
        val pending = pendingReviewRecords()
        val state = _state.value
        val summary = summarizeSession(state.turns, false, state.error, false, state.interrupted)
        historyMutex.withLock {
            val saved = historyStore.list().firstOrNull { it.id == id } ?: return@withLock
            val revisions = state.savedRevisions(saved.checkpointDisk)
            historyStore.save(
                saved.copy(pendingReviews = pending, reviewRevisions = revisions, status = summary.status),
            )
        }
    }

    /** Recheck pending agent snapshots after compiler settings change in this checkout. */
    internal fun refreshJavaReview() {
        javaReview.refresh(fileReview.pendingJavaSources())
    }

    private fun publishReviewCounts() {
        refreshJavaReview()
        val originals = fileReview.netContents()
        val counts =
            originals
                .mapNotNull { (path, contents) ->
                    su.kidoz.jetaprog.app.ui.agent
                        .netReviewDelta(contents.first, contents.second)
                        ?.let { path to it }
                }.toMap()
        val hunks =
            fileReview.reviewableHunks().mapValues { (_, fileHunks) ->
                fileHunks.map { hunk ->
                    AgentReviewHunk(
                        index = hunk.index,
                        header = hunk.header,
                        oldLines = hunk.oldLines,
                        newLines = hunk.newLines,
                    )
                }
            }
        _state.update {
            it.copy(
                reviewCounts = counts,
                reviewFileHunks = hunks,
                reviewContents = fileReview.contents(),
                reviewOriginals = originals.mapValues { it.value.first },
                reviewPending = fileReview.pendingContents(),
            )
        }
    }

    /**
     * Opens [blockId] in the version-control diff. The path must stay inside the project.
     */
    private fun openDiff(blockId: String) {
        val diff = allDiffs().firstOrNull { it.id == blockId } ?: return
        val path = runCatching { pathGuard.resolve(diff.absolutePath) }.getOrNull()
        if (path == null) {
            _state.update { it.withLiveError("Cannot open ${diff.fileName}: the path is outside the project") }
            return
        }
        openInIdeDiff(path)
    }

    /**
     * Opens [rawPath] in the code editor at optional one-based [line]. Paths outside the checkout are refused.
     */
    private fun openFileLocation(
        rawPath: String,
        line: Int?,
    ) {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return
        val resolved = runCatching { pathGuard.resolve(trimmed) }.getOrNull()
        val rootCanonical = runCatching { File(projectPath).canonicalPath }.getOrNull()
        if (resolved == null || resolved == rootCanonical) {
            val label = fileName(trimmed).ifBlank { trimmed }
            _state.update { it.withLiveError("Cannot open $label: the path is outside the project") }
            return
        }
        openInEditor(resolved, line?.coerceAtLeast(1))
    }

    /**
     * Restores files to the checkpoint on [turnId] and leaves every message in place.
     */
    private suspend fun previewCheckpoint(turnId: String) {
        if (_state.value.isStreaming) {
            _state.update { it.withLiveError("Wait until the agent finishes before restoring files.") }
            return
        }
        val paths = checkpoints.candidatePaths(turnId) ?: return
        val current = mutableMapOf<String, FileSnapshot?>()
        paths.forEach { path ->
            if (safeCheckpointPath(path)) current[path] = currentSnapshot(path)
        }
        val plan = checkpoints.plan(turnId, current, isEditorDirty) ?: return
        val preview = CheckpointPreview(turnId, recordId, plan, current)
        _state.update { it.copy(checkpointPreview = preview) }
    }

    private fun safeCheckpointPath(path: String): Boolean =
        resolvedPath(path) == path &&
            java.io.File(path).toPath().none {
                it.toString().equals(".git", true) || it.toString().equals(".jetaprog", true)
            }

    private suspend fun applyCheckpoint(intent: AgentIntent.ApplyCheckpoint) {
        val preview = intent.preview
        if (_state.value.checkpointPreview !== preview || recordId != preview.recordId) return
        val turnId = preview.turnId
        val plan = preview.plan
        val selected = plan.restore.filter { it.first in intent.paths }
        _state.update { it.copy(checkpointPreview = null) }
        if (_state.value.isStreaming || selected.size != intent.paths.size ||
            selected.any { (path, _) ->
                !safeCheckpointPath(path) || isEditorDirty(path) || currentSnapshot(path) != preview.current[path]
            }
        ) {
            _state.update { it.withLiveError("Files changed. Preview the checkpoint again before restoring.") }
            return
        }
        val restored = mutableListOf<String>()
        val restoredPaths = mutableListOf<String>()
        val skipped = plan.skipped.map { (path, reason) -> fileName(path) to reason }.toMutableList()
        selected.forEach { (path, snapshot) ->
            val expected = preview.current[path]?.content
            val allowed = { safeCheckpointPath(path) && !isEditorDirty(path) && !_state.value.isStreaming }
            val result =
                when {
                    snapshot.existed -> {
                        fileSystem
                            .writeReviewedText(path, snapshot.content.orEmpty(), expected, allowed)
                    }

                    expected != null -> {
                        fileSystem.deleteReviewedText(path, expected, allowed)
                    }

                    else -> {
                        Result.success(true)
                    }
                }
            if (result.getOrNull() == true) {
                invalidateCheckEvidence()
                checkpoints.noteDisk(path, snapshot)
                fileReview.drop(path)
                _state.update { it.copy(reviewRevisions = it.reviewRevisions - path) }
                publishReviewCounts()
                restored += fileName(path)
                restoredPaths += path
            } else {
                skipped += fileName(path) to if (result.isFailure) CheckpointSkip.FAILED else CheckpointSkip.CHANGED
            }
        }
        markDiffsRestored(turnId, restoredPaths.toSet())
        val notice = checkpointNotice(restored, skipped, plan.commandsRan).ifBlank { null }
        _state.update { st ->
            st.copy(
                error = null,
                errorFromHistory = false,
                turns =
                    st.turns.map { turn ->
                        if (turn is Turn.User && turn.id == turnId) turn.copy(restoreNotice = notice) else turn
                    },
            )
        }
        if (restoredPaths.isNotEmpty()) {
            invalidateCheckEvidence()
            onWorkspaceFilesChanged(restoredPaths)
            persistReviewDecision()
        }
    }

    /** The file as it is on disk, or null when the read fails. */
    private suspend fun currentSnapshot(path: String): FileSnapshot? {
        if (!fileSystem.exists(path)) return FileSnapshot(existed = false, content = null)
        return fileSystem.readText(path).fold(
            onSuccess = { FileSnapshot(existed = true, content = it) },
            onFailure = { null },
        )
    }

    /** Marks diffs for [paths] that follow [turnId] as reverted. The transcript stays. */
    private fun markDiffsRestored(
        turnId: String,
        paths: Set<String>,
    ) {
        if (paths.isEmpty()) return
        val start = _state.value.turns.indexOfFirst { it.id == turnId }
        if (start < 0) return
        _state.update { st ->
            st.copy(
                turns =
                    st.turns.mapIndexed { index, turn ->
                        if (index <= start || turn !is Turn.Agent) {
                            turn
                        } else {
                            turn.copy(
                                blocks =
                                    turn.blocks.map { block ->
                                        if (block is Block.Diff && resolvedPath(block.absolutePath) in paths) {
                                            block.copy(decision = DiffDecision.REJECTED)
                                        } else {
                                            block
                                        }
                                    },
                            )
                        }
                    },
            )
        }
    }

    private fun resolvedPath(path: String): String? = runCatching { pathGuard.resolve(path) }.getOrNull()

    private fun fileName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

    /** Shows Restore on every user message whose checkpoint can still roll files back. */
    private fun publishCheckpointFlags() {
        val ids = checkpoints.restorableTurnIds()
        _state.update { st ->
            st.copy(
                turns =
                    st.turns.map { turn ->
                        if (turn is Turn.User && checkpoints.has(turn.id) && turn.canRestore != (turn.id in ids)) {
                            turn.copy(canRestore = turn.id in ids)
                        } else {
                            turn
                        }
                    },
            )
        }
    }

    private fun clearFileMemory() {
        workflow.value = null
        workspaceReviewEpoch++
        workspaceRequest++
        workspaceBaselineAttempted = false
        _state.update { it.copy(workspaceReview = WorkspaceReviewState(), reviewScope = ReviewScope.AGENT) }
        fileReview.clear()
        javaReview.refresh(emptyMap())
        _state.update {
            it.copy(
                checkpointPreview = null,
                reviewCounts = emptyMap(),
                reviewConflicts = emptyMap(),
                reviewContents = emptyMap(),
                reviewOriginals = emptyMap(),
                reviewPending = emptyMap(),
                reviewRevisions = emptyMap(),
                lastUsage = null,
                reviewFileHunks = emptyMap(),
            )
        }
        checkpoints.clear()
    }

    private suspend fun decideReviewedFiles(intent: AgentIntent.DecideReviewedFiles) {
        val state = _state.value
        if (!state.reviewVisible || state.reviewScope != ReviewScope.AGENT || state.isStreaming) return
        val current =
            reviewFiles(state.turns)
                .filter { it.pendingBlockIds.isNotEmpty() }
                .associate { it.key to it.pendingBlockIds }
        if (current != intent.pending || current.isEmpty() ||
            (!intent.keep && current.keys.any { it in state.reviewConflicts })
        ) {
            _state.update { it.copy(reviewNotice = "Review changed. Check the pending files again.") }
            return
        }
        current.values.forEach { ids -> decideDiff(ids.first(), accept = intent.keep) }
        val remaining = reviewFiles(_state.value.turns).count { it.key in current && it.pendingBlockIds.isNotEmpty() }
        val action = if (intent.keep) "Kept" else "Reverted"
        _state.update {
            it.copy(reviewNotice = "$action ${current.size - remaining} of ${current.size} files · $remaining pending")
        }
    }

    private suspend fun decideAll(accept: Boolean) {
        // Newest first so repeated edits to one file pop snapshots in order.
        allDiffs()
            .filter { it.decision == DiffDecision.PROPOSED }
            .asReversed()
            .distinctBy { resolvedPath(it.absolutePath) ?: it.absolutePath }
            .forEach { decideDiff(it.id, accept) }
    }

    private fun allDiffs(): List<Block.Diff> =
        _state.value.turns
            .flatMap { turn -> (turn as? Turn.Agent)?.blocks.orEmpty() }
            .filterIsInstance<Block.Diff>()

    private fun JavaAgentValidation.visibleFindings(): JavaFindings =
        JavaFindings(
            header,
            diagnostics.map { (finding, line, column) ->
                JavaFindingLink(finding.range.startOffset, line, column, finding.message)
            },
        )

    private fun JavaAgentValidation.diagnosticAt(offset: Int): JavaAgentDiagnostic? =
        diagnostics.firstOrNull { it.finding.range.startOffset == offset }

    private val JavaAgentDiagnostic.position: TextPosition
        get() = TextPosition(line - 1, column - 1)

    private val JavaAgentDiagnostic.highlight: NavigationHighlight
        get() = NavigationHighlight(finding.highlightRange, finding.editorHint)

    private fun canNavigateJavaReview(): Boolean {
        val state = _state.value
        return state.reviewVisible && state.reviewScope == ReviewScope.AGENT && !state.isStreaming
    }

    private suspend fun openReviewFinding(
        path: String,
        offset: Int,
    ) {
        if (!canNavigateJavaReview()) return
        val report = javaReview.report(path) ?: return
        val target = report.diagnosticAt(offset) ?: return
        if (resolvedPath(path) != path) return
        val source = currentSnapshot(path)?.content
        if (!canNavigateJavaReview() || javaReview.report(path) !== report) return
        if (resolvedPath(path) != path || source == null || !javaReview.matchesSource(path, source) ||
            isEditorDirty(path) || (openDocumentContent(path) ?: source) != source
        ) {
            _state.update {
                it.copy(
                    reviewNotice = "The file changed. Review the current source before opening this finding.",
                )
            }
            return
        }
        openJavaFinding(EditorIntent.NavigateTo(path, target.position, highlight = target.highlight))
    }

    private fun JavaAgentValidation.findingPage(): JavaFindingPage? =
        if (totalFindings > MAX_JAVA_FINDINGS) JavaFindingPage(page, totalFindings) else null

    private fun previewApprovalFix(
        callId: String,
        offsets: Set<Int>,
        together: Boolean = true,
    ) {
        val draft = pendingApprovals[callId]?.java ?: return
        val selection = draft.report.selectJavaFixes(offsets, together) ?: return
        draft.clearPreview()
        val checking = selection.checking(draft.path, ++approvalPreviewId)
        draft.candidate = JavaFixCandidate(checking)
        publishApprovalPreview(callId, checking)
        draft.job =
            scope.launch {
                val result = prepareJavaFixes(checking, draft.source, draft.level, selection.locations)
                if (pendingApprovals[callId]?.java !== draft || draft.candidate?.preview != checking) return@launch
                val candidate =
                    if (javaBuildLevel(draft.path) != draft.level) {
                        JavaFixCandidate(checking.copy(title = "The build level changed. Request a new proposal."))
                    } else {
                        result
                    }
                draft.candidate = candidate
                publishApprovalPreview(callId, candidate.preview)
            }
    }

    private fun publishApprovalPreview(
        callId: String,
        preview: JavaFixPreview?,
    ) {
        mutateBlock(callId) { block ->
            if (block is Block.Approval && !block.resolved) block.copy(javaFixPreview = preview) else block
        }
    }

    private fun approveJavaFix(
        callId: String,
        previewId: Long,
    ) {
        val draft = pendingApprovals[callId]?.java ?: return
        val candidate = draft.candidate ?: return
        if (draft.baseline == null || candidate.preview.id != previewId || candidate.updated == null) return
        draft.approved = candidate.updated
        resolveApproval(callId, ALLOW_OPTION_ID)
    }

    private fun Block.Approval.resolvedAs(label: String): Block.Approval =
        copy(
            resolved = true,
            decisionLabel = label,
            javaFixLocations = emptyMap(),
            javaFindingPage = null,
            javaFindings = null,
            javaFixPreview = null,
            canWriteJavaFix = false,
        )

    /**
     * Completes the pending permission for [callId] with [optionId].
     *
     * An id the card did not offer, and a missing card, complete as cancelled so the
     * agent request cannot stay open.
     */
    private fun resolveApproval(
        callId: String,
        optionId: String,
    ) {
        val pending = pendingApprovals.remove(callId) ?: return
        val approvedCount =
            pending.java
                ?.takeIf { it.approved != null }
                ?.candidate
                ?.preview
                ?.fixCount
        pending.java?.clearPreview()
        val choice = pending.choices.firstOrNull { it.optionId == optionId }
        val outcome = if (choice != null) PermissionOutcome.Selected(optionId) else PermissionOutcome.Cancelled
        val label =
            when (approvedCount) {
                null -> choice?.label ?: "Cancelled"
                1 -> "Approved with Java fix"
                else -> "Approved with $approvedCount Java fixes"
            }
        mutateBlock(callId) { block ->
            if (block is Block.Approval && !block.resolved) block.resolvedAs(label) else block
        }
        pending.deferred.complete(RequestPermissionResponse(outcome))
    }

    // ------------------------------------------------------------------------
    // AcpClientHandler
    // ------------------------------------------------------------------------

    private fun invalidParams(message: String): Nothing = throw AcpRequestException(AcpError.INVALID_PARAMS, message)

    private fun invalidRequest(message: String): Nothing = throw AcpRequestException(AcpError.INVALID_REQUEST, message)

    override suspend fun createElicitation(request: CreateElicitationRequest): CreateElicitationResponse {
        val schema = request.requestedSchema
        if (request.mode != "form" || schema == null) {
            invalidParams("A form schema is required")
        }
        if (request.sessionId != null && request.sessionId != sessionId) {
            invalidParams("Question belongs to an inactive session")
        }
        if (request.sessionId == null && request.requestId == null) {
            invalidParams("Question requires a session or request scope")
        }
        if (_state.value.stopState == AgentStopState.STOPPING) return CreateElicitationResponse("cancel")
        textBatcher.flush()
        val id = nextId("question")
        val form: AgentQuestionForm
        val question =
            try {
                form = AgentQuestionForm(schema)
                form.question(id, request.message)
            } catch (_: Exception) {
                protocolDiagnostic(AcpDiagnostic.UNSUPPORTED_OR_MALFORMED_UPDATE)
                invalidParams("Unsupported or malformed question schema")
            }
        val response = CompletableDeferred<CreateElicitationResponse>()
        pendingQuestions[id] = form to response
        _state.update { it.copy(questions = it.questions + question) }
        return try {
            response.await()
        } finally {
            pendingQuestions.remove(id)
            _state.update { it.copy(questions = it.questions.filterNot { question -> question.id == id }) }
        }
    }

    private fun resolveQuestion(
        id: String,
        action: String,
    ) {
        val pending = pendingQuestions[id] ?: return
        val question = _state.value.questions.firstOrNull { it.id == id } ?: return
        val response =
            if (action == "accept") {
                try {
                    CreateElicitationResponse("accept", pending.first.content(question))
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            questions =
                                it.questions.map { item ->
                                    if (item.id == id) item.copy(error = e.message ?: "Check your answers") else item
                                },
                        )
                    }
                    return
                }
            } else {
                CreateElicitationResponse(if (action == "decline") "decline" else "cancel")
            }
        pendingQuestions.remove(id)
        _state.update { it.copy(questions = it.questions.filterNot { question -> question.id == id }) }
        pending.second.complete(response)
    }

    override fun protocolDiagnostic(diagnostic: AcpDiagnostic) {
        _state.update { it.copy(protocolIssues = it.protocolIssues + 1) }
    }

    override suspend fun sessionUpdate(notification: SessionNotification) {
        // Apply updates before the prompt response can end the turn and archive it.
        // Message and tool updates from abandoned sessions or stopped turns stay ignored.
        // Plan, mode, and slash commands belong to the session, so they also apply
        // outside a turn and while a saved session is still being restored.
        val update = notification.update
        val replay = externalReplay
        if (replay != null && replay.sessionId == notification.sessionId) {
            if (isSessionSurface(update)) replay.surface += update else replay.accept(update)
            return
        }
        if (isSessionSurface(update)) {
            val active = notification.sessionId == sessionId
            val restoring = sessionId == null && notification.sessionId == conversationSessionId
            when {
                active || restoring -> {
                    forgetPendingField(notification.sessionId, update)
                    applyUpdate(update)
                }

                sessionId == null -> {
                    notePendingSurface(notification.sessionId, update)
                }
            }
            return
        }
        if (notification.sessionId == sessionId && _state.value.isStreaming) {
            applyUpdate(update)
            scheduleRecoverySave()
            if (update is SessionUpdate.ToolCallStart || update is SessionUpdate.ToolCallProgress) {
                steerCancelIfIdle()
            }
        }
    }

    override suspend fun readTextFile(request: ReadTextFileRequest): ReadTextFileResponse {
        requireActiveTurn(request.sessionId)
        val path = guardedPath(request.path)
        val policy =
            if (_state.value.effectiveFullAccess) {
                PermissionPolicy.AUTO
            } else {
                _state.value.permissions[PermissionKind.READ] ?: PermissionPolicy.ASK
            }
        when (policy) {
            PermissionPolicy.AUTO -> {
                // No approval needed.
            }

            PermissionPolicy.NEVER -> {
                invalidRequest("The user denied reading ${File(path).name}")
            }

            PermissionPolicy.ASK -> {
                if (!approveDirectRead(path)) {
                    invalidRequest("The user denied reading ${File(path).name}")
                }
            }
        }

        val text = fileSystem.readText(path).getOrElse { throw it }
        val sliced =
            if (request.line != null || request.limit != null) {
                val lines = text.lines()
                val start = ((request.line ?: 1) - 1).coerceIn(0, lines.size)
                val end = request.limit?.let { (start + it.coerceAtLeast(0)).coerceAtMost(lines.size) } ?: lines.size
                lines.subList(start, end).joinToString("\n")
            } else {
                text
            }
        return ReadTextFileResponse(sliced)
    }

    override suspend fun writeTextFile(request: WriteTextFileRequest) {
        val generation = turnGeneration
        requireActiveTurn(request.sessionId)
        val path = guardedPath(request.path)
        if (isEditorDirty(path)) {
            invalidRequest(
                "${File(path).name} has unsaved editor changes. Save or revert them before the agent writes it.",
            )
        }
        // A permission request for this edit was already granted, in which case the
        // fs callback must not ask a second time. Otherwise apply the Edit policy as
        // a backstop for agents that write without asking.
        val write =
            if (approvals.consume(
                    path,
                    request.content,
                )
            ) {
                ApprovedWrite(request.content)
            } else {
                approveDirectWrite(path, request)
            }
        if (write == null) {
            invalidRequest("The user denied writing ${File(path).name}")
        }
        // Never hold the write lock while the user is deciding. Two approvals can target the same file.
        writeMutex.withLock {
            requireActiveTurn(request.sessionId)
            val before = captureSnapshot(path)
            requireActiveTurn(request.sessionId)
            if (generation != turnGeneration || guardedPath(request.path) != path || isEditorDirty(path)) {
                invalidRequest("The turn, file path or unsaved editor contents changed.")
            }
            val correction = write.correction
            if (correction != null && (before != correction.baseline || javaBuildLevel(path) != correction.level)) {
                val message = "Java fix blocked. The file or build level changed. Request a new write."
                _state.update { it.copy(reviewNotice = message) }
                invalidRequest(message)
            }
            fileSystem.writeText(path, write.content).getOrThrow()
            invalidateCheckEvidence()
            fileReview.record(path, before, FileSnapshot(existed = true, content = write.content))
            if (correction != null) {
                recordCorrectedDraft(path, request.content, write.content)
            } else {
                correctedDrafts.remove(path)
                mutateAgentTurn { blocks ->
                    blocks.map { block ->
                        if (block is Block.Diff && block.absolutePath == path && block.newText == write.content) {
                            block.copy(writeConfirmed = true)
                        } else {
                            block
                        }
                    }
                }
            }
            publishReviewCounts()
            checkpoints.noteWrite(path, before, write.content)
            publishCheckpointFlags()
            scheduleRecoverySave()
            onWorkspaceFilesChanged(listOf(path))
        }
    }

    override suspend fun createTerminal(request: CreateTerminalRequest): CreateTerminalResponse {
        requireActiveTurn(request.sessionId)
        if (request.command.isBlank()) {
            invalidParams("Terminal command must not be blank")
        }
        val root = guardedPath(".")
        val cwd = request.cwd?.takeIf { it.isNotBlank() }?.let(::guardedPath) ?: root
        val commandLine = request.approvalText(cwd, root)
        val approved = request.env.isEmpty() && approvals.consume(ApprovedCommand(request.command, request.args, cwd))
        if (!approved && !approveDirectExecute(commandLine, request.env.isNotEmpty())) {
            invalidRequest("The user denied running $commandLine")
        }
        checkpoints.noteCommand()
        val terminalId =
            try {
                terminals.create(
                    sessionId = request.sessionId,
                    command = request.command,
                    args = request.args,
                    cwd = cwd,
                    env = request.env,
                    outputByteLimit = request.outputByteLimit,
                    onUpdate = ::onTerminalSnapshot,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw AcpRequestException(
                    code = AcpError.INTERNAL_ERROR,
                    message = e.message ?: "Could not start terminal command",
                )
            }
        return CreateTerminalResponse(terminalId)
    }

    override suspend fun terminalOutput(request: TerminalOutputRequest): TerminalOutputResponse {
        requireActiveSession(request.sessionId)
        val response =
            terminals.output(request.sessionId, request.terminalId)
                ?: throw AcpRequestException(
                    code = AcpError.INVALID_PARAMS,
                    message = "Unknown terminal: ${request.terminalId}",
                )
        terminals.snapshot(request.terminalId)?.let(::applyTerminalSnapshot)
        return response
    }

    override suspend fun waitForTerminalExit(request: WaitForTerminalExitRequest): WaitForTerminalExitResponse {
        requireActiveSession(request.sessionId)
        val response =
            terminals.waitForExit(request.sessionId, request.terminalId)
                ?: throw AcpRequestException(
                    code = AcpError.INVALID_PARAMS,
                    message = "Unknown terminal: ${request.terminalId}",
                )
        terminals.snapshot(request.terminalId)?.let(::applyTerminalSnapshot)
        return response
    }

    override suspend fun killTerminal(request: KillTerminalRequest) {
        requireActiveSession(request.sessionId)
        if (!terminals.kill(request.sessionId, request.terminalId)) {
            throw AcpRequestException(
                code = AcpError.INVALID_PARAMS,
                message = "Unknown terminal: ${request.terminalId}",
            )
        }
        terminals.snapshot(request.terminalId)?.let(::applyTerminalSnapshot)
    }

    override suspend fun releaseTerminal(request: ReleaseTerminalRequest) {
        requireActiveSession(request.sessionId)
        val finalSnapshot = terminals.snapshot(request.terminalId)
        if (!terminals.release(request.sessionId, request.terminalId)) {
            throw AcpRequestException(
                code = AcpError.INVALID_PARAMS,
                message = "Unknown terminal: ${request.terminalId}",
            )
        }
        finalSnapshot?.let { applyTerminalSnapshot(it.copy(running = false)) }
    }

    private fun requireActiveSession(requestSessionId: String) {
        if (requestSessionId != sessionId) {
            throw AcpRequestException(
                code = AcpError.INVALID_REQUEST,
                message = "The agent session is no longer active",
            )
        }
    }

    private fun requireActiveTurn(requestSessionId: String) {
        if (requestSessionId != sessionId || !_state.value.isStreaming ||
            _state.value.stopState == AgentStopState.STOPPING
        ) {
            throw AcpRequestException(
                code = AcpError.INVALID_REQUEST,
                message = "The agent session or turn is no longer active",
            )
        }
    }

    /**
     * Resolves an agent-supplied path inside the workspace, refusing anything outside it.
     */
    private fun guardedPath(path: String): String =
        try {
            pathGuard.resolve(path)
        } catch (exception: WorkspacePathException) {
            throw AcpRequestException(
                code = AcpError.INVALID_PARAMS,
                message = exception.message ?: "Path is outside the open project",
            )
        }

    /**
     * Saves the current contents of [path] before an agent write so a rejected
     * diff can restore the whole file rather than a single hunk.
     */
    private suspend fun captureSnapshot(path: String): FileSnapshot {
        val existed = fileSystem.exists(path)
        val content =
            if (existed) {
                fileSystem.readText(path).getOrElse { error ->
                    throw AcpRequestException(
                        code = AcpError.INTERNAL_ERROR,
                        message = "Cannot save ${File(path).name} before writing: ${error.message ?: "read failed"}",
                    )
                }
            } else {
                null
            }
        val snapshot = FileSnapshot(existed, content)
        return snapshot
    }

    /**
     * Applies the Edit permission policy to a direct `fs/write_text_file` call, prompting
     * the user when the policy is [PermissionPolicy.ASK].
     */
    private suspend fun approveDirectWrite(
        path: String,
        request: WriteTextFileRequest,
    ): ApprovedWrite? {
        val original = ApprovedWrite(request.content)
        val review = requiresFileReview(projectPath, path)
        if (!review && _state.value.effectiveFullAccess) return original
        val policy = _state.value.permissions[PermissionKind.EDIT] ?: PermissionPolicy.ASK
        return when (if (review && policy == PermissionPolicy.AUTO) PermissionPolicy.ASK else policy) {
            PermissionPolicy.AUTO -> {
                original
            }

            PermissionPolicy.NEVER -> {
                null
            }

            PermissionPolicy.ASK -> {
                val draft = javaApproval(path, request.content, direct = true)
                requireActiveTurn(request.sessionId)
                if (!approveDirectAccess(PermissionKind.EDIT, "Write ${File(path).name}", path, draft)) return null
                draft?.approved?.let { ApprovedWrite(it, draft) } ?: original
            }
        }
    }

    private suspend fun javaApproval(
        path: String,
        source: String,
        direct: Boolean,
    ): AgentJavaApproval? {
        if (!path.endsWith(".java", ignoreCase = true)) return null
        val level = awaitJavaBuildLevel(path) ?: return null
        val report = validateAgentJava(path, source, level)
        if (!report.incompatible) return null
        val before = if (direct && report.hasFixCandidates) captureSnapshot(path) else null
        return AgentJavaApproval(path, source, level, report, before)
    }

    /** Applies the Read permission policy to a direct `fs/read_text_file` call. */
    private suspend fun approveDirectRead(path: String): Boolean =
        approveDirectAccess(PermissionKind.READ, "Read ${File(path).name}", path)

    /** Applies the Execute permission policy to a direct `terminal/create` call. */
    private suspend fun approveDirectExecute(
        commandLine: String,
        hasEnvironment: Boolean,
    ): Boolean {
        if (_state.value.effectiveFullAccess) return true
        return when (_state.value.permissions[PermissionKind.RUN] ?: PermissionPolicy.ASK) {
            PermissionPolicy.AUTO -> {
                !hasEnvironment ||
                    approveDirectAccess(PermissionKind.RUN, "Run command", commandLine)
            }

            PermissionPolicy.NEVER -> {
                false
            }

            PermissionPolicy.ASK -> {
                approveDirectAccess(PermissionKind.RUN, "Run command", commandLine)
            }
        }
    }

    private fun killUserTerminal(terminalId: String) {
        val activeSession = sessionId ?: return
        if (terminals.kill(activeSession, terminalId)) {
            terminals.snapshot(terminalId)?.let { applyTerminalSnapshot(it.copy(running = false)) }
        }
    }

    private fun onTerminalSnapshot(snapshot: AgentTerminalSnapshot) {
        pendingTerminalSnapshots[snapshot.terminalId] = snapshot
        if (!snapshot.running) {
            scope.launch { flushTerminalSnapshots() }
        } else if (terminalFlushJob?.isActive != true) {
            terminalFlushJob =
                scope.launch {
                    delay(TERMINAL_SYNC_INTERVAL_MS)
                    flushTerminalSnapshots()
                }
        }
    }

    private fun flushTerminalSnapshots() {
        terminalFlushJob?.cancel()
        terminalFlushJob = null
        if (pendingTerminalSnapshots.isEmpty()) return
        val batch = pendingTerminalSnapshots.values.toList()
        batch.forEach { pendingTerminalSnapshots.remove(it.terminalId, it) }
        batch.forEach(::applyTerminalSnapshot)
    }

    private fun applyTerminalSnapshot(snapshot: AgentTerminalSnapshot) {
        val display = snapshot.output.takeIf { it.isNotEmpty() }?.let(::trimTerminalDisplay)
        _state.update { st ->
            var changed = false
            val turns =
                st.turns.map { turn ->
                    if (turn is Turn.Agent) {
                        var turnChanged = false
                        val blocks =
                            turn.blocks.map { block ->
                                if (block is Block.Tool && block.terminalId == snapshot.terminalId) {
                                    turnChanged = true
                                    changed = true
                                    block.copy(
                                        command = block.command ?: snapshot.commandLine,
                                        result = display ?: block.result,
                                        terminalRunning = snapshot.running,
                                        terminalOutputTruncated = snapshot.truncated,
                                        exitCode = snapshot.exitCode ?: block.exitCode,
                                    )
                                } else {
                                    block
                                }
                            }
                        if (turnChanged) turn.copy(blocks = blocks) else turn
                    } else {
                        turn
                    }
                }
            if (changed) st.copy(turns = turns) else st
        }
    }

    private fun releaseTerminals() {
        terminalFlushJob?.cancel()
        terminalFlushJob = null
        pendingTerminalSnapshots.clear()
        terminals.releaseAll()
    }

    private fun trimTerminalDisplay(output: String): String =
        if (output.length <= MAX_TERMINAL_DISPLAY_CHARS) {
            output
        } else {
            output.takeLast(MAX_TERMINAL_DISPLAY_CHARS)
        }

    /**
     * Raises an approval card for an IDE-initiated file access and waits for it.
     */
    private suspend fun approveDirectAccess(
        kind: PermissionKind,
        title: String,
        detail: String,
        draft: AgentJavaApproval? = null,
    ): Boolean {
        // Without an active turn there is no card to accept; deny instead of
        // suspending a request that the user can never answer.
        if (_state.value.turns.none { it is Turn.Agent } ||
            _state.value.stopState == AgentStopState.STOPPING
        ) {
            return false
        }
        textBatcher.flush()
        val deferred = CompletableDeferred<RequestPermissionResponse>()
        val callId = nextId("permission")
        val choices = directApprovalChoices(kind)
        pendingApprovals[callId] = PendingApproval(deferred, choices, draft)
        mutateAgentTurn { blocks ->
            blocks +
                Block.Approval(
                    id = callId,
                    title = title,
                    command = detail.takeIf { kind == PermissionKind.RUN },
                    filePath = detail.takeUnless { kind == PermissionKind.RUN },
                    javaWarning = draft?.report?.panelText,
                    javaFindings = draft?.report?.visibleFindings(),
                    javaFindingPage = draft?.report?.findingPage(),
                    javaFixLocations = draft?.report?.fixLocations.orEmpty(),
                    canWriteJavaFix = draft?.baseline != null,
                    kind = kind,
                    choices = choices,
                )
        }
        val outcome = deferred.await().outcome
        return outcome is PermissionOutcome.Selected && outcome.optionId == ALLOW_OPTION_ID
    }

    override suspend fun requestPermission(request: RequestPermissionRequest): RequestPermissionResponse {
        textBatcher.flush()
        if (request.sessionId == sessionId && _state.value.stopState == AgentStopState.STOPPING) {
            return RequestPermissionResponse(PermissionOutcome.Cancelled)
        }
        requireActiveTurn(request.sessionId)
        val kind = AgentPermissionPolicy.kindFor(request.toolCall)
        val allow =
            request.options.firstOrNull { it.kind == PermissionOptionKind.ALLOW_ONCE }?.optionId
                ?: request.options.firstOrNull { it.kind == PermissionOptionKind.ALLOW_ALWAYS }?.optionId
        approvals.remove(request.toolCall.toolCallId)
        val files =
            when (kind) {
                PermissionKind.EDIT, PermissionKind.READ -> {
                    request.toolCall.fileScope(
                        projectPath,
                        kind == PermissionKind.EDIT,
                    )
                }

                else -> {
                    null
                }
            }
        if (_state.value.effectiveFullAccess &&
            files?.automatic != false
        ) {
            return RequestPermissionResponse(outcomeFor(allow))
        }
        val command = if (kind == PermissionKind.RUN) request.toolCall.commandForApproval(::resolvedPath) else null
        // Unknown kinds are never auto-approved: fall back to asking the user.
        val configured = kind?.let { _state.value.permissions[it] } ?: PermissionPolicy.ASK
        val input = request.toolCall.rawInput as? JsonObject
        val simpleCommand = input?.keys == setOf("command") && stringField(input, "command") != null
        val needsReview = files?.automatic == false || (kind == PermissionKind.RUN && command == null && !simpleCommand)
        val policy = if (configured == PermissionPolicy.AUTO && needsReview) PermissionPolicy.ASK else configured
        val reject =
            request.options.firstOrNull { it.kind == PermissionOptionKind.REJECT_ONCE }?.optionId
                ?: request.options.firstOrNull { it.kind == PermissionOptionKind.REJECT_ALWAYS }?.optionId

        return when (policy) {
            PermissionPolicy.AUTO -> {
                RequestPermissionResponse(outcomeFor(allow))
            }

            PermissionPolicy.NEVER -> {
                RequestPermissionResponse(outcomeFor(reject))
            }

            PermissionPolicy.ASK -> {
                val deferred = CompletableDeferred<RequestPermissionResponse>()
                val callId = request.toolCall.toolCallId
                val filePath = AgentPermissionPolicy.pathOf(request.toolCall)
                val draft =
                    if (kind == PermissionKind.EDIT && filePath != null) {
                        val source = stringField(request.toolCall.rawInput, "content")
                        val path = resolvedPath(filePath)
                        if (path != null && source != null) javaApproval(path, source, direct = false) else null
                    } else {
                        null
                    }
                requireActiveTurn(request.sessionId)
                val choices = approvalChoices(request.options)
                pendingApprovals.remove(callId)?.let { earlier ->
                    earlier.java?.clearPreview()
                    earlier.deferred.complete(RequestPermissionResponse(PermissionOutcome.Cancelled))
                    mutateBlock(callId) { if (it is Block.Approval && !it.resolved) it.resolvedAs("Cancelled") else it }
                }
                pendingApprovals[callId] = PendingApproval(deferred, choices, draft)
                mutateAgentTurn { blocks ->
                    blocks +
                        Block.Approval(
                            id = callId,
                            title = request.toolCall.title ?: "Tool call",
                            command =
                                command?.display(guardedPath("."))
                                    ?: stringField(request.toolCall.rawInput, "command", "cmd"),
                            filePath = files?.display ?: filePath,
                            javaWarning = draft?.report?.panelText,
                            javaFindings = draft?.report?.visibleFindings(),
                            javaFindingPage = draft?.report?.findingPage(),
                            javaFixLocations = draft?.report?.fixLocations.orEmpty(),
                            kind = kind,
                            choices = choices,
                        )
                }
                val response = deferred.await()
                val selected = (response.outcome as? PermissionOutcome.Selected)?.optionId
                if (optionAllowsEdit(request.options, selected)) {
                    if (command != null) approvals.record(callId, command)
                    if (kind == PermissionKind.EDIT && filePath != null) {
                        val path = resolvedPath(filePath)
                        val content = stringField(request.toolCall.rawInput, "content")
                        if (path != null && content != null) approvals.record(callId, path, content)
                    }
                }
                response
            }
        }
    }

    /**
     * Captures an interrupted in-flight conversation and awaits its final history write.
     * Stops session writers before saving so an older queued snapshot cannot replace it.
     * Project close must use this suspending path; [dispose] is emergency cleanup only.
     */
    public suspend fun shutdown() {
        navigationLoaded.await()
        rememberDraft()
        val navigation = _state.value.taskNavigation
        val record = conversationRecord()
        val openClient = client
        client = null
        dispose()
        withContext(NonCancellable) {
            try {
                if (record != null) historyMutex.withLock { historyStore.save(record) }
                navigationMutex.withLock { navigationStore.save(navigation) }
            } finally {
                runCatching { openClient?.close() }.onFailure { /* Best effort cleanup. */ }
            }
        }
    }

    override fun dispose() {
        // The agent is a child process: close it off the caller's thread so the UI
        // does not block on process teardown during a project switch.
        val openClient = client
        client = null
        sessionId = null
        invalidateTurn()
        clearFileMemory()
        if (openClient != null) {
            shutdownScope.launch { runCatching { openClient.close() }.onFailure { /* Best effort cleanup. */ } }
        }
        scope.cancel()
    }

    // ------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------

    private suspend fun persist() {
        // Never overwrite the stored model with null before the initial load
        // has populated the preference.
        prefsLoaded.await()
        val st = _state.value
        prefsStore.save(
            AgentPrefs(
                permissions = st.permissions,
                modelId = modelIds[chosenAgentId ?: CLAUDE_AGENT_ID] ?: legacyModelId,
                docked = st.docked,
                agentId = chosenAgentId,
                modelIds = modelIds.toMap(),
                configModelIds = configModelIds.toMap(),
                taskPanelVisible = st.taskPanelVisible,
                desktopAlerts = st.desktopAlerts,
            ),
        )
    }

    private fun applySessionConfig(options: List<SessionConfigOption>?) {
        if (options == null) return
        configRevision++
        val controls = options.mapNotNull { it.toAgentConfigOption() }
        val mode = controls.firstOrNull { it.category == "mode" && it.booleanValue == null }
        val currentMode =
            mode?.let { config ->
                ModeOption(
                    config.currentValue,
                    config.values.firstOrNull { it.value == config.currentValue }?.name ?: config.currentValue,
                )
            }
        _state.update {
            it.copy(
                configOptions = controls,
                configError = null,
                availableModels = emptyList(),
                model = null,
                availableModes = mode?.values?.map { value -> ModeOption(value.value, value.name) } ?: emptyList(),
                mode = currentMode,
            )
        }
        if (isPlanMode(currentMode) && _state.value.goal?.status == AgentGoalStatus.ACTIVE) {
            freezeGoalPaused(notice = GOAL_PLAN_NOTICE, keepNotice = false)
        }
    }

    private suspend fun setConfigOption(
        configId: String,
        value: String,
    ) {
        setSessionConfig(configId, JsonPrimitive(value))
    }

    private suspend fun setSessionConfig(
        configId: String,
        value: JsonPrimitive,
    ) {
        val requestMutex = configMutex
        if (!requestMutex.tryLock()) return
        val generation = surfaceGeneration
        try {
            val option = _state.value.configOptions?.firstOrNull { it.id == configId } ?: return
            val isModel = option.category == "model" && value.isString
            if (_state.value.isStreaming && (isModel || option.category == "thought_level")) return
            if (value.isString) {
                if (option.booleanValue != null || option.values.none { it.value == value.content }) return
                if (option.currentValue == value.content) {
                    if (isModel) rememberConfigModel(value.content)
                    return
                }
            } else {
                val desired = value.booleanOrNull ?: return
                if (option.booleanValue == null || option.booleanValue == desired) return
            }
            val acpClient = client ?: return
            val activeSession = sessionId ?: return
            if (!acpClient.isOpen) return
            val revision = configRevision
            _state.update { it.copy(changingConfigId = configId, configError = null) }
            try {
                val response =
                    withTimeoutOrNull(
                        MODE_SELECT_TIMEOUT_MS,
                    ) {
                        if (value.isString) {
                            acpClient.setConfigOption(activeSession, configId, value.content)
                        } else {
                            acpClient.setConfigOption(activeSession, configId, requireNotNull(value.booleanOrNull))
                        }
                    }
                if (surfaceGeneration != generation || client !== acpClient || sessionId != activeSession) return
                if (response == null) {
                    _state.update {
                        it.copy(
                            configError = "The agent did not confirm the change. Select the value again to retry.",
                        )
                    }
                } else if (revision == configRevision) {
                    applySessionConfig(response.configOptions)
                }
                if (isModel && response != null &&
                    _state.value.configOptions?.any {
                        it.id == configId && it.category == "model" && it.currentValue == value.content
                    } == true
                ) {
                    rememberConfigModel(value.content)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (surfaceGeneration == generation) {
                    _state.update {
                        it.copy(
                            configError = "Could not change ${option.name}. Try selecting the value again.",
                        )
                    }
                }
            }
        } finally {
            if (surfaceGeneration == generation) _state.update { it.copy(changingConfigId = null) }
            requestMutex.unlock()
        }
    }

    /**
     * Selects [modelId] for the active session and remembers it for this agent.
     * The ACP call is authoritative; state changes only after the agent accepts it.
     * An id the agent did not advertise is ignored.
     */
    private suspend fun setModel(modelId: String) {
        if (_state.value.isStreaming) return
        if (_state.value.configOptions != null) {
            _state.value.configOptions
                ?.firstOrNull { it.category == "model" && it.booleanValue == null }
                ?.let { setConfigOption(it.id, modelId) }
            return
        }
        val option = _state.value.availableModels.firstOrNull { it.id == modelId } ?: return
        val acpClient = client
        val activeSession = sessionId
        if (acpClient == null || activeSession == null || !acpClient.isOpen) {
            modelIds[activeLaunch.id] = modelId
            _state.update { it.copy(model = option, error = null, errorFromHistory = false) }
            persist()
            return
        }

        val applied =
            try {
                withTimeoutOrNull(MODEL_SELECT_TIMEOUT_MS) {
                    acpClient.setModel(activeSession, modelId)
                    true
                } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.withLiveError(e.message ?: "Could not select ${option.displayName}") }
                return
            }
        if (!applied) {
            _state.update { it.withLiveError("The agent did not confirm the model change") }
            return
        }
        modelIds[activeLaunch.id] = modelId
        _state.update { it.copy(model = option, error = null, errorFromHistory = false) }
        persist()
    }

    /**
     * Toggles session-only Full Access mode and bridges to the connected agent's native
     * full-access mode when advertised.
     */
    private suspend fun setFullAccess(enabled: Boolean) {
        if (enabled) {
            _state.update { it.copy(fullAccess = true) }
            if (_state.value.effectiveFullAccess) {
                bridgeFullAccessToAgent()
            }
            return
        }
        _state.update { state ->
            state.copy(
                fullAccess = false,
                agentNotice = state.agentNotice.takeUnless { it == FULL_ACCESS_IDE_ONLY_NOTICE },
            )
        }
        restoreModeAfterFullAccess()
    }

    /**
     * Best-effort bridge switching the connected agent into its advertised native full-access
     * mode or boolean config option. Emits an informational notice when the agent advertises none.
     */
    private suspend fun bridgeFullAccessToAgent() {
        val acpClient = client ?: return
        if (sessionId == null || !acpClient.isOpen) return
        val targetModeId = findFullAccessModeId(activeLaunch.id, _state.value.availableModes)
        if (targetModeId != null) {
            clearFullAccessNotice()
            val currentModeId = _state.value.mode?.id
            if (currentModeId != targetModeId) {
                if (currentModeId != null && !isFullAccessModeId(currentModeId)) {
                    modeBeforeFullAccess = currentModeId
                }
                setMode(targetModeId, userInitiated = false)
            }
            return
        }
        val booleanConfigId = findFullAccessBooleanConfigId(_state.value.configOptions)
        if (booleanConfigId != null) {
            clearFullAccessNotice()
            val current = _state.value.configOptions?.firstOrNull { it.id == booleanConfigId }
            if (current?.booleanValue == false) {
                bridgedBooleanConfigId = booleanConfigId
                setSessionConfig(booleanConfigId, JsonPrimitive(true))
            }
            return
        }
        _state.update { it.copy(agentNotice = FULL_ACCESS_IDE_ONLY_NOTICE) }
    }

    private suspend fun restoreModeAfterFullAccess() {
        val previousMode = modeBeforeFullAccess
        modeBeforeFullAccess = null
        if (previousMode != null && isFullAccessModeId(_state.value.mode?.id)) {
            setMode(previousMode, userInitiated = false)
        }
        val booleanConfigId = bridgedBooleanConfigId
        bridgedBooleanConfigId = null
        val currentBool =
            booleanConfigId?.let { id ->
                _state.value.configOptions
                    ?.firstOrNull { it.id == id }
                    ?.booleanValue
            }
        if (booleanConfigId != null && currentBool == true) {
            setSessionConfig(booleanConfigId, JsonPrimitive(false))
        }
    }

    private fun clearFullAccessNotice() {
        _state.update { state ->
            if (state.agentNotice == FULL_ACCESS_IDE_ONLY_NOTICE) {
                state.copy(agentNotice = null)
            } else {
                state
            }
        }
    }

    /**
     * Selects [modeId] for the active session.
     *
     * The ACP call is authoritative and the conversation is left in place.
     * State changes only after the agent accepts the mode.
     */
    private suspend fun setMode(
        modeId: String,
        userInitiated: Boolean = false,
    ) {
        if (userInitiated && !isFullAccessModeId(modeId)) {
            val targetOption = _state.value.availableModes.firstOrNull { it.id == modeId }
            if (!isPlanMode(targetOption)) {
                modeBeforeFullAccess = null
            }
        }
        if (_state.value.configOptions != null) {
            _state.value.configOptions
                ?.firstOrNull { it.category == "mode" && it.booleanValue == null }
                ?.let { setConfigOption(it.id, modeId) }
            return
        }
        val option = _state.value.availableModes.firstOrNull { it.id == modeId } ?: return
        if (_state.value.mode?.id == modeId) return
        val acpClient = client
        val activeSession = sessionId
        if (acpClient == null || activeSession == null || !acpClient.isOpen) return
        val applied =
            try {
                withTimeoutOrNull(MODE_SELECT_TIMEOUT_MS) {
                    acpClient.setMode(activeSession, modeId)
                    true
                } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.withLiveError(e.message ?: "Could not switch to ${option.name}") }
                return
            }
        if (!applied) {
            _state.update { it.withLiveError("The agent did not confirm the mode change") }
            return
        }
        _state.update { it.copy(mode = option, error = null, errorFromHistory = false) }
        if (isPlanMode(option) && _state.value.goal?.status == AgentGoalStatus.ACTIVE) {
            freezeGoalPaused(notice = GOAL_PLAN_NOTICE, keepNotice = false)
        }
    }

    /** Applies the mode state reported by the agent's session response. A null report leaves the current mode. */
    private fun applySessionModes(sessionModes: SessionModeState?) {
        if (sessionModes == null) return
        val options = sessionModes.availableModes.map { it.toModeOption() }
        val current =
            options.firstOrNull { it.id == sessionModes.currentModeId }
                ?: ModeOption(id = sessionModes.currentModeId, name = sessionModes.currentModeId)
        _state.update {
            it.copy(availableModes = options.ifEmpty { listOf(current) }, mode = current)
        }
    }

    /** Points the mode chip at [modeId] without changing the selectable list. */
    private fun applyCurrentMode(modeId: String) {
        if (_state.value.configOptions != null) return
        val options = _state.value.availableModes
        val current = options.firstOrNull { it.id == modeId } ?: ModeOption(id = modeId, name = modeId)
        _state.update {
            it.copy(
                availableModes = if (options.isEmpty()) listOf(current) else options,
                mode = current,
            )
        }
    }

    /** Applies the model state reported by the agent's session response. */
    private fun applySessionModels(sessionModels: SessionModelState?) {
        if (sessionModels == null) {
            clearSessionModels()
            return
        }
        val options = sessionModels.availableModels.map { it.toModelOption() }
        val current =
            options.firstOrNull { it.id == sessionModels.currentModelId }
                ?: ModelOption(
                    id = sessionModels.currentModelId,
                    displayName = sessionModels.currentModelId,
                    shortName = sessionModels.currentModelId,
                )
        _state.update { it.copy(availableModels = options, model = current) }
    }

    private suspend fun rememberConfigModel(value: String) {
        if (value.isBlank() || configModelIds[activeLaunch.id] == value) return
        configModelIds[activeLaunch.id] = value
        persist()
    }

    /** Only new sessions use a preference. A resumed conversation owns its model. */
    private suspend fun applyPreferredModel(
        acpClient: AcpClient,
        activeSession: String,
    ) {
        _state.value.configOptions?.let { options ->
            val model = options.firstOrNull { it.category == "model" && it.booleanValue == null } ?: return
            val preferred = configModelIds[activeLaunch.id] ?: return
            if (model.currentValue.isNotBlank() && model.currentValue != preferred) {
                setConfigOption(model.id, preferred)
            }
            return
        }
        val preferred = modelIds[activeLaunch.id] ?: return
        val option = _state.value.availableModels.firstOrNull { it.id == preferred } ?: return
        if (_state.value.model?.id == preferred) return
        val applied =
            try {
                withTimeoutOrNull(MODEL_SELECT_TIMEOUT_MS) {
                    acpClient.setModel(activeSession, preferred)
                    true
                } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        if (applied) {
            _state.update { it.copy(model = option) }
        }
        // Otherwise keep the agent's current model when it rejects the preference.
    }

    /** Clears the session-scoped model list, keeping the user's preference. */
    private fun clearSessionModels() {
        _state.update { it.copy(availableModels = emptyList(), model = null) }
    }

    /** Clears the session-scoped model, mode, plan, and commands, keeping the user's model preference. */
    private fun clearSessionSurface() {
        surfaceGeneration++
        configRevision++
        configMutex = Mutex()
        pendingSurface = null
        modeBeforeFullAccess = null
        bridgedBooleanConfigId = null
        _state.update {
            it.copy(
                imageAttachmentsSupported =
                    client
                        ?.initializeResponse
                        ?.agentCapabilities
                        ?.promptCapabilities
                        ?.image == true,
                configOptions = null,
                sessionReady = false,
                telemetry = AgentSessionTelemetry(),
                changingConfigId = null,
                configError = null,
                availableModels = emptyList(),
                model = null,
                availableModes = emptyList(),
                mode = null,
                plan = emptyList(),
                commands = emptyList(),
            )
        }
    }

    private fun notePendingSurface(
        session: String,
        update: SessionUpdate,
    ) {
        val base = pendingSurface?.takeIf { it.sessionId == session } ?: PendingSurface(session)
        pendingSurface =
            when (update) {
                is SessionUpdate.Plan -> {
                    base.copy(plan = update.entries.map(::toPlanStep))
                }

                is SessionUpdate.AvailableCommandsUpdate -> {
                    base.copy(commands = update.availableCommands.mapNotNull(::toAgentCommand))
                }

                is SessionUpdate.CurrentModeUpdate -> {
                    base.copy(modeId = update.currentModeId)
                }

                is SessionUpdate.ConfigOptionUpdate -> {
                    base.copy(configOptions = update.configOptions)
                }

                else -> {
                    base.copy(telemetry = base.telemetry.applyTelemetry(update))
                }
            }
    }

    /** Drops a stashed field once the same update has been applied to the live session. */
    private fun forgetPendingField(
        session: String,
        update: SessionUpdate,
    ) {
        val pending = pendingSurface?.takeIf { it.sessionId == session } ?: return
        val remaining =
            when (update) {
                is SessionUpdate.Plan -> pending.copy(plan = null)
                is SessionUpdate.AvailableCommandsUpdate -> pending.copy(commands = null)
                is SessionUpdate.CurrentModeUpdate -> pending.copy(modeId = null)
                is SessionUpdate.ConfigOptionUpdate -> pending.copy(configOptions = null)
                else -> pending.copy(telemetry = pending.telemetry.applyTelemetry(update))
            }
        pendingSurface = remaining.takeUnless { it.isEmpty() }
    }

    /**
     * Applies surface updates that arrived before this session id was assigned.
     *
     * @param applyMode Whether a stashed mode id should win. The session response's
     * mode list is authoritative when the agent sent one.
     */
    private fun flushPendingSurface(
        session: String,
        applyMode: Boolean,
        applyConfig: Boolean,
    ) {
        val pending = pendingSurface
        pendingSurface = null
        if (pending == null || pending.sessionId != session) return
        _state.update { state ->
            state.copy(
                plan = pending.plan ?: state.plan,
                commands = pending.commands ?: state.commands,
                telemetry = pending.telemetry,
            )
        }
        if (applyConfig) applySessionConfig(pending.configOptions)
        if (applyMode) pending.modeId?.let(::applyCurrentMode)
        if (pending.telemetry.contextUsed != null) _state.update { it.recordUsage(now()) }
    }

    private fun mutateAgentTurn(transform: (List<Block>) -> List<Block>) {
        _state.update { st ->
            val index = st.turns.indexOfLast { it is Turn.Agent }
            if (index < 0) {
                st
            } else {
                val turn = st.turns[index] as Turn.Agent
                st.copy(
                    turns = st.turns.toMutableList().also { it[index] = turn.copy(blocks = transform(turn.blocks)) },
                )
            }
        }
    }

    /** Updates a block by id across every turn, so older cards stay actionable. */
    private fun mutateBlock(
        blockId: String,
        transform: (Block) -> Block,
    ) {
        mutateBlocks { block -> if (block.id == blockId) transform(block) else block }
    }

    /** Updates every block in every agent turn. */
    private fun mutateBlocks(transform: (Block) -> Block) {
        _state.update { st ->
            st.copy(
                turns =
                    st.turns.map { turn ->
                        if (turn is Turn.Agent) turn.copy(blocks = turn.blocks.map(transform)) else turn
                    },
            )
        }
    }

    private fun nextId(prefix: String): String = "$prefix-${UUID.randomUUID()}"

    private fun now(): Long = System.currentTimeMillis()

    private companion object {
        private const val RECOVERY_SAVE_DELAY_MS = 1_000L
        private const val TERMINAL_SYNC_INTERVAL_MS = 40L
        private const val MAX_RESULT_CHARS = 4000
        private const val MAX_TERMINAL_DISPLAY_CHARS = 16_000
        private const val MAX_DIFF_BODY_LINES = 10
        private const val CONTEXT_LINES = 2

        /** How long the agent has to complete initialize and session creation. */
        private const val CONNECT_TIMEOUT_MS = 120_000L

        /** How long a stopped turn waits for the agent before it is abandoned. */
        private const val STOP_GRACE_PERIOD_MS = 5_000L

        /** How long a `session/set_model` request may take. */
        private const val MODEL_SELECT_TIMEOUT_MS = 15_000L

        /** How long a `session/set_mode` request may take. */
        private const val MODE_SELECT_TIMEOUT_MS = 15_000L

        /** How many `@` file matches the composer menu keeps. */
        private const val MENTION_RESULT_LIMIT = 8

        /** Name the agent sees for the IDE's embedded MCP server. */
        private const val IDE_MCP_SERVER_NAME = "jetaprog"

        /** Option ids used for approvals the IDE raises itself (direct file access). */
        private const val ALLOW_OPTION_ID = "allow"

        /** Max characters of a persisted session title. */
        const val TITLE_MAX_CHARS = 40
        private const val REJECT_OPTION_ID = "reject"

        fun textOf(content: ContentBlock): String = (content as? ContentBlock.Text)?.text.orEmpty()

        fun isSessionSurface(update: SessionUpdate): Boolean =
            update is SessionUpdate.Plan ||
                update is SessionUpdate.AvailableCommandsUpdate ||
                update is SessionUpdate.CurrentModeUpdate ||
                update is SessionUpdate.ConfigOptionUpdate || isTelemetryUpdate(update)

        fun toPlanStep(entry: PlanEntry): PlanStep =
            PlanStep(
                content = entry.content,
                status =
                    when (entry.status) {
                        "pending" -> PlanStepStatus.PENDING
                        "in_progress" -> PlanStepStatus.IN_PROGRESS
                        "completed" -> PlanStepStatus.COMPLETED
                        else -> PlanStepStatus.UNKNOWN
                    },
                priority = entry.priority,
            )

        fun toAgentCommand(command: AvailableCommand): AgentCommand? {
            val name = command.name.trim()
            if (name.isEmpty()) return null
            return AgentCommand(name = name, description = command.description?.takeIf { it.isNotBlank() })
        }

        fun stopStreaming(blocks: List<Block>): List<Block> =
            blocks.map { if (it is Block.Text && it.streaming) it.copy(streaming = false) else it }

        fun mergeResult(
            existing: String?,
            delta: String,
        ): String? {
            if (delta.isBlank()) return existing
            val combined = if (existing.isNullOrBlank()) delta else "$existing\n$delta"
            return combined.take(MAX_RESULT_CHARS)
        }

        fun toolStatusOf(status: ToolCallStatus?): ToolStatus =
            when (status) {
                ToolCallStatus.COMPLETED -> ToolStatus.OK
                ToolCallStatus.FAILED -> ToolStatus.FAILED
                else -> ToolStatus.RUNNING
            }

        fun presenceAction(kind: ToolKind?): String =
            when (kind) {
                ToolKind.READ, ToolKind.SEARCH -> "Reading"
                ToolKind.EDIT, ToolKind.DELETE, ToolKind.MOVE -> "Editing"
                ToolKind.EXECUTE -> "Running"
                ToolKind.FETCH -> "Fetching"
                else -> "Working"
            }

        fun outcomeFor(optionId: String?): PermissionOutcome =
            if (optionId != null) PermissionOutcome.Selected(optionId) else PermissionOutcome.Cancelled

        /** Direct requests use IDE-owned labels. ACP requests keep the provider's options. */
        fun directApprovalChoices(kind: PermissionKind): List<ApprovalChoice> =
            listOf(
                ApprovalChoice(
                    ALLOW_OPTION_ID,
                    if (kind == PermissionKind.RUN) "Approve & run" else "Allow once",
                    ApprovalChoiceRole.ALLOW_ONCE,
                ),
                ApprovalChoice(REJECT_OPTION_ID, "Deny", ApprovalChoiceRole.REJECT),
            )

        /**
         * Preserve the agent's option labels and scope rather than inventing a permission lifetime.
         */
        fun approvalChoices(options: List<PermissionOption>): List<ApprovalChoice> =
            options.distinctBy { it.optionId }.mapNotNull { option ->
                val role =
                    when (option.kind) {
                        PermissionOptionKind.ALLOW_ONCE -> {
                            ApprovalChoiceRole.ALLOW_ONCE
                        }

                        PermissionOptionKind.ALLOW_ALWAYS -> {
                            ApprovalChoiceRole.ALLOW_ALWAYS
                        }

                        PermissionOptionKind.REJECT_ONCE -> {
                            ApprovalChoiceRole.REJECT
                        }

                        PermissionOptionKind.REJECT_ALWAYS -> {
                            ApprovalChoiceRole.REJECT_ALWAYS
                        }

                        else -> {
                            return@mapNotNull null
                        }
                    }
                ApprovalChoice(option.optionId, option.name, role)
            }

        /** True when [optionId] is an allow-once or allow-always option on this request. */
        fun optionAllowsEdit(
            options: List<PermissionOption>,
            optionId: String?,
        ): Boolean {
            val kind = options.firstOrNull { it.optionId == optionId }?.kind
            return kind == PermissionOptionKind.ALLOW_ONCE || kind == PermissionOptionKind.ALLOW_ALWAYS
        }

        fun summarizeArgs(raw: JsonElement?): String {
            val obj = raw as? JsonObject ?: return ""
            for (key in listOf("path", "file_path", "filePath", "abs_path")) {
                stringValue(obj[key])?.let { return it.substringAfterLast('/') }
            }
            for (key in listOf("command", "cmd", "pattern", "query", "url")) {
                stringValue(obj[key])?.let { return it }
            }
            return ""
        }

        fun stringField(
            raw: JsonElement?,
            vararg keys: String,
        ): String? {
            val obj = raw as? JsonObject ?: return null
            for (key in keys) stringValue(obj[key])?.let { return it }
            return null
        }

        fun stringValue(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull

        fun computeDiff(
            oldText: String?,
            newText: String,
        ): Triple<List<DiffLine>, Int, Int> {
            val oldLines = oldText?.takeIf { it.isNotEmpty() }?.split("\n").orEmpty()
            val newLines = newText.takeIf { it.isNotEmpty() }?.split("\n").orEmpty()
            var prefix = 0
            while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) prefix++
            var suffix = 0
            while (
                suffix < oldLines.size - prefix &&
                suffix < newLines.size - prefix &&
                oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
            ) {
                suffix++
            }
            val removed = oldLines.subList(prefix, oldLines.size - suffix)
            val added = newLines.subList(prefix, newLines.size - suffix)
            val before = oldLines.subList(maxOf(0, prefix - CONTEXT_LINES), prefix)

            val lines = mutableListOf<DiffLine>()
            var oldNo = prefix - before.size + 1
            var newNo = prefix - before.size + 1
            before.forEach {
                lines += DiffLine(newNo, ' ', it, DiffLineKind.CONTEXT)
                oldNo++
                newNo++
            }
            removed.take(MAX_DIFF_BODY_LINES).forEach { lines += DiffLine(oldNo++, '-', it, DiffLineKind.REMOVED) }
            added.take(MAX_DIFF_BODY_LINES).forEach { lines += DiffLine(newNo++, '+', it, DiffLineKind.ADDED) }
            return Triple(lines, added.size, removed.size)
        }
    }

    private data class PendingApproval(
        val deferred: CompletableDeferred<RequestPermissionResponse>,
        val choices: List<ApprovalChoice>,
        val java: AgentJavaApproval?,
    )

    private data class CorrectedDraft(
        val proposed: String,
        val saved: String,
    )

    private data class ApprovedWrite(
        val content: String,
        val correction: AgentJavaApproval? = null,
    )

    private data class TurnClaim(
        val client: AcpClient,
        val sessionId: String,
        val generation: Int,
        val transcript: String,
        val userId: String,
    )

    /**
     * The IDE's embedded MCP server, described for the agent's own MCP client.
     *
     * Approved external servers remain independent of the embedded HTTP endpoint.
     */
    private fun ideMcpServers(supportsHttp: Boolean): List<McpServer> {
        val external = mcpConnections?.resolve(supportsHttp).orEmpty()
        if (!supportsHttp) return external
        val endpoint = ideMcpEndpoint() ?: return external
        return listOf(
            McpServer.Http(
                name = IDE_MCP_SERVER_NAME,
                url = endpoint.url,
                headers =
                    endpoint.authToken
                        ?.let { listOf(HttpHeader(name = "Authorization", value = "Bearer $it")) }
                        .orEmpty(),
            ),
        ) + external
    }
}

/** Plan, commands, or mode id observed before the matching session id is assigned. */
private data class PendingSurface(
    val sessionId: String,
    val plan: List<PlanStep>? = null,
    val commands: List<AgentCommand>? = null,
    val modeId: String? = null,
    val configOptions: List<SessionConfigOption>? = null,
    val telemetry: AgentSessionTelemetry = AgentSessionTelemetry(),
) {
    /** Whether every stashed field has already been applied or was never set. */
    fun isEmpty(): Boolean =
        plan == null && commands == null && modeId == null && configOptions == null &&
            telemetry == AgentSessionTelemetry()
}

private fun SessionMode.toModeOption(): ModeOption = ModeOption(id = id, name = name.ifBlank { id })

/**
 * Classifies an ACP tool call into the IDE's permission buckets.
 *
 * Agents are not required to send [PermissionToolCall.kind] (the Claude Code
 * adapter omits it), so the raw input is inspected first. Anything that cannot
 * be classified is left unknown and must be confirmed by the user.
 */
internal object AgentPermissionPolicy {
    /**
     * Returns the policy bucket for [toolCall], or null when it cannot be
     * classified and the user must be asked.
     */
    fun kindFor(toolCall: PermissionToolCall): PermissionKind? {
        val input = toolCall.rawInput as? JsonObject
        if (input != null) {
            if (stringField(input, "command", "cmd") != null) return PermissionKind.RUN
            if (stringField(input, "new_string", "old_string", "content") != null) return PermissionKind.EDIT
        }
        when (toolCall.kind) {
            ToolKind.READ, ToolKind.SEARCH, ToolKind.THINK -> return PermissionKind.READ
            ToolKind.EDIT, ToolKind.DELETE, ToolKind.MOVE -> return PermissionKind.EDIT
            ToolKind.EXECUTE -> return PermissionKind.RUN
            ToolKind.FETCH, ToolKind.OTHER -> return null
            null -> Unit
        }
        if (input != null && stringField(input, "file_path", "filePath", "path", "abs_path") != null) {
            return PermissionKind.READ
        }
        return null
    }

    /** Returns the file path carried by [toolCall]'s raw input, if any. */
    fun pathOf(toolCall: PermissionToolCall): String? {
        val input = toolCall.rawInput as? JsonObject ?: return null
        return stringField(input, "file_path", "filePath", "path", "abs_path")
    }

    private fun stringField(
        input: JsonObject,
        vararg keys: String,
    ): String? = keys.firstNotNullOfOrNull { key -> (input[key] as? JsonPrimitive)?.contentOrNull }
}

/**
 * Connection details for the IDE's embedded MCP server.
 */
public data class IdeMcpEndpoint(
    /** Full endpoint URL, e.g. `http://127.0.0.1:3000/mcp`. */
    val url: String,
    /** Bearer token required by the server, when authentication is enabled. */
    val authToken: String?,
)
