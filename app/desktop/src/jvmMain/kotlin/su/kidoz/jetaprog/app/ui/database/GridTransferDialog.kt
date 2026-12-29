package su.kidoz.jetaprog.app.ui.database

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.GRID_CHANGE_LIMIT
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private fun chooseTransferFile(extension: String?): File? {
    val save = extension != null
    val title = if (save) "Export visible rows" else "Import CSV, JSON or XLSX"
    val dialog = FileDialog(null as Frame?, title, if (save) FileDialog.SAVE else FileDialog.LOAD)
    return try {
        if (save) dialog.file = "results.$extension"
        dialog.isVisible = true
        dialog.file?.let { name ->
            val file = File(dialog.directory, name)
            if (extension != null && file.extension.isEmpty()) File(dialog.directory, "$name.$extension") else file
        }
    } finally {
        dialog.dispose()
    }
}

@Composable
internal fun GridTransferDialog(
    data: DatabaseQueryResult,
    columns: List<String>,
    importing: Boolean,
    remaining: Int,
    stage: (List<Map<Int, String?>>) -> Unit,
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val colors = LocalIntelliJColors.current
    var format by remember { mutableStateOf("xlsx") }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf<ImportRows?>(null) }
    var mapping by remember { mutableStateOf<List<Int?>>(emptyList()) }
    val source = input
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = space) {
            if (importing) {
                Text("Import as new rows · up to $remaining rows", color = colors.textPrimary)
                Text(
                    "CSV blanks are empty text. JSON nulls and blank Excel cells use SQL NULL.",
                    color = colors.textSecondary,
                )
                if (source != null) {
                    Text("${source.rows.size} rows · map source fields to table columns", color = colors.textPrimary)
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        itemsIndexed(source.headers) { index, header ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = space,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(header, color = colors.textPrimary)
                                    Text(
                                        source.rows.take(3).joinToString(" · ") { it[index] ?: "NULL" },
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IntelliJDropdown<Int?>(
                                    mapping[index],
                                    listOf(null) + columns.indices.toList(),
                                    { target ->
                                        mapping = mapping.toMutableList().apply { set(index, target) }
                                    },
                                    modifier = Modifier.weight(1f),
                                    itemToString = { if (it == null) "Skip" else columns[it] },
                                    accessibleLabel = "Map $header",
                                )
                            }
                        }
                    }
                    if (mapping.filterNotNull().distinct().size != mapping.filterNotNull().size) {
                        Text("Use each destination column once.", color = colors.warning)
                    }
                }
            } else {
                val title = "Export ${data.rows.size} visible rows · ${data.columns.size} columns"
                Text(title, color = colors.textPrimary)
                IntelliJDropdown(format, listOf("xlsx", "json", "csv"), { format = it }, label = "Format")
                Text(
                    "Includes the current sort, filter and visible fields. Choose a new filename.",
                    color = colors.textSecondary,
                )
                if (data.truncated ||
                    data.warnings.isNotEmpty()
                ) {
                    Text("Some rows or values may be incomplete.", color = colors.warning)
                }
                if (format ==
                    "csv"
                ) {
                    Text(
                        "CSV is raw text. NULL and empty strings both produce empty fields.",
                        color = colors.warning,
                    )
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    itemsIndexed(data.columns) { i, field ->
                        Text(
                            "${field.label} · ${data.rows.take(3).joinToString { it[i] ?: "NULL" }}",
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (notice.isNotEmpty()) Text(notice, color = colors.warning)
            Row(horizontalArrangement = space) {
                IntelliJButton("Close", dismiss)
                IntelliJButton(
                    if (busy) {
                        "Working…"
                    } else if (importing) {
                        "Choose file…"
                    } else {
                        "Export…"
                    },
                    {
                        val extension = format.takeUnless { importing }
                        val file = chooseTransferFile(extension)
                        if (file != null) {
                            busy = true
                            input = null
                            notice = ""
                            scope.launch {
                                try {
                                    if (importing) {
                                        val parsed = withContext(Dispatchers.IO) { importRows(file) }
                                        require(parsed.rows.size <= remaining) { "Too many rows for this batch" }
                                        mapping =
                                            parsed.headers.map { label -> columns.indexOf(label).takeIf { it >= 0 } }
                                        input = parsed
                                        notice = file.name
                                    } else {
                                        require(
                                            file.extension.equals(extension, true),
                                        ) { "Use the selected .$extension extension" }
                                        withContext(Dispatchers.IO) { exportRows(file, data) }
                                        notice = "Saved ${file.name}"
                                    }
                                } catch (error: Exception) {
                                    notice =
                                        if (!importing &&
                                            file.exists()
                                        ) {
                                            "Choose a new file name."
                                        } else {
                                            error.message ?: "Transfer failed"
                                        }
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    enabled = !busy,
                )
                if (source != null) {
                    val targets = mapping.filterNotNull()
                    IntelliJButton(
                        "Stage inserts",
                        {
                            stage(source.mapTo(mapping))
                            dismiss()
                        },
                        enabled = !busy && targets.isNotEmpty() && targets.distinct().size == targets.size,
                        style = ButtonStyle.PRIMARY,
                    )
                }
            }
        }
    }
}
