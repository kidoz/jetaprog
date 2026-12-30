package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.ObjectAction
import su.kidoz.jetaprog.app.database.ObjectDraft
import su.kidoz.jetaprog.app.database.ObjectFolder
import su.kidoz.jetaprog.app.database.ObjectListing
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.definitionText
import su.kidoz.jetaprog.app.database.isCurrent
import su.kidoz.jetaprog.app.database.objectTypes
import su.kidoz.jetaprog.app.database.origin
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseSchema
import java.awt.datatransfer.StringSelection

@Composable
internal fun ExplorerFolder(
    state: DatabaseState,
    profile: DatabaseConnectionProfile,
    schema: DatabaseSchema,
    folder: ObjectFolder,
    expanded: Boolean,
    toggle: () -> Unit,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val local = folder == ObjectFolder.TABLES || folder == ObjectFolder.VIEWS
    val listing = state.listing?.takeIf { it.profile == profile && it.schema === schema && it.folder == folder }
    val open = if (local) expanded else listing != null
    val ready =
        !state.isBusy && state.transaction == null && state.review == null && state.loads[profile.id]?.stale != true
    val load = { dispatch(SqlIntent.ReadFolder(ObjectListing(profile, schema, folder))) }
    val activate = {
        when {
            local -> toggle()
            open -> dispatch(SqlIntent.ReadFolder(null))
            ready -> load()
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .focusOutline()
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .treeNavigation(open, activate)
            .clickable(enabled = local || ready || open) {
                activate()
            }.padding(start = (Spacing.sm + Spacing.md).dp, top = Spacing.xs.dp, bottom = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (open) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
            null,
            Modifier.size(Dimensions.iconSm.dp),
            tint = colors.textSecondary,
        )
        Icon(Icons.Default.Folder, null, Modifier.size(Dimensions.iconSm.dp), tint = colors.iconFolder)
        Text(folder.label, color = colors.textPrimary)
    }
    if (listing == null) return
    val data = listing.data
    val indent = Spacing.sm + Spacing.md * 2 + Dimensions.iconSm + Spacing.xs
    Column(Modifier.fillMaxWidth().padding(start = indent.dp, end = Spacing.sm.dp)) {
        if (data == null) {
            Text(if (state.isBusy) "Loading…" else state.error ?: "Load stopped", color = colors.textSecondary)
        } else {
            var start by remember(listing) { mutableStateOf(0) }
            val rows = data.rows
            if (rows.isEmpty()) Text("No entries", color = colors.textSecondary)
            val end = minOf(start + 8, rows.size)
            for (row in rows.subList(start, end)) {
                val owner = row.getOrNull(1)
                val table =
                    if (folder ==
                        ObjectFolder.ROUTINES
                    ) {
                        null
                    } else {
                        schema.tables.singleOrNull { it.name == owner }
                    }
                val name = row.firstOrNull().orEmpty()
                val label = if (folder == ObjectFolder.ROUTINES) "$name (${owner.orEmpty()})" else "$name · $owner"
                SelectionContainer {
                    Text(
                        label,
                        Modifier
                            .fillMaxWidth()
                            .focusOutline()
                            .clickable(enabled = table != null) {
                                if (table !=
                                    null
                                ) {
                                    dispatch(SqlIntent.Browse(listOf(TableStructure(profile, schema, table))))
                                }
                            }.padding(vertical = Spacing.xs.dp),
                        color = if (table != null) colors.textPrimary else colors.textSecondary,
                        fontFamily = JetaProgFonts.codeFont,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (rows.size > 8) {
                Text("${start + 1}–$end of ${rows.size}${if (data.truncated) "+" else ""}", color = colors.textMuted)
                Row {
                    IntelliJButton("Back", { start -= 8 }, enabled = start > 0)
                    IntelliJButton("Next", { start += 8 }, enabled = end < rows.size)
                }
            }
        }
        if (!state.isBusy) IntelliJButton("Reload ${folder.label.lowercase()}", load, enabled = ready)
    }
}

@Composable
internal fun ObjectChangeDialog(
    state: DatabaseState,
    draft: ObjectDraft,
    dispatch: (DatabaseIntent) -> Unit,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.md.dp)
    val profile = draft.profile
    var name by remember(draft) { mutableStateOf("") }
    var type by remember(draft) { mutableStateOf(objectTypes.first()) }
    val sql = draft.preview(name, type)
    val drop = draft.action == ObjectAction.DROP
    val ready =
        when {
            !draft.valid(state) -> "Refresh the schema and reopen this action."
            profile.readOnly -> "This connection is read-only."
            state.transaction != null -> "Finish the open transaction first."
            drop && name != draft.table?.name -> "Type the exact table name to continue."
            sql == null -> "Choose an unused name up to 63 bytes without surrounding whitespace."
            else -> null
        }
    IntelliJDialog(onDismissRequest = close, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("${draft.action.label} · ${draft.destination}", color = colors.textPrimary)
            Text(
                "${profile.workspaceName} · ${profile.database}",
                color = if (profile.production) colors.warning else colors.textSecondary,
            )
            if (drop) Text("Running this statement deletes the table and all its rows.", color = colors.warning)
            if (draft.action == ObjectAction.DUPLICATE) {
                Text(
                    if (profile.dialect == DatabaseDialect.SQLITE) {
                        "Columns only. No rows, constraints or indexes."
                    } else {
                        "Empty copy. Check defaults, keys and sequence references before running."
                    },
                    color = colors.textSecondary,
                )
            }
            val prompt = if (drop) "Confirm table name" else "New name"
            IntelliJTextField(
                name,
                { name = it },
                label = prompt,
                inputModifier = Modifier.semantics { contentDescription = prompt },
            )
            if (draft.action ==
                ObjectAction.MODIFY
            ) {
                IntelliJDropdown(type, objectTypes, { type = it }, label = "Column type")
            }
            Text("SQL preview", color = colors.textSecondary)
            SelectionContainer {
                Text(
                    sql.orEmpty(),
                    Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.md.dp),
                    fontFamily = JetaProgFonts.codeFont,
                    color = colors.textPrimary,
                )
            }
            Text(ready ?: "Review in a new console. Nothing runs when it opens.", color = colors.textSecondary)
            Row(horizontalArrangement = space) {
                IntelliJButton("Cancel", close)
                IntelliJButton("Open SQL in console", {
                    if (sql != null && ready == null) {
                        dispatch(DatabaseIntent.OpenSqlConsole(profile.id, sql))
                        close()
                    }
                }, enabled = ready == null && !state.isBusy && state.review == null, style = ButtonStyle.PRIMARY)
            }
        }
    }
}

@Composable
internal fun ColumnScope.ObjectData(
    state: DatabaseState,
    target: TableStructure,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val run = state.run?.takeIf { it.origin == target.origin && !state.showPinned }
    val result = state.result
    val tx = state.transaction
    val issue =
        when {
            state.selectedProfile != target.profile -> "Select ${target.profile.name} in the explorer first."
            !target.isCurrent(state) -> "Refresh the schema and reopen this object."
            tx != null && tx.profileId != target.profile.id -> "Finish the transaction on the other connection first."
            tx?.changes != null -> "Review pending edits before reloading."
            else -> null
        }
    val enabled = issue == null && !state.isBusy && state.review == null
    var filter by remember(target) { mutableStateOf(false) }
    if (filter) {
        SourceFilterDialog(
            state,
            target,
            state.activeFilter.takeIf { run != null },
            dispatch,
        ) { filter = false }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        IntelliJButton(
            if (run == null) "Load rows" else "Reload unfiltered",
            { dispatch(SqlIntent.LoadObject(target)) },
            enabled = enabled,
            style = ButtonStyle.PRIMARY,
        )
        if (tx ==
            null
        ) {
            IntelliJButton(
                "Filter at source…",
                { filter = true },
                enabled =
                    enabled && target.table.columns.isNotEmpty(),
            )
        }
        val hint =
            when {
                issue != null -> {
                    issue
                }

                state.isBusy -> {
                    "Loading…"
                }

                tx != null && target.table.type == "TABLE" -> {
                    "Manual transaction · ${tx.owner}"
                }

                target.profile.dialect == DatabaseDialect.POSTGRESQL && !target.profile.readOnly &&
                    target.table.type == "TABLE" -> {
                    "Begin a transaction in the console to edit rows."
                }

                else -> {
                    "Read-only preview"
                }
            }
        Text(hint, Modifier.weight(1f), color = colors.textSecondary)
    }
    if (state.error != null) Text(state.error, color = colors.warning, maxLines = 2)
    if (run != null && result != null) {
        QueryResultGrid(
            result,
            remember { FocusRequester() },
            remember(run.id) { GridMemory() },
            run,
            state,
            dispatch,
            run.context,
            true,
            Modifier.weight(1f, fill = false).heightIn(max = Dimensions.databaseConnectionListMaxHeight.dp * 2),
        )
    } else {
        Text(
            "Loading up to ${minOf(100, state.rowLimit)} rows replaces the current unpinned result.",
            color = colors.textMuted,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ColumnScope.ObjectDefinition(
    state: DatabaseState,
    target: TableStructure,
    dispatch: (DatabaseIntent) -> Unit,
    clipboard: Clipboard,
) {
    val colors = LocalIntelliJColors.current
    val text = remember(target) { target.definitionText() }
    val current = target.isCurrent(state)
    val data = target.definition
    val scope = rememberCoroutineScope()
    var copied by remember(target) { mutableStateOf<Boolean?>(null) }
    val note =
        when {
            !current -> {
                "Refresh the schema and reopen this object."
            }

            state.transaction != null -> {
                "Finish the manual transaction to load DDL."
            }

            state.isBusy -> {
                "Loading…"
            }

            data?.truncated == true -> {
                "Too many definition fragments. Partial SQL hidden."
            }

            data != null && data.warnings.isNotEmpty() -> {
                "The server returned a warning or shortened SQL. Preview hidden."
            }

            data?.rows?.firstOrNull() == listOf("header", "unsupported") -> {
                "Preview supports ordinary tables. Inheritance, partitions and foreign tables require a schema export."
            }

            data != null && text == null -> {
                "No visible definition. Check the object and access."
            }

            target.profile.dialect != DatabaseDialect.POSTGRESQL -> {
                "Server definition"
            }

            target.table.isView -> {
                "Reconstructed view. Materialized views start empty."
            }

            else -> {
                "PostgreSQL schema preview · Excludes grants, triggers, policies and external dependencies."
            }
        }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
        IntelliJButton(
            if (text == null) "Load DDL" else "Refresh DDL",
            { dispatch(SqlIntent.Definition(target)) },
            enabled = current && state.transaction == null && !state.isBusy && state.review == null,
        )
        if (text != null) {
            IntelliJButton("Copy DDL", {
                scope.launch {
                    try {
                        clipboard.setClipEntry(ClipEntry(StringSelection(text)))
                        copied = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        copied = false
                    }
                }
            }, enabled = current && !state.isBusy)
        }
        Text(
            note,
            Modifier.weight(1f),
            color =
                if (data != null &&
                    text == null
                ) {
                    colors.warning
                } else {
                    colors.textSecondary
                },
        )
    }
    if (state.error != null) Text(state.error, color = colors.warning, maxLines = 2)
    if (text != null) {
        when (copied) {
            true -> Text("DDL copied", color = colors.success)
            false -> Text("Clipboard unavailable. Select the SQL to copy it manually.", color = colors.warning)
            null -> Unit
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            SelectionContainer {
                Text(
                    text,
                    Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(Spacing.md.dp),
                    fontFamily = JetaProgFonts.codeFont,
                    color = colors.textPrimary,
                )
            }
        }
    }
}
