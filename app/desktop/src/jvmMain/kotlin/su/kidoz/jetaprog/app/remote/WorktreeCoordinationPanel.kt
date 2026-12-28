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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun SharedCheckoutWarning(count: Int) {
    if (count > 1) {
        Text(
            "$count agents share this checkout. Concurrent edits can conflict.",
            color = LocalIntelliJColors.current.warning,
        )
    }
}

@Composable
internal fun ColumnScope.CoordinationPanel(
    board: CoordinationState,
    dashboard: DashboardState,
    sessions: DashboardSessions,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val selected = board.selected
    val diff = board.status?.diff
    val back =
        when {
            diff != null || board.result?.diff != null -> "Back to files"
            board.templatesFor != null -> "Back to tasks"
            dashboard.history != null -> "Back to history"
            board.drafts != null -> "Back to worktrees"
            selected != null -> "Back to worktrees"
            else -> "Back to dashboard"
        }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            when {
                board.templatesFor != null -> "Task templates"
                board.retry != null -> "Retry task"
                board.drafts != null -> "Assign tasks"
                board.result != null -> "Task result"
                selected == null -> "Worktree agents"
                else -> "Worktree changes"
            },
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        IntelliJButton(back, { actions.dispatch(CoordinationIntent.Back) })
        IntelliJButton("Close", actions.dismiss)
    }
    val target = selected?.let { board.source.checkout(it.path) } ?: board.source.target
    Text(
        target.label,
        Modifier.padding(vertical = Spacing.sm.dp),
        color = colors.textSecondary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    (board.error ?: dashboard.error)?.let { Text(it, color = colors.error) }
    if (board.busy) {
        Text("Reading Git over SSH…", color = colors.textSecondary)
        return
    }
    val list = board.list
    if (board.templatesFor != null) {
        TaskTemplates(dashboard.archive.templates, board.templatesFor, actions.dispatch) {
            actions.dispatch(CoordinationIntent.Templates(null))
        }
        return
    }
    if (board.drafts != null) {
        TaskAssignments(board, dashboard, sessions, actions.dispatch)
        return
    }
    if (selected != null) {
        val status = board.status
        if (status != null) {
            if (board.result?.diff != null) {
                RevisionComparison(board.result.task.base, selected.head, board.result.diff)
            } else if (diff == null) {
                ChangedFiles(status, board.result, actions.dispatch)
            } else {
                GitComparison(diff, status.entries.single { it.path == diff.path })
            }
        }
        return
    }
    if (list == null) {
        Text(
            "Read worktrees and changes in a trusted repository. Git can run filters configured on the host.",
            color = colors.textSecondary,
        )
        IntelliJButton("Read worktrees", { actions.dispatch(CoordinationIntent.Refresh) }, style = ButtonStyle.PRIMARY)
        return
    }
    val groups = dashboard.workspaces.groupBy { it.checkout() }
    val rows = list.entries.sortedBy { it.path != list.current }
    val total = rows.sumOf { sessions.agentCount(groups[board.source.checkout(it.path)].orEmpty()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            (if (rows.size == 1) "1 worktree" else "${rows.size} worktrees") +
                (if (total == 1) " · 1 active agent" else " · $total active agents"),
            Modifier.weight(1f),
            color = colors.textPrimary,
        )
        IntelliJButton("Assign tasks…", { actions.dispatch(CoordinationIntent.Assign) }, style = ButtonStyle.PRIMARY)
        IntelliJButton("Refresh worktrees", { actions.dispatch(CoordinationIntent.Refresh) })
    }
    Text(
        "Agent activity is live in open projects. Refresh to update Git changes.",
        Modifier.padding(vertical = Spacing.sm.dp),
        color = colors.textSecondary,
    )
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(rows, key = { it.path }) { row ->
            val checkout = board.source.checkout(row.path)
            HorizontalDivider(color = colors.border)
            CheckoutAgents(row, checkout, groups[checkout].orEmpty(), sessions, actions)
        }
    }
}

@Composable
private fun CheckoutAgents(
    row: WorktreeEntry,
    checkout: SshEndpoint,
    copies: List<SavedWorkspace>,
    sessions: DashboardSessions,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val kind = if (row.main) " · Main worktree" else ""
                val locked = if (row.locked) " · Locked" else ""
                Text(
                    "${row.label}$kind$locked",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(row.path, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
            }
            if (row.available) {
                IntelliJButton(
                    when (row.changes) {
                        0 -> "Clean"
                        1 -> "1 change"
                        else -> "${row.changes} changes"
                    },
                    { actions.dispatch(CoordinationIntent.Changes(row.path)) },
                    Modifier.semantics { contentDescription = "Show changes in ${row.label}" },
                )
            } else {
                Text("Unavailable", color = colors.warning)
            }
        }
        val active = sessions.agentCount(copies)
        SharedCheckoutWarning(active)
        if (row.available && active == 1 && copies.any { sessions.chats[it.path]?.canResumeOffline == true }) {
            Text("Resuming would share this checkout with another agent.", color = colors.warning)
        }
        if (copies.isEmpty() && row.available) {
            IntelliJButton("Compare files", { actions.workspaces(checkout) })
        }
        for (copy in copies) {
            if (copies.size > 1) Text(copy.target.folder, color = colors.textSecondary)
            if (copy.path in sessions.chats) {
                val chat = sessions.chats[copy.path]
                chat?.task?.let { TaskProgress(it, copy, actions) }
                val status =
                    when {
                        chat == null -> "No SSH chat"
                        chat.approval != null -> "Approval needed"
                        else -> "${chat.adapter} · ${chat.status.label}"
                    }
                FlowRow(
                    horizontalArrangement = space,
                    verticalArrangement = space,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(status, color = if (chat?.approval != null) colors.warning else colors.textPrimary)
                    IntelliJButton(
                        if (chat?.approval != null) "Review request" else "View agent",
                        { actions.agent(copy, ChatIntent.Show(true)) },
                    )
                    if (row.available && chat?.canResumeOffline == true && chat.task?.active != true) {
                        IntelliJButton("Resume agent", { actions.agent(copy, ChatIntent.Resume) })
                    }
                }
                for (terminal in sessions.terminals[copy.path].orEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                        Text("${terminal.agent} · Running", color = colors.success, modifier = Modifier.weight(1f))
                        IntelliJButton("Terminal ${terminal.tab}", { actions.terminal(copy, terminal) })
                    }
                }
            } else if (copy.available) {
                IntelliJButton("Open local copy", { actions.dispatch(DashboardIntent.Open(copy.target)) })
            } else if (row.available) {
                IntelliJButton("Compare files", { actions.workspaces(copy.target) })
            }
        }
    }
}

@Composable
private fun ColumnScope.ChangedFiles(
    status: GitStatus,
    result: TaskReview?,
    dispatch: (DashboardIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Text(status.label, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
    if (status.limited) Text("Showing the first 200 changed files.", color = colors.warning)
    if (status.skipped > 0) Text("${status.skipped} excluded or unsupported paths hidden.", color = colors.warning)
    if (result != null) {
        Text(
            "Since launch at ${result.task.base.take(8)} · Includes all changes on this branch",
            color = colors.textSecondary,
        )
    }
    if (status.entries.isEmpty()) Text("No visible uncommitted changes.", color = colors.textSecondary)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        val detail = result?.detail
        if (detail != null) {
            item {
                Text("Committed · ${detail.files.size}", color = colors.textPrimary)
                if (detail.limited) Text("Showing the first 200 committed files.", color = colors.warning)
                if (detail.skipped > 0) Text("${detail.skipped} committed paths hidden.", color = colors.warning)
            }
            items(detail.files, key = { "Committed/${it.path}" }) { CommittedTaskFile(it, dispatch) }
        }
        val conflicts = status.entries.filter { it.codes == "UU" }
        items(conflicts, key = { "Conflict/${it.path}" }) {
            Text("Conflict · ${it.path}", color = colors.warning)
        }
        for (staged in listOf(true, false)) {
            val entries = status.entries.filter { it.reviewable(staged) }
            if (entries.isEmpty()) continue
            val label = if (staged) "Staged" else "Working tree"
            item { Text("$label · ${entries.size}", color = colors.textSecondary) }
            items(entries, key = { "$label/${it.path}" }) { entry ->
                GitChangeRow(entry, staged) { dispatch(CoordinationIntent.Diff(entry.path, staged)) }
            }
        }
    }
}
