package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteIntegrationPanel(
    state: IntegrationState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val comparison = state.snapshot.comparison
    val paused = state.snapshot.paused
    key(state.review) {
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
            if (comparison != null) {
                item { ComparisonSummary(comparison, state.review == GitAction.REBASE) }
            } else if (paused != null) {
                item { PausedSummary(paused) }
            }
            item { HorizontalDivider(color = colors.border) }
            if (state.review != null) {
                item { ConfirmIntegration(state, dispatch) }
            } else {
                item {
                    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                        if (paused != null) {
                            IntelliJButton("Review changes…", { dispatch(IntegrationIntent.Changes) })
                            ReviewButton("Continue…", GitAction.CONTINUE_INTEGRATION, state, dispatch)
                            ReviewButton("Abort…", GitAction.ABORT_INTEGRATION, state, dispatch)
                        } else if (comparison != null && comparison.behind > 0) {
                            IntelliJButton("Cherry-pick…", { dispatch(IntegrationIntent.Incoming) })
                            ReviewButton("Merge…", GitAction.MERGE, state, dispatch)
                            if (comparison.ahead > 0 && !comparison.merges) {
                                ReviewButton("Rebase…", GitAction.REBASE, state, dispatch)
                            }
                        }
                    }
                }
                if (comparison != null) {
                    commitGroup("Incoming", comparison.behind, comparison.incoming)
                    commitGroup("Current branch only", comparison.ahead, comparison.outgoing)
                }
            }
        }
    }
}

internal fun LazyListScope.commitGroup(
    label: String,
    count: Int,
    commits: List<HistoryCommit>,
) {
    if (count == 0) return
    item {
        val suffix = if (count > commits.size) " · latest ${commits.size} shown" else ""
        Text("$label · $count$suffix", color = LocalIntelliJColors.current.accent)
    }
    items(commits) {
        Text(
            "${it.id.take(8)}  ${it.subject}",
            color = LocalIntelliJColors.current.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ComparisonSummary(
    comparison: BranchComparison,
    rebasing: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val point = comparison.target
    val kind = if (point.ref.remoteRef()) "Remote-tracking" else "Selected"
    Text(
        "Current · ${point.branch} · ${point.head.take(8)}",
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
    )
    Text(
        "$kind · ${point.name} · ${point.oid.take(8)}",
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
    )
    Text(
        "Base ${comparison.base.take(8)} · ${comparison.ahead} ahead · ${comparison.behind} behind",
        color = colors.textSecondary,
    )
    if (rebasing) {
        Text("Git can stop at each commit and skip changes already applied.", color = colors.textSecondary)
        return
    }
    MergePrediction(comparison)
    if (comparison.merges && comparison.behind > 0) {
        Text("The current branch contains merge commits. Rebase it manually on the host.", color = colors.warning)
    }
}

@Composable
internal fun MergePrediction(comparison: BranchComparison) {
    val colors = LocalIntelliJColors.current
    val outcome =
        when {
            comparison.behind == 0 -> "Already up to date."
            comparison.ahead == 0 -> "Fast-forward available. No merge commit needed."
            comparison.predictedConflicts == null -> "Merge commit needed. Conflict prediction unavailable."
            comparison.predictedConflicts == 0 -> "Merge commit needed. No merge conflicts predicted."
            else -> "Merge commit needed. Predicted conflicts · ${comparison.predictedConflicts}"
        }
    Text(outcome, color = if ((comparison.predictedConflicts ?: 0) > 0) colors.warning else colors.textPrimary)
}

@Composable
internal fun PausedSummary(
    paused: PausedIntegration,
    conflictHint: String = "Open Review changes to resolve conflicts. Handle unsupported files on the host.",
) {
    val colors = LocalIntelliJColors.current
    val direction =
        when (paused.operation) {
            GitAction.CHERRY_PICK -> "picking"
            GitAction.REVERT -> "reverting"
            GitAction.MERGE -> "merging"
            else -> "onto"
        }
    Text(
        "${paused.branch} · ${paused.original.take(8)} · $direction ${paused.onto.take(8)}",
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
    )
    Text("Unresolved · ${paused.conflicts}    Staged · ${paused.staged}", color = colors.textSecondary)
    val hint =
        when {
            paused.blocked -> "Check unstaged or untracked changes on the host before continuing or aborting."
            paused.conflicts > 0 -> conflictHint
            paused.operation.isReplay && paused.staged == 0 -> "No changes to commit. Abort or finish on the host."
            else -> "Check all staged changes before continuing."
        }
    Text(hint, color = if (paused.blocked || paused.conflicts > 0) colors.warning else colors.textPrimary)
}

@Composable
private fun ReviewButton(
    label: String,
    action: GitAction,
    state: IntegrationState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    IntelliJButton(label, { dispatch(IntegrationIntent.Review(action)) }, enabled = state.permits(action))
}

@Composable
internal fun ConfirmIntegration(
    state: IntegrationState,
    dispatch: (ExplorerIntent) -> Unit,
    notice: String = "Updates host files and clears download selections. Host Git hooks may run. No push.",
) {
    val colors = LocalIntelliJColors.current
    val comparison = state.snapshot.comparison
    val point = comparison?.target
    val action = checkNotNull(state.review)
    val (label, warning) =
        when (action) {
            GitAction.MERGE -> {
                "Merge on host" to "Merge ${point?.name} into ${point?.branch}."
            }

            GitAction.REBASE -> {
                val count = checkNotNull(comparison).ahead
                val commits = if (count == 1) "1 commit" else "$count commits"
                "Rebase on host" to
                    "Replay $commits from ${point?.branch} onto ${point?.name}. This rewrites history. Avoid rebasing shared commits."
            }

            GitAction.ABORT_INTEGRATION -> {
                "Abort on host" to
                    "Return to ${state.snapshot.paused?.original?.take(8)}. This can discard staged changes and work on conflicts."
            }

            else -> {
                "Continue on host" to "Continue with all staged changes and the existing Git message."
            }
        }
    Text(warning, color = if (action == GitAction.MERGE) colors.textPrimary else colors.warning)
    Text(notice, color = colors.textSecondary)
    IntelliJButton(
        label,
        { dispatch(IntegrationIntent.Confirm) },
        style = if (action == GitAction.ABORT_INTEGRATION) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
    )
}
