package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteGitSyncPanel(
    state: GitSyncState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val preview = state.preview
    val pushing = preview.operation == GitAction.PUSH
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Host · ${state.status.label}", color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
            val tip = preview.tip.take(8).ifEmpty { "Not fetched" }
            Text(
                "Upstream · ${preview.upstream} · $tip",
                color = colors.textSecondary,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
        if (!state.reviewing) IntelliJButton("Fetch", { dispatch(GitSyncIntent.Fetch) })
    }
    when {
        state.reviewing -> {
            val warning =
                if (pushing) {
                    val count = if (preview.outgoing == 1) "1 commit" else "all ${preview.outgoing} commits"
                    "Publish $count to ${preview.upstream}. Uncommitted files stay on the host."
                } else {
                    val count = if (preview.incoming == 1) "1 commit" else "all ${preview.incoming} commits"
                    "Apply $count to ${state.status.branch} on the host. This clears download selections and requires a clean working tree."
                }
            Text(warning, color = colors.warning)
        }

        preview.tip.isEmpty() -> {
            Text("Fetch the upstream branch to preview commits.", color = colors.textSecondary)
        }

        preview.diverged -> {
            Text("Branches have diverged. Resolve on the host, then fetch again.", color = colors.warning)
        }

        preview.total == 0 -> {
            Text("Up to date with the cached upstream.", color = colors.success)
        }

        preview.completed != GitAction.FETCH -> {
            Text("Showing cached commits. Fetch to check for upstream changes.", color = colors.textSecondary)
        }
    }
    if (preview.total == 0) return
    HorizontalDivider(color = colors.border)
    val incoming = "Incoming · ${preview.incoming}"
    val outgoing = "Outgoing · ${preview.outgoing}"
    if (preview.diverged) {
        Row(horizontalArrangement = space) {
            IntelliJButton(incoming, { dispatch(GitSyncIntent.Direction(false)) }, enabled = preview.showingOutgoing)
            IntelliJButton(outgoing, { dispatch(GitSyncIntent.Direction(true)) }, enabled = !preview.showingOutgoing)
        }
    } else {
        Text(if (preview.showingOutgoing) outgoing else incoming, color = colors.accent)
    }
    key(preview.token, preview.offset, preview.showingOutgoing, state.reviewing) {
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
            items(preview.commits, key = { it.id }) { commit ->
                SelectionContainer {
                    Column {
                        Text(
                            commit.subject.ifEmpty { "Untitled commit" },
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${commit.id.take(8)} · ${commit.author} · ${commit.date.take(10)}",
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
    if (preview.total > HISTORY_PAGE_SIZE) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text("Page ${preview.offset / HISTORY_PAGE_SIZE + 1}", Modifier.weight(1f), color = colors.textSecondary)
            IntelliJButton("Newer", { dispatch(GitSyncIntent.Page(false)) }, enabled = preview.offset > 0)
            IntelliJButton(
                "Older",
                { dispatch(GitSyncIntent.Page(true)) },
                enabled = preview.offset + preview.commits.size < preview.total,
            )
        }
    }
    if (preview.operation != null) {
        HorizontalDivider(color = colors.border)
        val label =
            when {
                state.reviewing && pushing -> "Push commits"
                state.reviewing -> "Fast-forward on host"
                pushing -> "Review push…"
                else -> "Review pull…"
            }
        val intent = if (state.reviewing) GitSyncIntent.Confirm else GitSyncIntent.Review
        IntelliJButton(label, { dispatch(intent) }, style = ButtonStyle.PRIMARY)
    }
}
