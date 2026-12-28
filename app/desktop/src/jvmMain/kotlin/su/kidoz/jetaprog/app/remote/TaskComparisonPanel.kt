package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.awt.datatransfer.StringSelection

@Composable
internal fun ColumnScope.TaskComparisonPanel(
    state: DashboardState,
    comparison: TaskComparison,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val detail = comparison.detail
    val position = rememberLazyListState()
    val back =
        when {
            comparison.busy -> "Cancel"
            detail != null -> "Back to results"
            comparison.results.isNotEmpty() -> "Change tasks"
            else -> "Back to history"
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (detail == null) "Compare tasks" else "Compare file",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        IntelliJButton(back, { actions.dispatch(ComparisonIntent.Back) })
        IntelliJButton("Close", actions.dismiss)
    }
    comparison.error?.let { Text(it, color = colors.error) }
    when {
        comparison.busy -> {
            Text("Reading task results over SSH…", color = colors.textSecondary)
        }

        detail != null -> {
            Text(
                detail.path,
                Modifier.padding(vertical = Spacing.sm.dp),
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
            )
            detail.finding?.let { Text(it, color = if (detail.needsReview) colors.warning else colors.textPrimary) }
            ReviewLines(detail.diff, detail.left, detail.right)
        }

        comparison.results.isEmpty() -> {
            TaskPicker(state, comparison, actions.dispatch)
        }

        else -> {
            ResultsTable(comparison, position, actions.dispatch)
        }
    }
}

@Composable
private fun ColumnScope.TaskPicker(
    state: DashboardState,
    comparison: TaskComparison,
    dispatch: (ComparisonIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val filters = checkNotNull(state.history)
    val tasks = state.archive.records.filter { filters.matches(it) && it.eligibleForComparison(state.workspaces) }
    val selected = tasks.filter { it.task.id in comparison.ids }
    Text(
        "Choose 2–3 finished tasks from linked worktrees in one trusted repository. Read results runs Git over SSH.",
        Modifier.padding(vertical = Spacing.sm.dp),
        color = colors.textSecondary,
    )
    if (tasks.size < 2) {
        Text("Too few tasks with saved workspaces. Check the history filters.", color = colors.warning)
    }
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(tasks, key = { it.task.id }) { record ->
            val task = record.task
            val picked = task.id in comparison.ids
            HorizontalDivider(color = colors.border)
            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJCheckbox(
                    picked,
                    { dispatch(ComparisonIntent.Pick(task.id)) },
                    Modifier.weight(1f),
                    label = task.branch,
                    enabled = picked || record.compatibleWith(selected),
                    accessibleLabel = "Select ${task.branch} for comparison",
                )
                Text(task.phase.label, color = task.color())
                TaskDuration(task)
            }
            Text(record.target.label, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
            Text(
                "${record.agent} · ${task.queuedLabel()} · ${task.base.take(8)}",
                Modifier.padding(bottom = Spacing.sm.dp),
                color = colors.textSecondary,
            )
        }
    }
    Row(Modifier.padding(top = Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${selected.size} selected", Modifier.weight(1f), color = colors.textSecondary)
        IntelliJButton(
            "Read results",
            { dispatch(ComparisonIntent.Read) },
            style = ButtonStyle.PRIMARY,
            enabled = selected.size in 2..MAX_COMPARE_TASKS,
        )
    }
}

private fun pathCount(count: Int) = if (count == 1) "1 path" else "$count paths"

@Composable
private fun ColumnScope.ResultsTable(
    comparison: TaskComparison,
    position: LazyListState,
    dispatch: (DashboardIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val results = comparison.results
    val paths = comparison.paths.filter { !comparison.overlapsOnly || it.overlap }
    LazyColumn(Modifier.weight(1f, fill = false).padding(top = Spacing.sm.dp), state = position) {
        item {
            FlowRow(
                horizontalArrangement = space,
                verticalArrangement = space,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Integration order", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
                IntelliJButton("Plan merges…", { dispatch(GuideIntent.Open) }, style = ButtonStyle.PRIMARY)
                CopyOrder(comparison)
                IntelliJButton("Refresh results", { dispatch(ComparisonIntent.Read) })
            }
            Text(
                "Includes edits since each task started. Reordering leaves Git unchanged.",
                Modifier.padding(top = Spacing.xs.dp),
                color = colors.textSecondary,
            )
            Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp), horizontalArrangement = space) {
                results.forEachIndexed { index, result ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                        Text(
                            "${index + 1}. ${result.task.branch}",
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(result.record.agent, color = colors.textSecondary)
                        Text("${result.task.phase.label} · ${result.task.duration()}", color = result.task.color())
                        Text(
                            "${result.task.base.take(8)} → ${result.status.head.take(8)}",
                            fontFamily = JetaProgFonts.codeFont,
                            color = colors.textSecondary,
                        )
                        Text(
                            "${pathCount(result.paths.size)} · ${result.entries.size} uncommitted",
                            color = colors.textSecondary,
                        )
                        if (result.partial) Text("Partial list · paths omitted", color = colors.warning)
                        result.status.pendingReplay?.let { Text("Git operation in progress", color = colors.warning) }
                        if (index > 0) {
                            IntelliJButton(
                                "Move earlier",
                                { dispatch(ComparisonIntent.Earlier(result.task.id)) },
                                Modifier.semantics { contentDescription = "Move ${result.task.branch} earlier" },
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.border)
            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${pathCount(comparison.paths.size)} · ${comparison.overlaps} overlapping",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                IntelliJCheckbox(
                    comparison.overlapsOnly,
                    { dispatch(ComparisonIntent.Filter) },
                    label = "Overlaps only",
                )
            }
            if (paths.isEmpty()) {
                Text(
                    if (comparison.overlapsOnly) "No overlapping paths shown" else "No changes shown",
                    color = colors.textSecondary,
                )
            }
        }
        items(paths, key = { it.path }) { path ->
            ComparisonPath(path, results, dispatch)
        }
    }
}

@Composable
private fun ComparisonPath(
    path: ResultPath,
    results: List<TaskResult>,
    dispatch: (ComparisonIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    HorizontalDivider(color = colors.border)
    Row(
        Modifier.fillMaxWidth().padding(top = Spacing.sm.dp),
        horizontalArrangement = space,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(path.path, Modifier.weight(1f), color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
        path.warning?.let { Text(it, color = colors.warning) }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp), horizontalArrangement = space) {
        results.forEachIndexed { index, result ->
            Text("${index + 1} · ${result.layers(path.path)}", Modifier.weight(1f), color = colors.textSecondary)
        }
    }
    if (path.conflict) {
        Text("Resolve existing conflicts in Git before comparing this path.", color = colors.warning)
        return
    }
    FlowRow(Modifier.padding(bottom = Spacing.sm.dp), horizontalArrangement = space, verticalArrangement = space) {
        val owners = path.owners
        owners.forEachIndexed { index, left ->
            val others = if (owners.size == 1) listOf(null) else owners.drop(index + 1)
            for (right in others) {
                val label =
                    when (right) {
                        null -> "View diff"
                        else -> "Compare ${results.indexOf(left) + 1} and ${results.indexOf(right) + 1}"
                    }
                IntelliJButton(
                    label,
                    { dispatch(ComparisonIntent.Inspect(path.path, listOfNotNull(left.task.id, right?.task?.id))) },
                    Modifier.semantics { contentDescription = "$label for ${path.path}" },
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CopyOrder(comparison: TaskComparison) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var label by remember(comparison.ids) { mutableStateOf("Copy order") }
    IntelliJButton(label, {
        scope.launch {
            label =
                try {
                    clipboard.setClipEntry(ClipEntry(StringSelection(comparison.order())))
                    "Order copied"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    "Retry copy"
                }
        }
    })
}
