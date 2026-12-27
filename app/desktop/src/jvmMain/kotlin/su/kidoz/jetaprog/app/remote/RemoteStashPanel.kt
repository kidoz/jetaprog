package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteStashPanel(
    state: StashState,
    stashList: LazyListState,
    stashFiles: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val review = state.review
    if (review?.comparison != null) {
        val (left, right) =
            when (state.part) {
                StashPart.STAGED -> "Base" to "Index"
                StashPart.WORKING -> "Index" to "Files"
                else -> "" to "Files"
            }
        RevisionComparison(left, right, review.comparison)
        return
    }
    Text(
        state.status.label,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (review == null) {
        StashList(state.list.entries, stashList, dispatch)
        return
    }
    val selected = state.selected
    val confirming = state.confirming
    val position = if (confirming == null) stashFiles else rememberLazyListState()
    LazyColumn(Modifier.weight(1f, fill = false), state = position, verticalArrangement = space) {
        item {
            if (selected == null) {
                Text(
                    "Saves staged and unstaged changes on the host. Untracked files stay in place.",
                    color = colors.textSecondary,
                )
                IntelliJTextField(
                    state.message,
                    { dispatch(StashIntent.Edit(it)) },
                    label = "Stash message",
                    placeholder = "Optional description",
                    error = if (state.message.validHistoryFilter()) null else "Use one line up to 128 characters.",
                )
            } else {
                StashSummary(checkNotNull(review.position), selected)
            }
        }
        if (confirming != null) {
            item {
                val warning =
                    when (confirming) {
                        GitAction.STASH_DROP -> "Remove this stash without applying it. You cannot undo this here."
                        GitAction.STASH_POP -> "Restore files and staging. Drop the stash only on success."
                        else -> "Restore files and staging on the host. Keep this stash in the list."
                    }
                Text(warning, color = if (confirming == GitAction.STASH_DROP) colors.error else colors.warning)
            }
        }
        for ((part, files) in review.files.groupBy { it.part }) {
            item {
                Text(
                    "${part.label} · ${files.size}",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(files, key = { "${it.part}/${it.path}" }) { file ->
                if (confirming == null) {
                    GitChangeRow(GitEntry(file.path, file.code + "."), true, "${part.label} diff for ${file.path}") {
                        dispatch(StashIntent.Diff(file))
                    }
                } else {
                    Text(file.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                }
            }
        }
    }
    HorizontalDivider(color = colors.border)
    if (selected != null && confirming == null) {
        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
            IntelliJButton(
                "Apply…",
                { dispatch(StashIntent.Review(GitAction.STASH_APPLY)) },
                style = ButtonStyle.PRIMARY,
            )
            IntelliJButton("Pop…", { dispatch(StashIntent.Review(GitAction.STASH_POP)) })
            IntelliJButton("Drop…", { dispatch(StashIntent.Review(GitAction.STASH_DROP)) })
        }
    } else {
        val label =
            when (confirming) {
                GitAction.STASH_DROP -> "Drop stash"
                GitAction.STASH_POP -> "Pop stash"
                GitAction.STASH_APPLY -> "Apply stash"
                else -> "Create stash"
            }
        IntelliJButton(
            label,
            { dispatch(StashIntent.Confirm) },
            style = if (confirming == GitAction.STASH_DROP) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
            enabled = state.message.validHistoryFilter(),
        )
    }
}

@Composable
private fun ColumnScope.StashList(
    entries: List<StashEntry>,
    list: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text("Stashes · ${entries.size}", Modifier.weight(1f), color = colors.textSecondary)
        IntelliJButton("Refresh", { dispatch(StashIntent.Refresh) })
        IntelliJButton("New stash…", { dispatch(StashIntent.Inspect()) }, style = ButtonStyle.PRIMARY)
    }
    if (entries.isEmpty()) Text("No stashes in this repository.", color = colors.textSecondary)
    LazyColumn(Modifier.weight(1f, fill = false), state = list, verticalArrangement = space) {
        itemsIndexed(entries) { index, entry ->
            HorizontalDivider(color = colors.border)
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { StashSummary(index, entry) }
                IntelliJButton(
                    "Inspect",
                    { dispatch(StashIntent.Inspect(index)) },
                    Modifier.semantics { contentDescription = "Inspect stash@{$index}" },
                )
            }
        }
    }
}

@Composable
private fun StashSummary(
    index: Int,
    entry: StashEntry,
) {
    val colors = LocalIntelliJColors.current
    Text(entry.subject.ifBlank { "Untitled stash" }, color = colors.textPrimary)
    Text(
        "stash@{$index} · ${entry.id.take(8)} · ${entry.date.take(10)}",
        color = colors.textSecondary,
        fontFamily = JetaProgFonts.codeFont,
    )
}
