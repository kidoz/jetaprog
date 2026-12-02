package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/**
 * Docked-mode overflow menu giving narrow docks access to Permissions, Usage/Notices,
 * and Review without taking permanent vertical or horizontal space.
 */
@Composable
internal fun AgentOverflowMenu(
    state: AgentUiState,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
    onRequestEnableFullAccess: () -> Unit = { dispatch(AgentIntent.SetFullAccess(true)) },
) {
    var open by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    val colors = LocalIntelliJColors.current

    Box(modifier = modifier.onSizeChanged { anchorHeightPx = it.height }) {
        IconActionButton(
            icon = Icons.Default.MoreVert,
            label = "More options",
            onClick = { open = true },
            expanded = open,
        )
        PopupChromeMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(Dimensions.menuWidth.dp),
            alignment = Alignment.TopEnd,
            offsetY = anchorHeightPx,
        ) {
            PopupListRow(
                selected = false,
                height = Dimensions.popupRowHeight.dp,
                onClick = {
                    open = false
                    dispatch(AgentIntent.ShowReview)
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Review changes", color = colors.textPrimary, fontSize = 12.sp)
                    val count = state.sessionChanges.size
                    if (count > 0) {
                        StatusChip(text = "$count", tone = StatusTone.ACCENT)
                    }
                }
            }
            PopupListRow(
                selected = false,
                height = Dimensions.popupRowHeight.dp,
                onClick = {
                    open = false
                    dispatch(AgentIntent.ShowContext)
                },
            ) {
                Text("Inspect context", color = colors.textPrimary, fontSize = 12.sp)
            }
            val telemetry = state.telemetry
            if (telemetry.contextUsed != null && telemetry.contextSize != null && telemetry.contextSize > 0L) {
                HorizontalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.divider)
                Column(modifier = Modifier.padding(Spacing.sm.dp)) {
                    Text(
                        "CONTEXT USAGE",
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    ContextUsageMeter(
                        used = telemetry.contextUsed,
                        size = telemetry.contextSize,
                        cost = telemetry.cost,
                        modifier = Modifier.padding(top = Spacing.xs.dp),
                    )
                }
            }
            if (telemetry.noticeItems.isNotEmpty()) {
                HorizontalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.divider)
                Column(
                    modifier = Modifier.padding(Spacing.sm.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    Text(
                        "NOTICES",
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    telemetry.noticeItems.takeLast(3).asReversed().forEach { notice ->
                        Text(
                            text = "${notice.severity}: ${notice.title}",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.divider)
            Text(
                text = "PERMISSIONS",
                color = colors.textMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
            AgentFullAccessRow(
                state = state,
                onRequestEnable = {
                    open = false
                    onRequestEnableFullAccess()
                },
                onDisable = { dispatch(AgentIntent.SetFullAccess(false)) },
            )
            val granularEnabled = !state.effectiveFullAccess
            AgentPermissionRow(PermissionKind.READ, "Read files", state, dispatch, enabled = granularEnabled)
            AgentPermissionRow(PermissionKind.EDIT, "Edit files", state, dispatch, enabled = granularEnabled)
            AgentPermissionRow(PermissionKind.RUN, "Run commands", state, dispatch, enabled = granularEnabled)
        }
    }
}
