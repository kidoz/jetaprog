package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.COLUMN_TYPES
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SchemaDesign
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.supportsDiagram
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseDialect

@Composable
internal fun TableBrowser(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val target = state.browser.singleOrNull()
    val colors = LocalIntelliJColors.current
    val close = { dispatch(SqlIntent.Browse(emptyList())) }
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    IntelliJDialog(
        onDismissRequest = close,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.dialogSettingsWidth.dp,
    ) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = space) {
            var designing by remember(target?.profile, target?.schema, target?.table) {
                mutableStateOf(false)
            }
            var design by remember(target?.profile, target?.schema, target?.table) {
                mutableStateOf(target?.let { SchemaDesign(it) })
            }
            val naming = remember(target?.profile, target?.schema, target?.table) { MigrationNaming() }
            if (designing && target != null) {
                SchemaDesigner(state, checkNotNull(design), naming, { design = it }, { designing = false }) { sql ->
                    val scope = target.schema.name.takeUnless { ',' in it }
                    dispatch(DatabaseIntent.OpenSqlConsole(target.profile.id, sql, scope))
                    close()
                }
                return@Column
            }
            if (target == null) {
                Text("Choose a definition", color = colors.textPrimary)
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(state.browser) { match ->
                        IntelliJButton(match.target, { dispatch(SqlIntent.Browse(listOf(match))) })
                    }
                }
            } else {
                val pg = target.profile.dialect == DatabaseDialect.POSTGRESQL
                val diagram = target.profile.dialect.supportsDiagram
                val available = target.profile in state.profiles
                val active = state.operation == DatabaseOperation.DESCRIBING
                val title = "${target.profile.name} · ${target.target}"
                Text(title, color = colors.textPrimary)
                if (state.loads[target.profile.id]?.stale ==
                    true
                ) {
                    Text("Cached metadata is stale", color = colors.warning)
                }
                var page by remember(target.profile.id, target.target, target.diagramFirst) {
                    mutableStateOf(if (target.diagramFirst && diagram) "Diagram" else "Structure")
                }
                val pages =
                    buildList {
                        if (target.profile.dialect.isSql) add("Data")
                        add("Structure")
                        if (diagram) add("DDL")
                        if (target.profile.dialect.isSql) add("Build query")
                        if (diagram) {
                            add("Dependencies")
                            add("Diagram")
                        }
                        if (pg) {
                            add("Indexes & keys")
                            add("Relationships")
                            if (target.table.type == "TABLE") add("Design DDL")
                        }
                    }
                FlowRow(verticalArrangement = space) {
                    for (label in pages) {
                        SnapshotTab(label, page == label) { page = label }
                    }
                }
                when (page) {
                    "Data" -> {
                        ObjectData(state, target, dispatch)
                    }

                    "DDL" -> {
                        ObjectDefinition(state, target, dispatch, clipboard)
                    }

                    "Build query" -> {
                        QueryBuilder(
                            target,
                            available && !state.isBusy && state.loads[target.profile.id]?.stale != true,
                        ) {
                            dispatch(DatabaseIntent.OpenSqlConsole(target.profile.id, it, target.schema.name))
                            close()
                        }
                    }

                    "Dependencies" -> {
                        DependencyBrowser(state, target, dispatch)
                    }

                    "Diagram" -> {
                        SchemaDiagram(state, target, dispatch)
                    }

                    "Structure" -> {
                        Text(
                            "${target.table.type} · ${target.table.columns.size} loaded columns",
                            color = colors.textSecondary,
                        )
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(target.table.columns) { column ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (column.ordinal % 2 ==
                                                0
                                            ) {
                                                colors.surface
                                            } else {
                                                colors.surfaceElevated
                                            },
                                        ).padding(Spacing.sm.dp),
                                    horizontalArrangement = space,
                                ) {
                                    Text(column.ordinal.toString(), color = colors.textMuted)
                                    Text(
                                        column.name,
                                        Modifier.weight(1f),
                                        fontFamily = JetaProgFonts.codeFont,
                                        color = if (target.field == column.name) colors.accent else colors.textPrimary,
                                    )
                                    Text(column.typeName, Modifier.weight(1f), color = colors.textSecondary)
                                    Text(if (column.nullable) "Nullable" else "Required", color = colors.textSecondary)
                                }
                            }
                        }
                    }

                    "Design DDL" -> {
                        DdlEditor(target, available) { sql ->
                            dispatch(DatabaseIntent.OpenSqlConsole(target.profile.id, sql))
                            close()
                        }
                    }

                    else -> {
                        val graph = page == "Relationships"
                        val rows =
                            target.details
                                ?.rows
                                .orEmpty()
                                .filter { !graph || it[3] != null }
                        if (state.transaction !=
                            null
                        ) {
                            Text("Finish the manual transaction before fetching details.", color = colors.warning)
                        }
                        IntelliJButton(
                            if (active) {
                                "Loading…"
                            } else if (target.details ==
                                null
                            ) {
                                "Load details"
                            } else {
                                "Refresh details"
                            },
                            { dispatch(SqlIntent.Describe(target)) },
                            enabled =
                                available && !state.isBusy && state.transaction == null,
                        )
                        if (!active && target.details == null) {
                            Text(
                                state.error ?: "Load indexes, constraints and direct foreign keys for this table.",
                                color = colors.textSecondary,
                            )
                        }
                        if (target.details?.truncated ==
                            true
                        ) {
                            Text("Partial metadata · 500 entries loaded", color = colors.warning)
                        }
                        if (target.details != null &&
                            rows.isEmpty()
                        ) {
                            Text("No matching entries", color = colors.textSecondary)
                        }
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
                            items(rows) { row ->
                                Column(
                                    Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.sm.dp),
                                    verticalArrangement = space,
                                ) {
                                    if (graph) {
                                        val schema =
                                            state.schemasByProfileId[target.profile.id]?.find {
                                                it.name ==
                                                    row[3]
                                            }
                                        val table = schema?.tables?.find { it.name == row[4] }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = space,
                                        ) {
                                            Text(target.table.name, Modifier.weight(1f), color = colors.textPrimary)
                                            Text(
                                                if (row[0] ==
                                                    "References"
                                                ) {
                                                    "── references →"
                                                } else {
                                                    "← referenced by ──"
                                                },
                                                color = colors.accent,
                                            )
                                            IntelliJButton("${row[3]}.${row[4]}", {
                                                if (schema != null && table != null) {
                                                    dispatch(
                                                        SqlIntent.Browse(
                                                            listOf(TableStructure(target.profile, schema, table)),
                                                        ),
                                                    )
                                                }
                                            }, enabled = table != null, modifier = Modifier.weight(1f))
                                        }
                                        if (table ==
                                            null
                                        ) {
                                            Text(
                                                "Load the related schema to navigate.",
                                                color = colors.textSecondary,
                                            )
                                        }
                                    }
                                    Text("${row[0]} · ${row[1]}", color = colors.textPrimary)
                                    SelectionContainer {
                                        Text(
                                            row[2].orEmpty(),
                                            fontFamily = JetaProgFonts.codeFont,
                                            color = colors.textSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = space) {
                IntelliJButton("Close", close)
                if (target?.profile?.dialect == DatabaseDialect.POSTGRESQL && target.table.type == "TABLE") {
                    IntelliJButton("Schema designer", { designing = true })
                }
            }
        }
    }
}

@Composable
private fun DdlEditor(
    target: TableStructure,
    available: Boolean,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val actions = listOf("Add column", "Rename column", "Create index", "Unique constraint")
    var action by remember { mutableStateOf(actions.first()) }
    var name by remember(action) { mutableStateOf("") }
    val columns = target.table.columns.map { it.name }
    var column by remember { mutableStateOf(columns.firstOrNull().orEmpty()) }
    var type by remember { mutableStateOf(COLUMN_TYPES.first()) }
    val sql = target.ddl(action, name, column, type)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(action, actions, { action = it }, label = "Change", modifier = Modifier.weight(1f))
        if (action == "Add column") {
            IntelliJDropdown(type, COLUMN_TYPES, { type = it }, label = "Data type", modifier = Modifier.weight(1f))
        } else {
            IntelliJDropdown(column, columns, { column = it }, label = "Column", modifier = Modifier.weight(1f))
        }
    }
    IntelliJTextField(name, { name = it }, label = "New name")
    SelectionContainer {
        Text(sql ?: "Choose a name up to 63 bytes.", color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
    }
    Text("Review the generated SQL in a new console before running it.", color = colors.textSecondary)
    IntelliJButton("Open DDL in console", { sql?.let(open) }, enabled = available && sql != null)
}
