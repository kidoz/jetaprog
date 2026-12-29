package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult

@Composable
internal fun PlanDialog(
    result: DatabaseQueryResult,
    dismiss: () -> Unit,
) {
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.sm.dp)) {
            PlanContent(result)
            IntelliJButton("Close", dismiss)
        }
    }
}

@Composable
internal fun ColumnScope.PlanContent(result: DatabaseQueryResult) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val plan = remember(result) { planLines(result) }
    val maximum = remember(plan) { plan.maxOfOrNull { it.cost ?: 0.0 } ?: 0.0 }
    var query by remember(result) { mutableStateOf("") }
    var folded by remember(result) { mutableStateOf(emptySet<Int>()) }
    var selected by remember(result) { mutableStateOf(0) }
    val visible = remember(plan, folded, query) { visiblePlan(plan, folded, query) }
    val index = selected.takeIf { it in visible } ?: visible.firstOrNull()
    val scroll = rememberLazyListState()
    LaunchedEffect(query) { scroll.scrollToItem(0) }
    Column(Modifier.weight(1f, fill = false).padding(Spacing.sm.dp), verticalArrangement = space) {
        Text("Execution plan · ${result.elapsedMillis} ms to explain", color = colors.textPrimary)
        if (maximum >
            0
        ) {
            Text(
                "Bars compare estimated subtree costs. Time measures EXPLAIN only.",
                color = colors.textSecondary,
            )
        }
        if (result.truncated || result.warnings.isNotEmpty()) Text("Plan may be incomplete", color = colors.warning)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = space,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                query,
                { query = it },
                placeholder = "Find operation or expression",
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.semantics { contentDescription = "Search plan" },
            )
            Text("${visible.size} of ${plan.size}", color = colors.textSecondary)
            IntelliJButton("Expand all", { folded = emptySet() }, enabled = folded.isNotEmpty() && query.isBlank())
        }
        if (index ==
            null
        ) {
            Text(if (plan.isEmpty()) "No plan returned" else "No matching operations", color = colors.textMuted)
        }
        LazyColumn(Modifier.weight(1f, fill = false), state = scroll) {
            items(visible, key = { it }) { i ->
                val step = plan[i]
                val branch = (plan.getOrNull(i + 1)?.depth ?: -1) > step.depth
                val tint = if (index == i) colors.treeSelectionBackground else colors.surface
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(tint)
                        .clickable { selected = i }
                        .padding(vertical = Spacing.xs.dp, horizontal = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = space,
                ) {
                    Row(
                        Modifier.weight(1f).padding(start = (Spacing.sm * step.depth.coerceAtMost(12)).dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (branch && query.isBlank()) {
                            val closed = i in folded
                            ToolWindowButton(
                                if (closed) {
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight
                                } else {
                                    Icons.Default.KeyboardArrowDown
                                },
                                {
                                    folded = if (closed) folded - i else folded + i
                                    selected = i
                                },
                                (if (closed) "Expand " else "Collapse ") + step.label,
                            )
                        } else {
                            Box(Modifier.width(Dimensions.compactActionSize.dp))
                        }
                        Text(
                            step.label,
                            color = colors.textPrimary,
                            fontFamily = JetaProgFonts.codeFont,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (step.estimate != null) {
                        val unit = if (step.estimate == "1") "row" else "rows"
                        Text("≈ ${step.estimate} $unit", color = colors.textSecondary)
                    }
                    if (maximum > 0) {
                        Column(Modifier.width(Dimensions.databasePortFieldWidth.dp)) {
                            if (step.cost != null) {
                                Text("Cost ${step.cost}", color = colors.textSecondary)
                                Box(
                                    Modifier
                                        .fillMaxWidth((step.cost / maximum).toFloat())
                                        .height(Spacing.xs.dp)
                                        .background(colors.accent),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (index != null) {
            Text("Source · ${index + 1}", color = colors.textSecondary)
            SelectionContainer {
                Text(
                    plan[index].raw.trimStart(),
                    color = colors.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                    modifier =
                        Modifier
                            .heightIn(max = Dimensions.databaseCellInspectorHeight.dp)
                            .verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}
