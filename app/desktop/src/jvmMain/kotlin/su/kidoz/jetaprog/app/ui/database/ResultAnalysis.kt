package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult

internal fun PinnedResult.publicData(): DatabaseQueryResult =
    if (run.table ==
        null
    ) {
        result
    } else {
        result.copy(columns = result.columns.dropLast(2), rows = result.rows.map { it.dropLast(2) })
    }

@Composable
internal fun CompareResults(
    snapshots: List<PinnedResult>,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var first by remember { mutableStateOf(snapshots.first()) }
    var second by remember { mutableStateOf(snapshots[1]) }
    val left = remember(first) { first.publicData() }
    val right = remember(second) { second.publicData() }
    val columns = maxOf(left.columns.size, right.columns.size)
    val rows = maxOf(left.rows.size, right.rows.size)
    val scroll = rememberScrollState()
    IntelliJDialog(
        onDismissRequest = dismiss,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = (Dimensions.databaseConnectionDialogMinWidth * 2).dp,
    ) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("Compare loaded snapshots · by row and column position", color = colors.textPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
                listOf(first, second).forEachIndexed { index, item ->
                    Column(Modifier.weight(1f)) {
                        IntelliJDropdown(
                            item,
                            snapshots,
                            { if (index == 0) first = it else second = it },
                            itemToString = { "#${it.run.id} · ${it.run.context.profileName}" },
                        )
                        Text(item.run.target, color = colors.textSecondary)
                        val coverage = if (item.result.truncated) " · partial" else ""
                        Text(
                            "${item.result.rows.size} rows · ${item.result.elapsedMillis} ms$coverage",
                            color = colors.textSecondary,
                        )
                    }
                }
            }
            Text(
                "≠ marks different values in the original result order. Local edits and filters are excluded.",
                color = colors.textSecondary,
            )
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(rows + 1) { index ->
                    val a = if (index == 0) left.columns.map { it.label } else left.rows.getOrNull(index - 1).orEmpty()
                    val b =
                        if (index == 0) {
                            right.columns.map { it.label }
                        } else {
                            right.rows
                                .getOrNull(
                                    index - 1,
                                ).orEmpty()
                        }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
                        listOf(a, b).forEach { values ->
                            Row(Modifier.weight(1f).horizontalScroll(scroll)) {
                                for (i in 0 until columns) {
                                    val different =
                                        (i in a.indices) != (i in b.indices) || a.getOrNull(i) != b.getOrNull(i)
                                    val cell = if (i in values.indices) values[i] ?: "NULL" else "—"
                                    Text(
                                        (if (different) "≠ " else "") + cell,
                                        modifier =
                                            Modifier
                                                .width(Dimensions.databaseResultCellWidth.dp)
                                                .background(
                                                    if (index ==
                                                        0
                                                    ) {
                                                        colors.surfaceElevated
                                                    } else if (different) {
                                                        colors.warning.copy(alpha = 0.15f)
                                                    } else {
                                                        colors.surface
                                                    },
                                                ).padding(Spacing.xs.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = colors.textPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            IntelliJButton("Close", dismiss)
        }
    }
}
