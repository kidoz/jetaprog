package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun PytestTestsPanel(
    model: PytestTestsModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    PytestTestsContent(state, model::dispatch, modifier)
}

@Composable
internal fun PytestTestsContent(
    state: PytestTestsState,
    dispatch: (PytestTestsIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val rows = buildPytestRows(state)
    val selectedResult = state.selectedNodeId?.let { state.results[it] }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton(
                "Discover",
                { dispatch(PytestTestsIntent.Discover) },
                enabled =
                    !state.discovering && !state.running,
            )
            IntelliJButton(
                "Run all",
                { dispatch(PytestTestsIntent.RunAll) },
                enabled = !state.running,
                style = ButtonStyle.PRIMARY,
            )
            IntelliJButton(
                "Rerun failed",
                { dispatch(PytestTestsIntent.RerunFailed) },
                enabled =
                    !state.running && state.failedCount > 0,
            )
            if (state.running) {
                IntelliJButton("Stop", { dispatch(PytestTestsIntent.Stop) }, style = ButtonStyle.DANGER)
            }
            IntelliJCheckbox(checked = state.failedOnly, onCheckedChange = {
                dispatch(PytestTestsIntent.ToggleFailed)
            }, label = "Failed only")
            IntelliJTextField(
                value = state.query,
                onValueChange = { dispatch(PytestTestsIntent.Query(it)) },
                modifier = Modifier.weight(1f),
                placeholder = "Filter tests…",
                singleLine = true,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            val summary =
                if (state.discovering) {
                    "Collecting tests…"
                } else {
                    "${state.cases.size} collected  ·  ${state.passedCount} passed  ·  " +
                        "${state.failedCount} failed  ·  ${state.skippedCount} skipped"
                }
            Text(summary, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            state.error?.let {
                Text(
                    it.lineSequence().first(),
                    color = colors.error,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = Spacing.xs.dp))

        Row(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.weight(1.2f).fillMaxHeight()) {
                items(rows, key = { row -> rowKey(row) }) { row ->
                    when (row) {
                        is PytestTreeRow.FileHeader -> {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(colors.surface)
                                    .clickable { dispatch(PytestTestsIntent.ToggleFile(row.path)) }
                                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector =
                                        if (row.collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                    contentDescription = if (row.collapsed) "Expand" else "Collapse",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(Dimensions.iconMd.dp),
                                )
                                Text(
                                    row.label,
                                    color = colors.textPrimary,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${row.total}",
                                    color = colors.textMuted,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (row.failed > 0) {
                                    Spacer(Modifier.width(Spacing.xs.dp))
                                    Text(
                                        "${row.failed} failed",
                                        color = colors.error,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                IntelliJButton(
                                    "Run",
                                    { dispatch(PytestTestsIntent.RunNodes(listOf(row.label))) },
                                    style = ButtonStyle.SECONDARY,
                                )
                            }
                        }

                        is PytestTreeRow.TestCaseRow -> {
                            val test = row.case
                            val result = row.result
                            val isSelected = test.nodeId == state.selectedNodeId
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(if (isSelected) colors.treeSelectionBackground else colors.background)
                                    .clickable { dispatch(PytestTestsIntent.Select(test.nodeId)) }
                                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        outcomeBadge(result),
                                        color =
                                            outcomeColor(
                                                result,
                                                colors.error,
                                                colors.success,
                                                colors.warning,
                                                colors.textMuted,
                                            ),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.width(Spacing.xxl.dp * 2),
                                    )
                                    Text(
                                        test.labelWithOwner,
                                        color = colors.textPrimary,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier =
                                            Modifier.weight(1f).clickable {
                                                dispatch(
                                                    PytestTestsIntent.OpenFile(
                                                        test.filePath,
                                                        test.line + 1,
                                                    ),
                                                )
                                            },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (result != null && result.durationMs > 0) {
                                        Text(
                                            "${result.durationMs} ms",
                                            color = colors.textMuted,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        Spacer(Modifier.width(Spacing.sm.dp))
                                    }
                                    IntelliJButton(
                                        "Run",
                                        { dispatch(PytestTestsIntent.RunNodes(listOf(test.nodeId))) },
                                        enabled = !state.running,
                                    )
                                    Spacer(Modifier.width(Spacing.xs.dp))
                                    IntelliJButton(
                                        "Debug",
                                        { dispatch(PytestTestsIntent.DebugNodes(listOf(test.nodeId))) },
                                    )
                                }
                                if (row.result?.message?.isNotBlank() == true &&
                                    result.outcome == PytestOutcome.FAILED
                                ) {
                                    Text(
                                        result.message,
                                        color = colors.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.sm.dp),
            ) {
                Text("Details & Output", color = colors.textPrimary, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(Spacing.xs.dp))
                val selectedCase = state.selectedNodeId?.let { id -> state.cases.firstOrNull { it.nodeId == id } }
                if (selectedCase != null) {
                    Text(selectedCase.nodeId, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    SelectionContainer {
                        Text(
                            selectedResult?.traceback.orEmpty(),
                            color = colors.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (state.output.isNotBlank()) {
                    Spacer(Modifier.height(Spacing.sm.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("pytest output", color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
                        IntelliJButton("Clear", { dispatch(PytestTestsIntent.ClearOutput) })
                    }
                    SelectionContainer {
                        Text(state.output, color = colors.textPrimary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private val PytestTestCase.labelWithOwner: String get() = if (owner.isNotBlank()) "$owner.$shortLabel" else shortLabel

private fun rowKey(row: PytestTreeRow): String =
    when (row) {
        is PytestTreeRow.FileHeader -> "file:" + row.path
        is PytestTreeRow.TestCaseRow -> "case:" + row.case.nodeId
    }

private fun outcomeBadge(result: PytestCaseResult?): String =
    when (result?.outcome) {
        PytestOutcome.PASSED -> "PASS"
        PytestOutcome.FAILED -> "FAIL"
        PytestOutcome.SKIPPED -> "SKIP"
        PytestOutcome.RUNNING -> "..."
        PytestOutcome.NOT_RUN, null -> "·"
    }

private fun outcomeColor(
    result: PytestCaseResult?,
    error: androidx.compose.ui.graphics.Color,
    success: androidx.compose.ui.graphics.Color,
    warning: androidx.compose.ui.graphics.Color,
    muted: androidx.compose.ui.graphics.Color,
): androidx.compose.ui.graphics.Color =
    when (result?.outcome) {
        PytestOutcome.PASSED -> success
        PytestOutcome.FAILED -> error
        PytestOutcome.SKIPPED -> warning
        PytestOutcome.RUNNING -> success
        PytestOutcome.NOT_RUN, null -> muted
    }
