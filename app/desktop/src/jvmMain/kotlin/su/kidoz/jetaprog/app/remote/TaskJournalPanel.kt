package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val queuedFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss").withZone(ZoneId.systemDefault())

internal fun WorktreeTask.queuedLabel(): String = queuedFormat.format(Instant.ofEpochMilli(queuedAt))

@Composable
internal fun TaskDuration(task: WorktreeTask) {
    var now by remember(task.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(task.id, task.phase) {
        while (task.phase == TaskPhase.RUNNING) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    Text(task.duration(now), color = LocalIntelliJColors.current.textSecondary)
}

@Composable
internal fun ColumnScope.TaskHistoryPanel(
    state: DashboardState,
    sessions: DashboardSessions,
    actions: DashboardActions,
) {
    val filters = checkNotNull(state.history)
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val visible = state.archive.records.filter(filters::matches)

    fun show(next: TaskFilters?) = actions.dispatch(JournalIntent.History(next))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            "Task history",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        IntelliJButton("Back to dashboard", { show(null) })
        IntelliJButton("Close", actions.dismiss)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp), horizontalArrangement = space) {
        IntelliJTextField(
            filters.project,
            { show(filters.copy(project = it)) },
            Modifier.weight(1f),
            placeholder = "Project or host",
            inputModifier = Modifier.semantics { contentDescription = "Filter tasks by project" },
        )
        IntelliJTextField(
            filters.agent,
            { show(filters.copy(agent = it)) },
            Modifier.weight(1f),
            placeholder = "Agent",
            inputModifier = Modifier.semantics { contentDescription = "Filter tasks by agent" },
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        IntelliJDropdown(
            filters.phase,
            listOf(null) + TaskPhase.entries,
            { show(filters.copy(phase = it)) },
            Modifier.weight(1f),
            itemToString = { it?.label ?: "All statuses" },
            accessibleLabel = "Task status",
        )
        Text("${visible.size} of ${state.archive.records.size}", color = colors.textSecondary)
        IntelliJButton("Reset", { show(TaskFilters()) }, enabled = filters != TaskFilters())
        IntelliJButton("Compare tasks…", { actions.dispatch(ComparisonIntent.Open) }, enabled = !state.loading)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            "Review and retry read Git data on the host. Use trusted repositories only.",
            Modifier.weight(1f).padding(vertical = Spacing.sm.dp),
            color = colors.textSecondary,
        )
        IntelliJButton("Integration history…", { actions.dispatch(PlanIntent.History(true)) })
    }
    state.error?.let { Text(it, color = colors.error) }
    if (visible.isEmpty()) {
        val label = if (state.archive.records.isEmpty()) "No tasks yet" else "No matching tasks"
        Text(label, Modifier.padding(vertical = Spacing.md.dp), color = colors.textSecondary)
    }
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(visible, key = { it.task.id }) { record ->
            HorizontalDivider(color = colors.border)
            val copy = state.workspaces.singleOrNull { it.target == record.target && it.resolved == record.resolved }
            TaskHistoryRow(record, copy, sessions, actions)
        }
    }
}

@Composable
private fun TaskHistoryRow(
    record: TaskRecord,
    copy: SavedWorkspace?,
    sessions: DashboardSessions,
    actions: DashboardActions,
) {
    val task = record.task
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var removing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text(
                task.branch,
                Modifier.weight(1f),
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(task.phase.label, color = task.color())
            TaskDuration(task)
        }
        Text(record.target.label, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
        val time = task.queuedLabel()
        Text("${record.agent} · $time · ${task.base.take(8)}", color = colors.textSecondary)
        task.reason?.let { Text(it, color = colors.warning) }
        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
            val chat = copy?.let { sessions.chats[it.path] }
            if (removing) {
                IntelliJButton("Remove from history", { actions.dispatch(JournalIntent.Remove(task.id)) })
                IntelliJButton("Cancel", { removing = false })
            } else {
                if (copy != null && !task.active) {
                    IntelliJButton("Review result", { actions.dispatch(JournalIntent.Restore(task.id)) })
                }
                if (copy != null && chat != null) {
                    if (record.retryable) {
                        IntelliJButton(
                            "Retry…",
                            { actions.dispatch(JournalIntent.Restore(task.id, chat)) },
                            enabled = chat.acceptsTask(),
                        )
                    }
                    IntelliJButton("View agent", { actions.agent(copy, ChatIntent.Show(true)) })
                } else if (copy != null && copy.available && copy.path !in sessions.chats) {
                    IntelliJButton("Open local copy", { actions.dispatch(DashboardIntent.Open(copy.target)) })
                }
                if (!task.active) IntelliJButton("Remove…", { removing = true })
            }
        }
    }
}

@Composable
internal fun WorktreeTask.color() =
    with(LocalIntelliJColors.current) {
        when (phase) {
            TaskPhase.COMPLETED -> success
            TaskPhase.FAILED -> error
            TaskPhase.CANCELLED -> textSecondary
            else -> accent
        }
    }

@Composable
internal fun ColumnScope.TaskTemplates(
    templates: Map<String, String>,
    draft: TaskAssignment,
    dispatch: (DashboardIntent) -> Unit,
    back: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var name by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<String?>(null) }
    Text("Branch · ${draft.row.label}", color = colors.textPrimary)
    Text(
        "Templates store task text locally for all projects. Omit secrets.",
        Modifier.padding(vertical = Spacing.sm.dp),
        color = colors.textSecondary,
    )
    val key = name.trim()
    val exists = templates.keys.any { it.equals(key, ignoreCase = true) }
    val tooLong = draft.prompt.length > TASK_TEXT_LIMIT
    if (draft.prompt.isNotBlank()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
            IntelliJTextField(
                name,
                { name = it.take(64) },
                Modifier.weight(1f),
                placeholder = "Template name",
                inputModifier = Modifier.semantics { contentDescription = "Template name" },
            )
            IntelliJButton(
                "Save template",
                {
                    dispatch(JournalIntent.Template(key, draft.prompt))
                    name = ""
                },
                enabled =
                    key.isNotEmpty() && !exists && templates.size < TEMPLATE_LIMIT && !tooLong,
                style = ButtonStyle.PRIMARY,
            )
        }
        if (exists) Text("This name is already saved.", color = colors.textSecondary)
        if (templates.size >= TEMPLATE_LIMIT) Text("Remove a template to save another.", color = colors.warning)
        if (tooLong) {
            Text("Task text exceeds $TASK_TEXT_LIMIT characters.", color = colors.warning)
        }
    } else if (templates.isEmpty()) {
        Text("Enter a task first to save it as a template.", color = colors.textSecondary)
    }
    LazyColumn(Modifier.weight(1f, fill = false).padding(top = Spacing.sm.dp), verticalArrangement = space) {
        items(templates.keys.sorted(), key = { it }) { title ->
            HorizontalDivider(color = colors.border)
            val text = templates.getValue(title)
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = colors.textPrimary)
                if (removing == title) {
                    IntelliJButton("Delete template", {
                        dispatch(JournalIntent.Template(title, null))
                        removing = null
                    })
                    IntelliJButton("Cancel", { removing = null })
                } else {
                    IntelliJButton(
                        if (draft.prompt.isBlank()) "Use template" else "Append",
                        {
                            val prompt = if (draft.prompt.isBlank()) text else draft.prompt + "\n" + text
                            dispatch(CoordinationIntent.Edit(draft.copy(prompt = prompt)))
                            back()
                        },
                    )
                    IntelliJButton("Delete…", { removing = title })
                }
            }
            Text(text, color = colors.textSecondary)
        }
    }
}
