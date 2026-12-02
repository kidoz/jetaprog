package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Semantic color family of a [StatusChip]. Resolved against the active palette so both themes stay in parity. */
internal enum class StatusTone { NEUTRAL, ACCENT, SUCCESS, WARNING, ERROR }

/** Resolves a [StatusTone] to a palette color. */
@Composable
internal fun StatusTone.color(): Color =
    when (this) {
        StatusTone.NEUTRAL -> LocalIntelliJColors.current.textSecondary
        StatusTone.ACCENT -> LocalIntelliJColors.current.accent
        StatusTone.SUCCESS -> LocalIntelliJColors.current.success
        StatusTone.WARNING -> LocalIntelliJColors.current.warning
        StatusTone.ERROR -> LocalIntelliJColors.current.error
    }

/** A small filled circle used to carry state without relying on color alone. */
@Composable
internal fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier.size(Spacing.sm.dp).clip(CircleShape).background(color))
}

/** A compact label with an optional tonal accent, for chips such as plan priority or check results. */
@Composable
internal fun StatusChip(
    text: String,
    modifier: Modifier = Modifier,
    tone: StatusTone = StatusTone.NEUTRAL,
    selected: Boolean = false,
    fontSize: TextUnit = 11.sp,
) {
    val colors = LocalIntelliJColors.current
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    val foreground = if (tone == StatusTone.NEUTRAL) colors.textPrimary else tone.color()
    val fill =
        when {
            selected -> colors.treeSelectionBackground
            tone == StatusTone.NEUTRAL -> colors.surfaceContainer
            else -> tone.color().copy(alpha = 0.14f)
        }
    Text(
        text = text,
        color = foreground,
        fontSize = fontSize,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .background(fill)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xxs.dp),
    )
}

/** A keyboard-focusable 24dp icon button, the shared hit target for every header and row action. */
@Composable
internal fun IconActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalIntelliJColors.current.textSecondary,
    selected: Boolean? = null,
    expanded: Boolean? = null,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Box(
        modifier =
            modifier
                .size(Dimensions.toolbarIcon.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    selected?.let { this.selected = it }
                    expanded?.let { stateDescription = if (it) "Expanded" else "Collapsed" }
                }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = 0.5f),
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
    }
}

/**
 * A single-line disclosure row shared by the plan strip, thinking blocks and task-panel sections.
 *
 * The whole row toggles. [summary] is muted trailing context, [trailing] holds actions that should
 * not toggle the row (they stop the click themselves).
 */
@Composable
internal fun DisclosureRow(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    onClickLabel: String = "Show or hide $label",
    trailing: (@Composable () -> Unit)? = null,
    labelColor: Color = LocalIntelliJColors.current.textPrimary,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(shape)
                .clip(shape)
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onToggle)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = LocalIntelliJColors.current.textMuted,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Text(
            text = label,
            color = labelColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = summary == null && trailing == null),
        )
        if (summary != null) {
            Text(
                text = summary,
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        trailing?.invoke()
    }
}

/** A compact key label such as `Enter` or `1`, used in composer hint lines and choice badges. */
@Composable
internal fun KeyHint(
    text: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    Text(
        text = text,
        color = LocalIntelliJColors.current.textSecondary,
        fontSize = 10.sp,
        modifier =
            modifier
                .clip(shape)
                .background(LocalIntelliJColors.current.surfaceContainer)
                .padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
    )
}

/** Thin vertical separator used between adjacent inline actions. */
@Composable
internal fun InlineDivider(modifier: Modifier = Modifier) {
    Spacer(
        modifier
            .width(Dimensions.dividerThickness.dp)
            .heightIn(max = Dimensions.iconMd.dp)
            .background(LocalIntelliJColors.current.divider),
    )
}
