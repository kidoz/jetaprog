package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.PinnedResult
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.compareRows
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun RowSyncDialog(
    sources: List<PinnedResult>,
    target: PinnedResult,
    dispatch: (DatabaseIntent) -> Unit,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val result = target.result
    val columns = result.columns.dropLast(2).map { it.label }
    var source by remember { mutableStateOf(sources.first()) }
    var field by remember(source) { mutableStateOf(columns.firstOrNull().orEmpty()) }
    val comparison = remember(source, target, field) { compareRows(source, target, field) }
    var chosen by remember(comparison) { mutableStateOf(emptySet<Int>()) }
    val rows = comparison.differences
    IntelliJDialog(
        onDismissRequest = close,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.dialogSettingsWidth.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Synchronize rows · stage local edits", color = colors.textPrimary)
            Row(horizontalArrangement = space) {
                IntelliJDropdown(
                    source,
                    sources,
                    { source = it },
                    Modifier.weight(2f),
                    label = "Pinned source",
                    itemToString = { "#${it.run.id} · ${it.run.context.profileName} · ${it.result.rows.size} rows" },
                )
                IntelliJDropdown(field, columns, { field = it }, Modifier.weight(1f), label = "Match by")
            }
            Text("From · ${source.run.target}", color = colors.textSecondary)
            Text(
                source.run.choice.sql,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontFamily = JetaProgFonts.codeFont,
            )
            Text("To · ${target.run.target} · ${target.run.table} · #${target.run.id}", color = colors.textPrimary)
            if (comparison.issue != null) {
                Text(comparison.issue, color = colors.warning)
            } else {
                val updates = rows.count { it.index != null }
                Text(
                    "Updates $updates     Inserts ${rows.size - updates}     Unchanged ${comparison.unchanged}     " +
                        "Destination only ${comparison.destinationOnly}",
                    color = colors.textSecondary,
                )
                Text(
                    "Original rows only. Verify a unique key. Destination-only rows stay untouched.",
                    color = colors.textSecondary,
                )
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
                    itemsIndexed(rows) { i, diff ->
                        val fill = if (i in chosen) colors.treeSelectionBackground else colors.surfaceElevated
                        Column(Modifier.fillMaxWidth().background(fill).padding(Spacing.sm.dp)) {
                            val action = if (diff.index == null) "Insert" else "Update"
                            IntelliJCheckbox(
                                i in chosen,
                                { yes -> chosen = if (yes) chosen + i else chosen - i },
                                label = "$action · $field = ${diff.key}",
                            )
                            for ((column, value) in diff.values) {
                                val before =
                                    diff.index
                                        ?.let {
                                            displayValue(result.rows[it][column]) + " → "
                                        }.orEmpty()
                                Text(
                                    "${columns[column]}   $before${displayValue(value)}",
                                    fontFamily = JetaProgFonts.codeFont,
                                    color = colors.textPrimary,
                                )
                            }
                        }
                    }
                }
            }
            Text("Review and apply staged edits in the grid, then commit or roll back.", color = colors.textSecondary)
            Row(horizontalArrangement = space) {
                IntelliJButton("Cancel", close)
                IntelliJButton("Stage selected (${chosen.size})", {
                    dispatch(SqlIntent.SyncRows(source.run.id, target.run.id, field, chosen))
                    close()
                }, style = ButtonStyle.PRIMARY, enabled = chosen.isNotEmpty())
            }
        }
    }
}

private fun displayValue(value: String?): String = value?.let { "'${it.replace("'","''")}'" } ?: "NULL"
