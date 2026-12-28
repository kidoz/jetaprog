package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.TaskAssignments(
    board: CoordinationState,
    dashboard: DashboardState,
    sessions: DashboardSessions,
    dispatch: (DashboardIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val rows = checkNotNull(board.list).entries.filter { board.retry == null || it.path == board.source.resolved }
    val drafts = checkNotNull(board.drafts)
    val groups = dashboard.workspaces.groupBy { it.checkout() }
    val tasks = drafts.values.filter { it.prompt.isNotBlank() }

    fun copies(row: WorktreeEntry) = groups[board.source.checkout(row.path)].orEmpty()
    val stale =
        tasks.any {
            val chat = sessions.chats[it.copy.path]
            sessions.taskProblem(it.row, copies(it.row)) != null || chat == null ||
                !it.matches(chat)
        }
    Text(
        when {
            board.retry == null -> "Enter one task per clean worktree. Up to three agents run at once per batch."
            board.retry.retryText.isBlank() -> "Check for partial work. Enter a new instruction."
            else -> "Check for partial work. Review the instruction, branch and current chat before retrying."
        },
        color = colors.textSecondary,
    )
    LazyColumn(Modifier.weight(1f, fill = false).padding(vertical = Spacing.sm.dp), verticalArrangement = space) {
        items(rows.sortedBy { sessions.taskProblem(it, copies(it)) != null }, key = { it.path }) { row ->
            val members = copies(row)
            val problem = sessions.taskProblem(row, members)
            val draft = drafts[row.path]
            HorizontalDivider(color = colors.border)
            Text(row.label, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            Text(row.path, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
            if (problem == null) {
                val copy = members.single { it.path in sessions.chats }
                val chat = checkNotNull(sessions.chats[copy.path])
                Text("${chat.adapter} · ${chat.taskMode}", color = colors.textPrimary)
                IntelliJTextField(
                    draft?.prompt.orEmpty(),
                    { text ->
                        val entry = chat.assignment(copy, row, text)
                        dispatch(CoordinationIntent.Edit(entry))
                    },
                    modifier =
                        Modifier
                            .padding(vertical = Spacing.xs.dp)
                            .heightIn(max = Dimensions.agentIntroMinHeight.dp),
                    inputModifier = Modifier.semantics { contentDescription = "Task for ${row.label}" },
                    singleLine = false,
                    placeholder = "Describe the task",
                )
            } else {
                Text(problem, color = colors.textSecondary)
            }
            Row(horizontalArrangement = space) {
                if (problem == null) {
                    val copy = members.single { it.path in sessions.chats }
                    val chat = checkNotNull(sessions.chats[copy.path])
                    val entry = draft ?: chat.assignment(copy, row, "")
                    IntelliJButton(
                        "Templates…",
                        { dispatch(CoordinationIntent.Templates(entry)) },
                        Modifier.semantics { contentDescription = "Templates for ${row.label}" },
                    )
                }
                if (draft != null && draft.prompt.isNotEmpty()) {
                    IntelliJButton("Clear task", { dispatch(CoordinationIntent.Edit(draft.copy(prompt = ""))) })
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(bottom = Spacing.xs.dp), color = colors.border)
    val tooLong = board.keepText && tasks.any { it.prompt.length > TASK_TEXT_LIMIT }
    IntelliJCheckbox(
        board.keepText,
        { dispatch(CoordinationIntent.Remember(it)) },
        label = "Save task text locally for retries after restart",
    )
    Text(
        if (tooLong) {
            "Saved instructions are limited to $TASK_TEXT_LIMIT characters."
        } else if (stale) {
            "A chat changed. Edit or clear the affected task."
        } else {
            "Agents can change files and commit on the host. Review results before integrating."
        },
        Modifier.padding(vertical = Spacing.xs.dp),
        color = if (stale || tooLong) colors.warning else colors.textSecondary,
    )
    IntelliJButton(
        if (tasks.size == 1) "Launch 1 task" else "Launch ${tasks.size} tasks",
        { dispatch(CoordinationIntent.Launch) },
        style = ButtonStyle.PRIMARY,
        enabled = tasks.isNotEmpty() && !stale && !tooLong,
    )
}

@Composable
internal fun TaskProgress(
    task: WorktreeTask,
    copy: SavedWorkspace,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val color = task.color()
    FlowRow(horizontalArrangement = space, itemVerticalAlignment = Alignment.CenterVertically) {
        Text("Task · ${task.phase.label} · ${task.branch}", color = color)
        TaskDuration(task)
        if (task.active) {
            IntelliJButton(
                if (task.phase == TaskPhase.QUEUED) "Cancel task" else "Stop task",
                { actions.agent(copy, ChatIntent.Stop) },
            )
        } else {
            IntelliJButton("Review result", { actions.dispatch(CoordinationIntent.Review(copy.resolved, task)) })
        }
    }
    task.reason?.let { Text(it, color = colors.textSecondary) }
}

@Composable
internal fun CommittedTaskFile(
    file: HistoryFile,
    dispatch: (DashboardIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(file.path, Modifier.weight(1f), color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
        Text(
            when (file.code) {
                "A" -> "Added"
                "D" -> "Deleted"
                else -> "Modified"
            },
            color = colors.textSecondary,
        )
        IntelliJButton(
            "Diff",
            { dispatch(CoordinationIntent.CommittedDiff(file.path)) },
            Modifier.semantics { contentDescription = "Show committed diff for ${file.path}" },
        )
    }
}
