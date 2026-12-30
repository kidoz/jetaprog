package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.AgentConversationView
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.clipboardHasImage
import su.kidoz.jetaprog.app.agent.formatImageByteSize
import su.kidoz.jetaprog.app.agent.pickImageAttachmentFile
import su.kidoz.jetaprog.app.agent.readClipboardImageAttachment
import su.kidoz.jetaprog.app.agent.readImageAttachmentFile
import su.kidoz.jetaprog.app.ui.ProjectUriHandler
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.dialogs.LocalModalFocus
import su.kidoz.jetaprog.app.ui.panels.FileBadge
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentSessionViewModel

private const val CONVERSATION_MAX_WIDTH = 760
private const val COMPOSER_MAX_LINES = 8
private const val HEADER_COMPACT_BREAKPOINT = 340
private const val MODEL_CHIP_MAX_WIDTH = 148
private const val CONFIRM_DIALOG_WIDTH = 420
private const val FULL_ACCESS_CHIP_BG_ALPHA = 0.14f
private val EXAMPLE_PROMPTS =
    listOf(
        "Explain how this project is structured",
        "Add a feature and wire it into the UI",
        "Find and fix a bug",
        FILE_TEST_PROMPT,
    )

/** Holds agent input until the saved checkout pair has been validated. */
@Composable
internal fun AgentCheckoutLoading(modifier: Modifier = Modifier) {
    Box(modifier.padding(Spacing.lg.dp)) {
        Text("Restoring checkout tabs…", color = LocalIntelliJColors.current.textSecondary, fontSize = 13.sp)
    }
}

/**
 * The full-window agent perspective: conversation flanked by a session/permissions rail.
 *
 * @param viewModel the agent session view model.
 * @param modifier the layout modifier.
 * @param checkoutLabel Label of the other checkout, such as Worktree or Main. Null hides the switch.
 * @param onSwitchCheckout Shows the other checkout without stopping this one.
 * @param layoutDocked The docked flag that controls the window, when it lives on another session.
 * @param mirrorLayout Receives dock and expand so the window follows the main session.
 * @param workspaceSwitcher Combined main/worktree status for the workspace switcher pill and rail.
 * @param workspaceSwitcherActions Callbacks for switching checkouts, creating a worktree, and bringing changes.
 * @param taskSidebar Project-scoped task navigation shared across checkout switches.
 */
@Composable
public fun AgentPerspective(
    viewModel: AgentSessionViewModel,
    modifier: Modifier = Modifier,
    checkoutLabel: String? = null,
    onSwitchCheckout: (() -> Unit)? = null,
    layoutDocked: Boolean? = null,
    mirrorLayout: ((AgentIntent) -> Unit)? = null,
    workspaceSwitcher: AgentWorkspaceSwitcherState? = null,
    workspaceSwitcherActions: AgentWorkspaceSwitcherActions? = null,
    taskSidebar: AgentTaskSidebarState? = null,
) {
    LaunchedEffect(viewModel) { viewModel.loadAgents() }
    val state by viewModel.state.collectAsState()
    AgentSurfaceContent(
        state = state,
        dispatch = viewModel::dispatch,
        fileSearch = viewModel::paletteFiles,
        showRail = true,
        modifier = modifier,
        checkoutLabel = checkoutLabel,
        onSwitchCheckout = onSwitchCheckout,
        layoutDocked = layoutDocked,
        mirrorLayout = mirrorLayout,
        workspaceSwitcher = workspaceSwitcher,
        workspaceSwitcherActions = workspaceSwitcherActions,
        taskSidebar = taskSidebar,
    )
}

/**
 * The docked agent tool window: the same conversation without the right rail.
 *
 * @param viewModel the agent session view model.
 * @param modifier the layout modifier.
 * @param checkoutLabel Label of the other checkout, such as Worktree or Main. Null hides the switch.
 * @param onSwitchCheckout Shows the other checkout without stopping this one.
 * @param layoutDocked The docked flag that controls the window, when it lives on another session.
 * @param mirrorLayout Receives dock and expand so the window follows the main session.
 * @param workspaceSwitcher Combined main/worktree status for the workspace switcher pill and popover.
 * @param workspaceSwitcherActions Callbacks for switching checkouts, creating a worktree, and bringing changes.
 * @param taskSidebar Project-scoped task navigation shared across checkout switches.
 */
@Composable
public fun AgentToolWindow(
    viewModel: AgentSessionViewModel,
    modifier: Modifier = Modifier,
    checkoutLabel: String? = null,
    onSwitchCheckout: (() -> Unit)? = null,
    layoutDocked: Boolean? = null,
    mirrorLayout: ((AgentIntent) -> Unit)? = null,
    workspaceSwitcher: AgentWorkspaceSwitcherState? = null,
    workspaceSwitcherActions: AgentWorkspaceSwitcherActions? = null,
    taskSidebar: AgentTaskSidebarState? = null,
) {
    LaunchedEffect(viewModel) { viewModel.loadAgents() }
    val state by viewModel.state.collectAsState()
    AgentSurfaceContent(
        state = state,
        dispatch = viewModel::dispatch,
        fileSearch = viewModel::paletteFiles,
        showRail = false,
        modifier = modifier,
        checkoutLabel = checkoutLabel,
        onSwitchCheckout = onSwitchCheckout,
        layoutDocked = layoutDocked,
        mirrorLayout = mirrorLayout,
        workspaceSwitcher = workspaceSwitcher,
        workspaceSwitcherActions = workspaceSwitcherActions,
        taskSidebar = taskSidebar,
    )
}

private enum class TaskPanel { CHECKS, APPROVAL }

/** Keep the checkout and its actions outside the scrolling content of short splits. */
@Composable
private fun AgentViewport(
    modifier: Modifier,
    height: Dp,
    scroll: ScrollState,
    pinnedWorkspace: String?,
    actions: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
        if (pinnedWorkspace != null) AgentWorkspaceContext(pinnedWorkspace, actions = actions)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scroll, reverseScrolling = true)
                    .height(height),
            content = content,
        )
    }
}

@Composable
internal fun AgentSurfaceContent(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    showRail: Boolean,
    modifier: Modifier = Modifier,
    checkoutLabel: String? = null,
    onSwitchCheckout: (() -> Unit)? = null,
    layoutDocked: Boolean? = null,
    mirrorLayout: ((AgentIntent) -> Unit)? = null,
    workspaceSwitcher: AgentWorkspaceSwitcherState? = null,
    workspaceSwitcherActions: AgentWorkspaceSwitcherActions? = null,
    taskSidebar: AgentTaskSidebarState? = null,
    fileSearch: PaletteFileSearch = { _, _ -> PaletteFiles() },
) {
    val promptFocus = remember { FocusRequester() }
    var target by remember(state.workspacePath, state.activeRecordId) { mutableStateOf<TimelineEntry?>(null) }
    val checks =
        remember(state.turns, state.workspaceRevision, state.isStreaming, state.hasUnsavedEdits) {
            agentChecks(state.turns, state.workspaceRevision, state.isStreaming, state.hasUnsavedEdits)
        }
    val workspace = state.workspacePath.ifBlank { "Workspace unavailable" }
    val reviewing = state.reviewVisible
    val workspaceReview = reviewing && state.reviewScope == ReviewScope.WORKSPACE
    val attention =
        remember(state.turns, state.isStreaming, state.error, state.interrupted, state.stopState) {
            state.currentAttention()
        }
    val approval = attention.approval
    var expandedPanel by remember(state.workspacePath, state.activeRecordId, approval?.id) {
        mutableStateOf<TaskPanel?>(null)
    }
    LaunchedEffect(state.revealChecks, state.activeRecordId) {
        if (state.revealChecks) {
            expandedPanel = TaskPanel.CHECKS
            dispatch(AgentIntent.RevealChecks(false))
        }
    }
    val modalFocus = LocalModalFocus.current
    val viewportScroll = rememberScrollState()
    var returnToPrompt by remember(state.workspacePath, state.activeRecordId) { mutableStateOf(false) }
    LaunchedEffect(expandedPanel, returnToPrompt) {
        if (returnToPrompt && expandedPanel != TaskPanel.APPROVAL) {
            // Let the window restore its focus group before selecting the draft within it.
            snapshotFlow { modalFocus?.returnTo }.first { it == null }
            viewportScroll.scrollTo(0)
            promptFocus.requestFocus()
            returnToPrompt = false
        }
    }
    var confirmFullAccess by remember { mutableStateOf(false) }
    var annotationSeq by remember(state.activeRecordId) { mutableStateOf(0L) }
    var pendingAnnotation by remember(state.activeRecordId) { mutableStateOf<ReviewAnnotationTarget?>(null) }
    val requestAnnotation: (String, Int) -> Unit = { targetPath, line ->
        annotationSeq += 1L
        pendingAnnotation =
            ReviewAnnotationTarget(
                path = targetPath,
                lines = formatReviewLineRange(line),
                requestId = annotationSeq,
            )
        if (state.reviewScope != ReviewScope.AGENT) {
            dispatch(AgentIntent.SetReviewScope(ReviewScope.AGENT))
        }
        if (!state.reviewVisible) {
            dispatch(AgentIntent.ShowReview)
        }
    }
    // The session tabs replace the plain checkout chip wherever the host lists the sessions.
    val switcher = workspaceSwitcher
    val switcherActions = workspaceSwitcherActions
    val listsSessions = switcher != null && switcherActions != null
    var branch by remember(state.workspacePath, state.activeRecordId, state.isStreaming) {
        mutableStateOf<Turn?>(null)
    }
    val requestBranch: (Turn) -> Unit = { branch = it }
    AgentTaskLayout(
        modifier,
        showRail,
        taskSidebar,
        switcher,
        switcherActions,
        onDismissSearch = { returnToPrompt = true },
        overlays = {
            if (taskSidebar?.palette == true && switcher != null) {
                androidx.compose.runtime.key(state.workspacePath, state.activeRecordId) {
                    AgentPalette(state, switcher, switcherActions, taskSidebar, dispatch, fileSearch) {
                        returnToPrompt = true
                    }
                }
            }
            state.checkpointPreview?.let { preview ->
                androidx.compose.runtime.key(preview) { CheckpointDialog(state.workspacePath, preview, dispatch) }
            }
            branch?.let { turn ->
                BranchDialog(turn, { branch = null }) {
                    branch = null
                    dispatch(AgentIntent.BranchFrom(turn.id, state.activeRecordId))
                }
            }
        },
    ) { sidebarVisible, showTasks ->
        // Preserve actual evidence in short splits. The empty drawer can wait until there is room.
        val showEmpty = maxHeight >= Dimensions.agentBusyMinHeight.dp && attention.execution != AgentExecution.IDLE
        val checksRelevant = !reviewing && (checks.isNotEmpty() || showEmpty || expandedPanel == TaskPanel.CHECKS)
        val detailMaxHeight = maxHeight / 4
        val shortPanel = maxHeight < Dimensions.agentApprovalMinHeight.dp
        val compact = maxWidth < Dimensions.agentInspectorBreakpoint.dp
        val floating = compact || !showRail
        var compactPanel by remember(floating, state.workspacePath, state.activeRecordId, reviewing) {
            mutableStateOf(false)
        }
        val panelVisible = if (floating) compactPanel else state.taskPanelVisible
        val jumpTo: (TimelineEntry) -> Unit = {
            compactPanel = false
            target = it
        }
        LaunchedEffect(taskSidebar?.showTimeline, reviewing) {
            if (taskSidebar?.showTimeline == true) {
                if (reviewing) {
                    dispatch(AgentIntent.HideReview)
                } else {
                    taskSidebar.page = InspectorPage.TIMELINE
                    if (floating) {
                        compactPanel = true
                    } else if (!panelVisible) {
                        dispatch(AgentIntent.ToggleTaskPanel)
                    }
                    taskSidebar.showTimeline = false
                }
            }
        }
        val workspaceActions: @Composable () -> Unit = {
            if (taskSidebar != null && switcher != null) {
                PaletteButton(switcherActions?.sessionShortcuts?.palette) { taskSidebar.palette = true }
            }
            if (showTasks != null) ShowTasksButton(showTasks)
            if (!showRail && !reviewing && taskSidebar != null) {
                ToolWindowTooltip("Inspect session") {
                    IconActionButton(Icons.AutoMirrored.Filled.ViewSidebar, "Inspect session", { compactPanel = true })
                }
            }
        }
        val canShowReviewChat =
            reviewing && showRail && maxWidth >= Dimensions.fullStatusWidth.dp &&
                maxHeight >= Dimensions.agentApprovalMinHeight.dp && approval == null && state.questions.isEmpty()
        val reviewChat = canShowReviewChat && panelVisible
        val reviewShortcut =
            Modifier.onPreviewKeyEvent { event ->
                if (approval == null || event.key != Key.F6 || event.isShiftPressed ||
                    event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                ) {
                    return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyUp) {
                    returnToPrompt = true
                    expandedPanel = if (expandedPanel == TaskPanel.APPROVAL) null else TaskPanel.APPROVAL
                }
                true
            }
        // Keep the footer reachable in short splits. The exceptional overflow scrolls
        // from the bottom so that a growing draft never pushes Send out of view.
        val busy =
            state.isStreaming || state.queuedPrompts.isNotEmpty() || state.fullAccess || reviewing ||
                state.restoration != null || state.configError != null || attention.status != AgentSessionStatus.IDLE
        val blocking = attention.approval != null || state.questions.isNotEmpty()
        val minimum =
            when {
                blocking || state.queuedPrompts.isNotEmpty() -> Dimensions.agentApprovalMinHeight.dp
                busy -> Dimensions.agentBusyMinHeight.dp
                else -> (Dimensions.agentIntroMinHeight + Dimensions.lineHeightCode).dp
            }
        val pinWorkspace = maxHeight < minimum
        val overflow: @Composable () -> Unit = {
            AgentOverflowMenu(
                state = state,
                pendingFiles = attention.pendingFiles,
                dispatch = dispatch,
                onRequestEnableFullAccess = { confirmFullAccess = true },
            )
        }
        AgentViewport(
            modifier = reviewShortcut,
            height = maxOf(maxHeight, minimum),
            scroll = viewportScroll,
            pinnedWorkspace = state.workspacePath.takeIf { pinWorkspace },
            actions = {
                workspaceActions()
                overflow()
            },
        ) {
            // A project that is no Git repository shows the strip only once a worktree is open.
            if (
                switcher != null &&
                switcherActions != null &&
                (switcher.allWorktrees.isNotEmpty() || switcher.isGitRepository)
            ) {
                AgentSessionTabs(switcher = switcher, actions = switcherActions)
            }
            AgentHeader(
                state = state,
                dispatch = dispatch,
                showRail = showRail,
                panelVisible = panelVisible,
                canShowReviewChat = canShowReviewChat,
                onTogglePanel = {
                    if (compact) compactPanel = !compactPanel else dispatch(AgentIntent.ToggleTaskPanel)
                },
                checkoutLabel = checkoutLabel.takeIf { !listsSessions },
                onSwitchCheckout = onSwitchCheckout.takeIf { !listsSessions },
                layoutDocked = layoutDocked,
                mirrorLayout = mirrorLayout,
                overflow = overflow.takeUnless { pinWorkspace },
            )
            if (!pinWorkspace) {
                val showStatus = showRail && !compact && switcher != null && taskSidebar != null
                val availableWidth = this@AgentTaskLayout.maxWidth
                AgentWorkspaceContext(state.workspacePath) {
                    if (showStatus) {
                        Box(Modifier.widthIn(max = availableWidth / 2)) { WorkspaceStatus(state, switcher.active) }
                    }
                    workspaceActions()
                }
            }
            state.restoration?.let { restoration ->
                val id = state.activeRecordId
                AgentRestorationNotice(
                    restoration,
                    onResume = { id?.let { dispatch(AgentIntent.RestoreSession(it)) } },
                    onTranscript =
                        if (id == null) {
                            null
                        } else {
                            { include -> dispatch(AgentIntent.SetTranscriptContext(id, include)) }
                        },
                )
            }
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val notices =
                        listOfNotNull(
                            state.goalNotice?.takeIf { it.isNotBlank() },
                            state.reviewNotice?.takeIf { it.isNotBlank() },
                            if (!reviewing && state.javaReviewWarnings.isNotEmpty()) {
                                "Java compatibility issues found. Open /review for details."
                            } else {
                                null
                            },
                            state.worktreeNotice?.takeIf { it.isNotBlank() },
                            state.modelGuidance(),
                            state.agentNotice?.takeIf { it.isNotBlank() },
                        )
                    if (reviewing) {
                        Column(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .then(
                                        if (workspaceReview) {
                                            Modifier
                                        } else {
                                            Modifier.verticalScroll(
                                                rememberScrollState(),
                                            )
                                        },
                                    ),
                        ) {
                            notices.forEach { AgentStatusMessage(it) }
                            AgentReviewPanel(
                                state = state,
                                dispatch = dispatch,
                                files =
                                    remember(
                                        state.turns,
                                        state.reviewCounts,
                                        state.reviewConflicts,
                                        state.reviewRevisions,
                                    ) {
                                        state.reviewRows()
                                    },
                                checks = checks,
                                pendingAnnotation = pendingAnnotation,
                                switcher = switcher,
                                actions = switcherActions,
                                startInDiff = showRail && !compact && switcher != null,
                                modifier = if (workspaceReview) Modifier.weight(1f) else Modifier,
                            )
                            if (!workspaceReview) {
                                AgentTaskDetails(state, dispatch, detailMaxHeight = detailMaxHeight)
                            }
                        }
                    } else {
                        if (notices.isNotEmpty() || state.goal != null || state.plan.isNotEmpty()) {
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = detailMaxHeight)
                                        .verticalScroll(rememberScrollState()),
                            ) {
                                notices.forEach { AgentStatusMessage(it) }
                                AgentTaskDetails(state, dispatch, scrollable = false)
                            }
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (state.turns.isEmpty()) {
                                BoxWithConstraints(Modifier.fillMaxSize()) {
                                    val short = maxHeight < Dimensions.agentIntroMinHeight.dp
                                    EmptyState(state, dispatch, promptFocus, compact = short)
                                }
                            } else {
                                Conversation(
                                    state,
                                    dispatch,
                                    target,
                                    { target = null },
                                    requestBranch,
                                    requestAnnotation,
                                )
                            }
                        }
                    }
                }
                if (reviewChat) {
                    Box(
                        Modifier
                            .width(Dimensions.dividerThickness.dp)
                            .fillMaxHeight()
                            .background(LocalIntelliJColors.current.divider),
                    )
                    Column(Modifier.width(Dimensions.popupCompletionWidth.dp).fillMaxHeight()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Conversation(state, dispatch, target, { target = null }, requestBranch, requestAnnotation)
                        }
                        AgentComposer(
                            state,
                            promptFocus,
                            dispatch,
                            viewportHeight = this@AgentTaskLayout.maxHeight,
                            compactHeight = false,
                        )
                    }
                }
                if (!floating && !reviewing && panelVisible) {
                    AgentInspector(
                        state = state,
                        checks = checks,
                        dispatch = dispatch,
                        switcher = workspaceSwitcher.takeUnless { sidebarVisible },
                        actions = workspaceSwitcherActions,
                        confirmAccess = { confirmFullAccess = true },
                        layout = taskSidebar,
                        jump = jumpTo,
                        availableWidth = this@AgentTaskLayout.maxWidth,
                    )
                }
            }
            if (checksRelevant) {
                AgentChecksSection(
                    checks = checks,
                    workspace = workspace,
                    owner = state.activeRecordId,
                    dispatch = {
                        expandedPanel = null
                        returnToPrompt = true
                        dispatch(it)
                    },
                    expanded = expandedPanel == TaskPanel.CHECKS,
                    onExpandedChange = { expandedPanel = if (it) TaskPanel.CHECKS else null },
                    detailMaxHeight = detailMaxHeight,
                )
            }
            if (approval == null && state.stopState != AgentStopState.STOPPING) {
                state.questions.firstOrNull()?.let {
                    AgentQuestionSection(it, state.agentName ?: state.agent?.name ?: "Agent", dispatch, detailMaxHeight)
                }
            }
            if (workspaceSwitcher != null && workspaceSwitcherActions != null && !(shortPanel && blocking)) {
                WorkspaceNotification(workspaceSwitcher, workspaceSwitcherActions, taskSidebar, sidebarVisible)
            }
            AgentAttentionSection(
                attention,
                dispatch,
                reviewVisible = reviewing,
                showChecksNotRun = !reviewing && !checksRelevant,
                showPreview = this@AgentTaskLayout.maxHeight >= Dimensions.agentBusyMinHeight.dp,
                presence = state.presence,
                stopState = state.stopState,
                waitingForInput = state.questions.isNotEmpty() && state.stopState != AgentStopState.STOPPING,
                connectionFailed = state.connection == AgentConnection.ERROR,
                detailMaxHeight = if (approval != null) this@AgentTaskLayout.maxHeight / 3 else detailMaxHeight,
                requestExpanded = !shortPanel && expandedPanel == TaskPanel.APPROVAL,
                onRequestExpandedChange = { expandedPanel = if (it) TaskPanel.APPROVAL else null },
            )
            if (state.hasOutdatedCheckDraft(checks)) {
                AgentStatusMessage("Draft references an outdated check. Review before sending.", isError = true)
            }
            state.configError?.let { AgentStatusMessage(it, isError = true) }
            if (!reviewChat) {
                AgentComposer(
                    state,
                    promptFocus,
                    dispatch,
                    viewportHeight = this@AgentTaskLayout.maxHeight,
                    compactHeight =
                        (shortPanel && busy) || this@AgentTaskLayout.maxHeight < Dimensions.agentIntroMinHeight.dp,
                )
            }
        }
        if (shortPanel && expandedPanel == TaskPanel.APPROVAL && approval != null) {
            val hide = {
                returnToPrompt = true
                expandedPanel = null
            }
            DialogOverlay(isVisible = true, onDismiss = hide) {
                DialogContainer(Modifier.width(Dimensions.dialogMinWidth.dp), contentPadding = Spacing.sm.dp) {
                    val close = remember { FocusRequester() }
                    LaunchedEffect(Unit) { close.requestFocus() }
                    IntelliJButton("Hide request", hide, modifier = Modifier.focusRequester(close))
                    Spacer(Modifier.height(Spacing.sm.dp))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        SelectionContainer {
                            Text(
                                workspace,
                                color = LocalIntelliJColors.current.textSecondary,
                                fontFamily = JetaProgFonts.codeFont,
                                fontSize = 11.sp,
                            )
                        }
                        ApprovalCard(approval, dispatch)
                    }
                }
            }
        }
        if (floating && compactPanel && !reviewing) {
            val close = {
                compactPanel = false
                returnToPrompt = true
            }
            DialogOverlay(true, close) {
                DialogContainer(
                    Modifier
                        .width(Dimensions.popupCompletionWidth.dp)
                        .heightIn(max = Dimensions.popupSearchHeight.dp),
                    contentPadding = Spacing.xxs.dp,
                ) {
                    AgentInspector(state, checks, dispatch, null, switcherActions, {
                        confirmFullAccess = true
                    }, close, taskSidebar, jumpTo)
                }
            }
        }
        if (state.contextVisible) AgentContextInspector(state, dispatch)
        if (confirmFullAccess) {
            FullAccessConfirmDialog(
                onCancel = { confirmFullAccess = false },
                onConfirm = {
                    confirmFullAccess = false
                    dispatch(AgentIntent.SetFullAccess(true))
                },
            )
        }
        // Covers the header too: "+" and History stay out of reach until the user decides.
        state.switchPrompt?.let { prompt ->
            AgentSwitchPromptDialog(
                opensSavedConversation = prompt.recordId != null,
                worktreeAvailable = prompt.worktreeAvailable && workspaceSwitcher?.isGitRepository != false,
                onCancel = { dispatch(AgentIntent.CancelSwitch) },
                onStopAndSwitch = { dispatch(AgentIntent.StopAndSwitch) },
                onSwitchInWorktree = { dispatch(AgentIntent.SwitchInWorktree) },
            )
        }
    }
}

@Composable
private fun AgentStatusMessage(
    message: String,
    isError: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier.fillMaxWidth().background(
                if (isError) colors.errorMuted.copy(alpha = 0.35f) else colors.surface,
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (isError) StatusDot(colors.error)
            Text(
                text = message,
                color = if (isError) colors.error else colors.textSecondary,
                fontSize = 11.5.sp,
                modifier = Modifier.weight(1f),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
    }
}

@Composable
internal fun AgentRestorationNotice(
    restoration: SessionRestoration,
    onResume: () -> Unit = {},
    onTranscript: ((Boolean) -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val (message, dotColor) =
        when (restoration) {
            SessionRestoration.Pending -> {
                "Saved conversation. Resume to reconnect the agent." to colors.accent
            }

            SessionRestoration.Loading -> {
                "Restoring conversation…" to colors.accent
            }

            SessionRestoration.Resumed -> {
                "Conversation resumed. The agent has the previous context." to colors.success
            }

            is SessionRestoration.TranscriptOnly -> {
                if (restoration.includeTranscript) {
                    "Your next message starts a new chat with recent transcript text." to colors.accent
                } else {
                    "Transcript only. ${restoration.reason} Your next message starts a new chat." to colors.warning
                }
            }
        }
    Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                StatusDot(dotColor)
                Text(
                    text = message,
                    color = colors.textSecondary,
                    fontSize = 11.5.sp,
                )
            }
            if (restoration is SessionRestoration.TranscriptOnly &&
                restoration.agentId != null && onTranscript != null
            ) {
                IntelliJButton(
                    if (restoration.includeTranscript) "Exclude transcript" else "Include transcript",
                    onClick = { onTranscript(!restoration.includeTranscript) },
                    modifier = Modifier.agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp)),
                )
            }
            if (restoration == SessionRestoration.Pending) {
                IntelliJButton(
                    "Resume conversation",
                    onClick = onResume,
                    style = ButtonStyle.PRIMARY,
                    modifier = Modifier.agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp)),
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
    }
}

/**
 * Docks the agent perspective into the left tool window.
 *
 * @param dispatch Receives the intent for the agent that is showing.
 * @param mirrorLayout Also receives it when the docked flag lives on another session,
 * so the main layout follows.
 */
internal fun dockAgentToToolWindow(
    dispatch: (AgentIntent) -> Unit,
    mirrorLayout: ((AgentIntent) -> Unit)?,
) {
    dispatch(AgentIntent.DockToToolWindow)
    mirrorLayout?.invoke(AgentIntent.DockToToolWindow)
}

@Composable
private fun AgentHeader(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    showRail: Boolean,
    panelVisible: Boolean,
    canShowReviewChat: Boolean,
    onTogglePanel: () -> Unit,
    checkoutLabel: String?,
    onSwitchCheckout: (() -> Unit)?,
    layoutDocked: Boolean?,
    mirrorLayout: ((AgentIntent) -> Unit)?,
    overflow: (@Composable () -> Unit)?,
) {
    var headerHeightPx by remember { mutableStateOf(0) }
    var pendingDelete by remember { mutableStateOf<SessionListRow?>(null) }
    val colors = LocalIntelliJColors.current
    val docked = layoutDocked ?: state.docked
    val title =
        state.telemetry.title?.takeIf { it.isNotBlank() }
            ?: state.goal?.objective?.takeIf { it.isNotBlank() }
            ?: "Agent"
    val taskPanelAvailable = showRail && (!state.reviewVisible || canShowReviewChat)
    val usageLabel = if (taskPanelAvailable && panelVisible) null else formatCompactUsage(state.telemetry)
    val model = state.modelOption()
    val reasoning = state.configOptions?.reasoningOption()
    val canConnect =
        state.connection == AgentConnection.DISCONNECTED ||
            (
                state.connection == AgentConnection.CONNECTED && !state.sessionReady && state.restoration == null &&
                    model == null && state.configOptions == null && state.turns.isEmpty()
            )

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().onSizeChanged { headerHeightPx = it.height },
    ) {
        val compact = maxWidth < HEADER_COMPACT_BREAKPOINT.dp
        val separatePickers = compact || (reasoning != null && maxWidth < Dimensions.agentInspectorBreakpoint.dp)
        val hideTitle =
            maxWidth < Dimensions.toolWindowDefaultWidth.dp && canConnect
        Column(modifier = Modifier.fillMaxWidth().background(colors.background)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimensions.mainToolbarHeightFilled.dp)
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                if (!hideTitle) {
                    AgentAvatar(
                        tileSize = if (compact) 20 else 22,
                        iconSize = if (compact) 12 else 14,
                        cornerRadius = Dimensions.cornerRadius,
                    )
                }
                if (!canConnect) StatusDot(connectionDotColor(state.connection))
                if (hideTitle) {
                    Spacer(Modifier.weight(1f))
                } else {
                    Text(
                        text = title,
                        color = colors.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (canConnect && state.restoration != SessionRestoration.Pending) {
                    StatusChip(
                        text = if (state.connection == AgentConnection.CONNECTED) "Start session" else "Connect",
                        modifier =
                            Modifier.focusOutline().clickable(role = Role.Button) {
                                dispatch(AgentIntent.EnsureConnected)
                            },
                    )
                }
                val showStatus =
                    state.connection == AgentConnection.CONNECTING || state.connection == AgentConnection.ERROR
                if (!compact && showStatus) {
                    Text(
                        text = connectionStatusWord(state.connection),
                        color = subtitleColor(state),
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
                if (!separatePickers) {
                    if (model != null) SessionPickerChip(state, model, dispatch)
                    if (reasoning != null) SessionPickerChip(state, reasoning, dispatch)
                    if (usageLabel != null) {
                        StatusChip(
                            text = usageLabel,
                            tone = StatusTone.NEUTRAL,
                            fontSize = 10.sp,
                            modifier = Modifier.clickable(role = Role.Button) { dispatch(AgentIntent.ShowContext) },
                        )
                    }
                    if (checkoutLabel != null && onSwitchCheckout != null) {
                        CheckoutChip(checkoutLabel, onSwitchCheckout)
                    }
                }
                if (!compact && !state.reviewVisible) {
                    IconActionButton(Icons.AutoMirrored.Filled.CompareArrows, "Review changes", {
                        dispatch(AgentIntent.ShowReview)
                    })
                }
                IconActionButton(Icons.Default.History, "History", { dispatch(AgentIntent.ShowHistory) })
                IconActionButton(Icons.Default.Add, "New chat", { dispatch(AgentIntent.NewChat) })
                if (taskPanelAvailable) {
                    IconActionButton(
                        icon = Icons.AutoMirrored.Filled.ViewSidebar,
                        label = if (canShowReviewChat) "Toggle review conversation" else "Toggle task panel",
                        onClick = onTogglePanel,
                        tint = if (panelVisible) colors.accent else colors.textSecondary,
                        selected = panelVisible,
                    )
                } else {
                    overflow?.invoke()
                }
                if (docked) {
                    IconActionButton(Icons.Default.OpenInFull, "Expand", {
                        dispatch(AgentIntent.ExpandToPerspective)
                        mirrorLayout?.invoke(AgentIntent.ExpandToPerspective)
                    })
                } else {
                    IconActionButton(Icons.Default.CloseFullscreen, "Dock", {
                        dockAgentToToolWindow(dispatch, mirrorLayout)
                    })
                }
            }
            val hasCompactChips = checkoutLabel != null || model != null || reasoning != null || usageLabel != null
            if (separatePickers && hasCompactChips) {
                val headerWidth = this@BoxWithConstraints.maxWidth
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Spacing.sm.dp)
                            .padding(bottom = Spacing.xs.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    // Keep the current level visible beside even a long model name before scrolling.
                    Row(
                        Modifier.widthIn(max = (headerWidth - Spacing.sm.dp * 2).coerceAtLeast(Spacing.sm.dp)),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (model != null) {
                            SessionPickerChip(state, model, dispatch, modifier = Modifier.weight(1f, fill = false))
                        }
                        if (reasoning != null) {
                            SessionPickerChip(
                                state,
                                reasoning,
                                dispatch,
                                modifier = Modifier.widthIn(max = headerWidth / 2),
                                compact = headerWidth < Dimensions.projectPanelWidth.dp,
                            )
                        }
                    }
                    if (checkoutLabel != null && onSwitchCheckout != null) {
                        CheckoutChip(checkoutLabel, onSwitchCheckout)
                    }
                    if (usageLabel != null) {
                        StatusChip(
                            text = usageLabel,
                            tone = StatusTone.NEUTRAL,
                            fontSize = 10.sp,
                            modifier = Modifier.clickable(role = Role.Button) { dispatch(AgentIntent.ShowContext) },
                        )
                    }
                }
            }
        }
        if (state.historyVisible && pendingDelete == null) {
            AgentHistoryPopup(
                rows =
                    sessionListRows(
                        history = state.sessionHistory,
                        activeRecordId = state.activeRecordId,
                        turns = state.turns,
                        isStreaming = state.isStreaming,
                        error = state.error,
                        now = System.currentTimeMillis(),
                        interrupted = state.interrupted,
                        navigation = state.taskNavigation.tasks,
                    ),
                historyAgent = state.agent?.takeIf { it.historyAvailable() },
                providerHistory = state.externalHistory,
                workspace = state.workspacePath,
                historyError = state.historyError,
                dispatch = dispatch,
                offsetY = headerHeightPx,
                onRestore = { id ->
                    if (id != state.activeRecordId) dispatch(AgentIntent.RestoreSession(id))
                    dispatch(AgentIntent.HideHistory)
                },
                onPin = { id, pinned -> dispatch(AgentIntent.SetSessionPinned(id, pinned)) },
                onArchive = { id, archived -> dispatch(AgentIntent.SetSessionArchived(id, archived)) },
                onDeleteRequest = { pendingDelete = it },
                onDismiss = { dispatch(AgentIntent.HideHistory) },
            )
        }
    }
    if (pendingDelete != null) {
        val record = pendingDelete
        if (record != null) {
            // Inline overlay (not a secondary Dialog window) so the confirm
            // stays part of the main composition — and semantics tree.
            DialogOverlay(isVisible = true, onDismiss = { pendingDelete = null }) {
                DialogContainer(modifier = Modifier.width(420.dp)) {
                    Column(modifier = Modifier.padding(Spacing.lg.dp)) {
                        Text(
                            text = "Remove from JetaProg?",
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(Spacing.sm.dp))
                        Text(
                            text =
                                "Remove “${record.title}” and its local draft and checkpoints? " +
                                    "The agent’s copy and files on disk are unchanged.",
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(Spacing.lg.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IntelliJButton(
                                text = "Cancel",
                                onClick = { pendingDelete = null },
                                style = ButtonStyle.SECONDARY,
                            )
                            Spacer(Modifier.width(Spacing.sm.dp))
                            IntelliJButton(
                                text = "Remove",
                                onClick = {
                                    dispatch(AgentIntent.DeleteSession(record.id))
                                    pendingDelete = null
                                },
                                style = ButtonStyle.DANGER,
                            )
                        }
                    }
                }
            }
        }
    }
    Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
}

@Composable
private fun connectionDotColor(connection: AgentConnection): Color =
    when (connection) {
        AgentConnection.CONNECTED -> LocalIntelliJColors.current.success
        AgentConnection.CONNECTING -> LocalIntelliJColors.current.accent
        AgentConnection.ERROR -> LocalIntelliJColors.current.error
        AgentConnection.DISCONNECTED -> LocalIntelliJColors.current.textMuted
    }

internal fun connectionStatusWord(connection: AgentConnection): String =
    when (connection) {
        AgentConnection.CONNECTED -> "connected"
        AgentConnection.CONNECTING -> "connecting…"
        AgentConnection.ERROR -> "failed"
        AgentConnection.DISCONNECTED -> "idle"
    }

@Composable
private fun CheckoutChip(
    label: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Text(
        text = "Switch to $label",
        color = LocalIntelliJColors.current.accent,
        fontSize = 11.sp,
        maxLines = 1,
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .border(1.dp, LocalIntelliJColors.current.agentCardBorder, shape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
    )
}

@Composable
private fun SessionPickerChip(
    state: AgentUiState,
    option: AgentConfigOption,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
    header: Boolean = true,
    compact: Boolean = false,
) {
    val reasoning = option.category == "thought_level"
    val legacyName = if (state.configOptions == null) state.model?.shortName else null
    val name = legacyName ?: option.displayValue()
    val label =
        when {
            !reasoning -> name
            name.isBlank() -> "Reasoning"
            compact -> name.removePrefix("${option.name} ")
            name.startsWith("${option.name} ") -> name
            else -> "Effort: $name"
        }
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val colors = LocalIntelliJColors.current
    val enabled = state.connection == AgentConnection.CONNECTED && state.changingConfigId == null && !state.isStreaming
    var open by remember(state.workspacePath, state.agent?.id, state.activeRecordId, option.id, option.currentValue) {
        mutableStateOf(false)
    }
    var height by remember { mutableStateOf(0) }
    LaunchedEffect(enabled) { if (!enabled) open = false }
    Box(modifier.onSizeChanged { height = it.height }) {
        Row(
            modifier =
                Modifier
                    .widthIn(max = MODEL_CHIP_MAX_WIDTH.dp)
                    .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                    .agentFocusRing(shape)
                    .clip(shape)
                    .background(if (header) colors.surface else colors.background)
                    .border(Dimensions.dividerThickness.dp, colors.agentCardBorder, shape)
                    .semantics {
                        contentDescription =
                            when {
                                reasoning -> "Choose reasoning level: $name"
                                header -> "Choose model: $name"
                                else -> "Model: $name"
                            }
                        stateDescription = if (open) "Expanded" else "Collapsed"
                    }.clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                    .padding(horizontal = if (compact) Spacing.xs.dp else Spacing.sm.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            if (!reasoning) Box(Modifier.size(Spacing.sm.dp).clip(CircleShape).background(agentGradient()))
            Text(
                label,
                modifier = Modifier.weight(1f, fill = false),
                color = if (reasoning) colors.agentEffortText else colors.textPrimary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(Dimensions.iconSm.dp), tint = colors.textMuted)
        }
        if (reasoning) {
            PopupChromeMenu(expanded = open && enabled, onDismissRequest = { open = false }, offsetY = height) {
                Text(option.name, color = colors.textPrimary, modifier = Modifier.padding(Spacing.sm.dp))
                AgentConfigChoices(option) { value ->
                    open = false
                    dispatch(AgentIntent.SetConfigOption(option.id, value))
                }
            }
        } else if (open && enabled) {
            AgentModelPopup(
                model = option,
                options = state.configOptions,
                offsetY = height,
                dispatch = dispatch,
                dismiss = { open = false },
            )
        }
    }
}

@Composable
private fun Conversation(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    target: TimelineEntry?,
    consumed: () -> Unit,
    onBranch: (Turn) -> Unit,
    onAnnotateLine: (path: String, line: Int) -> Unit = { _, _ -> },
) {
    val handler = LocalUriHandler.current
    val currentDispatch by rememberUpdatedState(dispatch)
    val links =
        remember(handler, state.workspacePath) {
            val project = handler as? ProjectUriHandler ?: ProjectUriHandler(handler)
            project.forAgent(state.workspacePath) { file, line ->
                currentDispatch(AgentIntent.OpenFileLocation(file.path, line))
            }
        }
    CompositionLocalProvider(LocalUriHandler provides links) {
        RestoredConversationContent(state) {
            ConversationList(state, dispatch, target, consumed, onBranch, onAnnotateLine)
        }
    }
}

@Composable
private fun ConversationList(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    target: TimelineEntry?,
    consumed: () -> Unit,
    onBranch: (Turn) -> Unit,
    onAnnotateLine: (path: String, line: Int) -> Unit,
) {
    val saved = state.taskNavigation.tasks[state.activeRecordId]?.view ?: AgentConversationView()
    val listState =
        remember(state.workspacePath, state.activeRecordId) {
            LazyListState(saved.anchorIn(state.turns), if (saved.followOutput) 0 else saved.offset.coerceAtLeast(0))
        }
    val turns by rememberUpdatedState(state.turns)
    val navigation = rememberCoroutineScope()
    val transcriptFocus = remember { FocusRequester() }
    var reading by remember { mutableStateOf(false) }
    var followOutput by remember(listState) { mutableStateOf(saved.followOutput) }
    var autoScrolling by remember(listState) { mutableStateOf(false) }
    var highlighted by remember(listState) { mutableStateOf<TimelineEntry?>(null) }
    LaunchedEffect(listState, target) {
        if (target != null) {
            val index = turns.indexOfFirst { it.id == target.turn }
            if (index >= 0) {
                followOutput = false
                androidx.compose.runtime.withFrameNanos { }
                listState.scrollToItem(index)
                highlighted = target
            }
            consumed()
        }
    }
    LaunchedEffect(highlighted) {
        if (highlighted != null) {
            kotlinx.coroutines.delay(2400)
            highlighted = null
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            val measured = listState.layoutInfo.totalItemsCount > 0
            val atLatest = !listState.canScrollForward
            val view =
                AgentConversationView(
                    turns.getOrNull(listState.firstVisibleItemIndex)?.id,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                    followOutput,
                )
            Triple(measured && !autoScrolling, listState.isScrollInProgress to atLatest, view)
        }.collect { (ready, scroll, view) ->
            if (ready) {
                val (scrolling, atLatest) = scroll
                // Temporary Markdown placeholders and resizes are not requests to resume following.
                if (scrolling) followOutput = atLatest
                state.activeRecordId?.let { id ->
                    dispatch(AgentIntent.SaveConversationView(id, view.copy(followOutput = followOutput)))
                }
            }
        }
    }
    // Markdown can finish layout after the last text chunk. Follow the measured end, not the chunk count.
    LaunchedEffect(listState, followOutput) {
        if (!followOutput) return@LaunchedEffect
        snapshotFlow {
            if (listState.canScrollForward && !listState.isScrollInProgress) {
                listState.layoutInfo.totalItemsCount - 1
            } else {
                null
            }
        }.collect { last ->
            if (last != null && last >= 0 && followOutput) {
                autoScrolling = true
                try {
                    listState.scrollToItem(last, Int.MAX_VALUE)
                } finally {
                    autoScrolling = false
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < Dimensions.agentTranscriptCompactWidth.dp
        val showFooter = !followOutput && maxHeight >= Dimensions.agentIntroMinHeight.dp
        val jump = {
            followOutput = true
            transcriptFocus.requestFocus()
            Unit
        }
        LazyColumn(
            state = listState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(if (showFooter) Modifier.padding(bottom = Dimensions.panelHeaderHeight.dp) else Modifier)
                    .focusRequester(transcriptFocus)
                    .onFocusChanged { reading = it.isFocused }
                    .focusOutline()
                    .onPreviewKeyEvent { event ->
                        if (!reading || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.MoveHome -> {
                                navigation.launch {
                                    followOutput = false
                                    listState.scrollToItem(0)
                                }
                            }

                            Key.MoveEnd -> {
                                followOutput = true
                            }

                            Key.PageUp, Key.PageDown -> {
                                val direction = if (event.key == Key.PageUp) -1 else 1
                                navigation.launch {
                                    followOutput = false
                                    val page = listState.layoutInfo.viewportSize.height
                                    listState.scrollBy(direction * page.toFloat())
                                    if (!listState.canScrollForward) followOutput = true
                                }
                            }

                            else -> {
                                return@onPreviewKeyEvent false
                            }
                        }
                        true
                    }.focusable()
                    .semantics {
                        contentDescription = "Conversation"
                        stateDescription = if (followOutput) "Following output" else "Scroll paused"
                    },
            contentPadding = PaddingValues(vertical = Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) Spacing.sm.dp else Spacing.lg.dp),
        ) {
            items(state.turns, key = { it.id }, contentType = { it is Turn.User }) { turn ->
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        modifier =
                            Modifier
                                .widthIn(max = CONVERSATION_MAX_WIDTH.dp)
                                .fillMaxWidth()
                                .padding(horizontal = if (compact) Spacing.sm.dp else Spacing.xl.dp),
                    ) {
                        when (turn) {
                            is Turn.User -> {
                                UserTurnView(turn, state.isStreaming, onBranch, dispatch)
                            }

                            is Turn.Agent -> {
                                AgentTurnView(
                                    turn,
                                    dispatch,
                                    onAnnotateLine,
                                    compact,
                                    highlighted?.takeIf { it.turn == turn.id },
                                    onBranch,
                                    state.isStreaming,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showFooter) {
            ReadingFooter(compact, reading, jump, Modifier.align(Alignment.BottomCenter))
        } else if (!followOutput) {
            Box(Modifier.align(Alignment.BottomEnd).background(LocalIntelliJColors.current.surface)) {
                IconActionButton(Icons.Default.ArrowDownward, "Jump to latest", jump)
            }
        }
    }
}

@Composable
private fun ReadingFooter(
    compact: Boolean,
    reading: Boolean,
    jump: () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(colors.toolCardBackground)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (compact) {
            Spacer(Modifier.weight(1f))
        } else {
            Text("Scroll paused", color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f))
        }
        Row(
            modifier =
                Modifier
                    .focusOutline()
                    .semantics { contentDescription = "Jump to latest" }
                    .clickable(role = Role.Button, onClick = jump)
                    .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                    .padding(horizontal = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                Icons.Default.ArrowDownward,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            Text("Jump to latest", color = colors.textPrimary, fontSize = 12.sp)
            if (reading && !compact) KeyHint("End")
        }
    }
}

@Composable
private fun UserTurnView(
    turn: Turn.User,
    streaming: Boolean,
    onBranch: (Turn) -> Unit,
    dispatch: (AgentIntent) -> Unit,
) {
    // Right-aligned bubble: the user's words read as a distinct, compact unit
    // rather than another row in the agent's column.
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("You", color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(turn.timeLabel, color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp)
            if (!streaming) TaskLink("Branch") { onBranch(turn) }
            if (turn.canRestore && !streaming) {
                Text(
                    text = "Restore",
                    color = LocalIntelliJColors.current.accent,
                    fontSize = 11.sp,
                    modifier =
                        Modifier
                            .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                            .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp))
                            .semantics { contentDescription = "Restore checkpoint" }
                            .clickable(role = Role.Button) { dispatch(AgentIntent.RestoreCheckpoint(turn.id)) }
                            .padding(horizontal = Spacing.xs.dp, vertical = Spacing.xs.dp),
                )
            }
        }
        Box(
            modifier =
                Modifier
                    .widthIn(max = USER_BUBBLE_MAX_WIDTH.dp)
                    .fillMaxWidth(USER_BUBBLE_WIDTH_FRACTION)
                    .wrapContentWidth(Alignment.End)
                    .clip(
                        RoundedCornerShape(
                            topStart = Dimensions.cornerRadiusLarge.dp,
                            topEnd = Dimensions.cornerRadiusLarge.dp,
                            bottomStart = Dimensions.cornerRadiusLarge.dp,
                            bottomEnd = Spacing.xs.dp,
                        ),
                    ).background(LocalIntelliJColors.current.surfaceContainer),
            contentAlignment = Alignment.TopStart,
        ) {
            SelectionContainer {
                Text(
                    turn.text,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    softWrap = true,
                    modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                )
            }
        }
        turn.restoreNotice?.let { notice ->
            Text(notice, color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp)
        }
        if (turn.context.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp + 2.dp)) {
                turn.context.forEach { ContextChip(it) }
            }
        }
    }
}

private const val USER_BUBBLE_MAX_WIDTH = 640
private const val USER_BUBBLE_WIDTH_FRACTION = 0.85f

@Composable
private fun ContextChip(fileName: String) {
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(LocalIntelliJColors.current.surface)
                .border(1.dp, LocalIntelliJColors.current.divider, RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp + 1.dp),
    ) {
        FileBadge(fileName)
        Text(fileName, color = LocalIntelliJColors.current.textSecondary, fontSize = 11.sp)
    }
}

/** A completed call can report a failed process. Preserve explicit interruption and live state. */
internal val Block.Tool.displayStatus: ToolStatus
    get() =
        when {
            terminalRunning -> ToolStatus.RUNNING
            status == ToolStatus.OK && exitCode != null && exitCode != 0 -> ToolStatus.FAILED
            else -> status
        }

/** One run of consecutive tool calls, rendered as a single collapsible ledger group. */
internal data class ToolGroup(
    val tools: List<Block.Tool>,
) {
    /** A group that is still receiving updates, or that contains a failure, opens by itself. */
    val openByDefault: Boolean
        get() = running || failures > 0 || tools.any { it.expanded }

    val running: Boolean
        get() = tools.any { it.displayStatus == ToolStatus.RUNNING }

    val failures: Int
        get() = tools.count { it.displayStatus == ToolStatus.FAILED }

    val totalDurationMillis: Long
        get() = tools.sumOf { it.durationMillis ?: 0L }

    val label: String
        get() {
            val count = if (tools.size == 1) "1 tool" else "${tools.size} tools"
            val active = tools.count { it.displayStatus == ToolStatus.RUNNING }
            return when {
                active == 0 -> "Ran $count${formatDuration(totalDurationMillis)}"
                active == tools.size -> "Running $count"
                else -> "$active of ${tools.size} running"
            }
        }
}

/**
 * Splits an agent turn's blocks so consecutive tool calls form one [ToolGroup]. Text, diff and
 * approval blocks keep their position. A group with a single tool still collapses the same way,
 * so the transcript reads as an activity ledger rather than a wall of cards.
 */
internal fun groupToolBlocks(blocks: List<Block>): List<BlockRun> {
    val runs = mutableListOf<BlockRun>()
    var pending = mutableListOf<Block.Tool>()
    for (block in blocks) {
        if (block is Block.Tool) {
            pending += block
        } else {
            if (pending.isNotEmpty()) {
                runs += BlockRun.Tools(ToolGroup(pending))
                pending = mutableListOf()
            }
            runs += BlockRun.Single(block)
        }
    }
    if (pending.isNotEmpty()) runs += BlockRun.Tools(ToolGroup(pending))
    return runs
}

/** A transcript segment: either one block or a group of tool calls. */
internal sealed interface BlockRun {
    data class Tools(
        val group: ToolGroup,
    ) : BlockRun

    data class Single(
        val block: Block,
    ) : BlockRun
}

/** ` · 1.2s` for a non-zero total, or an empty string so callers can append it directly. */
internal fun formatDuration(millis: Long): String =
    when {
        millis <= 0L -> ""
        millis < MS_PER_SECOND -> " · ${millis}ms"
        else -> " · ${"%.1f".format(millis / MS_PER_SECOND.toFloat())}s"
    }

private const val MS_PER_SECOND: Long = 1_000

@Composable
private fun AgentTurnView(
    turn: Turn.Agent,
    dispatch: (AgentIntent) -> Unit,
    onAnnotateLine: (path: String, line: Int) -> Unit,
    compact: Boolean,
    target: TimelineEntry?,
    onBranch: (Turn) -> Unit,
    streaming: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            AgentAvatar(tileSize = 24, iconSize = 15, cornerRadius = 12)
            Text(
                "Agent",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(turn.timeLabel, color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp)
            if (!streaming && turn.blocks.any { it is Block.Text && !it.thought }) {
                TaskLink("Branch") { onBranch(turn) }
            }
        }
        Column(
            modifier = if (compact) Modifier else Modifier.padding(start = Spacing.xxl.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            remember(turn.blocks) { groupToolBlocks(turn.blocks) }.forEach { run ->
                when (run) {
                    is BlockRun.Single -> {
                        TimelineTarget(target?.takeIf { it.block == run.block.id }) {
                            BlockView(run.block, dispatch, onAnnotateLine)
                        }
                    }

                    is BlockRun.Tools -> {
                        ToolGroupView(run.group, dispatch, compact, target)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolGroupView(
    group: ToolGroup,
    dispatch: (AgentIntent) -> Unit,
    compact: Boolean,
    target: TimelineEntry?,
) {
    val failures = group.failures
    var expanded by remember(group.tools.first().id, group.tools.last().id, group.tools.size, failures) {
        mutableStateOf(group.openByDefault)
    }
    LaunchedEffect(target) {
        if (target != null && group.tools.any { it.id == target.block }) expanded = true
    }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .background(LocalIntelliJColors.current.toolCardBackground)
                .border(1.dp, LocalIntelliJColors.current.divider, RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)),
    ) {
        DisclosureRow(
            label = group.label,
            summary =
                group.tools
                    .lastOrNull()
                    ?.name
                    ?.takeIf { !expanded && !compact && failures == 0 },
            trailing =
                if (failures > 0) {
                    { StatusChip("$failures failed", tone = StatusTone.ERROR) }
                } else {
                    null
                },
            expanded = expanded,
            onToggle = { expanded = !expanded },
            onClickLabel = "Show or hide tool calls",
        )
        if (expanded) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(LocalIntelliJColors.current.divider))
            Column(modifier = Modifier.padding(vertical = Spacing.xs.dp)) {
                group.tools.forEach { tool ->
                    TimelineTarget(target?.takeIf { it.block == tool.id }) {
                        ToolLedgerRow(
                            tool = tool,
                            compact = compact,
                            onToggle = { dispatch(AgentIntent.ToggleToolCall(tool.id)) },
                            onOpenLocation = { path, line -> dispatch(AgentIntent.OpenFileLocation(path, line)) },
                            onKillTerminal = { terminalId -> dispatch(AgentIntent.KillTerminal(terminalId)) },
                        )
                    }
                }
                if (group.tools.any { it.kind == "execute" && it.displayStatus == ToolStatus.FAILED }) {
                    Text(
                        "View command checks",
                        color = LocalIntelliJColors.current.accent,
                        fontSize = 12.sp,
                        modifier =
                            Modifier
                                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                                .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp))
                                .clickable(role = Role.Button) { dispatch(AgentIntent.RevealChecks(true)) }
                                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    )
                }
            }
        }
    }
}

/** One tool call as a single ledger line; a second click expands the captured result. */
@Composable
private fun ToolLedgerRow(
    tool: Block.Tool,
    compact: Boolean,
    onToggle: () -> Unit,
    onOpenLocation: (path: String, line: Int?) -> Unit,
    onKillTerminal: (terminalId: String) -> Unit = {},
) {
    val colors = LocalIntelliJColors.current
    val primaryLocation = tool.locations.firstOrNull()
    val locationLabel =
        primaryLocation?.let { loc ->
            loc.path.substringAfterLast('/').substringAfterLast('\\') + (loc.line?.let { ":$it" } ?: "")
        }
    var liveCollapsed by remember(tool.id, tool.terminalRunning) { mutableStateOf(false) }
    val expanded = if (tool.terminalRunning) !liveCollapsed else tool.expanded
    val showingTerminal = expanded && (tool.terminalId != null || !tool.command.isNullOrBlank())
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                    .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                    .semantics {
                        contentDescription = "${tool.name} tool call"
                        stateDescription = if (expanded) "Expanded" else "Collapsed"
                    }.clickable(role = Role.Button) {
                        if (tool.terminalRunning) liveCollapsed = !liveCollapsed else onToggle()
                    }.padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Icon(
                imageVector = toolIconFor(tool.kind),
                contentDescription = null,
                tint = colors.iconFile,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text(
                    text = tool.name,
                    color = if (tool.displayStatus == ToolStatus.FAILED) colors.error else colors.editorIdentifier,
                    fontSize = 12.sp,
                    maxLines = if (expanded) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (primaryLocation != null && locationLabel != null) {
                    val chipShape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
                    Text(
                        text = locationLabel,
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .clip(chipShape)
                                .background(colors.accentSubtle.copy(alpha = 0.25f))
                                .agentFocusRing(chipShape)
                                .semantics {
                                    contentDescription = "Open $locationLabel in editor"
                                    role = Role.Button
                                }.clickable(role = Role.Button) {
                                    onOpenLocation(primaryLocation.path, primaryLocation.line)
                                }.padding(horizontal = Spacing.xs.dp, vertical = 1.dp),
                    )
                }
            }
            if (!showingTerminal && tool.exitCode != null && tool.exitCode != 0) {
                Text("exit ${tool.exitCode}", color = colors.error, fontSize = 11.sp)
            }
            tool.durationMillis?.takeUnless { compact }?.let {
                Text(
                    formatDuration(it).removePrefix(" · "),
                    color = colors.textMuted,
                    fontSize = 11.sp,
                )
            }
            if (tool.terminalId != null && tool.terminalRunning) {
                IconActionButton(
                    icon = Icons.Default.Stop,
                    label = "Kill ${tool.name}",
                    tint = colors.error,
                    onClick = { onKillTerminal(tool.terminalId) },
                )
            }
            ToolStatusIndicator(tool.displayStatus)
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
        if (showingTerminal) {
            TerminalOutputBlock(
                tool = tool,
                modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            )
        } else if (expanded) {
            SelectionContainer {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    if (tool.args.isNotBlank()) CodeBlock(tool.args)
                    val output =
                        when {
                            !tool.result.isNullOrBlank() -> tool.result
                            tool.displayStatus == ToolStatus.RUNNING -> "Waiting for output…"
                            else -> "No output."
                        }
                    CodeBlock(output, tint = if (tool.displayStatus == ToolStatus.FAILED) colors.error else null)
                }
            }
        }
    }
}

private const val TERMINAL_OUTPUT_MAX_HEIGHT = 220

@Composable
private fun TerminalOutputBlock(
    tool: Block.Tool,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val verticalScroll = rememberScrollState()
    LaunchedEffect(tool.result?.length, tool.terminalRunning) {
        if (tool.terminalRunning) {
            verticalScroll.scrollTo(verticalScroll.maxValue)
        }
    }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.codeBlockBackground)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape),
    ) {
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            SelectionContainer {
                Text(
                    text = tool.command?.let { "$ $it" } ?: tool.name,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = JetaProgFonts.codeFont,
                )
            }
            if (tool.terminalOutputTruncated) {
                StatusChip(text = "Truncated", tone = StatusTone.WARNING, fontSize = 10.sp)
            }
            if (tool.displayStatus == ToolStatus.RUNNING) {
                StatusChip(text = "Running", tone = StatusTone.ACCENT, fontSize = 10.sp)
            } else if (tool.exitCode != null) {
                StatusChip(
                    text = "exit ${tool.exitCode}",
                    tone = if (tool.exitCode == 0) StatusTone.SUCCESS else StatusTone.ERROR,
                    fontSize = 10.sp,
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = TERMINAL_OUTPUT_MAX_HEIGHT.dp)
                    .verticalScroll(verticalScroll)
                    .horizontalScroll(rememberScrollState())
                    .padding(Spacing.sm.dp),
        ) {
            val output = tool.result
            when {
                !output.isNullOrEmpty() -> {
                    SelectionContainer {
                        Text(
                            text = output,
                            color = if (tool.displayStatus == ToolStatus.FAILED) colors.error else colors.textPrimary,
                            fontSize = 11.5.sp,
                            fontFamily = JetaProgFonts.codeFont,
                        )
                    }
                }

                tool.displayStatus == ToolStatus.RUNNING -> {
                    Text(
                        text = "Waiting for output…",
                        color = colors.textMuted,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                    )
                }

                else -> {
                    Text(
                        text = "No output.",
                        color = colors.textMuted,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockView(
    block: Block,
    dispatch: (AgentIntent) -> Unit,
    onAnnotateLine: (path: String, line: Int) -> Unit,
) {
    when (block) {
        is Block.Text -> {
            if (block.thought) {
                ThinkingBlock(block)
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    AgentMarkdown(
                        markdown = block.text,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (block.streaming) StreamingCaret()
                }
            }
        }

        is Block.Tool -> {
            // Tool calls are grouped by [groupToolBlocks] and never reach this branch.
            ToolCallCard(block) { dispatch(AgentIntent.ToggleToolCall(block.id)) }
        }

        is Block.Diff -> {
            ProposedDiffCard(
                block = block,
                onReview = { dispatch(AgentIntent.ReviewPath(block.absolutePath.ifBlank { block.fileName })) },
                onOpen = { dispatch(AgentIntent.OpenDiff(block.id)) },
                onAnnotateLine = { line -> onAnnotateLine(block.absolutePath, line) },
            )
        }

        is Block.Approval -> {
            // Pending approvals are decided in the status strip. A resolved one leaves a compact
            // record here so the transcript keeps the history of what was allowed.
            val style = MaterialTheme.typography.bodySmall
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textMuted,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
                Text(
                    "${block.title} · " +
                        (block.decisionLabel ?: if (block.resolved) "Request resolved" else "Pending approval"),
                    color = LocalIntelliJColors.current.textSecondary,
                    style = style,
                )
            }
        }
    }
}

/**
 * Reasoning is collapsed once it is complete, so a long chain of thought does not push the
 * answer off-screen. It stays open while streaming and while it is still the newest block.
 */
@Composable
private fun ThinkingBlock(block: Block.Text) {
    var expanded by remember(block.id) { mutableStateOf(block.streaming) }
    // A block that starts streaming should open; once it finishes the user's choice stands.
    LaunchedEffect(block.streaming) {
        if (block.streaming) expanded = true
    }
    val summary =
        block.text
            .trim()
            .lineSequence()
            .firstOrNull()
            .orEmpty()
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Dimensions.cornerRadiusLarge.dp))
                .background(LocalIntelliJColors.current.toolCardBackground)
                .border(1.dp, LocalIntelliJColors.current.divider, RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)),
    ) {
        DisclosureRow(
            label = "Thinking",
            summary = summary,
            expanded = expanded,
            onToggle = { expanded = !expanded },
            onClickLabel = "Show or hide reasoning",
            labelColor = LocalIntelliJColors.current.agentEffortText,
        )
        if (expanded) {
            SelectionContainer {
                Text(
                    text = block.text,
                    color = LocalIntelliJColors.current.textMuted,
                    fontStyle = FontStyle.Italic,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = Spacing.lg.dp, end = Spacing.md.dp, bottom = Spacing.sm.dp),
                )
            }
        }
    }
}

@Composable
private fun EmptyState(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    promptFocus: FocusRequester,
    compact: Boolean,
) {
    val colors = LocalIntelliJColors.current

    val prompts =
        if (state.editorAvailability == AgentEditorAvailability.SELECTION &&
            state.composerAttachments.isEmpty()
        ) {
            EXAMPLE_PROMPTS + SELECTION_TEST_PROMPT
        } else {
            EXAMPLE_PROMPTS
        }

    fun label(prompt: String): String {
        if (prompt != FILE_TEST_PROMPT) return prompt
        val target =
            state.composerAttachments.singleOrNull()?.label
                ?: state.editorFileName?.takeIf { state.composerAttachments.isEmpty() }
        return if (target == null) prompt else "Write tests for $target"
    }

    fun addPrompt(prompt: String) {
        if (prompt == SELECTION_TEST_PROMPT) {
            dispatch(AgentIntent.PrepareSelectionTests)
        } else if (prompt == FILE_TEST_PROMPT) {
            dispatch(AgentIntent.PrepareFileTests)
        } else {
            val draft = state.composerInput
            val separator = if (draft.isBlank() || draft.endsWith('\n')) "" else "\n"
            dispatch(AgentIntent.SetComposerInput(draft + separator + prompt))
        }
        promptFocus.requestFocus()
    }
    if (compact) {
        var open by remember { mutableStateOf(false) }
        var anchorHeight by remember { mutableStateOf(0) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.onSizeChanged { anchorHeight = it.height }) {
                IntelliJButton("Prompt starters", { open = true }, icon = Icons.Default.AutoAwesome)
                PopupChromeMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    modifier = Modifier.width(Dimensions.agentTranscriptCompactWidth.dp),
                    offsetY = anchorHeight,
                ) {
                    prompts.forEach { prompt ->
                        PopupListRow(selected = false, onClick = {
                            open = false
                            addPrompt(prompt)
                        }) {
                            Text(label(prompt), color = colors.textPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        return
    }
    val starterIcons =
        listOf(
            Icons.Default.AutoAwesome,
            Icons.Default.Code,
            Icons.Default.BugReport,
            Icons.Default.CheckCircle,
        )
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.xl.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AgentAvatar(tileSize = 44, iconSize = 24)
        Text(
            text = "Start with an editable prompt",
            color = colors.textSecondary,
            fontSize = 13.5.sp,
        )
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            prompts.forEachIndexed { index, prompt ->
                val interactionSource = remember { MutableInteractionSource() }
                val hovered by interactionSource.collectIsHoveredAsState()
                val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (hovered) colors.surfaceHover else colors.surface)
                            .border(
                                Dimensions.dividerThickness.dp,
                                if (hovered) colors.border else colors.divider,
                                shape,
                            ).hoverable(interactionSource)
                            .agentFocusRing(shape)
                            .clickable(role = Role.Button, onClickLabel = "Add to draft") {
                                addPrompt(prompt)
                            }.padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Icon(
                        imageVector = starterIcons[index % starterIcons.size],
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(Dimensions.iconSm.dp),
                    )
                    Text(label(prompt), color = colors.textPrimary, fontSize = 12.sp)
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            ShortcutHintChip("@", "files")
            ShortcutHintChip("/", "commands")
            if (state.availableModes.size > 1) ShortcutHintChip("Shift+Tab", "mode")
        }
    }
}

@Composable
private fun ShortcutHintChip(
    key: String,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        KeyHint(key)
        Text(label, color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp)
    }
}

@Composable
private fun AgentComposer(
    state: AgentUiState,
    promptFocus: FocusRequester,
    dispatch: (AgentIntent) -> Unit,
    viewportHeight: Dp,
    compactHeight: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val selection = state.composerSelection.takeIf { state.composerSelectionText == state.composerInput }
    val editor =
        remember(state.workspacePath, state.activeRecordId) {
            AgentComposerEditor(state.composerInput, selection, state.composerEditId)
        }
    editor.synchronize(state.composerInput, selection, state.composerEditId)
    val input = editor.value.text
    val ready =
        state.connection != AgentConnection.CONNECTING && state.changingConfigId == null &&
            state.restoration != SessionRestoration.Loading && state.restoration != SessionRestoration.Pending
    val queueing = state.isStreaming || state.queuedPrompts.isNotEmpty()
    var focused by remember { mutableStateOf(false) }
    var historyCursor by remember(state.workspacePath, state.activeRecordId) { mutableStateOf(-1) }
    // Output chunks replace the last turn frequently. Read history only on a recall gesture.
    val userHistory by remember(state.turns) {
        val turns = state.turns
        lazy {
            turns
                .filterIsInstance<Turn.User>()
                .map { it.text }
                .asReversed()
        }
    }
    val mention = mentionQuery(input)
    val suggestions =
        remember(input, state.composerInput, state.commands, state.mentionFiles, state.editorAvailability) {
            composerSuggestions(input, state)
        }
    val activeMenuCount = suggestions.size
    // A project-wide file search may finish after the user has highlighted a local folder.
    var highlighted by remember(input) { mutableStateOf<ComposerSuggestion?>(null) }
    val menuIndex = remember(highlighted, suggestions) { suggestions.indexOf(highlighted).coerceAtLeast(0) }
    val choice = suggestions.getOrNull(menuIndex)
    var menuDismissedFor by remember { mutableStateOf<String?>(null) }
    val menuOpen = menuDismissedFor != input && (mention != null || suggestions.isNotEmpty())
    val hasChoices = menuOpen && activeMenuCount > 0
    val applyMenuSelection: (AgentIntent) -> Unit = { intent ->
        dispatch(intent)
        promptFocus.requestFocus()
    }
    val composerScope = rememberCoroutineScope()
    val hasSendableContent = editor.value.text.isNotBlank() || state.composerImages.isNotEmpty()
    val send: () -> Unit = {
        val prompt = editor.value.text.trim()
        if (ready && (prompt.isNotEmpty() || state.composerImages.isNotEmpty())) {
            historyCursor = -1
            dispatch(AgentIntent.Send(prompt))
        }
    }
    val steer: () -> Unit = {
        val prompt = editor.value.text.trim()
        if (ready && (prompt.isNotEmpty() || state.composerImages.isNotEmpty())) {
            historyCursor = -1
            dispatch(AgentIntent.Steer(prompt))
        }
    }
    Box(modifier = Modifier.fillMaxWidth().height(Dimensions.dividerThickness.dp).background(colors.divider))
    val limit =
        if (compactHeight && !state.fullAccess) {
            // The scrollable parent can be taller than the split. Leave the decision above the draft.
            val halfPanel = viewportHeight / 2 + Spacing.sm.dp
            Modifier.heightIn(max = maxOf(halfPanel, (Dimensions.buttonHeight * 4).dp))
        } else {
            Modifier
        }
    val inset = if (compactHeight) Spacing.xs.dp else Spacing.sm.dp
    var dropping by remember(state.workspacePath, state.activeRecordId) { mutableStateOf(false) }
    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxWidth()
                .then(limit)
                .agentFileDrop(state, dispatch) { dropping = it }
                .padding(inset),
    ) {
        val wideComposer = maxWidth >= HEADER_COMPACT_BREAKPOINT.dp
        val separateAccessRow = maxWidth < Dimensions.toolWindowMaxWidth.dp
        val disableAccess = { dispatch(AgentIntent.SetFullAccess(false)) }
        val containerShape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(containerShape)
                    .background(colors.surface)
                    .border(
                        Dimensions.dividerThickness.dp,
                        if (focused || dropping) colors.inputBorderFocused else colors.border,
                        containerShape,
                    ).padding(inset),
            verticalArrangement = Arrangement.spacedBy(if (compactHeight) Spacing.xs.dp else Spacing.sm.dp),
        ) {
            if (state.fullAccess && separateAccessRow) {
                FullAccessStatusChip(state.effectiveFullAccess, disableAccess)
            }
            AgentQueueSection(
                state.queuedPrompts,
                state.queuePaused,
                dispatch,
                modifier = Modifier.heightIn(max = this@BoxWithConstraints.maxHeight / 3),
            )
            if (this@BoxWithConstraints.maxHeight >= Dimensions.agentIntroMinHeight.dp &&
                (state.composerAttachments.isNotEmpty() || state.composerImages.isNotEmpty())
            ) {
                AttachmentRow(state.composerAttachments, state.composerImages, dispatch)
            }
            if (menuOpen) {
                ComposerSuggestions(
                    suggestions = suggestions,
                    highlightedIndex = menuIndex,
                    message = if (mention == null) null else state.mentionStatus,
                    dispatch = applyMenuSelection,
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = this@BoxWithConstraints.maxHeight / 2),
                )
            }
            // Measure the footer first. BasicTextField owns scrolling for longer drafts.
            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                if (input.isEmpty()) {
                    Text(
                        text =
                            when {
                                state.connection == AgentConnection.CONNECTING -> "Connecting… You can keep typing."
                                queueing -> "Queue a follow-up…"
                                state.turns.isEmpty() -> "Describe your task…"
                                else -> "Ask a follow-up, @ for files and folders, / for commands"
                            },
                        color = colors.textMuted,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                }
                @Suppress("DEPRECATION")
                BasicTextField(
                    value = editor.value,
                    onValueChange = {
                        menuDismissedFor = null
                        historyCursor = -1
                        val editId = editor.edit(it)
                        dispatch(AgentIntent.SetComposerInput(it.text, it.selection.start, it.selection.end, editId))
                    },
                    textStyle =
                        MaterialTheme.typography.bodyLarge.copy(
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                        ),
                    cursorBrush = SolidColor(colors.accent),
                    singleLine = false,
                    maxLines = COMPOSER_MAX_LINES,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = Dimensions.inputHeight.dp)
                            .focusRequester(promptFocus)
                            .onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = "Agent prompt" }
                            .onPreviewKeyEvent { event ->
                                val nextMode = nextCycledModeId(state.mode?.id, state.availableModes)
                                val cycleMode =
                                    nextMode != null &&
                                        event.key == Key.Tab &&
                                        event.isShiftPressed &&
                                        !event.isCtrlPressed &&
                                        !event.isMetaPressed &&
                                        !event.isAltPressed
                                when {
                                    cycleMode -> {
                                        if (event.type == KeyEventType.KeyDown) dispatch(AgentIntent.SetMode(nextMode))
                                        true
                                    }

                                    menuOpen && event.key == Key.Escape -> {
                                        if (event.type == KeyEventType.KeyDown) menuDismissedFor = input
                                        true
                                    }

                                    hasChoices && event.key == Key.DirectionDown -> {
                                        if (event.type == KeyEventType.KeyDown) {
                                            highlighted = suggestions[(menuIndex + 1) % activeMenuCount]
                                        }
                                        true
                                    }

                                    hasChoices && event.key == Key.DirectionUp -> {
                                        if (event.type == KeyEventType.KeyDown) {
                                            val previous = (menuIndex - 1 + activeMenuCount) % activeMenuCount
                                            highlighted = suggestions[previous]
                                        }
                                        true
                                    }

                                    menuOpen && event.key == Key.Tab && !event.isShiftPressed -> {
                                        if (event.type == KeyEventType.KeyDown && choice != null) {
                                            applyMenuSelection(choice.intent)
                                        }
                                        true
                                    }

                                    menuOpen && (highlighted != null || mention != null) &&
                                        event.key == Key.Enter && !event.isShiftPressed &&
                                        !event.isCtrlPressed && !event.isMetaPressed -> {
                                        if (event.type == KeyEventType.KeyDown && choice != null) {
                                            applyMenuSelection(choice.intent)
                                        }
                                        true
                                    }

                                    !menuOpen && event.key == Key.DirectionUp &&
                                        (input.isEmpty() || historyCursor >= 0) &&
                                        !event.isShiftPressed && !event.isCtrlPressed && !event.isMetaPressed &&
                                        userHistory.isNotEmpty() -> {
                                        if (event.type == KeyEventType.KeyDown) {
                                            val next = (historyCursor + 1).coerceAtMost(userHistory.lastIndex)
                                            historyCursor = next
                                            dispatch(AgentIntent.SetComposerInput(userHistory[next]))
                                        }
                                        true
                                    }

                                    !menuOpen && historyCursor >= 0 &&
                                        event.key == Key.DirectionDown &&
                                        !event.isShiftPressed && !event.isCtrlPressed && !event.isMetaPressed -> {
                                        if (event.type == KeyEventType.KeyDown) {
                                            val next = historyCursor - 1
                                            historyCursor = next
                                            val text = userHistory.getOrNull(next).orEmpty()
                                            dispatch(AgentIntent.SetComposerInput(text))
                                        }
                                        true
                                    }

                                    event.key == Key.V && (event.isCtrlPressed || event.isMetaPressed) &&
                                        !event.isAltPressed -> {
                                        if (event.type == KeyEventType.KeyDown && clipboardHasImage()) {
                                            if (!state.imageAttachmentsSupported) {
                                                dispatch(
                                                    AgentIntent.ReportImageError(
                                                        "The connected agent does not support image attachments.",
                                                    ),
                                                )
                                            } else {
                                                composerScope.launch {
                                                    val result =
                                                        withContext(Dispatchers.IO) { readClipboardImageAttachment() }
                                                    result.fold(
                                                        onSuccess = { image ->
                                                            if (image != null) {
                                                                dispatch(
                                                                    AgentIntent.AttachImage(
                                                                        label = image.label,
                                                                        mimeType = image.mimeType,
                                                                        base64Data = image.base64Data,
                                                                        byteSize = image.byteSize,
                                                                    ),
                                                                )
                                                            }
                                                        },
                                                        onFailure = { error ->
                                                            dispatch(
                                                                AgentIntent.ReportImageError(
                                                                    error.message ?: "Could not paste image.",
                                                                ),
                                                            )
                                                        },
                                                    )
                                                }
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    }

                                    event.key == Key.Enter && !event.isShiftPressed -> {
                                        if (event.type == KeyEventType.KeyDown) {
                                            if (event.isCtrlPressed || event.isMetaPressed) steer() else send()
                                        }
                                        true
                                    }

                                    else -> {
                                        false
                                    }
                                }
                            },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                val hasConfig = !state.configOptions.isNullOrEmpty()
                val compactOptions =
                    !wideComposer && !hasConfig &&
                        (
                            state.agent != null || state.mode != null || state.availableModels.isNotEmpty()
                        )
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AddContextMenuButton(
                        availability = state.editorAvailability,
                        input = input,
                        imageAttachmentsSupported = state.imageAttachmentsSupported,
                        workspacePath = state.workspacePath,
                        dispatch = applyMenuSelection,
                    )
                    ContextTriggerChip(
                        compact = compactOptions || (hasConfig && !wideComposer),
                        attachmentCount = state.composerAttachments.size + state.composerImages.size,
                        onClick = { dispatch(AgentIntent.ShowContext) },
                    )
                    if (!compactOptions) ComposerPickers(state, dispatch)
                }
                if (compactOptions) {
                    CompactComposerOptions(
                        state,
                        dispatch,
                        this@BoxWithConstraints.maxWidth < Dimensions.toolWindowDefaultWidth.dp,
                    )
                }
                if (hasConfig) {
                    androidx.compose.runtime.key(state.workspacePath, state.activeRecordId) {
                        AgentConfigMenu(
                            options = state.configOptions.orEmpty(),
                            streaming = state.isStreaming,
                            enabled = state.changingConfigId == null && state.connection == AgentConnection.CONNECTED,
                            dispatch = dispatch,
                        )
                    }
                }
                if (state.fullAccess && !separateAccessRow) {
                    FullAccessStatusChip(state.effectiveFullAccess, disableAccess)
                }
                if (queueing && hasSendableContent) {
                    SteeringMenu(wideComposer, state.isStreaming, state.queuedPrompts.size, ready, steer)
                }
                SendButton(
                    enabled = ready && hasSendableContent,
                    onClick = send,
                    queueing = queueing,
                    showLabel = wideComposer,
                )
            }
        }
    }
}

@Composable
private fun SteeringMenu(
    wide: Boolean,
    streaming: Boolean,
    queued: Int,
    enabled: Boolean,
    onSteer: () -> Unit,
) {
    var open by remember(streaming) { mutableStateOf(false) }
    val action = if (streaming) "Stop after tool and send first" else "Send first"
    Box {
        if (wide) {
            IntelliJButton("Steer…", onClick = { open = true }, enabled = enabled)
        } else {
            ToolWindowTooltip(action) {
                IconActionButton(
                    Icons.Default.ExpandMore,
                    "Steer message",
                    { open = true },
                    enabled = enabled,
                    expanded = open,
                )
            }
        }
        PopupChromeMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(Dimensions.agentTranscriptCompactWidth.dp),
        ) {
            val text =
                if (streaming) {
                    "Request a stop after the active tool finishes, or immediately if no tool is running."
                } else {
                    "Move this draft to the front."
                }
            Text(
                "$text Queued messages behind this draft · $queued",
                modifier = Modifier.padding(Spacing.sm.dp),
                color = LocalIntelliJColors.current.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            PopupListRow(selected = false, onClick = {
                open = false
                onSteer()
            }) {
                Text(action, color = LocalIntelliJColors.current.textPrimary)
            }
        }
    }
}

/** Legacy agents expose individual selectors. Keep them behind one visible trigger in narrow docks. */
@Composable
private fun CompactComposerOptions(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    iconOnly: Boolean,
) {
    var open by remember(state.workspacePath, state.activeRecordId) { mutableStateOf(false) }
    var anchorHeight by remember { mutableStateOf(0) }
    Box(Modifier.onSizeChanged { anchorHeight = it.height }) {
        if (iconOnly) {
            ToolWindowTooltip("Composer options") {
                IconActionButton(Icons.Default.Tune, "Composer options", { open = true }, expanded = open)
            }
        } else {
            IntelliJButton(
                text = "Options",
                onClick = { open = true },
                style = ButtonStyle.SECONDARY,
                modifier = Modifier.semantics { contentDescription = "Composer options" },
            )
        }
        PopupChromeMenu(expanded = open, onDismissRequest = { open = false }, offsetY = anchorHeight) {
            Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text("Composer options", color = LocalIntelliJColors.current.textSecondary)
                ComposerPickers(state, dispatch)
            }
        }
    }
}

@Composable
private fun ComposerPickers(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
) {
    if (state.agent != null) {
        AgentPickerChip(state, dispatch)
    }
    if (state.configOptions == null && state.mode != null) {
        ModePickerChip(state, dispatch)
    }
    if (state.configOptions == null && state.availableModels.isNotEmpty()) {
        state.modelOption()?.let { SessionPickerChip(state, it, dispatch, header = false) }
    }
}

@Composable
private fun AddContextMenuButton(
    availability: AgentEditorAvailability,
    input: String,
    imageAttachmentsSupported: Boolean,
    workspacePath: String,
    dispatch: (AgentIntent) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    val menuScope = rememberCoroutineScope()
    val colors = LocalIntelliJColors.current
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        IconActionButton(
            icon = Icons.Default.Add,
            label = "Add context",
            onClick = { open = true },
            expanded = open,
        )
        PopupChromeMenu(
            expanded = open,
            onDismissRequest = { open = false },
            offsetY = anchorHeightPx,
        ) {
            editorSuggestions(availability).forEach { option ->
                PopupListRow(
                    selected = false,
                    height = Dimensions.popupRowHeightCompact.dp,
                    onClick = {
                        open = false
                        dispatch(option.intent)
                    },
                ) {
                    Text(option.title, color = colors.textPrimary, fontSize = 12.sp)
                }
            }
            if (availability != AgentEditorAvailability.SELECTION) {
                Text(
                    if (availability == AgentEditorAvailability.NONE) {
                        "Open a file in this checkout to attach it."
                    } else {
                        "Select text to attach a selection."
                    },
                    color = colors.textSecondary,
                    modifier = Modifier.padding(Spacing.sm.dp),
                    fontSize = 11.sp,
                )
            }
            PopupListRow(
                selected = false,
                height = Dimensions.popupRowHeightCompact.dp,
                onClick = {
                    open = false
                    val next = if (input.isEmpty() || input.endsWith(" ")) "$input@" else "$input @"
                    dispatch(AgentIntent.SetComposerInput(next))
                },
            ) {
                Text("Mention file or folder (@)", color = colors.textPrimary, fontSize = 12.sp)
            }
            if (imageAttachmentsSupported) {
                PopupListRow(
                    selected = false,
                    height = Dimensions.popupRowHeightCompact.dp,
                    onClick = {
                        open = false
                        menuScope.launch {
                            val selected = withContext(Dispatchers.IO) { pickImageAttachmentFile(workspacePath) }
                            if (selected != null) {
                                val loaded = withContext(Dispatchers.IO) { readImageAttachmentFile(selected) }
                                loaded.fold(
                                    onSuccess = { image ->
                                        dispatch(
                                            AgentIntent.AttachImage(
                                                label = image.label,
                                                mimeType = image.mimeType,
                                                base64Data = image.base64Data,
                                                byteSize = image.byteSize,
                                            ),
                                        )
                                    },
                                    onFailure = { error ->
                                        dispatch(
                                            AgentIntent.ReportImageError(
                                                error.message ?: "Could not attach image.",
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    },
                ) {
                    Text("Attach image…", color = colors.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ContextTriggerChip(
    compact: Boolean,
    attachmentCount: Int,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Row(
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(colors.background)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape)
                .semantics { contentDescription = "Inspect next message context" }
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Description,
            contentDescription = null,
            tint = if (attachmentCount > 0) colors.accent else colors.textMuted,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
        if (!compact || attachmentCount > 0) {
            Text(
                text =
                    if (compact) {
                        attachmentCount.toString()
                    } else if (attachmentCount >
                        0
                    ) {
                        "Context ($attachmentCount)"
                    } else {
                        "Context"
                    },
                color = colors.textPrimary,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
    }
}

private data class ComposerSuggestion(
    val title: String,
    val detail: String?,
    val intent: AgentIntent,
    val folder: Boolean = false,
)

private fun editorSuggestions(availability: AgentEditorAvailability): List<ComposerSuggestion> =
    buildList {
        if (availability != AgentEditorAvailability.NONE) {
            add(ComposerSuggestion("Current file", "Attach the open file", AgentIntent.AttachCurrentFile))
        }
        if (availability == AgentEditorAvailability.SELECTION) {
            add(ComposerSuggestion("Current selection", "Attach the selected text", AgentIntent.AttachCurrentSelection))
        }
    }

private fun composerSuggestions(
    input: String,
    state: AgentUiState,
): List<ComposerSuggestion> {
    val mention = mentionQuery(input)
    if (mention != null) {
        if (input != state.composerInput) return emptyList()
        return mentionSuggestions(input, mention, state)
    }
    val query = slashCommandQuery(input) ?: return emptyList()
    return slashCommands(state.commands)
        .filter { it.name.startsWith(query, ignoreCase = true) }
        .map { ComposerSuggestion("/${it.name}", it.description, AgentIntent.SetComposerInput("/${it.name} ")) }
}

private fun mentionSuggestions(
    input: String,
    query: String,
    state: AgentUiState,
): List<ComposerSuggestion> =
    buildList {
        for (match in state.mentionFiles) {
            val attach = AgentIntent.AttachMention(match.path, match.label)
            when {
                !match.path.endsWith('/') -> {
                    add(ComposerSuggestion(match.label, match.path, attach))
                }

                match.path == query -> {
                    add(ComposerSuggestion("Attach this folder", match.path, attach, folder = true))
                    val parent = query.take(query.lastIndexOf('/', query.lastIndex - 1) + 1)
                    val up = AgentIntent.SetComposerInput(browseMentionInput(input, parent))
                    add(ComposerSuggestion("Parent folder", parent.ifEmpty { "/" }, up, folder = true))
                }

                else -> {
                    val open = AgentIntent.SetComposerInput(browseMentionInput(input, match.path))
                    add(ComposerSuggestion(match.label, "Browse", open, folder = true))
                }
            }
        }
        if ('/' !in query && state.mentionFiles.isNotEmpty()) addAll(editorSuggestions(state.editorAvailability))
    }

@Composable
private fun ComposerSuggestions(
    suggestions: List<ComposerSuggestion>,
    highlightedIndex: Int,
    message: String?,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val list = rememberLazyListState()
    val height = Dimensions.popupRowHeightCompact.dp
    LaunchedEffect(highlightedIndex, suggestions) {
        if (suggestions.isNotEmpty()) list.revealSelection(highlightedIndex)
    }
    LazyColumn(
        state = list,
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(Dimensions.dividerThickness.dp, colors.border, shape)
                .heightIn(max = Dimensions.popupListMaxHeight.dp),
    ) {
        items(suggestions.size) { index ->
            val suggestion = suggestions[index]
            PopupListRow(
                selected = index == highlightedIndex,
                modifier = Modifier.semantics { selected = index == highlightedIndex },
                height = height,
                onClick = { dispatch(suggestion.intent) },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                if (suggestion.folder) {
                    MentionFolderIcon()
                } else if (suggestion.intent is AgentIntent.AttachMention) {
                    FileBadge(suggestion.title)
                }
                Text(
                    text = suggestion.title,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                suggestion.detail?.let {
                    Text(
                        it,
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (message != null) {
            item {
                Text(
                    message,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(Spacing.sm.dp),
                )
            }
        }
    }
}

@Composable
private fun MentionFolderIcon() {
    Icon(
        Icons.Default.Folder,
        contentDescription = null,
        tint = LocalIntelliJColors.current.iconFolder,
        modifier = Modifier.size(Dimensions.iconMd.dp),
    )
}

@Composable
private fun AttachmentRow(
    attachments: List<ComposerAttachment>,
    images: List<ComposerImageAttachment>,
    dispatch: (AgentIntent) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        attachments.forEach { attachment ->
            AttachmentChip(attachment) {
                dispatch(
                    AgentIntent.RemoveAttachment(
                        path = attachment.path,
                        selection = attachment.excerpt != null,
                    ),
                )
            }
        }
        images.forEach { image ->
            ImageAttachmentChip(image) {
                dispatch(AgentIntent.RemoveImage(image.id))
            }
        }
    }
}

@Composable
private fun ImageAttachmentChip(
    image: ComposerImageAttachment,
    onRemove: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val bitmap = rememberImageThumbnail(image.base64Data)
    val sizeLabel = formatImageByteSize(image.byteSize)
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(colors.background)
                .border(1.dp, colors.divider, RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(Dimensions.iconLg.dp).clip(RoundedCornerShape(3.dp)),
            )
        } else {
            Icon(
                imageVector = Icons.Default.Image,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(Dimensions.iconLg.dp),
            )
        }
        Text(
            text = "${image.label} · $sizeLabel",
            color = colors.textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
        )
        Box(
            modifier =
                Modifier
                    .size(Dimensions.toolbarIcon.dp)
                    .agentFocusRing(CircleShape)
                    .clip(CircleShape)
                    .semantics { contentDescription = "Remove ${image.label}" }
                    .clickable(role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
    }
}

@Composable
private fun AttachmentChip(
    attachment: ComposerAttachment,
    onRemove: () -> Unit,
) {
    val name = chipLabel(attachment)
    Row(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .background(LocalIntelliJColors.current.background)
                .border(
                    1.dp,
                    LocalIntelliJColors.current.divider,
                    RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                ).padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (attachment.isDirectory) MentionFolderIcon() else FileBadge(attachment.label)
        Text(name, color = LocalIntelliJColors.current.textSecondary, fontSize = 11.sp, maxLines = 1)
        Box(
            modifier =
                Modifier
                    .size(Dimensions.toolbarIcon.dp)
                    .agentFocusRing(CircleShape)
                    .clip(CircleShape)
                    .semantics { contentDescription = "Remove $name" }
                    .clickable(role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
    }
}

@Composable
private fun AgentPickerChip(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
) {
    val agent = state.agent ?: return
    var open by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    val sections = splitAgentMenu(state.agentMenu)
    val ready = sections.first
    val blocked = sections.second
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
        Row(
            modifier =
                Modifier
                    .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                    .agentFocusRing(shape)
                    .clip(shape)
                    .background(LocalIntelliJColors.current.background)
                    .border(1.dp, LocalIntelliJColors.current.agentCardBorder, shape)
                    .semantics {
                        contentDescription = "Agent: ${agent.name}"
                        stateDescription = if (open) "Expanded" else "Collapsed"
                    }.clickable(role = Role.DropdownList) {
                        dispatch(AgentIntent.RefreshAgents)
                        open = true
                    }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp + 2.dp),
        ) {
            Text(agent.name, color = LocalIntelliJColors.current.textPrimary, fontSize = 11.sp)
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
        PopupChromeMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(Dimensions.popupCompletionWidth.dp),
            offsetY = anchorHeightPx,
        ) {
            ready.forEach { row -> AgentMenuEntry(row, agent.id, dispatch) { open = false } }
            if (ready.isNotEmpty() && blocked.isNotEmpty()) {
                HorizontalDivider(
                    thickness = Dimensions.dividerThickness.dp,
                    color = LocalIntelliJColors.current.border,
                )
            }
            blocked.forEach { row -> AgentMenuEntry(row, agent.id, dispatch) { open = false } }
            Text(
                text = AGENT_SCAN_FOOTER,
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 11.sp,
                modifier =
                    Modifier.padding(
                        horizontal = Spacing.sm.dp,
                        vertical = Spacing.xs.dp,
                    ),
            )
        }
    }
}

@Composable
private fun AgentMenuEntry(
    row: AgentMenuRow,
    activeId: String,
    dispatch: (AgentIntent) -> Unit,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val nameColor = if (row.selectable) colors.textPrimary else colors.textMuted
    val detailColor = if (row.warning) colors.warning else colors.textMuted
    PopupListRow(
        selected = row.selectable && row.id == activeId,
        height = (Dimensions.popupRowHeight + Dimensions.popupRowHeightCompact).dp,
        onClick = {
            if (row.selectable) {
                dispatch(AgentIntent.SelectAgent(row.id))
                close()
            }
        },
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.name,
                color = nameColor,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = row.detail,
                color = detailColor,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModePickerChip(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
) {
    val mode = state.mode ?: return
    var open by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    val canSwitch = state.availableModes.size > 1
    Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
        val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
        Row(
            modifier =
                Modifier
                    .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                    .agentFocusRing(shape)
                    .clip(shape)
                    .background(LocalIntelliJColors.current.background)
                    .border(1.dp, LocalIntelliJColors.current.agentCardBorder, shape)
                    .semantics {
                        contentDescription = "Session mode: ${mode.name}"
                        stateDescription = if (open) "Expanded" else "Collapsed"
                    }.clickable(enabled = canSwitch, role = Role.DropdownList) { open = true }
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp + 2.dp),
        ) {
            Text(mode.name, color = LocalIntelliJColors.current.textPrimary, fontSize = 11.sp)
            if (canSwitch) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textMuted,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
        }
        PopupChromeMenu(
            expanded = open,
            onDismissRequest = { open = false },
            offsetY = anchorHeightPx,
        ) {
            state.availableModes.forEach { option ->
                PopupListRow(
                    selected = option.id == mode.id,
                    height = Dimensions.popupRowHeightCompact.dp,
                    onClick = {
                        dispatch(AgentIntent.SetMode(option.id))
                        open = false
                    },
                ) {
                    Text(option.name, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun FullAccessStatusChip(
    active: Boolean,
    onDisable: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val toneColor = if (active) colors.warning else colors.textSecondary
    val fill = if (active) colors.warning.copy(alpha = FULL_ACCESS_CHIP_BG_ALPHA) else colors.surfaceContainer
    val borderColor = if (active) colors.warning else colors.agentCardBorder
    val label = if (active) "Full access" else "Full access (Plan)"
    Row(
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(fill)
                .border(1.dp, borderColor, shape)
                .clickable(role = Role.Button, onClick = onDisable)
                .semantics {
                    contentDescription = "Disable full access"
                    stateDescription = if (active) "Active" else "Paused in Plan mode"
                }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        StatusDot(toneColor)
        Text(
            text = label,
            color = toneColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FullAccessConfirmDialog(
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    DialogOverlay(isVisible = true, onDismiss = onCancel) {
        DialogContainer(modifier = Modifier.width(CONFIRM_DIALOG_WIDTH.dp)) {
            val cancel = remember { FocusRequester() }
            LaunchedEffect(Unit) { cancel.requestFocus() }
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(
                    text = "Enable Full access?",
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(Spacing.sm.dp))
                Text(
                    text =
                        "Tools and IDE MCP actions run without asking until you turn this off or close the project. " +
                            "This includes file reads, edits, shell commands and web requests. Supported agents " +
                            "are also switched to their native full-access mode while enabled.",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(Spacing.sm.dp))
                Text(
                    text =
                        "Unsaved editor protection, workspace file guards, Plan mode, and agent questions " +
                            "remain active.",
                    color = colors.textMuted,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(Spacing.md.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                IntelliJButton(
                    text = "Cancel",
                    onClick = onCancel,
                    modifier = Modifier.focusRequester(cancel),
                    style = ButtonStyle.SECONDARY,
                )
                IntelliJButton(
                    text = "Enable Full access",
                    onClick = onConfirm,
                    style = ButtonStyle.DANGER,
                )
            }
        }
    }
}

/** Asks what to do with the running agent before the surface leaves its conversation. */
@Composable
private fun AgentSwitchPromptDialog(
    opensSavedConversation: Boolean,
    worktreeAvailable: Boolean,
    onCancel: () -> Unit,
    onStopAndSwitch: () -> Unit,
    onSwitchInWorktree: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    DialogOverlay(isVisible = true, onDismiss = onCancel) {
        DialogContainer(modifier = Modifier.width(Dimensions.dialogMinWidth.dp)) {
            Column(modifier = Modifier.padding(Spacing.lg.dp)) {
                Text(
                    text = "Agent is still working",
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(Spacing.sm.dp))
                Text(
                    text =
                        (if (opensSavedConversation) "Opening another conversation" else "A new chat here") +
                            " stops the agent in this one. Its messages are saved to History, but the " +
                            "running task is cut short.",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                )
                if (worktreeAvailable) {
                    Spacer(Modifier.height(Spacing.sm.dp))
                    Text(
                        text = "A separate worktree lets both agents run at the same time.",
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(Spacing.lg.dp))
                // Wraps rather than clips when the three choices do not fit one line.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    IntelliJButton(text = "Cancel", onClick = onCancel, style = ButtonStyle.SECONDARY)
                    IntelliJButton(text = "Stop and switch", onClick = onStopAndSwitch, style = ButtonStyle.DANGER)
                    if (worktreeAvailable) {
                        IntelliJButton(
                            text = "Start in worktree",
                            onClick = onSwitchInWorktree,
                            style = ButtonStyle.PRIMARY,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun subtitleColor(state: AgentUiState): Color =
    if (state.connection == AgentConnection.ERROR) {
        LocalIntelliJColors.current.error
    } else {
        LocalIntelliJColors.current.textMuted
    }

/**
 * Session list. Each row shows the title, a status, a relative time, and the
 * diff line counts. Clicking a row restores that conversation. The trailing
 * icon asks the host to delete it.
 *
 * @param now Clock used for the relative time, so tests can pin it.
 */
@Composable
internal fun AgentHistoryPopup(
    rows: List<SessionListRow>,
    offsetY: Int,
    onRestore: (String) -> Unit,
    onDeleteRequest: (SessionListRow) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    onPin: (String, Boolean) -> Unit = { _, _ -> },
    onArchive: (String, Boolean) -> Unit = { _, _ -> },
    historyAgent: AgentOption? = null,
    providerHistory: ExternalHistory? = null,
    workspace: String = "",
    historyError: String? = null,
    dispatch: (AgentIntent) -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var archived by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val external = providerHistory?.rows?.filter { it.title.contains(query.trim(), ignoreCase = true) }.orEmpty()
    var deleting by remember(providerHistory) { mutableStateOf<ExternalSession?>(null) }
    val visibleRows = remember(rows, query, archived) { filterSessionRows(rows, query, archived) }
    val colors = LocalIntelliJColors.current
    PopupChromeMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        modifier = modifier.width(Dimensions.popupListWidth.dp),
        offsetY = offsetY,
    ) {
        IntelliJTextField(
            value = query,
            onValueChange = { query = it },
            placeholder =
                if (providerHistory ==
                    null
                ) {
                    "Search tasks and conversations"
                } else {
                    "Search loaded ${providerHistory.agent.name} titles"
                },
            modifier = Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            inputModifier =
                Modifier
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = "Search tasks" }
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                            if (providerHistory == null) {
                                visibleRows.firstOrNull()?.let { onRestore(it.id) }
                            } else if (providerHistory.progress == null && providerHistory.canLoad &&
                                deleting == null
                            ) {
                                external.firstOrNull()?.takeUnless { it.id == providerHistory.activeId }?.let {
                                    dispatch(AgentIntent.ResumeExternal(providerHistory.agent.id, it.id))
                                }
                            }
                            true
                        } else {
                            false
                        }
                    },
        )
        val tabContainerShape = RoundedCornerShape(Dimensions.cornerRadius.dp)
        Row(
            modifier =
                Modifier
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp)
                    .clip(tabContainerShape)
                    .background(colors.surface)
                    .border(Dimensions.dividerThickness.dp, colors.divider, tabContainerShape)
                    .padding(Spacing.xxs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            HistoryFilterTab("Recent", selected = providerHistory == null && !archived) {
                if (providerHistory != null) dispatch(AgentIntent.ShowLocalHistory)
                archived = false
            }
            HistoryFilterTab("Archived", selected = providerHistory == null && archived) {
                if (providerHistory != null) dispatch(AgentIntent.ShowLocalHistory)
                archived = true
            }
            if (historyAgent != null) {
                HistoryFilterTab(historyAgent.name, selected = providerHistory != null) {
                    if (providerHistory == null) dispatch(AgentIntent.BrowseExternal(historyAgent.id))
                }
            }
        }
        if (historyError != null && providerHistory == null) {
            Text(historyError, color = colors.error, fontSize = 12.sp, modifier = Modifier.padding(Spacing.sm.dp))
        }
        if (providerHistory != null) {
            ExternalHistoryList(providerHistory, external, workspace, now, deleting, { deleting = it }, dispatch)
        } else if (visibleRows.isEmpty()) {
            Text(
                text =
                    when {
                        query.isNotBlank() -> "No matching tasks."
                        archived -> "No archived tasks."
                        rows.isEmpty() -> "No saved sessions yet."
                        else -> "No recent tasks."
                    },
                color = colors.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
            )
        } else {
            for (row in visibleRows) {
                SessionListPopupRow(row, now, onRestore, onDeleteRequest, onPin, onArchive)
            }
        }
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
}

@Composable
private fun HistoryFilterTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Box(
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(if (selected) colors.treeSelectionBackground else Color.Transparent)
                .semantics {
                    this.selected = selected
                    role = Role.Tab
                }.clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun SessionListPopupRow(
    row: SessionListRow,
    now: Long,
    onRestore: (String) -> Unit,
    onDeleteRequest: (SessionListRow) -> Unit,
    onPin: (String, Boolean) -> Unit,
    onArchive: (String, Boolean) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    PopupListRow(
        selected = row.current,
        height = (Dimensions.popupRowHeight + Dimensions.popupRowHeightCompact).dp,
        onClick = { onRestore(row.id) },
    ) {
        StatusDot(SessionStatusColor(row.status))
        Column(modifier = Modifier.weight(1f).padding(horizontal = Spacing.sm.dp)) {
            Text(
                text = row.title,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = if (row.current) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    "${sessionStatusLabel(row.status)} · ${relativeSessionTime(row.savedAtEpochMillis, now)}" +
                        if (row.hasDraft) " · Draft" else "",
                color = if (row.current) colors.textSecondary else colors.textMuted,
                fontSize = 10.sp,
                maxLines = 1,
            )
        }
        if (sessionDiffCountLabel(row.addedLines, row.removedLines) != null) {
            Text(
                text = coloredDiffCountText(row.addedLines, row.removedLines),
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier.padding(end = Spacing.xs.dp),
            )
        }
        IconButton(
            onClick = { onPin(row.id, !row.pinned) },
            modifier = Modifier.size(Dimensions.toolbarIcon.dp).agentFocusRing(CircleShape),
        ) {
            Icon(
                Icons.Default.PushPin,
                contentDescription = if (row.pinned) "Unpin task" else "Pin task",
                tint = if (row.pinned) colors.accent else colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
        IconButton(
            onClick = { onArchive(row.id, !row.archived) },
            modifier = Modifier.size(Dimensions.toolbarIcon.dp).agentFocusRing(CircleShape),
        ) {
            Icon(
                if (row.archived) Icons.Default.Unarchive else Icons.Default.Archive,
                contentDescription = if (row.archived) "Unarchive task" else "Archive task",
                tint = colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
        IconButton(
            onClick = { onDeleteRequest(row) },
            modifier = Modifier.size(Dimensions.toolbarIcon.dp).agentFocusRing(CircleShape),
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Delete session",
                tint = colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
    }
}

@Composable
private fun SessionStatusColor(status: AgentSessionStatus): Color {
    val colors = LocalIntelliJColors.current
    return when (status) {
        AgentSessionStatus.RUNNING -> colors.accent
        AgentSessionStatus.NEEDS_YOU, AgentSessionStatus.WAITING_APPROVAL -> colors.warning
        AgentSessionStatus.REVIEW_READY -> colors.accent
        AgentSessionStatus.INTERRUPTED -> colors.textSecondary
        AgentSessionStatus.FAILED -> colors.error
        AgentSessionStatus.IDLE -> colors.textMuted
    }
}
