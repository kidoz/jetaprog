package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.MIGRATION_FOLDER
import su.kidoz.jetaprog.app.database.MIGRATION_HISTORY
import su.kidoz.jetaprog.app.database.MigrationBoard
import su.kidoz.jetaprog.app.database.MigrationEntry
import su.kidoz.jetaprog.app.database.MigrationIntent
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

@Composable
internal fun MigrationDialog(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    close: () -> Unit,
) {
    val profile = state.selectedProfile ?: return
    val choices = state.schemas.filterNot { it.isSystem }.map { it.name }
    var schema by remember(profile, choices) {
        mutableStateOf(profile.defaultSchema.takeIf { it in choices } ?: choices.firstOrNull().orEmpty())
    }
    val board = state.migrationBoard?.takeIf { it.schema == schema && it.profile == profile }
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val ready = !state.isBusy && state.transaction == null && state.review == null
    val writing = state.operation == DatabaseOperation.TRANSACTION && state.migrationStatus != null
    val dismiss = {
        if (!writing) {
            dispatch(MigrationIntent.Clear)
            close()
        }
    }
    IntelliJDialog(
        onDismissRequest = dismiss,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.dialogSettingsWidth.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Project migrations · ${profile.workspaceName}", color = colors.textPrimary)
            Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                Text(profile.targetSummary(), Modifier.weight(1f), color = colors.textSecondary)
                IntelliJDropdown(schema, choices, {
                    schema = it
                    dispatch(MigrationIntent.Clear)
                }, Modifier.weight(1f), accessibleLabel = "Migration schema", enabled = ready)
                IntelliJButton("Refresh status", {
                    dispatch(MigrationIntent.Inspect(profile, schema))
                }, enabled = ready && schema.isNotBlank())
            }
            if (state.transaction != null || state.review != null) {
                Text("Finish the current database operation first.", color = colors.warning)
            }
            state.migrationStatus?.let {
                Text(it, color = if (it.startsWith("Failed")) colors.warning else colors.textPrimary)
            }
            if (state.error != null && board == null) Text(state.error, color = colors.warning)
            if (board == null && !state.isBusy) {
                val hint =
                    if (choices.isEmpty()) {
                        "Load a PostgreSQL user schema to continue."
                    } else {
                        "Refresh to compare $MIGRATION_FOLDER with this schema. This check is read-only."
                    }
                Text(hint, color = colors.textSecondary)
            }
            if (board != null) key(board) { MigrationBrowser(board, ready, dispatch) }
            IntelliJButton("Close", dismiss, enabled = !writing)
        }
    }
}

@Composable
private fun ColumnScope.MigrationBrowser(
    board: MigrationBoard,
    ready: Boolean,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var page by remember { mutableStateOf(if (board.drift.isEmpty()) "Files" else "Drift") }
    val sections = mapOf("Files" to board.entries.size, "History" to board.history.size, "Drift" to board.drift.size)
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        for ((section, count) in sections) {
            IntelliJButton(
                "$section · $count",
                { page = section },
                Modifier.semantics { selected = section == page },
                style = if (page == section) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
            )
        }
    }
    when (page) {
        "Files" -> {
            if (board.entries.isEmpty()) {
                Text(
                    "Save V1__name.sql in $MIGRATION_FOLDER. Add U1__name.sql for rollback.",
                    color = colors.textSecondary,
                )
            } else {
                MigrationFiles(board, ready, dispatch)
            }
        }

        "History" -> {
            if (board.history.isEmpty()) Text("No recorded migrations in this schema.", color = colors.textSecondary)
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
                items(board.history.asReversed()) { event ->
                    Column(Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.md.dp)) {
                        Text("${event.status} · V${event.version}__${event.name}", color = colors.textPrimary)
                        Text("${event.time} · ${event.detail}", color = colors.textSecondary)
                    }
                }
            }
        }

        else -> {
            val label =
                when {
                    board.drift.isNotEmpty() -> "Review changed objects and restore missing files before continuing."
                    board.inventory.expected == null -> "No successful migration to compare with yet."
                    else -> "Tracked structure and applied files match the last successful migration."
                }
            Text(label, color = if (board.drift.isEmpty()) colors.textSecondary else colors.warning)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(board.drift) { Text(it, Modifier.padding(Spacing.sm.dp), color = colors.textPrimary) }
            }
        }
    }
}

@Composable
private fun ColumnScope.MigrationFiles(
    board: MigrationBoard,
    ready: Boolean,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var current by remember {
        mutableStateOf(board.entries.find { it.status != "Applied" } ?: board.entries.last())
    }
    Row(
        Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = Dimensions.dialogFilePickerListHeight.dp),
        horizontalArrangement = space,
    ) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight().background(colors.surface)) {
            item { Text(MIGRATION_FOLDER, Modifier.padding(Spacing.md.dp), color = colors.textSecondary) }
            items(board.entries) { entry ->
                val active = entry == current
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(if (active) colors.selectionBackground else colors.surface)
                        .selectable(active, role = Role.RadioButton) { current = entry }
                        .padding(Spacing.md.dp),
                ) {
                    Text(entry.script.file, color = colors.textPrimary)
                    Text(entry.status, color = if (active) colors.textPrimary else colors.textSecondary)
                }
            }
        }
        key(current) {
            Column(
                Modifier.weight(2f).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                ScriptReview(board, current, ready, dispatch)
            }
        }
    }
}

@Composable
private fun ScriptReview(
    board: MigrationBoard,
    entry: MigrationEntry,
    ready: Boolean,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val file = entry.script
    var reverse by remember { mutableStateOf(entry.undo && file.rollback != null) }
    var reviewed by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val show = if (reverse) file.rollback.orEmpty() else file.forward
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (reverse) file.undoFile else file.file, Modifier.weight(1f), color = colors.textPrimary)
        if (file.rollback != null) {
            IntelliJButton(if (reverse) "Show forward" else "Show rollback", {
                reverse = !reverse
                reviewed = false
                typed = ""
            })
        }
    }
    SelectionContainer {
        Text(
            show,
            Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.md.dp),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
        )
    }
    if (entry.problem != null) {
        Text(entry.problem, color = colors.warning)
        return
    }
    if (reverse != entry.undo) {
        Text("Preview only", color = colors.textSecondary)
        return
    }
    if (!board.inventory.initialized) {
        Text("The first run also creates $MIGRATION_HISTORY in this schema.", color = colors.textSecondary)
    }
    if (reverse) {
        Text("Dropping a column or table deletes its data. Check dependencies and backups.", color = colors.warning)
    } else {
        Text("Checked names, fields and key types. This change can lock tables.", color = colors.textSecondary)
    }
    if (board.profile.production) {
        Text("Production database · ${board.profile.database}", color = colors.warning)
        IntelliJTextField(typed, { typed = it }, label = "Type the database name to confirm")
    }
    val label = if (reverse) "I reviewed the rollback and data loss" else "I reviewed the SQL and target"
    IntelliJCheckbox(reviewed, { reviewed = it }, label = label)
    val request = MigrationIntent.Execute(board, entry, reviewed, typed)
    IntelliJButton(
        "${entry.action} V${file.version}",
        { dispatch(request) },
        style = ButtonStyle.PRIMARY,
        enabled = ready && request.confirmed(),
    )
}
