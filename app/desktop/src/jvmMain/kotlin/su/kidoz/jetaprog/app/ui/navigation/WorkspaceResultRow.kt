package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.JumpItem
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.ui.agent.IconActionButton
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun WorkspaceResultRow(
    item: JumpItem,
    matches: WorkspaceMatches,
    selected: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val target = item.target
    val favorite = target in matches.history.favorites
    val icon =
        when (target.kind) {
            JumpKind.PROJECT -> Icons.Default.Folder
            JumpKind.FILE -> Icons.Default.Description
            JumpKind.AGENT -> Icons.Default.AutoAwesome
            JumpKind.WORKTREE -> Icons.Default.AccountTree
            JumpKind.TERMINAL -> Icons.Default.Terminal
            JumpKind.RUN -> Icons.Default.PlayArrow
            JumpKind.PANE, JumpKind.SIDEBAR, JumpKind.PANEL -> Icons.Default.VerticalSplit
        }
    val tone =
        when {
            item.attention -> colors.warning
            item.active -> colors.success
            else -> colors.textSecondary
        }
    PopupListRow(
        selected,
        { matches.select(target) },
        height = (Dimensions.popupRowHeight + Spacing.lg).dp,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(icon, null, Modifier.size(Dimensions.iconMd.dp), tint = tone)
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val recent =
                if (!favorite && target in matches.history.recent &&
                    item.status != "Recent"
                ) {
                    "Recent · "
                } else {
                    ""
                }
            Text(
                "$recent${target.kind.label} · ${item.context}",
                color = colors.textSecondary,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        if (item.status.isNotEmpty()) {
            Text(
                item.status.take(24),
                color = tone,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconActionButton(
            if (favorite) Icons.Default.Star else Icons.Default.StarBorder,
            if (favorite) "Unpin ${item.title}" else "Pin ${item.title}",
            { matches.toggle(target) },
            tint = if (favorite) colors.warning else colors.iconDefault,
        )
    }
}
