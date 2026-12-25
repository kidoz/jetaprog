package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.WorktreePlan
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val TASK_NAME_LIMIT = 80
private const val SHORT_COMMIT = 10

@Composable
internal fun NewWorktreeDialog(
    prepare: suspend () -> Result<WorktreePlan>,
    create: suspend (WorktreePlan, String, String) -> Result<AgentWorktree>,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var ref by remember { mutableStateOf("HEAD") }
    var plan by remember { mutableStateOf<WorktreePlan?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val colors = LocalIntelliJColors.current
    LaunchedEffect(attempt) {
        error = null
        plan = null
        prepare().fold(
            onSuccess = {
                if (ref !in it.bases) ref = "HEAD"
                plan = it
            },
            onFailure = { error = it.message ?: "Cannot read repository." },
        )
    }
    DialogOverlay(true, { if (!busy) onDismiss() }) {
        DialogContainer(Modifier.width(Dimensions.popupListWidth.dp)) {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text("New Worktree", color = colors.textPrimary)
                IntelliJTextField(
                    name,
                    { name = it.take(TASK_NAME_LIMIT) },
                    label = "Task name (optional)",
                    enabled = !busy,
                    inputModifier = Modifier.focusRequester(focus),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
                val ready = plan
                if (ready != null) {
                    IntelliJDropdown(
                        ref,
                        ready.bases.keys.toList(),
                        { ref = it },
                        Modifier.fillMaxWidth(),
                        label = "Start from",
                        enabled = !busy,
                        itemToString = {
                            it.removePrefix("refs/heads/") + " · " +
                                ready.bases.getValue(it).take(SHORT_COMMIT)
                        },
                    )
                    Text(ready.tree.branch, color = colors.textPrimary)
                    Text(ready.tree.path, color = colors.textSecondary)
                    Text("Ignored files to copy · ${ready.included.size}", color = colors.textSecondary)
                } else if (error == null) {
                    Text("Reading local branches…", color = colors.textSecondary)
                }
                error?.let { Text(it, color = colors.error) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton("Cancel", onClick = onDismiss, enabled = !busy)
                    if (error != null) IntelliJButton("Refresh", onClick = { attempt++ })
                    IntelliJButton(
                        if (busy) "Creating…" else "Create worktree",
                        style = ButtonStyle.PRIMARY,
                        enabled = ready != null && !busy && error == null,
                        onClick = {
                            if (ready != null && !busy) {
                                busy = true
                                scope.launch {
                                    val result = create(ready, ref, name)
                                    busy = false
                                    result.fold({ onDismiss() }, { error = it.message ?: "Creation failed." })
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
