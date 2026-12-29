package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.ExportRequest
import su.kidoz.jetaprog.app.database.GRID_CHANGE_LIMIT
import su.kidoz.jetaprog.app.database.ImportRequest
import su.kidoz.jetaprog.app.database.SourceFilter
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.TransferKind
import su.kidoz.jetaprog.app.database.TransferOptions
import su.kidoz.jetaprog.app.database.TransferPreferences
import su.kidoz.jetaprog.app.database.importIssue
import su.kidoz.jetaprog.app.database.transferKey
import su.kidoz.jetaprog.app.database.transferScope
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private fun chooseTransferFile(extension: String?): File? {
    val save = extension != null
    val title = if (save) "Export rows" else "Import CSV, JSON or XLSX"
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

private class CheckedRows(
    val rows: List<List<String?>>,
    val issue: String?,
)

@Composable
internal fun GridTransferDialog(
    state: DatabaseState,
    run: SqlRun,
    data: DatabaseQueryResult,
    original: DatabaseQueryResult,
    kind: TransferKind,
    initial: TransferOptions?,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
    choose: (String?) -> File? = ::chooseTransferFile,
) {
    val scope = rememberCoroutineScope()
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val importing = kind == TransferKind.IMPORT
    val matching = kind == TransferKind.MATCHING
    val context = run.context
    val target = run.origin?.resolve(state)
    val columns = original.columns.map { it.label }
    val key = transferKey(run.transferScope(), kind.name)
    var options by remember { mutableStateOf(initial ?: TransferOptions(if (importing) "csv" else "xlsx")) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var input by remember { mutableStateOf<ImportRows?>(null) }
    var mapping by remember { mutableStateOf<List<Int?>>(emptyList()) }
    var checked by remember { mutableStateOf<CheckedRows?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    val source = input
    val count = source?.rows?.size ?: 0
    val bulk = count > GRID_CHANGE_LIMIT
    val staged = state.transaction?.changes?.size ?: 0
    val review = bulk || context.production || matching
    val mappingKey =
        remember(source) {
            source?.let { transferKey(key, columns.joinToString("\u0000"), it.headers.joinToString("\u0000")) }
        }
    LaunchedEffect(key) {
        if (initial == null) {
            val saved = withContext(Dispatchers.IO) { TransferPreferences.read(key) }
            if (saved != null) {
                options = saved
                notice = "Saved settings loaded"
            }
        }
        busy = false
    }
    LaunchedEffect(source, mapping) {
        checked = null
        confirmed = false
        if (source != null) {
            checked =
                withContext(Dispatchers.Default) {
                    val fields = mapping.filterNotNull()
                    val indices = mapping.indices.filter { mapping[it] != null }
                    val rows = source.rows.map { row -> indices.map { row[it] } }
                    CheckedRows(rows, importIssue(original.columns, target?.table, fields, rows))
                }
        }
    }
    val prepared = checked
    val issue =
        when {
            !importing || source == null -> null
            prepared == null -> "Validating rows…"
            prepared.issue != null -> prepared.issue
            bulk && staged > 0 -> "Apply or discard local edits before a large import."
            !bulk && count + staged > GRID_CHANGE_LIMIT -> "Only ${GRID_CHANGE_LIMIT - staged} staging slots remain."
            else -> null
        }

    fun configure(next: TransferOptions) {
        options = next
        notice = ""
        input = null
        confirmed = false
    }

    fun rememberSettings(save: Boolean) {
        busy = true
        scope.launch {
            notice =
                withContext(Dispatchers.IO) {
                    runCatching {
                        TransferPreferences.write(key, options.takeIf { save })
                        if (mappingKey != null) {
                            if (save) {
                                TransferPreferences.saveMapping(mappingKey, mapping)
                            } else {
                                TransferPreferences.write(mappingKey, null)
                            }
                        }
                        if (save) "Settings saved on this computer" else "Settings removed"
                    }.getOrElse { "Could not update local settings." }
                }
            busy = false
        }
    }

    fun chooseInput() {
        val file = choose(null) ?: return
        busy = true
        input = null
        confirmed = false
        checked = null
        scope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) { importRows(file, options) }
                val saved =
                    withContext(Dispatchers.IO) {
                        val fieldsKey =
                            transferKey(key, columns.joinToString("\u0000"), parsed.headers.joinToString("\u0000"))
                        TransferPreferences.mapping(fieldsKey, parsed.headers.size, columns.size)
                    }
                options = options.copy(format = file.extension.lowercase())
                mapping = saved ?: parsed.headers.map { label -> columns.indexOf(label).takeIf { it >= 0 } }
                input = parsed
                notice = if (saved == null) file.name else "${file.name} · Saved mapping"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notice = error.message ?: "Could not read the file."
            } finally {
                busy = false
            }
        }
    }

    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMaxWidth.dp) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            val title =
                when {
                    importing -> "Import as new rows"
                    matching -> "Export all matching rows"
                    else -> "Export ${data.rows.size} visible rows"
                }
            Text(title, color = colors.textPrimary)
            val prod = if (context.production) "PRODUCTION · " else ""
            Text(
                "$prod${context.profileName} · ${run.target} · ${run.objectName ?: "Run #${run.id}"}",
                color = if (context.production) colors.warning else colors.textSecondary,
            )
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                if (importing) {
                    Text(
                        "CSV, JSON or XLSX · up to 8 MiB, 100,000 rows and 500,000 cells",
                        color = colors.textSecondary,
                    )
                } else {
                    val note =
                        if (matching) {
                            "Reads every column from the table using the source conditions and sort. " +
                                "Ignores grid search, hidden columns and the preview limit."
                        } else {
                            "Uses the loaded rows, current grid search, sort and visible columns."
                        }
                    Text(note, color = colors.textSecondary)
                    if (matching && target != null) {
                        val sql =
                            (state.activeFilter ?: SourceFilter(emptyList()))
                                .select(
                                    target,
                                    run.serverPage?.keys.orEmpty(),
                                ).sql
                        Text(sql, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                    }
                    if (!matching && (data.truncated || data.warnings.isNotEmpty() || run.previewLimit != null)) {
                        Text(
                            "Only the loaded preview is included. Some values may be shortened.",
                            color = colors.warning,
                        )
                    }
                    IntelliJDropdown(
                        options.format,
                        listOf("xlsx", "json", "csv"),
                        { configure(options.copy(format = it)) },
                        label = "Format",
                        enabled = !busy,
                    )
                }
                if (!busy && (options.format == "csv" || (importing && source == null))) {
                    if (importing) Text("CSV settings", color = colors.textPrimary)
                    CsvControls(options, importing, ::configure)
                }
                if (source != null) {
                    Text("$count rows · map source fields to table columns", color = colors.textPrimary)
                    source.headers.forEachIndexed { index, header ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = space,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(header, color = colors.textPrimary)
                                Text(
                                    source.rows.take(3).joinToString(" · ") { it[index]?.take(80) ?: "NULL" },
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IntelliJDropdown<Int?>(
                                mapping[index],
                                listOf(null) + columns.indices.toList(),
                                { field ->
                                    if (field != mapping[index]) {
                                        checked = null
                                        mapping = mapping.toMutableList().apply { set(index, field) }
                                    }
                                },
                                Modifier.weight(1f),
                                itemToString = { if (it == null) "Skip" else columns[it] },
                                accessibleLabel = "Map $header",
                            )
                        }
                    }
                } else if (!importing) {
                    val preview = if (matching) original else data
                    preview.columns.take(5).forEachIndexed { i, field ->
                        Text(
                            "${field.label} · ${preview.rows.take(3).joinToString { it[i]?.take(60) ?: "NULL" }}",
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (preview.columns.size > 5) {
                        Text(
                            "${preview.columns.size} columns total",
                            color = colors.textSecondary,
                        )
                    }
                }
            }
            if (notice.isNotEmpty()) {
                Text(
                    notice,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (issue != null) Text(issue, color = colors.warning)
            if (importing && source != null && issue == null) {
                Text(
                    if (bulk) {
                        "Apply inserts into the manual transaction. Failure or Stop rolls back all pending work."
                    } else {
                        "Staging is local. Review values and constraints before applying."
                    },
                    color = if (bulk) colors.warning else colors.textSecondary,
                )
            }
            if (review && (!importing || source != null)) {
                IntelliJCheckbox(
                    confirmed,
                    { confirmed = it },
                    label =
                        when {
                            bulk -> "I reviewed the target and $count inserts. Commit separately."
                            matching -> "I reviewed the target and the full export scope"
                            else -> "I reviewed the production target"
                        },
                )
            }
            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                IntelliJButton("Save settings", { rememberSettings(true) }, enabled = !busy && issue == null)
                IntelliJButton("Forget settings", { rememberSettings(false) }, enabled = !busy)
                IntelliJButton("Close", dismiss)
                if (importing) {
                    IntelliJButton(if (busy) "Working…" else "Choose file…", ::chooseInput, enabled = !busy)
                    if (prepared != null && source != null) {
                        IntelliJButton(
                            if (bulk) "Apply inserts" else "Stage inserts",
                            {
                                dispatch(
                                    ImportRequest(
                                        run.id,
                                        options,
                                        mapping.filterNotNull(),
                                        prepared.rows,
                                        bulk,
                                        !review || confirmed,
                                    ),
                                )
                                dismiss()
                            },
                            enabled = !busy && issue == null && (!review || confirmed),
                            style = if (bulk) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
                        )
                    }
                } else {
                    IntelliJButton("Export…", {
                        val file = choose(options.format)
                        if (file != null) {
                            dispatch(ExportRequest(run.id, file, options, matching, data, !review || confirmed))
                            dismiss()
                        }
                    }, enabled = !busy && (!review || confirmed), style = ButtonStyle.PRIMARY)
                }
            }
        }
    }
}
