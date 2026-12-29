package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.commands
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult

internal enum class GridDialog { COLUMNS, EDIT, INSERT, REVIEW, PLAN }

private fun display(value: String?) = value?.let { JsonPrimitive(it).toString() } ?: "NULL"

private fun reviewLabel(
    action: String,
    source: Int,
    visibleRows: List<Int>,
): String {
    val position = visibleRows.indexOf(source)
    return when (position) {
        -1 -> "$action original row ${source + 1} · hidden by filter"
        source -> "$action row ${source + 1}"
        else -> "$action row ${position + 1} · original row ${source + 1}"
    }
}

@Composable
internal fun GridEditor(
    mode: GridDialog,
    run: SqlRun,
    original: DatabaseQueryResult,
    draft: GridChanges,
    visibleRows: List<Int>,
    row: Int?,
    field: Int?,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val columns = original.columns.dropLast(2)
    val insert = mode == GridDialog.INSERT
    val review = mode == GridDialog.REVIEW
    var fields by remember(mode) {
        mutableStateOf(
            if (insert || field == null || row == null) {
                emptyMap()
            } else {
                mapOf(field to draft.updates[row].orEmpty().getOrElse(field) { original.rows[row][field] })
            },
        )
    }
    val verb =
        when {
            review -> "Review changes"
            insert -> "Add row"
            else -> "Edit cell"
        }
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("$verb · ${run.table}", color = colors.textPrimary)
            if (review && run.context.production) {
                Text("PRODUCTION · Check the target before applying changes.", color = colors.warning)
            }
            Text("${run.context.profileName} · ${run.target}", color = colors.textSecondary)
            if (review) {
                val commands = remember(draft) { draft.commands(run, original) }
                val rows = draft.deletes.toList() + draft.updates.keys
                Text(draft.summary(), color = colors.warning)
                LazyColumn(
                    Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    itemsIndexed(commands) { index, command ->
                        val source = rows.getOrNull(index)
                        val deleting = index < draft.deletes.size
                        val label =
                            when {
                                source == null -> "Insert ${index - rows.size + 1}"
                                deleting -> reviewLabel("Delete", source, visibleRows)
                                else -> reviewLabel("Update", source, visibleRows)
                            }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            IntelliJButton("Undo", {
                                val next =
                                    when {
                                        source == null -> {
                                            draft.copy(
                                                inserts =
                                                    draft.inserts.filterIndexed { i, _ ->
                                                        i !=
                                                            index - rows.size
                                                    },
                                            )
                                        }

                                        deleting -> {
                                            draft.copy(deletes = draft.deletes - source)
                                        }

                                        else -> {
                                            draft.copy(updates = draft.updates - source)
                                        }
                                    }
                                dispatch(SqlIntent.Stage(next))
                                if (next.size == 0) dismiss()
                            })
                        }
                        Text(command.sql, color = colors.textSecondary)
                        val changes =
                            when {
                                source == null -> draft.inserts[index - rows.size]
                                deleting -> columns.indices.associateWith { original.rows[source][it] }
                                else -> draft.updates.getValue(source)
                            }
                        changes.forEach { (column, value) ->
                            val before =
                                if (source != null &&
                                    !deleting
                                ) {
                                    "${display(original.rows[source][column])} → "
                                } else {
                                    ""
                                }
                            Text("${columns[column].label} · $before${display(value)}", color = colors.textPrimary)
                        }
                    }
                }
                Text(
                    "Apply sends the batch to the transaction. A failure ends it and discards all pending work.",
                    color = colors.warning,
                )
            } else {
                if (insert) Text("Default leaves the field out of the insert.", color = colors.textSecondary)
                LazyColumn(
                    Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    itemsIndexed(columns) { index, column ->
                        if (!insert && index != field) return@itemsIndexed
                        if (!insert && row != null) {
                            Text("Original · ${display(original.rows[row][index])}", color = colors.textSecondary)
                        }
                        val kind =
                            when {
                                index !in fields -> "Default"
                                fields[index] == null -> "NULL"
                                else -> "Value"
                            }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        ) {
                            IntelliJTextField(
                                fields[index].orEmpty(),
                                { fields = fields + (index to it) },
                                label = "${column.label} · ${column.typeName}",
                                modifier = Modifier.weight(1f),
                                enabled = kind != "NULL",
                                placeholder = if (kind == "Default") "Server default" else "",
                            )
                            IntelliJDropdown(
                                kind,
                                if (insert) listOf("Default", "Value", "NULL") else listOf("Value", "NULL"),
                                {
                                    fields =
                                        when (it) {
                                            "Default" -> fields - index
                                            "NULL" -> fields + (index to null)
                                            else -> fields + (index to fields[index].orEmpty())
                                        }
                                },
                                modifier = Modifier.width(Dimensions.databaseRowLimitDropdownWidth.dp),
                                accessibleLabel = "Value mode for ${column.label}",
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Cancel", dismiss)
                if (review) {
                    IntelliJButton("Discard local edits", {
                        dispatch(SqlIntent.DiscardEdits(draft))
                        dismiss()
                    }, style = ButtonStyle.DANGER)
                    IntelliJButton("Apply to transaction", {
                        dispatch(SqlIntent.Apply(draft))
                        dismiss()
                    }, enabled = draft.size > 0, style = ButtonStyle.PRIMARY)
                } else {
                    IntelliJButton(if (insert) "Stage row" else "Stage edit", {
                        val next =
                            if (insert) {
                                draft.copy(inserts = draft.inserts + fields)
                            } else {
                                val r = requireNotNull(row)
                                val c = requireNotNull(field)
                                draft.change(r, c, original.rows[r][c], fields[c])
                            }
                        dispatch(SqlIntent.Stage(next))
                        dismiss()
                    }, enabled = fields.isNotEmpty(), style = ButtonStyle.PRIMARY)
                }
            }
        }
    }
}
