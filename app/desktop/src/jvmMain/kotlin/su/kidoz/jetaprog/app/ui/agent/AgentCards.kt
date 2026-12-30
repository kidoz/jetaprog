package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.agent.AgentGoal
import su.kidoz.jetaprog.app.agent.AgentGoalStatus
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.panels.FileBadge
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** The brand blue→purple gradient used as the agent's signature accent. */
@Composable
internal fun agentGradient(): Brush =
    Brush.linearGradient(
        listOf(LocalIntelliJColors.current.brandGradientStart, LocalIntelliJColors.current.brandGradientEnd),
    )

@Composable
internal fun Modifier.agentFocusRing(shape: Shape): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.hasFocus }.border(
        Spacing.xxs.dp,
        if (focused) LocalIntelliJColors.current.accent else Color.Transparent,
        shape,
    )
}

/** A rounded gradient tile with the [AutoAwesome] glyph — the agent's avatar. */
@Composable
internal fun AgentAvatar(
    tileSize: Int,
    iconSize: Int,
    cornerRadius: Int = Dimensions.cornerRadiusLarge,
) {
    Box(
        modifier =
            Modifier
                .size(tileSize.dp)
                .clip(RoundedCornerShape(cornerRadius.dp))
                .background(agentGradient()),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(iconSize.dp),
        )
    }
}

/** Maps an ACP tool-kind wire value to an icon. */
internal fun toolIconFor(kind: String): ImageVector =
    when (kind) {
        "read" -> Icons.Default.Description
        "edit", "move" -> Icons.Default.Edit
        "delete" -> Icons.Default.Delete
        "search" -> Icons.Default.Search
        "execute" -> Icons.Default.Terminal
        "fetch" -> Icons.Default.Cloud
        else -> Icons.Default.Build
    }

/** A blinking caret appended to streaming text. */
@Composable
internal fun StreamingCaret() {
    val transition = rememberInfiniteTransition(label = "caret")
    val a by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        label = "caret-alpha",
    )
    Box(
        modifier =
            Modifier
                .padding(start = 2.dp)
                .size(width = 7.dp, height = 14.dp)
                .alpha(if (a > 0.5f) 1f else 0f)
                .background(LocalIntelliJColors.current.agentEffortText),
    )
}

/** A tool-call card: header (icon, name, args, status) plus an expandable result. */
@Composable
internal fun ToolCallCard(
    block: Block.Tool,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LocalIntelliJColors.current.toolCardBackground)
                .border(1.dp, LocalIntelliJColors.current.divider, shape),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                    .agentFocusRing(shape)
                    .semantics {
                        contentDescription = "${block.name} tool call"
                        stateDescription = if (block.expanded) "Expanded" else "Collapsed"
                    }.clickable(role = Role.Button, onClick = onToggle)
                    .padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Icon(
                imageVector = toolIconFor(block.kind),
                contentDescription = null,
                tint = LocalIntelliJColors.current.iconFile,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
            Text(block.name, color = LocalIntelliJColors.current.editorIdentifier, fontSize = 12.5.sp)
            if (block.args.isNotEmpty()) {
                Text(
                    text = block.args,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            ToolStatusIndicator(block.displayStatus)
            Icon(
                imageVector = if (block.expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(Dimensions.iconLg.dp),
            )
        }
        if (block.expanded && !block.result.isNullOrBlank()) {
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(LocalIntelliJColors.current.divider))
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text(
                    text = "RESULT",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
                CodeBlock(
                    block.result,
                    tint =
                        if (block.status ==
                            ToolStatus.FAILED
                        ) {
                            LocalIntelliJColors.current.error
                        } else {
                            null
                        },
                )
            }
        }
    }
}

@Composable
internal fun ToolStatusIndicator(status: ToolStatus) {
    when (status) {
        ToolStatus.RUNNING -> {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                color = LocalIntelliJColors.current.accent,
                strokeWidth = 2.dp,
            )
        }

        ToolStatus.OK -> {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = "Completed",
                tint = LocalIntelliJColors.current.success,
                modifier = Modifier.size(15.dp),
            )
        }

        ToolStatus.FAILED -> {
            Icon(
                Icons.Default.Error,
                contentDescription = "Failed",
                tint = LocalIntelliJColors.current.error,
                modifier = Modifier.size(15.dp),
            )
        }

        ToolStatus.INTERRUPTED -> {
            Icon(
                Icons.Default.Close,
                contentDescription = "Interrupted",
                tint = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/** A monospace code/result block. */
@Composable
internal fun CodeBlock(
    text: String,
    tint: Color? = null,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Text(
        text = text,
        color = tint ?: LocalIntelliJColors.current.textSecondary,
        fontSize = 13.sp,
        fontFamily = JetaProgFonts.codeFont,
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LocalIntelliJColors.current.codeBlockBackground)
                .border(1.dp, LocalIntelliJColors.current.divider, shape)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.sm.dp),
    )
}

/**
 * A short preview linking to the file in review and the IDE diff.
 *
 * The hunk is capped, so [onOpen] is how a large change is reviewed.
 */
@Composable
internal fun ProposedDiffCard(
    block: Block.Diff,
    onReview: () -> Unit,
    onOpen: () -> Unit,
    onAnnotateLine: ((Int) -> Unit)? = null,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LocalIntelliJColors.current.toolCardBackground)
                .border(1.dp, LocalIntelliJColors.current.agentCardBorder, shape),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(LocalIntelliJColors.current.brandGradientEnd.copy(alpha = 0.10f), Color.Transparent),
                        ),
                    ).padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            FileBadge(block.fileName)
            Text(
                block.fileName,
                color = LocalIntelliJColors.current.editorIdentifier,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val parentSegment =
                block.path.trimEnd('/', '\\').substringAfterLast('/').takeIf {
                    it.isNotBlank() &&
                        it != "."
                }
            if (parentSegment != null) {
                Text(
                    "…/$parentSegment",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (block.previewAvailable) {
                if (block.added > 0) {
                    Text("+${block.added}", color = LocalIntelliJColors.current.diffAddedGutter, fontSize = 11.sp)
                }
                if (block.removed > 0) {
                    Text("−${block.removed}", color = LocalIntelliJColors.current.diffRemovedText, fontSize = 11.sp)
                }
            }
            if (block.decision != DiffDecision.PROPOSED) DecisionPill(block.decision)
        }
        if (block.decision == DiffDecision.PROPOSED) {
            Text(
                if (block.writeConfirmed) "Saved · needs review" else "Review required · check file on disk",
                color = LocalIntelliJColors.current.agentPillText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
        }
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp)) {
            if (!block.previewAvailable) {
                Text(
                    "Saved review. Open the file to inspect its current changes.",
                    color = LocalIntelliJColors.current.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = Spacing.md.dp),
                )
            }
            block.lines.forEach { diffLine ->
                DiffLineRow(
                    line = diffLine,
                    fileName = block.fileName,
                    onAnnotate = onAnnotateLine,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (block.decision == DiffDecision.PROPOSED) {
                PillButton(
                    "Review file",
                    null,
                    LocalIntelliJColors.current.buttonPrimaryBackground,
                    LocalIntelliJColors.current.buttonPrimaryForeground,
                    onReview,
                )
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.semantics { contentDescription = "Open in diff" }) {
                PillButton(
                    text = "Open",
                    icon = Icons.AutoMirrored.Filled.OpenInNew,
                    background = LocalIntelliJColors.current.buttonBackground,
                    foreground = LocalIntelliJColors.current.textPrimary,
                    onClick = onOpen,
                    bordered = true,
                )
            }
        }
    }
}

@Composable
private fun DiffLineRow(
    line: DiffLine,
    fileName: String,
    onAnnotate: ((Int) -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val annotatableLine = if (onAnnotate != null && line.kind != DiffLineKind.REMOVED) line.number else null
    val background =
        when (line.kind) {
            DiffLineKind.ADDED -> colors.diffAddedBackground
            DiffLineKind.REMOVED -> colors.diffRemovedBackground
            DiffLineKind.CONTEXT -> Color.Transparent
        }
    val textColor =
        when (line.kind) {
            DiffLineKind.ADDED -> colors.diffAddedText
            DiffLineKind.REMOVED -> colors.diffRemovedText
            DiffLineKind.CONTEXT -> colors.textSecondary
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(background)
                .hoverable(interaction),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val gutterModifier =
            if (annotatableLine != null && onAnnotate != null) {
                Modifier
                    .width(44.dp)
                    .background(if (hovered) colors.accentSubtle.copy(alpha = 0.35f) else Color.Transparent)
                    .semantics {
                        contentDescription = "Annotate $fileName:$annotatableLine"
                    }.clickable(role = Role.Button) { onAnnotate(annotatableLine) }
                    .padding(start = Spacing.xs.dp, end = Spacing.sm.dp)
            } else {
                Modifier.width(44.dp).padding(start = Spacing.xs.dp, end = Spacing.sm.dp)
            }
        Row(
            modifier = gutterModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            if (annotatableLine != null && hovered) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(11.dp),
                )
            }
            Text(
                text = line.number?.toString().orEmpty(),
                color = if (annotatableLine != null && hovered) colors.accent else colors.lineNumberForeground,
                fontSize = 12.sp,
                fontFamily = JetaProgFonts.codeFont,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = line.sign.toString(),
            color = textColor,
            fontSize = 12.sp,
            fontFamily = JetaProgFonts.codeFont,
            modifier = Modifier.width(14.dp),
        )
        Text(
            text = line.text,
            color = textColor,
            fontSize = 13.sp,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DecisionPill(decision: DiffDecision) {
    val (label, color) =
        when (decision) {
            DiffDecision.PROPOSED -> "Review required" to LocalIntelliJColors.current.agentPillText
            DiffDecision.ACCEPTED -> "Kept" to LocalIntelliJColors.current.success
            DiffDecision.REJECTED -> "Reverted" to LocalIntelliJColors.current.textMuted
        }
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .border(
                    1.dp,
                    LocalIntelliJColors.current.agentPillBorder,
                    RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                ).padding(horizontal = Spacing.sm.dp, vertical = 1.dp),
    ) {
        Text(label, color = color, fontSize = 10.sp)
    }
}

/**
 * An approval card. Each [Block.Approval.choices] entry is one outcome, sent back with its option id.
 *
 * @param block The permission gate to show.
 * @param dispatch Routes permission decisions and local Java previews separately.
 */
@Composable
internal fun ApprovalCard(
    block: Block.Approval,
    dispatch: (AgentIntent) -> Unit,
    choicesModifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.warning.copy(alpha = 0.06f))
                .border(1.dp, colors.approvalBorder, shape),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showStatus = maxWidth >= Dimensions.toolWindowDefaultWidth.dp
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Icon(
                    Icons.Default.Security,
                    contentDescription = null,
                    tint = colors.warning,
                    modifier = Modifier.size(Dimensions.iconLg.dp),
                )
                Text(
                    text = block.title,
                    color = colors.approvalText,
                    fontSize = 12.5.sp,
                    modifier = Modifier.weight(1f),
                )
                if (showStatus) {
                    Text(
                        text = if (block.resolved) "Resolved" else "Awaiting approval",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                    )
                }
            }
        }
        SelectionContainer {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                block.command?.takeIf { it.isNotBlank() }?.let { CodeBlock("$ $it") }
                block.filePath?.takeIf { it.isNotBlank() }?.let { CodeBlock(it) }
            }
        }
        if (!block.resolved && block.javaFindingPage != null) {
            JavaFindingPager(
                block.javaFindingPage,
                block.filePath ?: block.title,
                Modifier.padding(horizontal = Spacing.md.dp),
            ) { dispatch(AgentIntent.ShowJavaApprovalPage(block.id, it)) }
        }
        if (!block.resolved && block.javaFindings != null) {
            JavaFindingRows(
                block.javaFindings,
                "proposed ${block.filePath ?: block.title}",
                Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            ) { dispatch(AgentIntent.OpenJavaApprovalFinding(block.id, it)) }
        } else if (block.javaWarning != null) {
            SelectionContainer {
                Text(
                    block.javaWarning,
                    modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                    color = colors.warning,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (!block.resolved && block.javaFixLocations.isNotEmpty()) {
            JavaApprovalActions(block, dispatch)
        }
        if (!block.resolved) {
            val action =
                when (block.kind) {
                    PermissionKind.READ -> {
                        "Read or search the workspace."
                    }

                    PermissionKind.EDIT -> {
                        if (block.canWriteJavaFix) "Write this file once." else "Change files in this workspace."
                    }

                    PermissionKind.RUN -> {
                        "Run a command in this workspace."
                    }

                    null -> {
                        if (block.command.isNullOrBlank()) "Review this tool request." else "Run a command."
                    }
                }
            val recurring = block.choices.firstOrNull { it.role == ApprovalChoiceRole.ALLOW_ALWAYS }
            val scope =
                when {
                    block.choices.isEmpty() -> {
                        " No supported choices. Stop the turn to cancel."
                    }

                    recurring != null -> {
                        when (block.kind) {
                            PermissionKind.EDIT -> " “${recurring.label}” also allows future edits of this kind."
                            PermissionKind.READ -> " “${recurring.label}” also allows future reads of this kind."
                            PermissionKind.RUN -> " “${recurring.label}” also allows future commands of this kind."
                            null -> " “${recurring.label}” also allows future requests of this kind."
                        }
                    }

                    else -> {
                        ""
                    }
                }
            Text(
                text = action + scope,
                color = colors.textSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
        }
        if (!block.resolved && block.choices.isNotEmpty()) {
            val (rules, single) =
                block.choices.partition {
                    it.role == ApprovalChoiceRole.ALLOW_ALWAYS || it.role == ApprovalChoiceRole.REJECT_ALWAYS
                }
            var showRules by remember(block.id, rules) { mutableStateOf(false) }
            FlowRow(
                modifier = choicesModifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                val preview = block.javaFixPreview?.takeIf { block.canWriteJavaFix }
                if (preview != null && preview.diffs.isNotEmpty()) {
                    val label = if (preview.fixCount == 1) "Write with fix" else "Write with ${preview.fixCount} fixes"
                    AgentPrimaryButton(label, Icons.Default.Check) {
                        dispatch(AgentIntent.WriteWithJavaFix(block.id, preview.id))
                    }
                }
                single.forEach { choice ->
                    val select = { dispatch(AgentIntent.SelectApproval(block.id, choice.optionId)) }
                    if (preview != null && choice.role == ApprovalChoiceRole.ALLOW_ONCE) {
                        PillButton(
                            "Write original",
                            null,
                            colors.buttonBackground,
                            colors.textPrimary,
                            select,
                            bordered = true,
                        )
                    } else {
                        ApprovalChoiceButton(choice, select)
                    }
                }
                if (rules.isNotEmpty()) {
                    PillButton(
                        text = "Future requests",
                        icon = if (showRules) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        background = colors.surface,
                        foreground = colors.textPrimary,
                        onClick = { showRules = !showRules },
                        bordered = true,
                    )
                }
            }
            if (showRules) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Text(
                        "These choices also affect future requests. The provider controls their duration.",
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        rules.forEach { choice ->
                            ApprovalChoiceButton(
                                choice,
                            ) { dispatch(AgentIntent.SelectApproval(block.id, choice.optionId)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JavaApprovalActions(
    block: Block.Approval,
    dispatch: (AgentIntent) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            JavaFixSelector(
                locations = block.javaFixLocations,
                selected = block.javaFixPreview?.selectedOffsets.orEmpty(),
                onSingle = { dispatch(AgentIntent.PreviewApprovalFix(block.id, it)) },
                onBatch = { dispatch(AgentIntent.PreviewApprovalFixes(block.id, it)) },
            )
            block.javaFixPreview?.let { preview ->
                IntelliJButton(
                    "Close preview",
                    onClick = { dispatch(AgentIntent.CancelApprovalFix(block.id, preview.id)) },
                )
            }
        }
        block.javaFixPreview?.let { preview ->
            if (!block.canWriteJavaFix && preview.diffs.isNotEmpty()) {
                Text(
                    "Preview only. This tool controls the write. Allowing it approves the original code.",
                    color = LocalIntelliJColors.current.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            JavaFixDetails(preview)
        }
    }
}

@Composable
private fun ApprovalChoiceButton(
    choice: ApprovalChoice,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    when (choice.role) {
        ApprovalChoiceRole.ALLOW_ONCE -> {
            AgentPrimaryButton(choice.label, Icons.Default.PlayArrow, onClick)
        }

        ApprovalChoiceRole.ALLOW_ALWAYS -> {
            PillButton(
                text = choice.label,
                icon = null,
                background = colors.warningMuted,
                foreground = colors.warning,
                onClick = onClick,
                bordered = true,
            )
        }

        ApprovalChoiceRole.REJECT, ApprovalChoiceRole.REJECT_ALWAYS -> {
            PillButton(
                text = choice.label,
                icon = null,
                background = colors.buttonBackground,
                foreground = colors.textPrimary,
                onClick = onClick,
                bordered = true,
            )
        }
    }
}

/** A compact filled/bordered pill button used inside cards. */
@Composable
internal fun PillButton(
    text: String,
    icon: ImageVector?,
    background: Color,
    foreground: Color,
    onClick: () -> Unit,
    iconTint: Color = foreground,
    bordered: Boolean = false,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val edge =
        when {
            pressed -> foreground
            hovered -> colors.inputBorderHover
            bordered -> colors.border
            else -> Color.Transparent
        }
    Row(
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(background)
                .border(Dimensions.dividerThickness.dp, edge, shape)
                .clickable(role = Role.Button, interactionSource = interaction, indication = null, onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        icon?.let {
            Icon(it, contentDescription = null, tint = iconTint, modifier = Modifier.size(Dimensions.iconMd.dp))
        }
        Text(text, color = foreground, style = MaterialTheme.typography.labelLarge)
    }
}

/** Use the same tested foreground and fill pair for every approval. */
@Composable
internal fun AgentPrimaryButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    Row(
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(LocalIntelliJColors.current.buttonPrimaryBackground)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp + 2.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = LocalIntelliJColors.current.buttonPrimaryForeground,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text,
            color = LocalIntelliJColors.current.buttonPrimaryForeground,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** The queue action stays distinct from sending immediately, including in icon-only docks. */
@Composable
internal fun SendButton(
    enabled: Boolean,
    onClick: () -> Unit,
    queueing: Boolean,
    showLabel: Boolean,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    val label = if (queueing) "Queue message" else "Send"
    val colors = LocalIntelliJColors.current
    val foreground = if (enabled) colors.buttonPrimaryForeground else colors.textMuted
    ToolWindowTooltip(if (queueing) "Queue after this turn (Enter)" else "Send (Enter) · New line (Shift+Enter)") {
        Row(
            modifier =
                Modifier
                    .heightIn(min = Dimensions.buttonHeight.dp)
                    .agentFocusRing(shape)
                    .clip(shape)
                    .then(
                        if (enabled) {
                            Modifier.background(colors.buttonPrimaryBackground)
                        } else {
                            Modifier.background(colors.buttonBackground)
                        },
                    ).semantics { contentDescription = label }
                    .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                    .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Icon(
                if (queueing) Icons.Default.Schedule else Icons.Default.ArrowUpward,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
            if (showLabel) {
                Text(
                    if (queueing) "Queue" else "Send",
                    color = foreground,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

/**
 * Files changed in this session, grouped for a read-only review.
 *
 * Keep acknowledges existing changes. Revert restores pending edits when safe. Close hides the card.
 * The command does not ask the agent to edit.
 *
 * @param files The session's changed files, in first-seen order.
 * @param onAccept Keeps all pending changes in that file.
 * @param onDismiss Attempts to revert all pending changes in that file.
 * @param onClose Hides the card.
 * @param modifier Layout modifier for the card.
 * @param verification Optional command evidence shown before file decisions.
 * @param showHeader Whether to show the standalone header when not hosted in a review scope panel.
 * @param fileHunks Per-hunk review keyed by file path. A file appears only while its current contents
 *     match the IDE-recorded snapshot, so partial decisions stay safe.
 * @param onKeepHunk Accepts a single hunk, leaving the file's other hunks pending.
 * @param onRevertHunk Restores a single hunk to its pre-edit lines.
 */
@Composable
internal fun ReviewCard(
    files: List<ReviewFile>,
    onAccept: (String) -> Unit,
    onDismiss: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onOpen: ((String) -> Unit)? = null,
    onRecheck: ((String) -> Unit)? = null,
    verification: (@Composable () -> Unit)? = null,
    showHeader: Boolean = true,
    focused: Boolean = false,
    revisionActions: (@Composable (ReviewFile) -> Unit)? = null,
    fileHunks: Map<String, List<AgentReviewHunk>> = emptyMap(),
    onKeepHunk: ((path: String, hunkIndex: Int) -> Unit)? = null,
    onRevertHunk: ((path: String, hunkIndex: Int) -> Unit)? = null,
) {
    if (files.isEmpty()) return
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.toolCardBackground)
                .border(1.dp, colors.agentCardBorder, shape)
                .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (showHeader) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Review",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier =
                        Modifier
                            .size(Dimensions.toolbarIcon.dp)
                            .agentFocusRing(CircleShape)
                            .clip(CircleShape)
                            .semantics { contentDescription = "Close review" }
                            .clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(Dimensions.iconSm.dp),
                    )
                }
            }
        }
        if (!focused) {
            Text(
                text = "Recorded session changes · ${files.size} ${if (files.size == 1) "file" else "files"}",
                color = colors.textPrimary,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                text = "Keep acknowledges saved edits. Revert restores pending edits when safe.",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            verification?.invoke()
        }
        // Move to a neutral heading after resolving a file, never to a destructive action.
        val pending = files.filter { it.pendingBlockIds.isNotEmpty() }.map { it.key }
        var previous by remember { mutableStateOf(pending) }
        val next = remember { FocusRequester() }
        LaunchedEffect(pending) {
            if (!focused && pending.isNotEmpty() && previous.any { it !in pending }) next.requestFocus()
            previous = pending
        }
        files.forEach { file ->
            androidx.compose.runtime.key(file.key) {
                val fileShape = RoundedCornerShape(Dimensions.cornerRadius.dp)
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(fileShape)
                            .background(colors.surface)
                            .border(Dimensions.dividerThickness.dp, colors.divider, fileShape)
                            .padding(Spacing.sm.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    val heading =
                        if (file.key == pending.firstOrNull()) {
                            Modifier.focusRequester(next).agentFocusRing(fileShape).focusable()
                        } else {
                            Modifier
                        }
                    Row(
                        modifier = heading.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        FileBadge(file.fileName)
                        Text(
                            text = file.fileName,
                            color = colors.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (file.added != null && file.removed != null) {
                            val delta = sessionDiffCountLabel(file.added, file.removed)
                            if (delta == null) {
                                Text("No net change", color = colors.textMuted, fontSize = 11.sp)
                            } else {
                                Text(
                                    text = coloredDiffCountText(file.added, file.removed),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                )
                            }
                        } else {
                            Text("Net diff unavailable", color = colors.textMuted, fontSize = 11.sp)
                        }
                    }
                    if (!focused && file.pathLabel.isNotBlank() && file.pathLabel != ".") {
                        Text(
                            text = file.pathLabel,
                            color = colors.textMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    revisionActions?.invoke(file)
                    file.conflict?.let { notice ->
                        Text(
                            text = notice,
                            color = colors.warning,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        onOpen?.let { open ->
                            PillButton(
                                text = "Open file",
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                background = colors.buttonBackground,
                                foreground = colors.textPrimary,
                                onClick = { open(file.key) },
                                bordered = true,
                            )
                        }
                        val status = file.statusLabel
                        if (status != null) {
                            StatusChip(
                                text = status,
                                tone = if (status == "Kept") StatusTone.SUCCESS else StatusTone.NEUTRAL,
                            )
                        } else {
                            PillButton(
                                text = "Keep file",
                                icon = Icons.Filled.Check,
                                background = colors.successMuted,
                                foreground = colors.success,
                                onClick = { onAccept(file.key) },
                                bordered = true,
                            )
                            if (file.conflict != null) {
                                if (onRecheck != null) {
                                    PillButton(
                                        "Check again",
                                        null,
                                        colors.buttonBackground,
                                        colors.textPrimary,
                                        { onRecheck(file.key) },
                                        bordered = true,
                                    )
                                }
                            } else {
                                PillButton(
                                    text = "Revert file",
                                    icon = Icons.Filled.Close,
                                    background = colors.buttonBackground,
                                    foreground = colors.textPrimary,
                                    onClick = { onDismiss(file.key) },
                                    bordered = true,
                                )
                            }
                        }
                    }
                    // Partial decisions are offered only for an undecided file whose contents still match
                    // the snapshot the IDE recorded, so each hunk maps to real lines on disk.
                    val pendingHunks = fileHunks[file.key].orEmpty()
                    if (file.statusLabel == null && file.conflict == null && pendingHunks.isNotEmpty() &&
                        onKeepHunk != null && onRevertHunk != null
                    ) {
                        ReviewHunkDrawer(
                            hunks = pendingHunks,
                            initiallyOpen = file == files.first(),
                            onKeep = { hunkIndex -> onKeepHunk(file.key, hunkIndex) },
                            onRevert = { hunkIndex -> onRevertHunk(file.key, hunkIndex) },
                        )
                    }
                }
            }
        }
        if (focused) verification?.invoke()
    }
}

private const val HUNK_PREVIEW_LINES = 12

/** An expandable list of a file's hunks, each with its own Keep and Revert actions. */
@Composable
private fun ReviewHunkDrawer(
    hunks: List<AgentReviewHunk>,
    initiallyOpen: Boolean,
    onKeep: (Int) -> Unit,
    onRevert: (Int) -> Unit,
) {
    var expanded by remember(initiallyOpen) { mutableStateOf(initiallyOpen) }
    Column(modifier = Modifier.fillMaxWidth()) {
        DisclosureRow(
            label = "${hunks.size} ${if (hunks.size == 1) "hunk" else "hunks"}",
            summary = "Review individually",
            expanded = expanded,
            onToggle = { expanded = !expanded },
            onClickLabel = "Show or hide individual hunks",
        )
        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                hunks.forEach { hunk ->
                    ReviewHunkCard(hunk = hunk, onKeep = { onKeep(hunk.index) }, onRevert = { onRevert(hunk.index) })
                }
            }
        }
    }
}

@Composable
private fun ReviewHunkCard(
    hunk: AgentReviewHunk,
    onKeep: () -> Unit,
    onRevert: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val preview =
        remember(hunk) {
            buildList {
                hunk.oldLines.forEach { add(false to it) }
                hunk.newLines.forEach { add(true to it) }
            }
        }
    val shown = preview.take(HUNK_PREVIEW_LINES)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.codeBlockBackground)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape),
    ) {
        Text(
            text = hunk.header,
            color = colors.accent,
            fontSize = 11.sp,
            fontFamily = JetaProgFonts.codeFont,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        )
        shown.forEach { (isAddition, line) ->
            Text(
                text = (if (isAddition) "+" else "-") + line,
                color = if (isAddition) colors.diffAddedText else colors.diffRemovedText,
                fontSize = 11.5.sp,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(if (isAddition) colors.diffAddedBackground else colors.diffRemovedBackground)
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
            )
        }
        if (preview.size > shown.size) {
            Text(
                text = "… ${preview.size - shown.size} more lines",
                color = colors.textMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            PillButton(
                text = "Keep hunk",
                icon = Icons.Filled.Check,
                background = colors.successMuted,
                foreground = colors.success,
                onClick = onKeep,
                bordered = true,
            )
            PillButton(
                text = "Revert hunk",
                icon = Icons.Filled.Close,
                background = colors.buttonBackground,
                foreground = colors.textPrimary,
                onClick = onRevert,
                bordered = true,
            )
        }
    }
}

/** Builds a single styled `+N −N` string matching [sessionDiffCountLabel] with colored spans. */
@Composable
internal fun coloredDiffCountText(
    added: Int,
    removed: Int,
) = buildAnnotatedString {
    val colors = LocalIntelliJColors.current
    if (added > 0) {
        withStyle(SpanStyle(color = colors.diffAddedGutter)) { append("+$added") }
    }
    if (added > 0 && removed > 0) {
        append(' ')
    }
    if (removed > 0) {
        withStyle(SpanStyle(color = colors.diffRemovedText)) { append("−$removed") }
    }
}

/**
 * The agent's current plan. A later update replaces these steps in place.
 *
 * @param steps The steps to show, in order. An empty list draws nothing.
 * @param modifier Layout modifier for the card.
 */
@Composable
internal fun PlanCard(
    steps: List<PlanStep>,
    modifier: Modifier = Modifier,
) {
    if (steps.isEmpty()) return
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    val completedCount = steps.count { it.status == PlanStepStatus.COMPLETED }
    val ratio = completedCount.toFloat() / steps.size.toFloat()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.toolCardBackground)
                .border(1.dp, colors.agentCardBorder, shape)
                .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Plan",
                color = colors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "$completedCount/${steps.size}",
                color = colors.textSecondary,
                fontSize = 11.sp,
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
                        .height(Spacing.xs.dp)
                        .background(if (completedCount == steps.size) colors.success else colors.accent),
            )
        }
        steps.forEach { step ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(Spacing.sm.dp)
                            .clip(CircleShape)
                            .background(planStatusColor(step.status)),
                )
                Text(
                    text = step.content,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                step.priority?.takeIf { it.isNotBlank() }?.let { priority ->
                    val tone =
                        when (priority.lowercase()) {
                            "high" -> StatusTone.WARNING
                            "medium" -> StatusTone.ACCENT
                            else -> StatusTone.NEUTRAL
                        }
                    StatusChip(text = priority, tone = tone, fontSize = 10.sp)
                }
                Text(
                    text = planStatusLabel(step.status),
                    color = planStatusColor(step.status),
                    fontSize = 11.sp,
                )
            }
        }
    }
}

private const val GOAL_CLOCK_PERIOD_MS: Long = 1_000

/**
 * The session's one objective, with its status, elapsed time, and iteration.
 *
 * Pause holds the loop. Replace prepares `/goal` in the composer. Clear removes it.
 * Pass [now] to pin the clock; otherwise an active goal ticks once a second.
 *
 * @param goal The objective to show.
 * @param onPause Holds the loop.
 * @param onResume Continues a paused goal.
 * @param onReplace Asks for a new objective.
 * @param onClear Removes the goal.
 * @param modifier Layout modifier for the card.
 * @param now Pinned clock for tests. Null uses the current time.
 */
@Composable
internal fun GoalCard(
    goal: AgentGoal,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onReplace: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long? = null,
) {
    var clock by remember { mutableStateOf(now ?: System.currentTimeMillis()) }
    val running = goal.status == AgentGoalStatus.ACTIVE && goal.runningSinceEpochMillis != null
    if (now == null && running) {
        LaunchedEffect(goal.runningSinceEpochMillis) {
            while (true) {
                delay(GOAL_CLOCK_PERIOD_MS)
                clock = System.currentTimeMillis()
            }
        }
    }
    val shownNow = now ?: clock
    val shape = RoundedCornerShape(Dimensions.cornerRadiusLarge.dp)
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.toolCardBackground)
                .border(1.dp, colors.agentCardBorder, shape)
                .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            text = "Goal",
            color = colors.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = goal.objective,
            color = colors.textPrimary,
            fontSize = 13.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(Spacing.sm.dp)
                        .clip(CircleShape)
                        .background(GoalStatusColor(goal.status)),
            )
            Text(
                text = goalMetaLabel(goal, shownNow),
                color = GoalStatusColor(goal.status),
                fontSize = 11.sp,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (goal.status == AgentGoalStatus.ACTIVE) {
                GoalActionButton("Pause", Icons.Filled.Pause, colors.warning, filled = true, onPause)
            } else if (goal.status == AgentGoalStatus.PAUSED) {
                GoalActionButton("Resume", Icons.Filled.PlayArrow, colors.accent, filled = true, onResume)
            }
            GoalActionButton("Replace", Icons.Filled.Edit, colors.textPrimary, filled = false, onReplace)
            GoalActionButton("Clear", Icons.Filled.Close, colors.textPrimary, filled = false, onClear)
        }
    }
}

@Composable
private fun GoalActionButton(
    text: String,
    icon: ImageVector,
    foreground: Color,
    filled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    PillButton(
        text = text,
        icon = icon,
        background = if (filled) foreground.copy(alpha = 0.16f) else colors.buttonBackground,
        foreground = foreground,
        onClick = onClick,
        bordered = true,
    )
}

@Composable
private fun GoalStatusColor(status: AgentGoalStatus): Color =
    when (status) {
        AgentGoalStatus.ACTIVE -> LocalIntelliJColors.current.accent
        AgentGoalStatus.PAUSED -> LocalIntelliJColors.current.warning
        AgentGoalStatus.MET -> LocalIntelliJColors.current.success
    }

private fun planStatusLabel(status: PlanStepStatus): String =
    when (status) {
        PlanStepStatus.PENDING -> "Pending"
        PlanStepStatus.IN_PROGRESS -> "In progress"
        PlanStepStatus.COMPLETED -> "Done"
        PlanStepStatus.UNKNOWN -> "Unknown"
    }

@Composable
private fun planStatusColor(status: PlanStepStatus): Color =
    when (status) {
        PlanStepStatus.PENDING -> LocalIntelliJColors.current.textMuted
        PlanStepStatus.IN_PROGRESS -> LocalIntelliJColors.current.accent
        PlanStepStatus.COMPLETED -> LocalIntelliJColors.current.success
        PlanStepStatus.UNKNOWN -> LocalIntelliJColors.current.textSecondary
    }
