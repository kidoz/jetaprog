package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.Difference
import su.kidoz.jetaprog.app.database.SchemaDelta
import su.kidoz.jetaprog.app.database.SchemaSnapshot
import su.kidoz.jetaprog.app.database.compareSchemas
import su.kidoz.jetaprog.app.database.migrationBlock
import su.kidoz.jetaprog.app.database.schemaSnapshots
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseDialect

@Composable
internal fun SchemaComparisonDialog(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    close: () -> Unit,
) {
    val options =
        remember(state.profiles, state.schemasByProfileId, state.loads, state.selectedProfileId) {
            state.schemaSnapshots().sortedByDescending { it.profile.id == state.selectedProfileId }
        }
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    IntelliJDialog(
        onDismissRequest = close,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.dialogFilePickerWidth.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Compare schemas", color = colors.textPrimary)
            if (options.size < 2) {
                Text(
                    "Load two SQL schemas on one or more connections, then reopen this comparison.",
                    color = colors.textSecondary,
                )
                IntelliJButton("Close", close)
                return@Column
            }
            var reference by remember(options) { mutableStateOf(options.first()) }
            var destination by remember(options) { mutableStateOf(options[1]) }
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                IntelliJDropdown(
                    reference,
                    options - destination,
                    { reference = it },
                    Modifier.weight(1f),
                    label = "Reference",
                    itemToString = { it.label },
                )
                IntelliJButton("Swap", {
                    val previous = reference
                    reference = destination
                    destination = previous
                })
                IntelliJDropdown(
                    destination,
                    options - reference,
                    { destination = it },
                    Modifier.weight(1f),
                    label = "Destination",
                    itemToString = { it.label },
                )
            }
            Row(horizontalArrangement = space) {
                for (snapshot in listOf(reference, destination)) {
                    Text(
                        "${snapshot.profile.targetSummary()} · ${snapshot.status}",
                        Modifier.weight(1f),
                        color = if (snapshot.complete) colors.textSecondary else colors.warning,
                    )
                }
            }
            key(reference, destination) {
                SchemaChanges(reference, destination, state, close) { sql ->
                    dispatch(DatabaseIntent.OpenSqlConsole(destination.profile.id, sql, destination.schema.name))
                    close()
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SchemaChanges(
    reference: SchemaSnapshot,
    destination: SchemaSnapshot,
    state: DatabaseState,
    close: () -> Unit,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val changes by produceState<List<SchemaDelta>?>(null, reference, destination) {
        value = withContext(Dispatchers.Default) { compareSchemas(reference, destination) }
    }
    val rows = changes
    if (rows == null) {
        Text("Comparing loaded objects…", color = colors.textSecondary)
        IntelliJButton("Close", close)
        return
    }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<Difference?>(null) }
    var selected by remember { mutableStateOf(emptySet<SchemaDelta>()) }
    var preview by remember { mutableStateOf(false) }
    val naming = remember { MigrationNaming() }
    val filtered =
        remember(rows, query, kind) {
            rows.filter {
                (kind == null || it.kind == kind) &&
                    it.path.contains(query.trim(), true)
            }
        }
    val blocked = migrationBlock(reference, destination)
    val ready = state.transaction == null && state.review == null && !state.isBusy
    if (preview) {
        val additions = if (selected.size == 1) "1 column" else "${selected.size} columns"
        Text("Migration preview · add $additions to ${destination.label}", color = colors.textPrimary)
        Text("Review locks, defaults and constraints before running. New fields start as NULL.", color = colors.warning)
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
            items(selected.toList()) { delta ->
                SelectionContainer {
                    Text(checkNotNull(delta.draft), fontFamily = JetaProgFonts.codeFont, color = colors.textPrimary)
                }
            }
        }
        MigrationExport(
            selected.joinToString("\n") { checkNotNull(it.draft) },
            ready && blocked == null,
            naming,
            project = state.migrationProject.takeIf { destination.profile.dialect == DatabaseDialect.POSTGRESQL },
        )
    } else {
        Text("Compared by exact name, object kind, column type name and nullability.", color = colors.textSecondary)
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            IntelliJTextField(
                query,
                { query = it },
                placeholder = "Find table or column",
                modifier = Modifier.weight(1f),
            )
            IntelliJDropdown(
                kind,
                listOf<Difference?>(null) + Difference.entries,
                { kind = it },
                Modifier.weight(1f),
                accessibleLabel = "Difference type",
                itemToString = { it?.title ?: "All differences" },
            )
            Text("${filtered.size} of ${rows.size}", color = colors.textSecondary)
        }
        if (filtered.isEmpty()) {
            Text(
                if (rows.isEmpty()) "No differences in loaded metadata" else "No matches",
                color = colors.textSecondary,
            )
        }
        if (filtered.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp), horizontalArrangement = space) {
                Text("Object", Modifier.weight(1.5f), color = colors.textSecondary)
                Text("Reference", Modifier.weight(1f), color = colors.textSecondary)
                Text("Destination", Modifier.weight(1f), color = colors.textSecondary)
                Text("Migration", Modifier.width(Dimensions.databasePortFieldWidth.dp), color = colors.textSecondary)
            }
        }
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
            items(filtered) { item ->
                Row(
                    Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.sm.dp),
                    horizontalArrangement = space,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1.5f)) {
                        Text(item.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                        Text(item.kind.title, color = colors.textSecondary)
                    }
                    Text(item.reference ?: "—", Modifier.weight(1f), color = colors.textPrimary)
                    Text(item.destination ?: "—", Modifier.weight(1f), color = colors.textPrimary)
                    val action = Modifier.width(Dimensions.databasePortFieldWidth.dp)
                    if (item.draft != null) {
                        IntelliJCheckbox(item in selected, { add ->
                            selected = if (add) selected + item else selected - item
                        }, modifier = action, label = "Include", accessibleLabel = "Include ${item.path}")
                    } else {
                        Text("Manual", action, color = colors.textMuted)
                    }
                }
            }
        }
        Text(
            blocked ?: "Only missing nullable columns with supported types can be included.",
            color = colors.textSecondary,
        )
    }
    if (!ready) Text("Finish the current database operation before opening SQL.", color = colors.warning)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        IntelliJButton("Close", close)
        Text("${selected.size} selected", Modifier.weight(1f), color = colors.textSecondary)
        if (preview) {
            IntelliJButton("Back", { preview = false })
            IntelliJButton(
                "Open migration in console",
                { open(selected.joinToString("\n") { checkNotNull(it.draft) }) },
                style = ButtonStyle.PRIMARY,
                enabled = ready && blocked == null,
            )
        } else {
            IntelliJButton("Preview migration", { preview = true }, enabled = selected.isNotEmpty())
        }
    }
}
