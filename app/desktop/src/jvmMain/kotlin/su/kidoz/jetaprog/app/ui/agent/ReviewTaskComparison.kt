package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.PullState
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost

/** A missing snapshot on one side never represents deletion or an empty file. */
internal data class TaskVersion(
    val version: ReviewVersion?,
    val original: String?,
)

internal data class ReviewTask(
    val path: String,
    val title: String,
    val branch: String?,
    val checks: String,
    val pull: String?,
    val files: Map<String, TaskVersion>,
) {
    val label: String get() = listOfNotNull(title, branch ?: path).distinct().joinToString(" · ")
}

/** Compare only unambiguous checkout-relative identities, without reading either working tree. */
internal fun AgentUiState.taskVersions(): Map<String, TaskVersion> {
    val root = workspacePath.replace('\\', '/').trimEnd('/') + "/"
    if (workspacePath.isBlank()) return emptyMap()
    val latest = latestDiffs()
    val ambiguous = mutableSetOf<String>()
    return buildMap {
        for (row in reviewRows()) {
            val absolute = row.key.replace('\\', '/')
            if (!absolute.startsWith(root)) continue
            val relative = absolute.removePrefix(root)
            if (relative.split('/').any { it.isBlank() || it == "." || it == ".." }) continue
            if (relative in this) ambiguous += relative
            val base = reviewOriginals[row.key]
            put(relative, TaskVersion(reviewVersion(row.key, latest[row.key]), base))
        }
        ambiguous.forEach { remove(it) }
    }
}

@Composable
internal fun rememberReviewTask(
    state: AgentUiState,
    title: String,
    branch: String?,
    pull: String?,
): ReviewTask {
    val files =
        remember(
            state.workspacePath,
            state.turns,
            state.reviewContents,
            state.reviewRevisions,
            state.reviewOriginals,
        ) {
            state.taskVersions()
        }
    val checks =
        remember(state.turns, state.workspaceRevision, state.isStreaming, state.hasUnsavedEdits) {
            checkSummary(
                agentChecks(
                    state.turns,
                    state.workspaceRevision,
                    state.isStreaming,
                    state.hasUnsavedEdits,
                ),
            )
        }
    return ReviewTask(
        state.workspacePath,
        title,
        branch,
        checks,
        pull,
        files,
    )
}

@Composable
internal fun ReviewTaskComparison(
    host: AgentSessionHost,
    path: String,
    branch: String?,
    github: Map<String, PullState>,
    close: () -> Unit,
) {
    val trees by host.worktrees.collectAsState()
    val owners = listOf(host.main) + trees.map { it.session }
    val tasks =
        owners.map { owner ->
            key(owner) {
                val state by owner.state.collectAsState()
                val tree = trees.firstOrNull { it.session === owner }?.tree
                rememberReviewTask(
                    state,
                    tree?.taskName ?: state.telemetry.title ?: tree?.branch ?: "Main",
                    tree?.branch ?: branch,
                    github[state.workspacePath]?.badge,
                )
            }
        }
    CompareTasksDialog(path, tasks, close = close)
}

@Composable
internal fun CompareTasksDialog(
    path: String,
    tasks: List<ReviewTask>,
    initialRight: String? = null,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val left = tasks.singleOrNull { it.path == path }
    val others = tasks.filter { it.path != path && it.path.isNotBlank() }
    var selected by remember(path, initialRight) { mutableStateOf(initialRight ?: others.firstOrNull()?.path) }
    val right = others.singleOrNull { it.path == selected }
    DialogOverlay(true, close) {
        DialogContainer(Modifier.width(Dimensions.dialogSettingsWidth.dp).height(Dimensions.dialogSettingsHeight.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Compare tasks",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IntelliJButton("Close", close)
                }
                if (left == null || others.isEmpty()) {
                    Text("Two open checkouts are required.", color = colors.textSecondary)
                } else {
                    IntelliJDropdown(
                        right?.path.orEmpty(),
                        others.map { it.path },
                        { selected = it },
                        modifier = Modifier.fillMaxWidth(),
                        itemToString = { id -> others.find { it.path == id }?.label ?: "Choose another task" },
                        accessibleLabel = "Compare with task",
                    )
                    if (right == null) {
                        Text("The selected checkout closed. Choose another task.", color = colors.warning)
                    } else {
                        key(left.path, right.path) { CompareTaskFiles(left, right) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskEvidence(
    task: ReviewTask,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    Column(modifier) {
        Text(task.label, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(task.path, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        val evidence = listOfNotNull("${task.files.size} recorded", "Checks · ${task.checks}", task.pull)
        Text(evidence.joinToString("  /  "), color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CompareTaskFiles(
    left: ReviewTask,
    right: ReviewTask,
) {
    val colors = LocalIntelliJColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        TaskEvidence(left, Modifier.weight(1f))
        TaskEvidence(right, Modifier.weight(1f))
    }
    val paths =
        (left.files.keys + right.files.keys).sortedWith(
            compareBy<String> { it !in left.files || it !in right.files }.thenBy { it },
        )
    if (paths.isEmpty()) {
        Text("Neither task has recorded file edits.", color = colors.textSecondary)
        return
    }
    var selection by remember { mutableStateOf(paths.first()) }
    val file = selection
    IntelliJDropdown(
        file,
        paths,
        { selection = it },
        Modifier.fillMaxWidth(),
        itemToString = {
            when {
                it !in paths -> "Choose a file"
                it !in left.files -> "$it · Right only"
                it !in right.files -> "$it · Left only"
                else -> it
            }
        },
        accessibleLabel = "Compare file",
    )
    val a = left.files[file]
    val b = right.files[file]
    val before = a?.version
    val after = b?.version
    if (before == null || after == null) {
        val missing = listOfNotNull(left.takeIf { before == null }, right.takeIf { after == null })
        Text(
            "No recorded text for ${missing.joinToString { it.label }}. No deletion inferred.",
            color = colors.textSecondary,
        )
        return
    }
    val start =
        when {
            a.original == null || b.original == null -> "Starting text unknown"
            a.original == b.original -> "Same starting text"
            else -> "Different starting text"
        }
    Text("$start · Comparing recorded results only", color = colors.textSecondary)
    val pair = RevisionPair(left.label, before, after)
    key(file, pair) { ComparisonBody(file, pair, right.label) }
}
