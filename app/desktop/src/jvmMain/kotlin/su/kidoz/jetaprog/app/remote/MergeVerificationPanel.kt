package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.awt.datatransfer.StringSelection

@Composable
internal fun ColumnScope.CheckPicker(
    checks: Verification,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val choices = checks.choices.orEmpty()
    if (choices.isEmpty()) {
        Text("Open the target’s local copy in JetaProg to choose checks.", color = colors.textSecondary)
        return
    }
    var query by remember { mutableStateOf("") }
    Text(
        "Checks run in selection order on the host after each merge. A failure pauses the plan.",
        color = colors.textSecondary,
    )
    Text("${checks.selected.size} selected · 10 minutes per check", color = colors.accent)
    IntelliJTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth(),
        placeholder = "Filter checks",
        inputModifier = Modifier.semantics { contentDescription = "Filter checks" },
    )
    val visible = choices.filter { it.label.contains(query.trim(), ignoreCase = true) }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (visible.isEmpty()) item { Text("No matching checks", color = colors.textSecondary) }
        items(visible, key = { it.id }) { check ->
            val index = checks.selected.indexOfFirst { it.id == check.id }
            HorizontalDivider(color = colors.border)
            IntelliJCheckbox(
                index >= 0,
                { actions.dispatch(VerificationIntent.Toggle(check.id)) },
                label = if (index >= 0) "${index + 1}. ${check.label}" else check.label,
                accessibleLabel = "Verify with ${check.label}",
            )
            CommandLine(check.command.preview)
        }
    }
}

@Composable
private fun CommandLine(text: String) {
    Text(
        text,
        fontFamily = JetaProgFonts.codeFont,
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
internal fun VerificationSummary(
    guide: GuidedMerge,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val checks = guide.verification
    val review = guide.preview?.review
    if (review != null) {
        if (review != GitAction.ABORT_INTEGRATION && checks.selected.isNotEmpty()) {
            Text("After merging, run on the target in this order", color = colors.warning)
            checks.selected.forEachIndexed { index, check ->
                Text("${index + 1}. ${check.label}", color = colors.textPrimary)
                CommandLine(check.command.preview)
            }
        }
        return
    }
    val last = checks.receipts.lastOrNull()
    val attempt = last?.attempts?.lastOrNull()
    if (checks.failed && attempt != null) {
        Text(attempt.summary, color = colors.error)
        attempt.result.error?.let { Text(it, color = colors.warning) }
        if (guide.saved != null) {
            checks.selected.drop(last.passed).forEach { check ->
                Text(check.label, color = colors.textPrimary)
                CommandLine(check.command.preview)
            }
        }
        if (attempt.result.output.isNotBlank()) {
            Text(
                attempt.result.output
                    .trim()
                    .takeLast(720),
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 6,
            )
        }
    } else if (last != null && last.passed > 0) {
        val passed = if (last.passed == 1) "1 check passed" else "${last.passed} checks passed"
        Text("${last.source.branch} · $passed", color = colors.success)
    }
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        if (checks.failed) {
            IntelliJButton(
                if (attempt?.interrupted == true) "Resume checks" else "Retry failed check",
                { actions.dispatch(VerificationIntent.Retry) },
                style = ButtonStyle.PRIMARY,
            )
        } else if (guide.preview != null) {
            IntelliJButton("Choose checks…", { actions.dispatch(VerificationIntent.Configure) })
            Text(
                if (checks.selected.isEmpty()) "No checks selected" else "${checks.selected.size} selected",
                Modifier.padding(top = Spacing.xs.dp),
                color = colors.textSecondary,
            )
        }
        if (guide.saved == null) {
            IntelliJButton("Save plan locally", { actions.dispatch(GuideIntent.Save) })
        } else {
            Text("In integration history", Modifier.padding(top = Spacing.xs.dp), color = colors.textSecondary)
            if (guide.saved.verified) IntegrationPullButton(guide.saved, actions)
        }
        if (last != null || guide.finished) {
            IntelliJButton("Integration report", { actions.dispatch(VerificationIntent.Report) })
        }
    }
}

@Composable
internal fun ColumnScope.VerificationReport(guide: GuidedMerge) {
    val colors = LocalIntelliJColors.current
    val report = guide.report()
    CopyReport(report)
    Text(
        if (guide.saved != null) {
            "Only the summary is saved locally. Command arguments and output stay out of the report."
        } else {
            "Copies the summary without command arguments or output. Closing the plan discards this report."
        },
        color = colors.textSecondary,
    )
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        item {
            val target = checkNotNull(guide.target)
            Text(
                "${target.branch} · ${target.head.take(8)} · ${guide.completed} of ${guide.sources.size} integrated",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
            )
            CommandLine(target.copy.target.label)
        }
        guide.sources.forEachIndexed { index, source ->
            val receipt = guide.verification.receipts.singleOrNull { it.source == source }
            item {
                HorizontalDivider(color = colors.border)
                Text(
                    "${index + 1}. ${source.branch} · ${guide.mergeStatus(index, receipt)}",
                    Modifier.padding(top = Spacing.sm.dp),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                val result = receipt?.let { " → ${it.head.take(8)}" }.orEmpty()
                CommandLine("${source.head.take(8)}$result")
            }
            items(receipt?.attempts.orEmpty()) { attempt ->
                val result = attempt.result
                Text(attempt.summary, color = if (result.passed) colors.success else colors.error)
                result.error?.let { Text(it, color = colors.warning) }
                if (result.output.isNotBlank()) {
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    IntelliJButton(if (expanded) "Hide output" else "Show output", { expanded = !expanded })
                    if (expanded) {
                        if (result.truncated) Text("Showing the last 16 KiB", color = colors.warning)
                        SelectionContainer { CommandLine(result.output) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun CopyReport(report: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var label by remember(report) { mutableStateOf("Copy report") }
    IntelliJButton(label, {
        scope.launch {
            label =
                try {
                    clipboard.setClipEntry(ClipEntry(StringSelection(report)))
                    "Report copied"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    "Retry copy"
                }
        }
    })
}
