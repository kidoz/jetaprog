package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.GuidedMergePanel(
    guide: GuidedMerge,
    actions: DashboardActions,
    fromHistory: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val view = guide.preview
    val checks = guide.verification
    val back =
        when {
            checks.choices != null -> "Done"
            checks.reporting -> "Back to plan"
            view?.review != null -> "Back to preview"
            fromHistory -> "Back to history"
            guide.attempted || guide.saved != null -> "Back to tasks"
            guide.target != null -> "Change target"
            else -> "Back to results"
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                checks.choices != null -> "Verification checks"
                checks.reporting -> "Integration report"
                checks.running != null -> "Verifying merge"
                checks.failed -> "Verification paused"
                view?.review != null -> view.title
                guide.finished -> "Integration complete"
                view?.snapshot?.paused != null -> "Merge paused"
                guide.target == null -> "Choose merge target"
                else -> "Integration plan"
            },
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        val leave = if (checks.choices != null) VerificationIntent.Done else GuideIntent.Back
        IntelliJButton(back, { actions.dispatch(leave) }, enabled = !guide.writing)
        IntelliJButton("Close", actions.dismiss, enabled = !guide.writing)
    }
    if (checks.choices != null) {
        CheckPicker(checks, actions)
        return
    }
    if (checks.reporting) {
        VerificationReport(guide)
        return
    }
    if (checks.running != null) {
        Text("Running · ${checks.running}", color = colors.textPrimary)
        Text("Stopping the wait may leave the command running on the host.", color = colors.textSecondary)
        IntelliJButton("Stop waiting", { actions.dispatch(VerificationIntent.Stop) })
        return
    }
    if (guide.busy) {
        Text(
            if (guide.writing) "Updating Git on the host…" else "Checking branches over SSH…",
            color = colors.textSecondary,
        )
        return
    }
    key(guide.target, view?.review) {
        LazyColumn(Modifier.weight(1f, fill = false).padding(top = Spacing.sm.dp), verticalArrangement = space) {
            guide.error?.let { item { Text(it, color = colors.error) } }
            guide.message?.let { item { Text(it, color = colors.textPrimary) } }
            val target = guide.target
            if (target == null) {
                item {
                    Text(
                        "Select a saved checkout. If it is in the task list, only the other branches merge into it.",
                        color = colors.textSecondary,
                    )
                    Text(
                        "Preview runs Git on the trusted host. Each merge needs separate approval.",
                        color = colors.textSecondary,
                    )
                }
                items(guide.targets) { choice ->
                    HorizontalDivider(color = colors.border)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = space,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${choice.branch} · ${choice.head.take(8)}", color = colors.textPrimary)
                            Text(
                                choice.copy.target.label,
                                color = colors.textSecondary,
                                fontFamily = JetaProgFonts.codeFont,
                            )
                        }
                        IntelliJButton(
                            "Preview",
                            { actions.dispatch(GuideIntent.Select(choice)) },
                            Modifier.semantics { contentDescription = "Preview merges into ${choice.branch}" },
                        )
                    }
                }
                if (guide.targets.isEmpty()) {
                    item {
                        IntelliJButton("Check host", { actions.dispatch(GuideIntent.Refresh) })
                    }
                }
                return@LazyColumn
            }
            item {
                Text(
                    "Target · ${target.branch} · ${target.head.take(8)}",
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(target.copy.target.label, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
                Text("${guide.completed} of ${guide.sources.size} integrated", color = colors.accent)
            }
            itemsIndexed(guide.sources) { index, source ->
                MergeStep(source, index, guide)
            }
            item { HorizontalDivider(color = colors.border) }
            val comparison = view?.snapshot?.comparison
            val paused = view?.snapshot?.paused
            if (comparison != null) {
                item {
                    Text(
                        "Next merge · ${comparison.target.name} → ${target.branch}",
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    MergePrediction(comparison)
                }
            }
            if (paused != null) {
                item {
                    PausedSummary(paused, "Resolve and stage conflicts on the target, then choose Check host.")
                }
            }
            item { VerificationSummary(guide, actions) }
            if (!checks.failed) item { GuideControls(guide, target, actions) }
            if (comparison != null && view.review == null) {
                commitGroup("Incoming", comparison.behind, comparison.incoming)
            }
        }
    }
}

@Composable
private fun MergeStep(
    source: MergeCheckout,
    index: Int,
    guide: GuidedMerge,
) {
    val colors = LocalIntelliJColors.current
    val offset = index - guide.completed
    val failed = guide.verification.receipts.any { it.source == source && it.failed }
    val forecast =
        guide.preview
            ?.snapshot
            ?.forecast
            ?.getOrNull(offset)
    val kind = forecast?.kind
    val paused = offset == 0 && guide.preview?.snapshot?.paused != null
    val label =
        when {
            failed -> guide.mergeStatus(index, guide.verification.receipts.last())
            offset < 0 -> "Integrated"
            paused -> "Paused"
            kind == MergeKind.INCLUDED -> "Already included"
            kind == MergeKind.FAST_FORWARD -> "Fast-forward"
            kind == MergeKind.MERGE -> "Merge commit"
            kind == MergeKind.CONFLICT -> "Conflicts · ${forecast.conflicts}"
            kind == MergeKind.UNAVAILABLE -> "Prediction unavailable"
            else -> "Waiting"
        }
    val color =
        when {
            failed -> colors.error
            offset < 0 -> colors.success
            paused || kind == MergeKind.CONFLICT || kind == MergeKind.UNAVAILABLE -> colors.warning
            offset == 0 -> colors.textPrimary
            else -> colors.textSecondary
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text("${index + 1}. ${source.branch} · ${source.head.take(8)}", Modifier.weight(1f), color = colors.textPrimary)
        Text(label, color = color)
    }
    forecast?.paths?.forEach { Text(it, color = colors.warning, fontFamily = JetaProgFonts.codeFont) }
}

@Composable
private fun GuideControls(
    guide: GuidedMerge,
    target: MergeCheckout,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val view = guide.preview
    if (guide.finished) {
        Text(
            "Verify the target and compare files before syncing the local copy. Nothing was pushed.",
            color = colors.textSecondary,
        )
        return
    }
    if (view?.review != null) {
        ConfirmIntegration(
            view,
            { if (it == IntegrationIntent.Confirm) actions.dispatch(GuideIntent.Approve(view)) },
            "Updates only this host checkout. Git hooks may run. No push. Review local files before syncing.",
        )
        return
    }
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    if (view?.snapshot?.comparison != null) {
        Text(
            "Later steps are estimates. Git checks the next branch again after each merge.",
            Modifier.padding(bottom = Spacing.sm.dp),
            color = colors.textSecondary,
        )
    }
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        if (view?.snapshot?.comparison != null) {
            IntelliJButton(
                "Review merge…",
                { actions.dispatch(GuideIntent.Review(GitAction.MERGE)) },
                style = ButtonStyle.PRIMARY,
            )
        }
        if (view?.snapshot?.paused != null) {
            fun review(action: GitAction) = actions.dispatch(GuideIntent.Review(action))
            val resume = GitAction.CONTINUE_INTEGRATION
            val abort = GitAction.ABORT_INTEGRATION
            IntelliJButton("Continue…", { review(resume) }, enabled = view.permits(resume))
            IntelliJButton("Abort…", { review(abort) }, enabled = view.permits(abort))
            actions.browse?.let { browse -> IntelliJButton("Browse target…", { browse(target.copy.target) }) }
        }
        IntelliJButton("Check host", { actions.dispatch(GuideIntent.Refresh) })
    }
}
