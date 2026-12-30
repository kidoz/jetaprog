package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.CheckpointPlan
import su.kidoz.jetaprog.app.agent.CheckpointSkip
import su.kidoz.jetaprog.app.agent.FileSnapshot
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** Single-use identity for the exact disk contents shown to the user. */
public class CheckpointPreview internal constructor(
    internal val turnId: String,
    internal val recordId: String?,
    internal val plan: CheckpointPlan,
    internal val current: Map<String, FileSnapshot?>,
)

@Composable
internal fun CheckpointDialog(
    root: String,
    preview: CheckpointPreview,
    dispatch: (AgentIntent) -> Unit,
) {
    val plan = preview.plan
    val colors = LocalIntelliJColors.current
    val cancel = { dispatch(AgentIntent.CancelCheckpoint) }
    var selected by remember(preview) { mutableStateOf(emptySet<String>()) }
    var inspecting by remember(preview) { mutableStateOf(plan.restore.firstOrNull()) }
    DialogOverlay(true, cancel) {
        DialogContainer(Modifier.width(Dimensions.dialogSettingsWidth.dp).height(Dimensions.popupSearchHeight.dp)) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Text("Restore checkpoint", color = colors.textPrimary, fontSize = 16.sp)
            Text("Choose files to restore. The conversation stays intact.", color = colors.textSecondary)
            if (plan.commandsRan) {
                Text(
                    "Commands ran after this message. Their effects may remain.",
                    color = colors.textSecondary,
                )
            }
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(vertical = Spacing.md.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
            ) {
                LazyColumn(Modifier.width(Dimensions.projectPanelWidth.dp)) {
                    items(plan.restore, key = { it.first }) { entry ->
                        val (path, target) = entry
                        val label = relativeCheckoutPath(root, path) ?: path
                        val action =
                            when {
                                !target.existed -> "Delete"
                                preview.current[path]?.existed == false -> "Recreate"
                                else -> "Replace"
                            }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(if (inspecting == entry) colors.selectionBackground else colors.surface)
                                .padding(Spacing.xs.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IntelliJCheckbox(path in selected, {
                                inspecting = entry
                                selected = if (it) selected + path else selected - path
                            }, accessibleLabel = "$action $label")
                            Text(
                                "$action · $label",
                                Modifier
                                    .weight(1f)
                                    .clickable(role = Role.Button) { inspecting = entry }
                                    .padding(Spacing.sm.dp),
                                color = colors.textPrimary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    items(plan.skipped) { (path, reason) ->
                        val label = if (reason == CheckpointSkip.CHANGED) "Changed or unsaved" else "Unavailable"
                        Text(
                            "$label · ${relativeCheckoutPath(root, path) ?: path}",
                            Modifier.padding(Spacing.sm.dp),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val entry = inspecting
                    if (entry == null) {
                        Text("No files can be restored safely.", color = colors.textSecondary)
                    } else {
                        val (path, target) = entry
                        key(path) {
                            val pair =
                                RevisionPair(
                                    "Current disk",
                                    ReviewVersion(preview.current[path]?.content.orEmpty()),
                                    ReviewVersion(target.content.orEmpty()),
                                )
                            Text(relativeCheckoutPath(root, path) ?: path, color = colors.textPrimary)
                            ComparisonBody(path, pair, "Checkpoint", "Restore preview")
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
                IntelliJButton("Cancel", cancel, Modifier.focusRequester(focus))
                IntelliJButton("Restore selected (${selected.size})", {
                    dispatch(AgentIntent.ApplyCheckpoint(preview, selected))
                }, enabled = selected.isNotEmpty(), style = ButtonStyle.PRIMARY)
            }
        }
    }
}
