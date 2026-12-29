package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import su.kidoz.jetaprog.app.database.ClearTransfers
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.TransferKind
import su.kidoz.jetaprog.app.database.TransferOptions
import su.kidoz.jetaprog.app.database.TransferRecord
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun CsvControls(
    options: TransferOptions,
    importing: Boolean,
    change: (TransferOptions) -> Unit,
) {
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
        IntelliJDropdown(
            options.separator,
            listOf(',', ';', '\t', '|'),
            { change(options.copy(separator = it)) },
            Modifier.weight(1f),
            label = "Delimiter",
            itemToString = {
                when (it) {
                    ',' -> "Comma"
                    ';' -> "Semicolon"
                    '\t' -> "Tab"
                    else -> "Pipe"
                }
            },
        )
        IntelliJDropdown(
            options.encoding,
            listOf("UTF-8", "UTF-16LE", "windows-1252"),
            { change(options.copy(encoding = it)) },
            Modifier.weight(1f),
            label = "Encoding",
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
        IntelliJDropdown(
            options.nullText,
            listOf("", "\\N", "NULL"),
            { change(options.copy(nullText = it)) },
            Modifier.weight(1f),
            label = "SQL NULL",
            itemToString = { if (it.isEmpty()) "Blank as text" else it },
        )
        if (!importing) {
            IntelliJDropdown(
                options.quoteAll,
                listOf(false, true),
                { change(options.copy(quoteAll = it)) },
                Modifier.weight(1f),
                label = "Quote text",
                itemToString = { if (it) "Always" else "When needed" },
            )
        }
    }
    val note =
        when {
            options.nullText.isNotEmpty() -> "Only unquoted ${options.nullText} means SQL NULL."
            importing -> "Blank fields are empty text."
            else -> "NULL and empty text both read back as empty text. Choose a marker to keep them distinct."
        }
    Text(note, color = LocalIntelliJColors.current.textSecondary)
}

private fun TransferRecord.description(): String {
    val status = outcome ?: if (kind == TransferKind.IMPORT) "Inserting…" else "Exporting…"
    return "$status · $count rows · ${options.format.uppercase()} · ${kind.label} · $name"
}

@Composable
internal fun TransferStatus(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val item = state.transfers.firstOrNull() ?: return
    var hidden by remember(item.id) { mutableStateOf(false) }
    if (hidden) return
    val colors = LocalIntelliJColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.description(),
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.outcome == null) {
            IntelliJButton("Cancel transfer", { dispatch(DatabaseIntent.CancelOperation) })
        } else {
            IntelliJButton("Dismiss", { hidden = true })
        }
    }
}

@Composable
internal fun TransferHistory(
    state: DatabaseState,
    canRepeat: (TransferRecord) -> Boolean,
    repeat: (TransferRecord) -> Unit,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Transfer history", color = colors.textPrimary)
            Text(
                "Reuse settings on the current result. Choose the file again before continuing.",
                color = colors.textSecondary,
            )
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
                items(state.transfers, key = { it.id }) { item ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = space,
                    ) {
                        Text(
                            "${item.time} · ${item.description()}",
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        IntelliJButton("Reuse settings", { repeat(item) }, enabled = canRepeat(item) && !state.isBusy)
                    }
                }
            }
            FlowRow(horizontalArrangement = space) {
                IntelliJButton("Clear history", {
                    dispatch(ClearTransfers)
                    dismiss()
                }, enabled = !state.isBusy)
                IntelliJButton("Close", dismiss)
            }
        }
    }
}
