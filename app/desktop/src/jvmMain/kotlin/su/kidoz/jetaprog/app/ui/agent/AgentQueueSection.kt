package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Compact ordered follow-ups with explicit paused delivery and inline icon controls. */
@Composable
internal fun AgentQueueSection(
    queue: List<QueuedFollowUp>,
    paused: Boolean,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (queue.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<QueueEdit?>(null) }
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val editingActive = editor != null && queue.any { it.id == editor?.id }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.background)
                .border(Dimensions.dividerThickness.dp, colors.divider, shape)
                .padding(Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                        .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                        .clickable(role = Role.Button) { expanded = !expanded }
                        .padding(horizontal = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
                StatusDot(if (paused) colors.warning else colors.accent)
                Text(
                    "${if (paused) "Queue paused" else "Queued"} (${queue.size}) · ${if (expanded) "Hide" else "Show"}",
                    color = colors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconActionButton(
                icon = if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
                label = "${if (paused) "Resume" else "Pause"} queued delivery",
                enabled = !editingActive,
                tint = if (paused) colors.accent else colors.textSecondary,
                onClick = { dispatch(if (paused) AgentIntent.ResumeQueue else AgentIntent.PauseQueue) },
            )
        }
        if (editingActive) {
            Text(
                "Save or cancel your edit to resume.",
                color = colors.textSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = Spacing.sm.dp),
            )
        }
        if (!expanded) {
            Text(
                "${if (paused) "Paused" else queue.first().delivery.label}: ${queue.first().prompt}",
                color = colors.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
            )
        } else {
            LazyColumn(
                Modifier.heightIn(max = Dimensions.popupCompletionMaxHeight.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                itemsIndexed(queue, key = { _, item -> item.id }) { index, item ->
                    QueueItem(item, index, queue.lastIndex, editor, { editor = it }, dispatch)
                }
            }
        }
    }
}

@Composable
private fun QueueItem(
    item: QueuedFollowUp,
    index: Int,
    lastIndex: Int,
    editor: QueueEdit?,
    onEdit: (QueueEdit?) -> Unit,
    dispatch: (AgentIntent) -> Unit,
) {
    val editing = editor?.id == item.id
    val draft = if (editing) editor.text else item.prompt
    val colors = LocalIntelliJColors.current
    val itemShape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    val ordinal = index + 1

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(itemShape)
                .background(colors.toolCardBackground)
                .border(Dimensions.dividerThickness.dp, colors.divider, itemShape)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            KeyHint("$ordinal")
            if (editing) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                            .background(colors.inputBackground)
                            .border(
                                Dimensions.dividerThickness.dp,
                                colors.inputBorderFocused,
                                RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                            ).padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                ) {
                    @Suppress("DEPRECATION")
                    BasicTextField(
                        value = draft,
                        onValueChange = { onEdit(QueueEdit(item.id, it)) },
                        textStyle =
                            MaterialTheme.typography.bodySmall.copy(
                                color = colors.textPrimary,
                                fontFamily = JetaProgFonts.codeFont,
                            ),
                        cursorBrush = SolidColor(colors.accent),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = "Edit queued message $ordinal" },
                    )
                }
                IconActionButton(
                    icon = Icons.Default.Check,
                    label = "Save queued message $ordinal",
                    enabled = draft.isNotBlank(),
                    tint = colors.success,
                    onClick = {
                        dispatch(AgentIntent.UpdateQueuedPrompt(item.id, draft))
                        onEdit(null)
                    },
                )
                IconActionButton(
                    icon = Icons.Default.Close,
                    label = "Cancel editing queued message $ordinal",
                    onClick = { onEdit(null) },
                )
            } else {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.prompt,
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta =
                        buildString {
                            append(item.delivery.label)
                            if (item.attachments.isNotEmpty()) {
                                append(" · ")
                                append(item.attachments.joinToString { chipLabel(it) })
                            }
                        }
                    Text(
                        text = meta,
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconActionButton(
                    icon = Icons.Default.Edit,
                    label = "Edit queued message $ordinal",
                    enabled = editor == null,
                    onClick = {
                        dispatch(AgentIntent.PauseQueue)
                        onEdit(QueueEdit(item.id, item.prompt))
                    },
                )
                IconActionButton(
                    icon = Icons.Default.ArrowUpward,
                    label = "Move queued message $ordinal earlier",
                    enabled = index > 0,
                    onClick = { dispatch(AgentIntent.MoveQueuedPrompt(item.id, earlier = true)) },
                )
                IconActionButton(
                    icon = Icons.Default.ArrowDownward,
                    label = "Move queued message $ordinal later",
                    enabled = index < lastIndex,
                    onClick = { dispatch(AgentIntent.MoveQueuedPrompt(item.id, earlier = false)) },
                )
                IconActionButton(
                    icon = Icons.Default.Close,
                    label = "Remove queued message $ordinal",
                    onClick = { dispatch(AgentIntent.RemoveQueuedPrompt(item.id)) },
                )
            }
        }
        if (editing && item.attachments.isNotEmpty()) {
            Text(
                item.attachments.joinToString { chipLabel(it) },
                color = colors.textSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class QueueEdit(
    val id: String,
    val text: String,
)
