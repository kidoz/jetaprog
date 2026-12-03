package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val WORKSPACE_SWITCHER_POPUP_WIDTH = 304

/**
 * Live status snapshot of one checkout (main working tree or linked Git worktree) for the
 * workspace switcher and perspective rail.
 *
 * @property checkout Whether this entry is the main checkout or a linked worktree.
 * @property label Short human label (`Main` or `Worktree`).
 * @property branch Active Git branch name for this checkout, if known.
 * @property path Absolute filesystem root of this checkout.
 * @property active Whether this checkout is currently displayed in the agent surface.
 * @property status Derived session lifecycle status.
 * @property statusLabel Concise status phrase shown on the checkout row.
 * @property title Conversation title, goal summary, or first prompt preview, if any.
 * @property pendingFiles Unreviewed agent-changed files in this checkout.
 * @property bringableFiles Undismissed worktree files eligible for `/bring` into main.
 * @property bringablePaths Relative paths eligible for `/bring`, used for the pre-bring summary card.
 * @property queuedCount Follow-up prompts queued in this checkout.
 * @property waitingForInput Whether an agent elicitation question is waiting on the user.
 * @property isRunning Whether this checkout currently has an active turn in flight.
 * @property activitySummary Short live context (pending command, question, active file, or error).
 */
@Immutable
public data class AgentCheckoutSummary(
    val checkout: AgentCheckout,
    val label: String,
    val branch: String? = null,
    val path: String = "",
    val active: Boolean = false,
    val status: AgentSessionStatus = AgentSessionStatus.IDLE,
    val statusLabel: String = "Idle",
    val title: String? = null,
    val pendingFiles: Int = 0,
    val bringableFiles: Int = 0,
    val bringablePaths: List<String> = emptyList(),
    val queuedCount: Int = 0,
    val waitingForInput: Boolean = false,
    val isRunning: Boolean = false,
    val activitySummary: String? = null,
) {
    /** Whether the user has an approval, question, or failure waiting in this checkout. */
    public val needsAttention: Boolean
        get() =
            waitingForInput ||
                status == AgentSessionStatus.WAITING_APPROVAL ||
                status == AgentSessionStatus.FAILED ||
                status == AgentSessionStatus.NEEDS_YOU
}

/**
 * Combined workspace switcher model spanning the main checkout and any open linked worktrees.
 *
 * @property main Summary of the main project checkout.
 * @property worktree Legacy single linked worktree summary; included in [worktrees] by default.
 * @property worktrees Summaries of all open linked Git worktrees.
 * @property isGitRepository Whether the project is a Git repository capable of creating worktrees.
 */
@Immutable
public data class AgentWorkspaceSwitcherState(
    val main: AgentCheckoutSummary,
    val worktree: AgentCheckoutSummary? = null,
    val worktrees: List<AgentCheckoutSummary> = listOfNotNull(worktree),
    val isGitRepository: Boolean = true,
) {
    /** All open linked Git worktrees, combining [worktrees] and legacy [worktree] without duplicates. */
    public val allWorktrees: List<AgentCheckoutSummary>
        get() = (worktrees + listOfNotNull(worktree)).distinctBy { it.path }

    /** The checkout currently shown in the agent surface. */
    public val active: AgentCheckoutSummary
        get() = allWorktrees.firstOrNull { it.active } ?: main

    /** All non-active checkouts (main and/or hidden worktrees). */
    public val backgrounds: List<AgentCheckoutSummary>
        get() = (listOf(main) + allWorktrees).filter { !it.active }

    /** Highest-priority background checkout, if any other checkout is open. */
    public val background: AgentCheckoutSummary?
        get() =
            backgrounds.maxByOrNull { other ->
                when {
                    other.status == AgentSessionStatus.WAITING_APPROVAL -> 5
                    other.waitingForInput -> 4
                    other.status == AgentSessionStatus.FAILED -> 3
                    other.isRunning -> 2
                    other.pendingFiles > 0 -> 1
                    else -> 0
                }
            }

    /** Whether a new worktree can be started right now. */
    public val canStartWorktree: Boolean
        get() = isGitRepository && !main.isRunning

    /** Whether [summary] can copy its changes back into main right now. */
    public fun canBring(summary: AgentCheckoutSummary): Boolean =
        summary.checkout == AgentCheckout.WORKTREE &&
            summary.bringableFiles > 0 &&
            !summary.isRunning &&
            !main.isRunning

    /** Whether the primary (or active) worktree can copy changes back into main right now. */
    public val canBringWorktreeChanges: Boolean
        get() = allWorktrees.any(::canBring)
}

/**
 * Actions supported by the workspace switcher controls.
 *
 * @property onSelectCheckout Switches the visible agent surface to [AgentCheckout.MAIN] or the primary worktree.
 * @property onSelectWorktree Switches the visible agent surface to the worktree at the given path.
 * @property onCreateWorktree Creates a linked Git worktree session from the main checkout.
 * @property onBringChanges Copies undismissed primary worktree files back into main for review.
 * @property onBringWorktreeChanges Copies undismissed files from the worktree at the given path back into main.
 * @property onReviewCheckout Switches to the checkout and opens its Review panel in one step.
 * @property onReviewWorktree Switches to the worktree at the given path and opens its Review panel.
 * @property onCloseWorktree Closes the open worktree session at the given path.
 */
@Immutable
public data class AgentWorkspaceSwitcherActions(
    val onSelectCheckout: (AgentCheckout) -> Unit,
    val onSelectWorktree: (String) -> Unit = { onSelectCheckout(AgentCheckout.WORKTREE) },
    val onCreateWorktree: () -> Unit = {},
    val onBringChanges: () -> Unit = {},
    val onBringWorktreeChanges: (String) -> Unit = { onBringChanges() },
    val onReviewCheckout: ((AgentCheckout) -> Unit)? = null,
    val onReviewWorktree: ((String) -> Unit)? = null,
    val onCloseWorktree: ((String) -> Unit)? = null,
)

/** Derives a pure [AgentCheckoutSummary] from one checkout's live [AgentUiState]. */
public fun checkoutSummary(
    checkout: AgentCheckout,
    state: AgentUiState,
    active: Boolean,
    branch: String? = null,
): AgentCheckoutSummary {
    val attention = agentAttention(state.turns, state.isStreaming, state.error, state.interrupted)
    val waitingForInput = state.questions.isNotEmpty() && attention.approval == null
    val statusLabel =
        when {
            waitingForInput -> "Waiting for input"
            state.connection == AgentConnection.ERROR -> "Connection failed"
            else -> sessionStatusLabel(attention.status)
        }
    val title =
        state.telemetry.title?.takeIf { it.isNotBlank() }
            ?: state.goal?.objective?.takeIf { it.isNotBlank() }
            ?: sessionTitle(state.turns)?.takeIf { it.isNotBlank() }
    val bringablePaths =
        if (checkout == AgentCheckout.WORKTREE) {
            bringableRelativePaths(state.workspacePath, state.turns)
        } else {
            emptyList()
        }
    val presenceDetail =
        state.presence?.let { presence ->
            presence.action + presence.fileName?.let { " · $it" }.orEmpty()
        }
    val activitySummary =
        when {
            attention.approval != null -> attention.approval.command ?: attention.approval.title
            waitingForInput -> state.questions.firstOrNull()?.message
            attention.failure != null -> attention.failure
            state.isStreaming -> presenceDetail
            else -> null
        }?.takeIf { it.isNotBlank() }
    return AgentCheckoutSummary(
        checkout = checkout,
        label = if (checkout == AgentCheckout.MAIN) "Main" else "Worktree",
        branch = branch?.takeIf { it.isNotBlank() },
        path = state.workspacePath,
        active = active,
        status = attention.status,
        statusLabel = statusLabel,
        title = title,
        pendingFiles = attention.pendingFiles,
        bringableFiles = bringablePaths.size,
        bringablePaths = bringablePaths,
        queuedCount = state.queuedPrompts.size,
        waitingForInput = waitingForInput,
        isRunning = state.isStreaming,
        activitySummary = activitySummary,
    )
}

internal fun checkoutStatusTone(summary: AgentCheckoutSummary): StatusTone =
    when {
        summary.status == AgentSessionStatus.FAILED -> StatusTone.ERROR
        summary.waitingForInput || summary.status == AgentSessionStatus.WAITING_APPROVAL -> StatusTone.WARNING
        summary.isRunning || summary.status == AgentSessionStatus.REVIEW_READY -> StatusTone.ACCENT
        else -> StatusTone.NEUTRAL
    }

/**
 * Compact header switcher chip showing the active checkout and any live background activity,
 * opening a popover listing both checkouts plus worktree creation and bring-back actions.
 */
@Composable
internal fun AgentCheckoutSwitcherChip(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    var menuOpen by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    val active = switcher.active
    val background = switcher.background
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    val backgroundAlertTone =
        background?.let { other ->
            when {
                other.needsAttention -> checkoutStatusTone(other)
                other.isRunning -> StatusTone.ACCENT
                other.pendingFiles > 0 -> StatusTone.ACCENT
                else -> null
            }
        }
    Box(modifier = modifier.onSizeChanged { anchorHeightPx = it.height }) {
        Row(
            modifier =
                Modifier
                    .heightIn(min = Dimensions.chipHeight.dp)
                    .agentFocusRing(shape)
                    .clip(shape)
                    .background(
                        if (active.checkout == AgentCheckout.WORKTREE) {
                            colors.accentSubtle.copy(alpha = 0.28f)
                        } else {
                            colors.surface
                        },
                    ).border(
                        Dimensions.dividerThickness.dp,
                        if (menuOpen || active.checkout == AgentCheckout.WORKTREE) colors.accent else colors.divider,
                        shape,
                    ).semantics {
                        contentDescription = "Switch workspace checkout"
                        stateDescription = active.label
                        role = Role.Button
                    }.clickable(role = Role.Button) { menuOpen = !menuOpen }
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                imageVector =
                    if (active.checkout == AgentCheckout.WORKTREE) {
                        Icons.Default.AccountTree
                    } else {
                        Icons.Default.Folder
                    },
                contentDescription = null,
                tint = if (active.checkout == AgentCheckout.WORKTREE) colors.accent else colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            Text(
                text = active.label,
                color = colors.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (backgroundAlertTone != null) {
                StatusDot(backgroundAlertTone.color())
            }
            if (background != null && background.pendingFiles > 0) {
                Text(
                    text = "${background.pendingFiles}",
                    color = colors.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
        }
        PopupChromeMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.width(WORKSPACE_SWITCHER_POPUP_WIDTH.dp),
            alignment = Alignment.TopEnd,
            offsetY = anchorHeightPx,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text(
                    text = "WORKSPACES",
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = Spacing.xs.dp),
                )
                WorkspaceSwitcherCards(
                    switcher = switcher,
                    actions =
                        AgentWorkspaceSwitcherActions(
                            onSelectCheckout = { target ->
                                menuOpen = false
                                actions.onSelectCheckout(target)
                            },
                            onSelectWorktree = { path ->
                                menuOpen = false
                                actions.onSelectWorktree(path)
                            },
                            onCreateWorktree = {
                                menuOpen = false
                                actions.onCreateWorktree()
                            },
                            onBringChanges = {
                                menuOpen = false
                                actions.onBringChanges()
                            },
                            onBringWorktreeChanges = { path ->
                                menuOpen = false
                                actions.onBringWorktreeChanges(path)
                            },
                            onCloseWorktree =
                                actions.onCloseWorktree?.let { close ->
                                    { path ->
                                        menuOpen = false
                                        close(path)
                                    }
                                },
                        ),
                )
            }
        }
    }
}

/**
 * Perspective task-panel section listing Main and linked Worktree checkouts side by side
 * with live status indicators, changed-file counts, and quick creation / bring-back actions.
 */
@Composable
internal fun TaskPanelWorkspacesSection(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val summary =
        if (switcher.allWorktrees.isNotEmpty()) {
            switcher.active.branch ?: switcher.active.label
        } else {
            switcher.main.branch ?: "Main"
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        DisclosureRow(
            label = "WORKSPACES",
            summary = summary,
            expanded = expanded,
            onToggle = onToggle,
            onClickLabel = "Show or hide workspace checkouts",
        )
        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                WorkspaceSwitcherCards(switcher = switcher, actions = actions)
            }
        }
    }
}

@Composable
private fun WorkspaceSwitcherCards(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
) {
    var previewingBringPath by remember(switcher.allWorktrees) { mutableStateOf<String?>(null) }

    CheckoutSwitcherCard(
        summary = switcher.main,
        onClick = { actions.onSelectCheckout(AgentCheckout.MAIN) },
    )
    switcher.allWorktrees.forEach { worktree ->
        CheckoutSwitcherCard(
            summary = worktree,
            onClick = { actions.onSelectWorktree(worktree.path) },
            onClose =
                actions.onCloseWorktree?.let { close ->
                    { close(worktree.path) }
                },
        )
        if (switcher.canBring(worktree)) {
            if (previewingBringPath == worktree.path && worktree.bringablePaths.isNotEmpty()) {
                BringSummaryCard(
                    worktreeBranch = worktree.branch,
                    mainBranch = switcher.main.branch,
                    paths = worktree.bringablePaths,
                    onConfirm = {
                        previewingBringPath = null
                        actions.onBringWorktreeChanges(worktree.path)
                    },
                    onCancel = { previewingBringPath = null },
                )
            } else {
                BringWorktreeActionRow(
                    fileCount = worktree.bringableFiles,
                    onClick = {
                        if (worktree.bringablePaths.isNotEmpty()) {
                            previewingBringPath = worktree.path
                        } else {
                            actions.onBringWorktreeChanges(worktree.path)
                        }
                    },
                )
            }
        }
    }
    StartWorktreeActionRow(
        enabled = switcher.canStartWorktree,
        isGitRepository = switcher.isGitRepository,
        mainRunning = switcher.main.isRunning,
        onClick = actions.onCreateWorktree,
    )
}

@Composable
private fun CheckoutSwitcherCard(
    summary: AgentCheckoutSummary,
    onClick: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val bg =
        when {
            summary.active -> colors.treeSelectionBackground.copy(alpha = 0.45f)
            hovered -> colors.treeHoverBackground
            else -> colors.toolCardBackground
        }
    val stroke = if (summary.active) colors.accent else colors.divider
    val tone = checkoutStatusTone(summary)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .agentFocusRing(shape)
                .clip(shape)
                .background(bg)
                .border(Dimensions.dividerThickness.dp, stroke, shape)
                .hoverable(interaction)
                .semantics {
                    contentDescription = "Switch to ${summary.label} checkout"
                    selected = summary.active
                    role = Role.Button
                }.clickable(role = Role.Button, onClick = onClick)
                .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                imageVector =
                    if (summary.checkout == AgentCheckout.WORKTREE) {
                        Icons.Default.AccountTree
                    } else {
                        Icons.Default.Folder
                    },
                contentDescription = null,
                tint = if (summary.active) colors.accent else colors.textSecondary,
                modifier = Modifier.size(Dimensions.iconSm.dp),
            )
            Text(
                text = summary.label,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            val branchName = summary.branch
            if (branchName != null) {
                Text(
                    text = branchName,
                    color = colors.textMuted,
                    fontSize = 10.5.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (summary.active) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Active checkout",
                    tint = colors.accent,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
            if (onClose != null && !summary.isRunning) {
                IconActionButton(
                    icon = Icons.Default.Close,
                    label = "Close ${summary.branch ?: summary.label} worktree",
                    onClick = onClose,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            StatusDot(tone.color())
            Text(
                text = summary.statusLabel,
                color = if (summary.needsAttention) tone.color() else colors.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (summary.pendingFiles > 0) {
                StatusChip(
                    text = "${summary.pendingFiles} ${if (summary.pendingFiles == 1) "file" else "files"}",
                    tone = StatusTone.ACCENT,
                    fontSize = 10.sp,
                )
            }
            if (summary.queuedCount > 0) {
                StatusChip(
                    text = "${summary.queuedCount} queued",
                    tone = StatusTone.NEUTRAL,
                    fontSize = 10.sp,
                )
            }
        }
        summary.title?.let { taskTitle ->
            Text(
                text = taskTitle,
                color = colors.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StartWorktreeActionRow(
    enabled: Boolean,
    isGitRepository: Boolean,
    mainRunning: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val subtitle =
        when {
            !isGitRepository -> "Open a Git repository to start a worktree"
            mainRunning -> "Finish the running task first"
            else -> "Run a second agent on a separate Git branch"
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .agentFocusRing(shape)
                .clip(shape)
                .background(colors.toolCardBackground)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape)
                .semantics {
                    contentDescription = "Start worktree session"
                    role = Role.Button
                }.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = null,
            tint = if (enabled) colors.accent else colors.textMuted,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "New worktree session",
                color = if (enabled) colors.textPrimary else colors.textMuted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 10.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BringWorktreeActionRow(
    fileCount: Int,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val label = "Bring changes to main ($fileCount)"
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .agentFocusRing(shape)
                .clip(shape)
                .background(colors.accentSubtle.copy(alpha = 0.25f))
                .border(Dimensions.dividerThickness.dp, colors.accent.copy(alpha = 0.6f), shape)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                }.clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp + 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.CompareArrows,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
        Text(
            text = label,
            color = colors.accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
