package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteWorktreesPanel(
    state: WorktreeState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    if (state.review != null || state.creating) {
        WorktreeForm(state, dispatch)
        return
    }
    val send by rememberUpdatedState(dispatch)
    if (state.watching) {
        LaunchedEffect(state.list.current) {
            while (true) {
                delay(MONITOR_INTERVAL_MS)
                send(WorktreeIntent.Tick)
            }
        }
    }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        IntelliJCheckbox(state.watching, { dispatch(WorktreeIntent.Watch(it)) }, label = "Monitor")
        Text(if (state.watching) "Every 15 s" else "", Modifier.weight(1f), color = colors.textSecondary)
        IntelliJButton("Refresh", { dispatch(WorktreeIntent.Refresh) })
        IntelliJButton(
            "New worktree…",
            { dispatch(WorktreeIntent.New) },
            style = ButtonStyle.PRIMARY,
            enabled = state.canCreate,
        )
    }
    HorizontalDivider(color = colors.border)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(state.list.entries.sortedBy { it.path != state.list.current }, key = { it.path }) { row ->
            WorktreeRow(row, state.list.current, dispatch)
        }
    }
    HorizontalDivider(color = colors.border)
    Text(
        "Switch clears download selections. Existing agents stay in their folders.",
        color = colors.textSecondary,
    )
}

@Composable
private fun WorktreeRow(
    row: WorktreeEntry,
    current: String,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val selected = row.path == current
    val status =
        buildList {
            if (row.main) add("Main")
            if (row.locked) add("Locked")
            when {
                !row.available -> add(if (row.prunable) "Missing" else "Unavailable")
                row.changes > 0 -> add("Changes · ${row.changes}")
                else -> add("Clean")
            }
            if (row.ignored) add("Ignored files")
            if (!selected && !row.main && !row.locked && row.available && row.changes == 0 &&
                !row.ignored && row.blocked.isNotEmpty()
            ) {
                add(row.blocked)
            }
        }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val head = if (row.head == "(initial)") "No commits" else row.head.take(8)
            Text(
                "${row.label} · $head",
                color = if (selected) colors.accent else colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                status.joinToString(" · "),
                color = if (row.changes > 0 || !row.available || row.ignored) colors.warning else colors.textSecondary,
            )
        }
        if (selected) {
            Text("Current", color = colors.success)
        } else if (row.available) {
            IntelliJButton(
                "Switch",
                { dispatch(WorktreeIntent.Switch(row.path)) },
                Modifier.semantics { contentDescription = "Switch to ${row.label}" },
            )
            if (row.removable(current)) {
                IntelliJButton(
                    "Remove…",
                    { dispatch(WorktreeIntent.Remove(row.path)) },
                    Modifier.semantics { contentDescription = "Remove ${row.label}" },
                )
            }
        }
    }
    Text(row.path, color = colors.textSecondary)
}

@Composable
private fun ColumnScope.WorktreeForm(
    state: WorktreeState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val review = state.review
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        if (review == null) {
            item {
                Text("Create a separate checkout for an agent or task.", color = colors.textPrimary)
                Text(state.parent, color = colors.textSecondary)
            }
            item {
                IntelliJTextField(
                    state.folder,
                    { dispatch(WorktreeIntent.Folder(it)) },
                    label = "Folder name",
                    placeholder = "shop-cart",
                    inputModifier = Modifier.semantics { contentDescription = "Worktree folder" },
                )
            }
            item {
                IntelliJTextField(
                    state.branch,
                    { dispatch(WorktreeIntent.Branch(it)) },
                    label = "New or unused local branch",
                    placeholder = "agent/cart",
                    inputModifier = Modifier.semantics { contentDescription = "Worktree branch" },
                )
            }
            item {
                val source = if (state.existing != null) "Use existing branch" else "Create branch at current commit"
                val hint = "$source · ${(state.existing ?: state.list.active.head).take(8)}"
                Text(
                    state.problem ?: hint,
                    color = if (state.problem == null) colors.textPrimary else colors.textSecondary,
                )
            }
        } else {
            item {
                val action =
                    when {
                        !state.creating -> "Keep branch"
                        state.existing != null -> "Check out existing branch"
                        else -> "Create branch"
                    }
                Text(
                    "$action · ${review.branch} · ${review.start.take(8)}",
                    color = colors.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                )
                Text(review.path, color = colors.textPrimary)
            }
            item {
                HorizontalDivider(color = colors.border)
                if (state.creating) {
                    Text(
                        "Only committed files are checked out. Git hooks may run. The current folder stays open.",
                        color = colors.textSecondary,
                    )
                } else {
                    Text(
                        "Delete this folder on the host. Stop agents and terminals using it first.",
                        color = colors.warning,
                    )
                    Text(
                        "The branch and local copy are kept. Git checks the folder again before removal.",
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
    if (review == null) {
        IntelliJButton("Review worktree…", { dispatch(WorktreeIntent.Review) }, enabled = state.problem == null)
    } else {
        IntelliJButton(
            if (state.creating) "Create on host" else "Remove on host",
            { dispatch(WorktreeIntent.Confirm) },
            style = if (state.creating) ButtonStyle.PRIMARY else ButtonStyle.DANGER,
        )
    }
}
