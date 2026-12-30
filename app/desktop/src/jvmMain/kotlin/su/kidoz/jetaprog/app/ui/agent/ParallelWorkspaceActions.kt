package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.panels.DiffReview
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.Alternative
import su.kidoz.jetaprog.app.viewmodel.MainCopy
import su.kidoz.jetaprog.app.viewmodel.ParallelBatch
import su.kidoz.jetaprog.app.viewmodel.ParallelPreview
import su.kidoz.jetaprog.app.viewmodel.ParallelSlot

internal fun ParallelSlot.usageRow(evidence: RunEvidence): UsageRow =
    UsageRow(tree.path, record, option.approach, option.agent.name, evidence.usage ?: usage, tree.branch, true)

internal fun ParallelSlot.resourceSummary(row: UsageRow): String {
    val report = row.report
    val tokens = report?.used?.takeIf { it >= 0 }?.tokens()
    val limit = report?.size?.takeIf { it > 0 }?.tokens()
    val meter = tokens?.let { if (limit == null) it else "$it / $limit" }
    val cost = row.cost?.let { displayAmount(it.first, it.second) }
    val time = elapsedMillis?.let { if (it < 1000) "<1 s" else "${it / 1000} s" }
    return listOfNotNull(
        report?.model,
        time,
        "Context · " + (meter ?: "Not reported"),
        "Cost · " + (cost ?: "Not reported"),
    ).joinToString("    /    ")
}

@Composable
internal fun RetryAlternative(
    batch: ParallelBatch,
    index: Int,
    preview: ParallelPreview,
    retry: (Alternative) -> String?,
    back: () -> Unit,
) {
    val slot = batch.slots[index]
    val letter = 'A' + index
    val colors = LocalIntelliJColors.current
    val plan = preview.plans.first()
    val available = slot.option.agent in preview.agents
    var option by remember(slot) {
        mutableStateOf(if (available) slot.option else slot.option.copy(agent = preview.agents.first()))
    }
    var error by remember { mutableStateOf<String?>(null) }
    ParallelWindow(back) {
        Text("Retry $letter   ·   Attempt ${slot.attempt + 1}", color = colors.textPrimary)
        Text(batch.prompt, color = colors.textPrimary)
        if (!available) Text("Original agent unavailable. Check the replacement.", color = colors.warning)
        AlternativeEditor(letter, option, preview.agents) { option = it }
        Text(
            "${batch.ref.removePrefix("refs/heads/")}   ·   ${batch.commit.take(10)}   ·   ${plan.tree.branch}",
            color = colors.textPrimary,
        )
        Text(plan.tree.path, color = colors.textSecondary)
        if (plan.included.isNotEmpty()) {
            Text("Files copied from .worktreeinclude\n" + plan.included.joinToString("\n"), color = colors.warning)
        }
        val moved = plan.bases[batch.ref] != batch.commit
        if (moved) Text("The base moved. Start a new group at the current commit.", color = colors.warning)
        Text(
            "Only $letter will run. The old worktree stays on disk. A new run may incur charges.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        error?.let { Text(it, color = colors.error) }
        IntelliJButton("Run $letter again", {
            error = retry(option)
            if (error == null) back()
        }, style = ButtonStyle.PRIMARY, enabled = !moved && option.approach.isNotBlank())
    }
}

@Composable
internal fun MainCopyDialog(
    branch: String,
    files: List<String>,
    preview: suspend (String) -> MainCopy,
    apply: suspend (MainCopy) -> Unit,
    back: () -> Unit,
    done: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val scope = rememberCoroutineScope()
    var selected by remember(files) { mutableStateOf(files.firstOrNull().orEmpty()) }
    var refresh by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf(false) }
    var error by remember(selected, refresh) { mutableStateOf<String?>(null) }
    var prepared by remember(selected, refresh) { mutableStateOf<Pair<MainCopy, DiffReview>?>(null) }
    LaunchedEffect(selected, refresh) {
        if (selected.isEmpty()) return@LaunchedEffect
        try {
            val result = preview(selected)
            val comparison = withContext(Dispatchers.Default) { result.comparison().prepareComparison() }
            checkNotNull(comparison) { "This file is too large to compare here." }
            prepared = result to comparison
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Preview unavailable."
        }
    }
    DialogOverlay(true, { if (!pending) back() }) {
        DialogContainer(Modifier.width(Dimensions.dialogSettingsWidth.dp).height(Dimensions.dialogSettingsHeight.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Bring to Main",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IntelliJButton("Back", back, enabled = !pending)
                }
                if (files.isEmpty()) {
                    Text(
                        "No eligible files. Check the preferred session and its recorded edits.",
                        color = colors.warning,
                    )
                    return@Column
                }
                Text(
                    "From $branch   ·   One file at a time   ·   Keep or revert in Main review",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                IntelliJDropdown(
                    selected,
                    files,
                    { selected = it },
                    Modifier.fillMaxWidth(),
                    accessibleLabel = "File to bring to Main",
                    enabled = !pending,
                )
                val ready = prepared?.first
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton(if (ready != null && ready.before == null) "Create in Main" else "Replace in Main", {
                        if (ready != null && !pending) {
                            pending = true
                            scope.launch {
                                try {
                                    apply(ready)
                                    done()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = failure.message ?: "Could not copy the file."
                                } finally {
                                    pending = false
                                }
                            }
                        }
                    }, style = ButtonStyle.PRIMARY, enabled = ready != null && error == null && !pending)
                    IntelliJButton("Refresh", { refresh++ }, enabled = !pending)
                }
                val notice = error
                when {
                    notice != null -> {
                        Text(notice, color = colors.warning)
                    }

                    ready == null -> {
                        Text("Reading files…", color = colors.textSecondary)
                    }

                    else -> {
                        key(ready) {
                            ComparisonBody(
                                selected,
                                ready.comparison(),
                                "Preferred worktree",
                                "Disk preview",
                                prepared?.second,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun MainCopy.comparison(): RevisionPair =
    RevisionPair(
        if (before == null) "Main · New file" else "Main",
        ReviewVersion(before.orEmpty()),
        ReviewVersion(after),
    )
