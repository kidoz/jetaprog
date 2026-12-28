package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteGitPanel(
    state: RemoteGitState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val status = state.status
    if (status == null) {
        if (state.created != null) {
            IntelliJButton("View commit", { dispatch(HistoryIntent.Created) })
        }
        Text(
            "Review changes in the remote repository",
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            "Use Git only in a trusted working tree. Git can run filters configured on the host. Your local copy stays unchanged.",
            color = colors.textSecondary,
        )
        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
            IntelliJButton("Read Git status", { dispatch(GitIntent.Refresh) }, style = ButtonStyle.PRIMARY)
            IntelliJButton("Commit…", { dispatch(GitCommitIntent.Open) })
            IntelliJButton("Stashes…", { dispatch(StashIntent.Open) })
            IntelliJButton("History…", { dispatch(HistoryIntent.Open) })
            IntelliJButton("Branches…", { dispatch(BranchIntent.Open) })
            IntelliJButton("Worktrees…", { dispatch(WorktreeIntent.Open) })
            IntelliJButton("Merge / rebase…", { dispatch(IntegrationIntent.Open) })
            IntelliJButton("Sync…", { dispatch(GitSyncIntent.Open) })
        }
        return
    }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.AccountTree, "Branch", tint = colors.accent)
        Text(
            status.label,
            Modifier.weight(1f),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (status.diff == null) {
        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
            IntelliJButton("Commit…", { dispatch(GitCommitIntent.Open) })
            IntelliJButton("Stashes…", { dispatch(StashIntent.Open) })
            IntelliJButton("History…", { dispatch(HistoryIntent.Open) })
            IntelliJButton("Branches…", { dispatch(BranchIntent.Open) })
            IntelliJButton("Worktrees…", { dispatch(WorktreeIntent.Open) })
            val operation =
                when (status.pendingReplay) {
                    GitAction.CHERRY_PICK -> "Resume cherry-pick…"
                    GitAction.REVERT -> "Resume revert…"
                    else -> "Merge / rebase…"
                }
            IntelliJButton(operation, { dispatch(IntegrationIntent.Open) })
            IntelliJButton("Sync…", { dispatch(GitSyncIntent.Open) })
            IntelliJButton("Refresh Git status", { dispatch(GitIntent.Refresh) })
        }
    }
    HorizontalDivider(color = colors.border)
    if (status.diff != null) {
        GitComparison(status.diff, status.entries.single { it.path == status.diff.path }, dispatch)
        return
    }
    if (status.limited) Text("Showing the first 200 changed files.", color = colors.warning)
    if (status.skipped >
        0
    ) {
        Text("${status.skipped} excluded or unsupported paths hidden.", color = colors.textSecondary)
    }
    if (status.entries.isEmpty()) {
        val label =
            if (status.skipped ==
                0
            ) {
                "No visible changes in this repository."
            } else {
                "No supported changes to review."
            }
        Text(label, color = colors.textSecondary)
        return
    }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        val conflicts = status.entries.filter { it.codes == "UU" }
        if (conflicts.isNotEmpty()) {
            item {
                Text(
                    "Conflicts · ${conflicts.size}",
                    color = colors.warning,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(conflicts, key = { "Conflict/${it.path}" }) { entry ->
                GitChangeRow(entry, staged = false) { dispatch(ConflictIntent.Open(entry.path)) }
            }
        }
        for (staged in listOf(true, false)) {
            val entries = status.entries.filter { it.code(staged) != '.' && it.codes != "UU" }
            if (entries.isEmpty()) continue
            val label = if (staged) "Staged" else "Changes"
            item {
                Text(
                    "$label · ${entries.size}",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(entries, key = { "$label/${it.path}" }) { entry ->
                GitChangeRow(entry, staged) { dispatch(GitIntent.Review(entry.path, staged)) }
            }
        }
    }
}

@Composable
internal fun GitChangeRow(
    entry: GitEntry,
    staged: Boolean,
    description: String? = null,
    onOpen: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val (label, color) =
        when (entry.code(staged)) {
            'A' -> "Added" to colors.success
            'D' -> "Deleted" to colors.error
            'M' -> "Modified" to colors.accent
            '?' -> "Untracked" to colors.vcsUntracked
            else -> "Conflict" to colors.warning
        }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            entry.path,
            Modifier.weight(1f),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
        )
        Text(label, color = color)
        if (entry.reviewable(staged)) {
            val side = if (staged) "staged" else "working tree"
            IntelliJButton(
                "Diff",
                onOpen,
                Modifier.semantics { contentDescription = description ?: "Show $side diff for ${entry.path}" },
            )
        } else {
            IntelliJButton(
                "Resolve…",
                onOpen,
                Modifier.semantics { contentDescription = "Resolve ${entry.path}" },
            )
        }
    }
}

@Composable
internal fun ColumnScope.GitComparison(
    diff: GitDiff,
    entry: GitEntry,
    dispatch: ((ExplorerIntent) -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    Text(
        diff.path,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    val comparison by produceState<DiskDiff?>(null, diff) {
        value = withContext(Dispatchers.Default) { compareDiskText(diff.left, diff.right) { ensureActive() } }
    }
    val result = comparison
    if (result == null) {
        Text("Comparing changes…", color = colors.textSecondary)
        return
    }
    val left = if (diff.staged) "HEAD" else "Index"
    val right = if (diff.staged) "Index" else "Working tree"
    val showMode = diff.oldMode != diff.newMode

    fun heading(
        side: String,
        mode: String,
    ) = when {
        mode == "000000" -> "$side · absent"
        showMode -> "$side · $mode"
        else -> side
    }
    ReviewLines(result, heading(left, diff.oldMode), heading(right, diff.newMode))
    if (dispatch == null) return
    HorizontalDivider(color = colors.border)
    if (entry.codes.none { it == '.' }) {
        Text("This replaces the entire staged version. Edits unique to the index may be lost.", color = colors.warning)
    } else {
        Text("Only the remote Git index changes. Working files stay unchanged.", color = colors.textSecondary)
    }
    IntelliJButton(
        if (diff.staged) "Unstage file" else "Stage file",
        { dispatch(GitIntent.Apply) },
        style = ButtonStyle.PRIMARY,
    )
}

@Composable
internal fun GitIndicator(entry: GitEntry) {
    val colors = LocalIntelliJColors.current
    val (label, color) =
        when {
            entry.codes == "UU" -> "Conflict" to colors.warning
            entry.codes == ".?" -> "Untracked" to colors.vcsUntracked
            entry.code(false) == '.' -> "Staged" to colors.success
            entry.code(true) != '.' -> "Partial" to colors.warning
            else -> "Modified" to colors.accent
        }
    Text(label, color = color)
}
