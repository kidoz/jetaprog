package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteHistoryPanel(
    state: HistoryState,
    commits: LazyListState,
    changedFiles: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val detail = state.detail
    if (detail != null) {
        if (state.diff != null) {
            if (state.reverting) {
                RevisionComparison(detail.revision, detail.parent, state.diff)
            } else {
                RevisionComparison(detail.parent, detail.revision, state.diff)
            }
        } else if (state.reviewing) {
            ReplayReview(state, detail, dispatch)
        } else {
            CommitDetails(state, detail, changedFiles, dispatch)
        }
        return
    }

    val query = state.query
    val valid = state.author.validHistoryFilter() && state.message.validHistoryFilter()
    val submit =
        Modifier.onPreviewKeyEvent {
            if (it.key == Key.Enter && it.type == KeyEventType.KeyDown && valid) {
                dispatch(HistoryIntent.Search)
                true
            } else {
                false
            }
        }
    val scope =
        when {
            query.line > 0 -> "Line ${query.line} · ${query.path} · ${state.label}"
            query.path.isNotEmpty() -> "${state.label} · ${query.path}"
            else -> state.label
        }
    Text(
        scope,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Row(horizontalArrangement = space, verticalAlignment = Alignment.Bottom) {
        IntelliJTextField(
            state.author,
            { dispatch(HistoryIntent.Filter(it, state.message)) },
            modifier = Modifier.weight(1f),
            label = "Author",
            placeholder = "Name or email",
            inputModifier = submit,
        )
        IntelliJTextField(
            state.message,
            { dispatch(HistoryIntent.Filter(state.author, it)) },
            modifier = Modifier.weight(1.3f),
            label = "Message",
            placeholder = "Contains text",
            inputModifier = submit,
        )
        IntelliJButton(if (state.pending) "Filter" else "Refresh", { dispatch(HistoryIntent.Search) }, enabled = valid)
        if (state.author.isNotEmpty() || state.message.isNotEmpty() || state.pending) {
            IntelliJButton("Reset", { dispatch(HistoryIntent.Reset) })
        }
    }
    if (!valid) Text("Use up to 128 characters per filter on one line.", color = colors.error)
    if (state.base.isNotEmpty()) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text("Compare from ${state.base.take(8)}", Modifier.weight(1f), color = colors.accent)
            IntelliJButton("Clear base", { dispatch(HistoryIntent.ClearBase) })
        }
    }
    HorizontalDivider(color = colors.border)
    if (state.commits.isEmpty()) {
        val label = if (query.anchor.isEmpty()) "No commits yet." else "No matching commits."
        Text(label, color = colors.textSecondary)
        return
    }
    LazyColumn(Modifier.weight(1f, fill = false), state = commits, verticalArrangement = space) {
        items(state.commits, key = { it.id }) { commit ->
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        commit.subject.ifEmpty { "Untitled commit" },
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = space) {
                        Text(commit.id.take(8), color = colors.accent, fontFamily = JetaProgFonts.codeFont)
                        Text(
                            "${commit.author} · ${commit.date.take(10)}",
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val action =
                    when (state.base) {
                        "" -> "Inspect"
                        commit.id -> "Base"
                        else -> "Compare"
                    }
                IntelliJButton(
                    action,
                    { dispatch(HistoryIntent.Inspect(commit.id)) },
                    Modifier.semantics { contentDescription = "$action ${commit.id.take(8)}" },
                    enabled = state.base != commit.id,
                )
            }
        }
    }
    HorizontalDivider(color = colors.border)
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text("Page ${query.offset / HISTORY_PAGE_SIZE + 1}", Modifier.weight(1f), color = colors.textSecondary)
        IntelliJButton("Newer", { dispatch(HistoryIntent.Page(false)) }, enabled = !state.pending && query.offset > 0)
        IntelliJButton("Older", { dispatch(HistoryIntent.Page(true)) }, enabled = !state.pending && state.more)
    }
}

@Composable
private fun ColumnScope.CommitDetails(
    state: HistoryState,
    detail: HistoryDetail,
    changedFiles: LazyListState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val commit = state.commits.single { it.id == detail.revision }
    val from =
        when {
            state.base.isNotEmpty() -> "Base ${state.base.take(8)}"
            detail.parent.isEmpty() -> "Empty tree"
            else -> "Parent ${detail.parent.take(8)}"
        }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$from → ${commit.id.take(8)}",
            Modifier.weight(1f),
            color = colors.accent,
            fontFamily = JetaProgFonts.codeFont,
        )
        state.replay?.let {
            val label = if (it.action == GitAction.CHERRY_PICK) "Cherry-pick…" else "Revert…"
            IntelliJButton(label, { dispatch(HistoryIntent.ReviewReplay) })
        }
        if (state.base.isEmpty() && !state.direct && state.incoming == null) {
            IntelliJButton("Set as base", { dispatch(HistoryIntent.SetBase) }, style = ButtonStyle.PRIMARY)
        }
    }
    LazyColumn(Modifier.weight(1f, fill = false), state = changedFiles, verticalArrangement = space) {
        item {
            SelectionContainer {
                Column(verticalArrangement = space) {
                    Text("${commit.author} · ${commit.date.replace('T', ' ')}", color = colors.textSecondary)
                    Text(commit.id, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
                    Text(detail.message.ifEmpty { "Untitled commit" }, color = colors.textPrimary)
                }
            }
        }
        item {
            HorizontalDivider(color = colors.border)
            val count = if (detail.limited) "200+" else detail.files.size.toString()
            Text("Changed files · $count", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            if (detail.merge && state.base.isEmpty()) {
                Text("Choose a mainline parent on the host to apply or revert a merge commit.", color = colors.warning)
            }
            if (detail.skipped >
                0
            ) {
                Text("${detail.skipped} excluded or unsupported paths hidden.", color = colors.textSecondary)
            }
        }
        items(detail.files, key = { it.path }) { file ->
            val (label, color) =
                when (file.code) {
                    "A" -> "Added" to colors.success
                    "D" -> "Deleted" to colors.error
                    else -> "Modified" to colors.accent
                }
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        file.path,
                        color = colors.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(label, color = color)
                }
                if (state.incoming == null && (state.query.path.isEmpty() || state.query.line > 0)) {
                    IntelliJButton(
                        "History",
                        { dispatch(HistoryIntent.ShowFile(file.path)) },
                        Modifier.semantics { contentDescription = "File history for ${file.path}" },
                    )
                }
                IntelliJButton(
                    "Diff",
                    { dispatch(HistoryIntent.Diff(file.path)) },
                    Modifier.semantics { contentDescription = "Revision diff for ${file.path}" },
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ReplayReview(
    state: HistoryState,
    detail: HistoryDetail,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val plan = checkNotNull(state.replay)
    val commit = state.commits.single { it.id == plan.revision }
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val verb = if (state.reverting) "Revert" else "Cherry-pick"
    val origin = plan.source?.let { " from ${it.name}" }.orEmpty()
    val effect = if (state.reverting) "Commit the inverse patch." else "Apply the patch as a new commit."
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        item {
            Text(
                "Destination · ${plan.branch} · ${plan.head.take(8)}",
                color = colors.accent,
                fontFamily = JetaProgFonts.codeFont,
            )
            Text("${commit.id.take(8)}$origin · ${commit.subject}", color = colors.textPrimary)
            Text(effect, color = colors.textPrimary)
            Text(
                "Git may pause for conflicts. Host hooks may run. Download selections will be cleared.",
                color = colors.textSecondary,
            )
        }
        item {
            HorizontalDivider(color = colors.border)
            val direction = if (state.reverting) "Inverse patch" else "Commit patch"
            Text("$direction · ${detail.files.size}", color = colors.textSecondary)
        }
        items(detail.files, key = { it.path }) { file ->
            val code =
                when (file.code) {
                    "A" -> if (state.reverting) "Delete" else "Add"
                    "D" -> if (state.reverting) "Add" else "Delete"
                    else -> "Modify"
                }
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Text("$code · ${file.path}", Modifier.weight(1f), color = colors.textPrimary)
                IntelliJButton(
                    "Diff",
                    { dispatch(HistoryIntent.Diff(file.path)) },
                    Modifier.semantics { contentDescription = "Patch for ${file.path}" },
                )
            }
        }
    }
    IntelliJButton("$verb on host", { dispatch(IntegrationIntent.Confirm) }, style = ButtonStyle.PRIMARY)
}

@Composable
internal fun ColumnScope.RevisionComparison(
    from: String,
    to: String,
    diff: HistoryDiff,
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
        Text("Comparing revisions…", color = colors.textSecondary)
        return
    }

    fun heading(
        id: String,
        mode: String,
    ): String {
        val revision = id.take(8).ifEmpty { "Empty tree" }
        return when {
            mode == "000000" -> "$revision · absent"
            diff.oldMode != diff.newMode -> "$revision · $mode"
            else -> revision
        }
    }
    ReviewLines(result, heading(from, diff.oldMode), heading(to, diff.newMode))
}
