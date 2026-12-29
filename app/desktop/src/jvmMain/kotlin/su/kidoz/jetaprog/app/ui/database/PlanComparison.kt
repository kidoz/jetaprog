package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.util.Locale

private const val PLAN_LIMIT = 500

internal data class PlanChange(
    val before: PlanLine?,
    val after: PlanLine?,
) {
    val status =
        when {
            before == null -> "Added"
            after == null -> "Removed"
            before == after -> "Unchanged"
            else -> "Changed"
        }
    val delta = if (before?.cost != null && after?.cost != null) after.cost - before.cost else null
}

/** Align matching operations by depth and label without shifting the rest of the plan after an insertion. */
internal fun comparePlanLines(
    left: List<PlanLine>,
    right: List<PlanLine>,
): List<PlanChange> {
    val a = left.take(PLAN_LIMIT)
    val b = right.take(PLAN_LIMIT)
    val lengths = Array(a.size + 1) { IntArray(b.size + 1) }

    fun matches(
        i: Int,
        j: Int,
    ) = a[i].depth == b[j].depth && a[i].label == b[j].label
    for (i in a.indices.reversed()) {
        for (j in b.indices.reversed()) {
            lengths[i][j] =
                if (matches(
                        i,
                        j,
                    )
                ) {
                    1 + lengths[i + 1][j + 1]
                } else {
                    maxOf(lengths[i + 1][j], lengths[i][j + 1])
                }
        }
    }
    return buildList {
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            when {
                i < a.size && j < b.size && matches(i, j) -> add(PlanChange(a[i++], b[j++]))
                i == a.size || (j < b.size && lengths[i][j + 1] > lengths[i + 1][j]) -> add(PlanChange(null, b[j++]))
                else -> add(PlanChange(a[i++], null))
            }
        }
    }
}

@Composable
internal fun PlanComparison(
    plans: List<PinnedResult>,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var first by remember { mutableStateOf(plans[1]) }
    var second by remember { mutableStateOf(plans.first()) }
    val left = remember(first) { planLines(first.result) }
    val right = remember(second) { planLines(second.result) }
    val changes = remember(left, right) { comparePlanLines(left, right) }
    val sameTarget =
        first.run.context.profileId == second.run.context.profileId && first.run.target == second.run.target &&
            first.run.schema == second.run.schema
    var changedOnly by remember { mutableStateOf(false) }
    val visible = if (changedOnly) changes.filter { it.status != "Unchanged" } else changes
    var selected by remember(first, second, changedOnly) { mutableStateOf(0) }
    val partial =
        listOf(first, second).any { it.result.truncated || it.result.warnings.isNotEmpty() } ||
            maxOf(left.size, right.size) > PLAN_LIMIT
    IntelliJDialog(
        onDismissRequest = close,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.dialogSettingsWidth.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Compare execution plans", color = colors.textPrimary)
            Row(horizontalArrangement = space) {
                listOf(first, second).forEachIndexed { index, plan ->
                    Column(Modifier.weight(1f), verticalArrangement = space) {
                        val label = if (index == 0) "Baseline" else "Candidate"
                        IntelliJDropdown(
                            plan,
                            plans,
                            { if (index == 0) first = it else second = it },
                            Modifier.fillMaxWidth(),
                            itemToString = { "$label · #${it.run.id} · ${it.run.context.profileName}" },
                            accessibleLabel = label,
                        )
                        Text(
                            plan.run.target,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            plan.run.choice.sql
                                .trim(),
                            fontFamily = JetaProgFonts.codeFont,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = colors.textPrimary,
                        )
                    }
                }
            }
            if (first.run.id == second.run.id) {
                Text("Choose two different plans.", color = colors.warning)
            } else {
                if (partial) {
                    Text(
                        "Partial comparison · up to $PLAN_LIMIT available steps per plan",
                        color = colors.warning,
                    )
                }
                Text(
                    if (sameTarget) {
                        "Matched by operation and depth · costs are planner estimates"
                    } else {
                        "Different targets · cost deltas hidden"
                    },
                    color = colors.textSecondary,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                    val summary =
                        listOf("Changed", "Added", "Removed").joinToString("     ") { name ->
                            "$name ${changes.count { it.status == name }}"
                        }
                    Text(summary, Modifier.weight(1f), color = colors.textPrimary)
                    IntelliJCheckbox(changedOnly, { changedOnly = it }, label = "Differences only")
                }
                if (visible.isEmpty()) Text("No matching steps", color = colors.textSecondary)
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp), horizontalArrangement = space) {
                    Text("Status", Modifier.weight(0.55f), color = colors.textSecondary)
                    Text("Baseline · #${first.run.id}", Modifier.weight(1.6f), color = colors.textSecondary)
                    Text("Candidate · #${second.run.id}", Modifier.weight(1.6f), color = colors.textSecondary)
                    if (sameTarget) Text("Cost change", Modifier.weight(0.75f), color = colors.textSecondary)
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    itemsIndexed(visible) { index, item ->
                        val fill = if (index == selected) colors.treeSelectionBackground else colors.surfaceElevated
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    fill,
                                ).clickable { selected = index }
                                .padding(Spacing.sm.dp),
                            horizontalArrangement = space,
                        ) {
                            Text(item.status, Modifier.weight(0.55f), color = colors.textPrimary)
                            PlanCell(item.before, Modifier.weight(1.6f))
                            PlanCell(item.after, Modifier.weight(1.6f))
                            if (sameTarget) {
                                val change = item.delta?.let { String.format(Locale.ROOT, "Δ %+.2f", it) } ?: "—"
                                Text(change, Modifier.weight(0.75f), color = colors.textPrimary)
                            }
                        }
                    }
                }
                visible.getOrNull(selected)?.let { change ->
                    SelectionContainer {
                        Column(
                            Modifier
                                .heightIn(max = Dimensions.databaseConnectionListHeight.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = space,
                        ) {
                            Text(
                                "Before · ${change.before?.raw ?: "—"}",
                                fontFamily = JetaProgFonts.codeFont,
                                color = colors.textSecondary,
                            )
                            Text(
                                "After · ${change.after?.raw ?: "—"}",
                                fontFamily = JetaProgFonts.codeFont,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
            }
            IntelliJButton("Close", close)
        }
    }
}

@Composable
private fun PlanCell(
    line: PlanLine?,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    Column(modifier) {
        Text(line?.label ?: "—", color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val metrics = listOfNotNull(line?.cost?.let { "Cost $it" }, line?.estimate?.let { "Rows $it" })
        if (metrics.isNotEmpty()) Text(metrics.joinToString(" · "), color = colors.textSecondary)
    }
}
