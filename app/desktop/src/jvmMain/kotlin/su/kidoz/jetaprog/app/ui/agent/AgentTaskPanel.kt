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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.panels.FileBadge
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.util.Locale

private const val TASK_PANEL_WIDTH = 276
private const val USAGE_WARN_PERCENT = 80
private const val USAGE_CRITICAL_PERCENT = 95
private const val TOKENS_PER_K = 1_000L
private const val TOKENS_PER_M = 1_000_000L
private const val OVERRIDDEN_PERMISSION_ALPHA = 0.55f

/**
 * Perspective right-side task panel replacing the minimal session rail.
 *
 * Groups Changes, Usage/Notices/Compactions, and Permissions into collapsible sections
 * separated from the conversation by a 1dp divider seam.
 */
@Composable
internal fun AgentTaskPanel(
    state: AgentUiState,
    checks: List<AgentCheck>,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
    workspaceSwitcher: AgentWorkspaceSwitcherState? = null,
    workspaceSwitcherActions: AgentWorkspaceSwitcherActions? = null,
    onRequestEnableFullAccess: () -> Unit = { dispatch(AgentIntent.SetFullAccess(true)) },
) {
    val colors = LocalIntelliJColors.current
    var workspacesOpen by remember { mutableStateOf(true) }
    var changesOpen by remember { mutableStateOf(true) }
    var usageOpen by remember { mutableStateOf(true) }
    var permissionsOpen by remember { mutableStateOf(true) }

    Row(modifier = modifier.fillMaxHeight()) {
        Box(modifier = Modifier.width(Dimensions.dividerThickness.dp).fillMaxHeight().background(colors.divider))
        Column(
            modifier =
                Modifier
                    .width(TASK_PANEL_WIDTH.dp)
                    .fillMaxHeight()
                    .background(colors.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            if (workspaceSwitcher != null && workspaceSwitcherActions != null) {
                TaskPanelWorkspacesSection(
                    switcher = workspaceSwitcher,
                    actions = workspaceSwitcherActions,
                    expanded = workspacesOpen,
                    onToggle = { workspacesOpen = !workspacesOpen },
                )
                InlineDivider()
            }
            TaskPanelChangesSection(
                state = state,
                expanded = changesOpen,
                onToggle = { changesOpen = !changesOpen },
                dispatch = dispatch,
            )

            val hasTelemetry =
                state.telemetry.contextUsed != null ||
                    state.telemetry.usage != null ||
                    state.telemetry.noticeItems.isNotEmpty() ||
                    state.telemetry.compactions.isNotEmpty() ||
                    state.protocolIssues > 0
            if (hasTelemetry) {
                TaskPanelDivider()
                TaskPanelTelemetrySection(
                    state = state,
                    expanded = usageOpen,
                    onToggle = { usageOpen = !usageOpen },
                )
            }

            if (checks.isNotEmpty()) {
                TaskPanelDivider()
                TaskPanelChecksSummary(checks)
            }

            TaskPanelDivider()
            TaskPanelPermissionsSection(
                state = state,
                expanded = permissionsOpen,
                onToggle = { permissionsOpen = !permissionsOpen },
                dispatch = dispatch,
                onRequestEnableFullAccess = onRequestEnableFullAccess,
            )
            Spacer(Modifier.height(Spacing.sm.dp))
        }
    }
}

@Composable
private fun TaskPanelDivider() {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp)
                .height(Dimensions.dividerThickness.dp)
                .background(LocalIntelliJColors.current.divider),
    )
}

@Composable
private fun TaskPanelChangesSection(
    state: AgentUiState,
    expanded: Boolean,
    onToggle: () -> Unit,
    dispatch: (AgentIntent) -> Unit,
) {
    val changes = state.sessionChanges
    val totalAdded = changes.sumOf { it.added ?: 0 }
    val totalRemoved = changes.sumOf { it.removed ?: 0 }
    val deltaSummary = sessionDiffCountLabel(totalAdded, totalRemoved)
    DisclosureRow(
        label = "THIS SESSION",
        summary = deltaSummary ?: if (changes.isEmpty()) null else "${changes.size}",
        expanded = expanded,
        onToggle = onToggle,
        onClickLabel = "Show or hide session changes",
        labelColor = LocalIntelliJColors.current.textMuted,
        modifier = Modifier.padding(horizontal = Spacing.xs.dp),
    )
    if (!expanded) return
    if (changes.isEmpty()) {
        Text(
            text = "No changes yet",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
            changes.forEach { change ->
                TaskPanelChangeRow(
                    change = change,
                    onClick = { dispatch(AgentIntent.ShowReview) },
                )
            }
            val pending = changes.count { it.state == FileChangeState.PENDING }
            if (pending == 0) return@Column
            Text(
                text = if (pending == 1) "1 file needs review" else "$pending files need review",
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = Spacing.md.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                PillButton(
                    text = "Keep all",
                    icon = null,
                    background = LocalIntelliJColors.current.buttonBackground,
                    foreground = LocalIntelliJColors.current.textPrimary,
                    onClick = { dispatch(AgentIntent.AcceptAll) },
                    bordered = true,
                )
                PillButton(
                    text = "Revert all",
                    icon = null,
                    background = LocalIntelliJColors.current.surface,
                    foreground = LocalIntelliJColors.current.textSecondary,
                    onClick = { dispatch(AgentIntent.RevertAll) },
                    bordered = true,
                )
            }
        }
    }
}

@Composable
private fun TaskPanelChangeRow(
    change: SessionFileChange,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val (stateIcon, stateTint, stateLabel) =
        when (change.state) {
            FileChangeState.ACCEPTED, FileChangeState.REVIEWED -> {
                Triple(Icons.Default.CheckCircle, colors.success, "Kept")
            }

            FileChangeState.REJECTED -> {
                Triple(Icons.Default.Close, colors.textMuted, "Reverted")
            }

            FileChangeState.PENDING, FileChangeState.EDITING -> {
                Triple(Icons.Default.RadioButtonUnchecked, colors.accent, "Pending")
            }
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimensions.treeNodeHeight.dp)
                .background(if (hovered) colors.treeHoverBackground else Color.Transparent)
                .hoverable(interactionSource)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        FileBadge(change.name)
        Text(
            text = change.name,
            color = colors.textPrimary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if ((change.added ?: 0) > 0) {
            Text("+${change.added}", color = colors.diffAddedGutter, fontSize = 11.sp)
        }
        if ((change.removed ?: 0) > 0) {
            Text("−${change.removed}", color = colors.diffRemovedText, fontSize = 11.sp)
        }
        Icon(
            imageVector = stateIcon,
            contentDescription = stateLabel,
            tint = stateTint,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
    }
}

@Composable
private fun TaskPanelChecksSummary(checks: List<AgentCheck>) {
    val summary = checkSummary(checks)
    val tone = checkStatusTone(checks)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimensions.popupRowHeight.dp)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            text = "EVIDENCE",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        StatusChip(text = "$summary (${checks.size})", tone = tone)
    }
}

@Composable
internal fun TaskPanelTelemetrySection(
    state: AgentUiState,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val telemetry = state.telemetry
    val compactUsage = formatCompactUsage(telemetry)
    DisclosureRow(
        label = "USAGE",
        summary = compactUsage,
        expanded = expanded,
        onToggle = onToggle,
        onClickLabel = "Show or hide usage and telemetry",
        labelColor = colors.textMuted,
        modifier = Modifier.padding(horizontal = Spacing.xs.dp),
    )
    if (!expanded) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (telemetry.contextUsed != null && telemetry.contextSize != null && telemetry.contextSize > 0L) {
            ContextUsageMeter(
                used = telemetry.contextUsed,
                size = telemetry.contextSize,
                cost = telemetry.cost,
            )
        } else if (telemetry.usage != null) {
            Text(telemetry.usage, color = colors.textSecondary, fontSize = 11.sp)
        }
        if (state.protocolIssues > 0) {
            StatusChip(
                text = "${state.protocolIssues} protocol issue${if (state.protocolIssues == 1) "" else "s"}",
                tone = StatusTone.WARNING,
            )
        }
        telemetry.compactions.lastOrNull()?.let { compaction ->
            val tone =
                when (compaction.status.lowercase(Locale.ROOT)) {
                    "completed" -> StatusTone.SUCCESS
                    "failed", "error" -> StatusTone.ERROR
                    else -> StatusTone.ACCENT
                }
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    StatusDot(tone.color())
                    Text(
                        "Compaction · ${compaction.status}",
                        color = colors.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (compaction.summary.isNotBlank()) {
                    Text(
                        compaction.summary,
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                compaction.error?.let { err ->
                    Text(err, color = colors.error, fontSize = 11.sp)
                }
            }
        }
        if (telemetry.noticeItems.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                telemetry.noticeItems.takeLast(3).asReversed().forEach { notice ->
                    NoticeItemCard(notice)
                }
            }
        }
    }
}

/** Compact token-usage bar and optional session cost. */
@Composable
internal fun ContextUsageMeter(
    used: Long,
    size: Long,
    cost: AgentCost?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val ratio = (used.toFloat() / size.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
    val percent = (ratio * 100f).toInt()
    val barColor =
        when {
            percent >= USAGE_CRITICAL_PERCENT -> colors.error
            percent >= USAGE_WARN_PERCENT -> colors.warning
            else -> colors.accent
        }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${formatTokenCount(used)} / ${formatTokenCount(size)}",
                color = colors.textPrimary,
                fontSize = 11.sp,
            )
            Text(
                text = "$percent%",
                color = barColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Spacing.xs.dp)
                    .clip(RoundedCornerShape(Spacing.xxs.dp))
                    .background(colors.divider),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .background(barColor),
            )
        }
        cost?.let { c ->
            Text(
                text = "Cost · ${formatCost(c)}",
                color = colors.textMuted,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun NoticeItemCard(notice: AgentNotice) {
    val colors = LocalIntelliJColors.current
    val tone =
        when (notice.severity.lowercase(Locale.ROOT)) {
            "error", "critical" -> StatusTone.ERROR
            "warning", "warn" -> StatusTone.WARNING
            "success" -> StatusTone.SUCCESS
            else -> StatusTone.ACCENT
        }
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.toolCardBackground)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape)
                .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            StatusDot(tone.color())
            Text(
                text = notice.title,
                color = colors.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        notice.description?.takeIf { it.isNotBlank() }?.let { desc ->
            Text(
                text = desc,
                color = colors.textSecondary,
                fontSize = 11.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun TaskPanelPermissionsSection(
    state: AgentUiState,
    expanded: Boolean,
    onToggle: () -> Unit,
    dispatch: (AgentIntent) -> Unit,
    onRequestEnableFullAccess: () -> Unit = { dispatch(AgentIntent.SetFullAccess(true)) },
) {
    val trailingBadge: (@Composable () -> Unit)? =
        if (state.fullAccess) {
            {
                StatusChip(
                    text = if (state.effectiveFullAccess) "Full access" else "Plan",
                    tone = if (state.effectiveFullAccess) StatusTone.WARNING else StatusTone.NEUTRAL,
                    fontSize = 10.sp,
                )
            }
        } else {
            null
        }
    DisclosureRow(
        label = "PERMISSIONS",
        expanded = expanded,
        onToggle = onToggle,
        onClickLabel = "Show or hide permissions",
        trailing = trailingBadge,
        labelColor = LocalIntelliJColors.current.textMuted,
        modifier = Modifier.padding(horizontal = Spacing.xs.dp),
    )
    if (!expanded) return
    AgentFullAccessRow(
        state = state,
        onRequestEnable = onRequestEnableFullAccess,
        onDisable = { dispatch(AgentIntent.SetFullAccess(false)) },
    )
    val granularEnabled = !state.effectiveFullAccess
    if (!granularEnabled) {
        Text(
            text = "Overridden by Full access",
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 10.5.sp,
            modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xxs.dp),
        )
    }
    AgentPermissionRow(PermissionKind.READ, "Read files", state, dispatch, enabled = granularEnabled)
    AgentPermissionRow(PermissionKind.EDIT, "Edit files", state, dispatch, enabled = granularEnabled)
    AgentPermissionRow(PermissionKind.RUN, "Run commands", state, dispatch, enabled = granularEnabled)
}

/** Shared Full Access toggle row for both the perspective task panel and docked overflow menu. */
@Composable
internal fun AgentFullAccessRow(
    state: AgentUiState,
    onRequestEnable: () -> Unit,
    onDisable: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val pausedInPlan = state.fullAccess && !state.effectiveFullAccess
    val subtitle =
        when {
            pausedInPlan -> "Paused in Plan mode"
            state.fullAccess -> "Auto-approving all tools & MCP"
            else -> "Auto-approve all tools & MCP"
        }
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimensions.popupRowHeight.dp)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xxs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Full access",
                color = if (state.effectiveFullAccess) colors.warning else colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = if (state.fullAccess) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IntelliJCheckbox(
            checked = state.fullAccess,
            onCheckedChange = { checked ->
                if (checked) onRequestEnable() else onDisable()
            },
            modifier =
                Modifier
                    .agentFocusRing(shape)
                    .padding(horizontal = Spacing.xs.dp)
                    .semantics {
                        contentDescription = "Full access"
                        role = Role.Checkbox
                        toggleableState = ToggleableState(state.fullAccess)
                        stateDescription =
                            when {
                                pausedInPlan -> "Paused in Plan mode"
                                state.fullAccess -> "Enabled"
                                else -> "Disabled"
                            }
                    },
        )
    }
}

/** Shared permission policy row for both the perspective task panel and docked overflow menu. */
@Composable
internal fun AgentPermissionRow(
    kind: PermissionKind,
    label: String,
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    enabled: Boolean = true,
) {
    val policy = state.permissions[kind] ?: PermissionPolicy.ASK
    var open by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimensions.popupRowHeight.dp)
                .alpha(if (enabled) 1f else OVERRIDDEN_PERMISSION_ALPHA)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(label, color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Box(modifier = Modifier.onSizeChanged { anchorHeightPx = it.height }) {
            val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
            val policyColor =
                when (policy) {
                    PermissionPolicy.AUTO -> LocalIntelliJColors.current.success
                    PermissionPolicy.ASK -> LocalIntelliJColors.current.accent
                    PermissionPolicy.NEVER -> LocalIntelliJColors.current.textMuted
                }
            Row(
                modifier =
                    Modifier
                        .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                        .agentFocusRing(shape)
                        .clip(shape)
                        .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                        .semantics {
                            contentDescription = "$label permission"
                            stateDescription = "${permissionPolicyDisplayLabel(policy)} policy"
                        }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                Text(permissionPolicyDisplayLabel(policy), color = policyColor, fontSize = 11.sp)
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textMuted,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
            PopupChromeMenu(
                expanded = open && enabled,
                onDismissRequest = { open = false },
                offsetY = anchorHeightPx,
            ) {
                PermissionPolicy.entries.forEach { option ->
                    PopupListRow(
                        selected = option == policy,
                        height = Dimensions.popupRowHeightCompact.dp,
                        modifier =
                            Modifier.semantics {
                                contentDescription = "$label permission: ${permissionPolicyDisplayLabel(option)}"
                                role = Role.RadioButton
                                selected = option == policy
                            },
                        onClick = {
                            dispatch(AgentIntent.SetPermission(kind, option))
                            open = false
                        },
                    ) {
                        Text(
                            permissionPolicyDisplayLabel(option),
                            color = LocalIntelliJColors.current.textPrimary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

internal fun permissionPolicyDisplayLabel(policy: PermissionPolicy): String =
    when (policy) {
        PermissionPolicy.ASK -> "Ask"
        PermissionPolicy.AUTO -> "Auto"
        PermissionPolicy.NEVER -> "Never"
    }

/** Compact `32k/200k` or percentage chip text when structured usage is present. */
internal fun formatCompactUsage(telemetry: AgentSessionTelemetry): String? {
    val used = telemetry.contextUsed ?: return null
    val size = telemetry.contextSize
    return if (size != null && size > 0L) {
        val percent = ((used.toDouble() / size.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        "${formatTokenCount(used)}/${formatTokenCount(size)} · $percent%"
    } else {
        formatTokenCount(used)
    }
}

internal fun formatTokenCount(tokens: Long): String =
    when {
        tokens >= TOKENS_PER_M -> String.format(Locale.US, "%.1fM", tokens / TOKENS_PER_M.toDouble())
        tokens >= TOKENS_PER_K -> String.format(Locale.US, "%.0fk", tokens / TOKENS_PER_K.toDouble())
        else -> tokens.toString()
    }

internal fun formatCost(cost: AgentCost): String =
    if (cost.currency.equals("USD", ignoreCase = true)) {
        String.format(Locale.US, "$%.3f", cost.amount)
    } else {
        String.format(Locale.US, "%.3f %s", cost.amount, cost.currency)
    }

internal fun checkStatusTone(checks: List<AgentCheck>): StatusTone =
    when (checkSummary(checks)) {
        CheckStatus.PASSED.label -> StatusTone.SUCCESS
        CheckStatus.FAILED.label -> StatusTone.ERROR
        CheckStatus.STALE.label, CheckStatus.UNVERIFIED.label -> StatusTone.WARNING
        CheckStatus.RUNNING.label -> StatusTone.ACCENT
        else -> StatusTone.NEUTRAL
    }
