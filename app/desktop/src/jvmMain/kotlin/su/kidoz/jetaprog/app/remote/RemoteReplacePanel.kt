package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteReplacePanel(
    term: String,
    state: ReplaceState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val change = state.diff
    if (change != null) {
        Text(
            change.original.path,
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val diff by produceState<DiskDiff?>(null, change) {
            value =
                withContext(Dispatchers.Default) {
                    compareDiskText(change.original.text, change.text) { ensureActive() }
                }
        }
        val result = diff
        if (result == null) {
            Text("Comparing changes…", color = colors.textSecondary)
        } else {
            ReviewLines(result, "Remote · current", "After replacement")
        }
        return
    }
    val summary =
        when {
            state.changes.isEmpty() -> "Find “$term”"
            state.text.isEmpty() -> "Delete matches for “$term”"
            else -> "“$term” → “${state.text}”"
        }
    Text(
        summary,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (state.changes.isEmpty()) {
        ReplaceSelection(state, dispatch)
    } else {
        ReplacementReview(state, dispatch)
    }
}

@Composable
private fun ColumnScope.ReplaceSelection(
    state: ReplaceState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    IntelliJTextField(
        state.text,
        { dispatch(ReplaceIntent.Type(it)) },
        label = "Replace with",
        placeholder = "Literal text",
        inputModifier = Modifier.focusRequester(focus),
    )
    val problem = state.text.replacementProblem()
    when {
        problem != null -> Text(problem, color = colors.error)
        state.text.isEmpty() -> Text("An empty replacement deletes the matched text.", color = colors.warning)
        else -> Text("Preview reads only the selected files.", color = colors.textSecondary)
    }
    val all = state.selected.size == state.matches.size
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${state.selected.size} of ${state.matches.size} selected",
            Modifier.weight(1f),
            color = colors.textPrimary,
        )
        IntelliJButton(if (all) "Clear selection" else "Select all", { dispatch(ReplaceIntent.All(!all)) })
    }
    HorizontalDivider(color = colors.border)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(state.matches.keys.toList(), key = { it }) { path ->
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                IntelliJCheckbox(
                    path in state.selected,
                    { dispatch(ReplaceIntent.Pick(path, it)) },
                    accessibleLabel = "Replace $path",
                )
                Text(
                    path,
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val count = state.matches.getValue(path).size
                Text(if (count == 1) "1 match" else "$count matches", color = colors.textSecondary)
            }
        }
    }
    IntelliJButton(
        "Preview changes",
        { dispatch(ReplaceIntent.Preview) },
        enabled = state.selected.isNotEmpty() && problem == null,
        style = ButtonStyle.PRIMARY,
    )
}

@Composable
private fun ColumnScope.ReplacementReview(
    state: ReplaceState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val changes = state.changes
    val result = state.result
    val files = if (changes.size == 1) "1 file" else "${changes.size} files"
    if (result == null) {
        val count = changes.sumOf { it.count }
        val label = if (count == 1) "1 change" else "$count changes"
        Text("$label in $files · unchanged files excluded", color = colors.textSecondary)
    } else {
        val complete = result.verified == changes.size
        Text(
            "${result.verified} of ${changes.size} verified over SSH",
            color = if (complete) colors.success else colors.warning,
        )
        if (!complete) Text("Stopped. Check the unconfirmed file on the host before retrying.", color = colors.warning)
        Text(
            "To recover a file, open its preview and choose Edit history → Open original.",
            color = colors.textSecondary,
        )
    }
    HorizontalDivider(color = colors.border)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(changes.size) { index ->
            val change = changes[index]
            val path = change.original.path
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    path,
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    result == null -> {
                        Text(
                            if (change.count == 1) "1 change" else "${change.count} changes",
                            color = colors.textSecondary,
                        )
                        IntelliJButton(
                            "Diff",
                            { dispatch(ReplaceIntent.Diff(path)) },
                            Modifier.semantics { contentDescription = "Diff $path" },
                        )
                    }

                    index < result.verified -> {
                        Text("Verified", color = colors.success)
                    }

                    index == result.verified -> {
                        Text("Unconfirmed", color = colors.warning)
                    }

                    else -> {
                        Text("Not attempted", color = colors.textSecondary)
                    }
                }
            }
        }
    }
    if (result != null) return
    if (state.confirming) {
        ConfirmAction(
            "Write $files on the host only? The local backup replaces the previous batch. If a save fails, earlier changes remain.",
            "Replace over SSH",
            { dispatch(ExplorerIntent.Back) },
            { dispatch(ReplaceIntent.Apply) },
        )
    } else {
        IntelliJButton("Replace $files…", { dispatch(ReplaceIntent.Confirm) }, style = ButtonStyle.PRIMARY)
    }
}
