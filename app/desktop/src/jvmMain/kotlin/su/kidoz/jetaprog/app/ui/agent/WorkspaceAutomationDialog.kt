package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.TrustDecision
import su.kidoz.jetaprog.app.WorkflowRun
import su.kidoz.jetaprog.app.WorkflowStatus
import su.kidoz.jetaprog.app.WorkflowTemplate
import su.kidoz.jetaprog.app.WorkspaceRecovery
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.text.DateFormat
import java.util.Date

@Composable
internal fun WorkspaceAutomationDialog(
    session: ProjectSession,
    startRuns: Boolean,
    onNew: (WorkflowTemplate) -> Unit,
    onApply: (WorkflowTemplate) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val owner by session.agentSessionHost.active.collectAsState()
    val binding by owner.workflow.collectAsState()
    val path = owner.state.value.workspacePath
    val recovery by session.recovery.collectAsState()
    val trust by session.workspaceTrust.state.collectAsState()
    val running by session.automation.running.collectAsState()
    val trusted = trust == TrustDecision.TRUSTED
    val available = trusted && running.none { it.path == path }
    val editor = remember(session) { TemplateEditorState(recovery) }
    var runs by remember { mutableStateOf(startRuns) }
    DialogOverlay(true, onDismiss) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Workspace Automation",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                IntelliJButton("Close", onDismiss)
            }
            FlowRow(
                Modifier.padding(vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                IntelliJButton(
                    "Templates",
                    { runs = false },
                    style = if (runs) ButtonStyle.SECONDARY else ButtonStyle.PRIMARY,
                )
                IntelliJButton(
                    "Runs (${running.size + recovery.workflowHistory.size})",
                    { runs = true },
                    style = if (runs) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
            }
            if (!trusted) Text("Restricted mode disables commands.", color = colors.error)
            if (runs) {
                WorkflowRuns(session, running, recovery.workflowHistory, trusted)
            } else {
                Text(path, color = colors.textSecondary)
                binding?.let {
                    IntelliJButton("Disable automatic checks · ${it.template.name}", { owner.workflow.value = null })
                }
                ProjectTemplates(session, editor) { template ->
                    IntelliJButton("New worktree…", { onNew(template) }, enabled = trusted)
                    IntelliJButton("Use in chat", { onApply(template) }, enabled = available)
                    IntelliJButton("Run checks", {
                        if (session.automation.start(path, template)) runs = true
                    }, enabled = available && template.checks.isNotBlank())
                }
            }
        }
    }
}

@Composable
internal fun ProjectTemplates(
    session: ProjectSession,
    editor: TemplateEditorState = remember(session) { TemplateEditorState(session.recovery.value) },
    actions: (@Composable (WorkflowTemplate) -> Unit)? = null,
) {
    val recovery by session.recovery.collectAsState()
    TemplateEditor(recovery, { old, next ->
        session.recovery.update { current ->
            current.copy(templates = current.templates.filterNot { it == old } + listOfNotNull(next))
        }
        val host = session.agentSessionHost
        (listOf(host.main) + host.worktrees.value.map { it.session }).forEach { owner ->
            owner.workflow.update { it?.takeUnless { binding -> binding.template == old } }
        }
    }, editor, actions)
}

internal class TemplateEditorState(
    recovery: WorkspaceRecovery,
) {
    val selected = mutableStateOf(recovery.templates.firstOrNull())
    val draft =
        mutableStateOf(
            selected.value ?: WorkflowTemplate("Fix bug", "Reproduce the bug, fix it and add a regression test."),
        )
}

@Composable
internal fun TemplateEditor(
    recovery: WorkspaceRecovery,
    save: (WorkflowTemplate?, WorkflowTemplate?) -> Unit,
    editor: TemplateEditorState = remember { TemplateEditorState(recovery) },
    actions: (@Composable (WorkflowTemplate) -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val templates = recovery.templates
    var selected by editor.selected
    var draft by editor.draft
    val name = draft.name.trim()
    val duplicate = templates.any { it != selected && it.name.equals(name, ignoreCase = true) }
    val layouts = recovery.layouts.map { it.name }
    val valid = name.isNotEmpty() && !duplicate && (draft.layout == null || draft.layout in layouts)
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        if (templates.isNotEmpty()) {
            IntelliJDropdown(selected, templates + listOf(null), {
                selected = it
                draft = it ?: WorkflowTemplate()
            }, Modifier.fillMaxWidth(), label = "Template", itemToString = { it?.name ?: "New template…" })
        }
        IntelliJTextField(
            draft.name,
            { draft = draft.copy(name = it) },
            label = "Template name",
            error = if (duplicate) "Name already used" else null,
        )
        if (layouts.isNotEmpty() || draft.layout != null) {
            IntelliJDropdown(
                draft.layout,
                listOf(null) + layouts,
                { draft = draft.copy(layout = it) },
                Modifier.fillMaxWidth(),
                label = "Saved layout",
                itemToString = { it ?: "Keep current layout" },
            )
            if (draft.layout != null &&
                draft.layout !in layouts
            ) {
                Text("Choose an available layout.", color = colors.error)
            }
        }
        IntelliJTextField(
            draft.instructions,
            { draft = draft.copy(instructions = it) },
            label = "Agent instructions · added to the draft without sending",
            singleLine = false,
        )
        Text(
            "One shell command per line. Each starts in the checkout. Avoid putting secrets in commands.",
            color = colors.textSecondary,
        )
        IntelliJTextField(draft.setup, {
            draft = draft.copy(setup = it)
        }, label = "Setup · runs on new worktrees only", singleLine = false)
        IntelliJTextField(draft.checks, {
            draft = draft.copy(checks = it)
        }, label = "Build and test commands", singleLine = false)
        IntelliJCheckbox(
            checked = draft.automatic,
            label = "Run checks after successful agent turns in this chat",
            enabled = draft.checks.isNotBlank(),
            onCheckedChange = { draft = draft.copy(automatic = it) },
        )
        IntelliJCheckbox(
            checked = draft.review,
            label = "Open review when checks finish",
            enabled = draft.checks.isNotBlank(),
            onCheckedChange = { draft = draft.copy(review = it) },
        )
        Text("Saving updates this project immediately. Apply a saved template to use it.", color = colors.textSecondary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJButton("Save template", {
                val next = draft.copy(name = name, automatic = draft.automatic && draft.checks.isNotBlank())
                save(selected, next)
                draft = next
                selected = next
            }, style = ButtonStyle.PRIMARY, enabled = valid && draft != selected)
            if (selected != null) {
                IntelliJButton("Delete", {
                    save(selected, null)
                    selected = null
                    draft = WorkflowTemplate()
                })
            }
            if (draft == selected && valid) actions?.invoke(draft)
        }
    }
}

@Composable
private fun WorkflowRuns(
    session: ProjectSession,
    running: List<WorkflowRun>,
    history: List<WorkflowRun>,
    trusted: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val trees by session.agentSessionHost.worktrees.collectAsState()
    val recovery by session.recovery.collectAsState()
    val open = trees.map { it.tree.path } + session.projectPath
    var expanded by remember { mutableStateOf<String?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (running.isEmpty() && history.isEmpty()) Text("No workflows run yet", color = colors.textSecondary)
        (running + history).forEach { run ->
            HorizontalDivider(color = colors.border)
            val color = if (run.status == WorkflowStatus.FAILED) colors.error else colors.textPrimary
            Text("${run.title} · ${run.status.label}", color = color)
            Text(
                DateFormat.getDateTimeInstance().format(Date(run.started)) + " · " + run.path,
                color = colors.textSecondary,
            )
            val template = run.template
            if (template == null) {
                Text("Output was cleared when the project closed.", color = colors.textSecondary)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton(if (expanded == run.id) "Hide log" else "Show log", {
                        expanded = if (expanded == run.id) null else run.id
                    })
                    if (run.status == WorkflowStatus.RUNNING) {
                        IntelliJButton("Cancel", { session.automation.cancel(run.path, run.id) })
                    } else if (run.status != WorkflowStatus.PASSED) {
                        IntelliJButton(
                            "Retry",
                            { session.automation.start(run.path, template, run.setup) },
                            enabled =
                                trusted && template in recovery.templates && run.path in open &&
                                    running.none { it.path == run.path },
                        )
                    }
                }
                if (expanded == run.id) {
                    SelectionContainer {
                        Text(
                            run.log ?: "Starting…",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
