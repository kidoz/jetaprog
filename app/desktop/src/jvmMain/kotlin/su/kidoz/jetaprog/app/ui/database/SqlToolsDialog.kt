package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlChoice
import su.kidoz.jetaprog.app.database.scopeLabel
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.SqlSchemaCompletion
import su.kidoz.jetaprog.database.SqlStatementTools

@Composable
internal fun sqlWarningRanges(
    state: DatabaseState,
    profile: DatabaseConnectionProfile?,
    scope: SqlScope?,
): List<IntRange> {
    if (profile == null || !profile.dialect.isSql || scope == null || scope.ambiguous) return emptyList()
    val choice = scope.choices.singleOrNull() ?: return emptyList()
    val offset = choice.source?.offset ?: return emptyList()
    val schemas = state.schemasByProfileId[profile.id].orEmpty()
    val load = state.loads[profile.id] ?: return emptyList()
    if (load.stale || load.limited || schemas.isEmpty() || choice.sql.length > 64_000) return emptyList()
    var ranges by remember(choice, profile, schemas) { mutableStateOf(emptyList<IntRange>()) }
    LaunchedEffect(choice, profile, schemas) {
        delay(180)
        ranges =
            withContext(Dispatchers.Default) {
                SqlSchemaCompletion.columnIssues(choice.sql, profile.dialect, schemas).map {
                    (offset + it.range.first)..(offset + it.range.last)
                }
            }
    }
    return ranges
}

@Composable
internal fun SqlToolsDialog(
    state: DatabaseState,
    profile: DatabaseConnectionProfile,
    uri: String,
    choice: SqlChoice,
    offset: Int,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val sql = choice.sql
    val dialect = profile.dialect
    val schemas = state.schemasByProfileId[profile.id].orEmpty()
    val load = state.loads[profile.id]
    val expanded =
        remember(sql, dialect, schemas, load) {
            if (load != null && !load.stale && !load.limited) {
                SqlSchemaCompletion.expandWildcard(
                    sql,
                    dialect,
                    schemas,
                )
            } else {
                null
            }
        }
    var expand by remember(sql, expanded) { mutableStateOf(false) }
    val copy = if (expand && expanded != null) expanded else sql
    val formatted = remember(copy, dialect) { SqlStatementTools.format(copy, dialect) }
    val notes =
        remember(sql, dialect, schemas) {
            SqlStatementTools.inspect(sql, dialect) + SqlSchemaCompletion.columnWarnings(sql, dialect, schemas)
        }
    val docs =
        remember(choice, offset, dialect, schemas) {
            SqlSchemaCompletion.definitions(sql, offset - (choice.source?.offset ?: 0), dialect, schemas)
        }
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Inspect SQL · ${profile.name}", color = colors.textPrimary)
            Text("${dialect.displayName} · ${profile.scopeLabel()}", color = colors.textSecondary)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                if (state.loads[profile.id]?.stale == true) Text("Loaded metadata is stale.", color = colors.warning)
                if (docs.isEmpty()) {
                    Text(
                        "Place the caret on a loaded table, alias or column for details.",
                        color = colors.textSecondary,
                    )
                }
                for ((schema, table) in docs.take(3)) {
                    Text("${table.type} · ${dialect.qualifyTableName(schema, table)}", color = colors.textPrimary)
                    val summary =
                        table.columns.joinToString("  ·  ", limit = 10) {
                            "${it.name} ${it.typeName}" + if (it.nullable) "?" else ""
                        }
                    Text(summary, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
                }
                if (docs.size > 3) {
                    Text("${docs.size} matches. Qualify the name to narrow the list.", color = colors.textSecondary)
                }
                for (note in notes) {
                    Text(note, color = colors.warning)
                }
                if (expanded != null) {
                    IntelliJCheckbox(expand, { expand = it }, label = "Expand * to loaded columns")
                }
                Text("Formatted copy", color = colors.textSecondary)
                SelectionContainer {
                    Text(formatted, fontFamily = JetaProgFonts.codeFont, color = colors.textPrimary)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = space,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Local checks only", modifier = Modifier.weight(1f), color = colors.textSecondary)
                IntelliJButton("Close", dismiss)
                IntelliJButton("Open formatted copy", {
                    dispatch(DatabaseIntent.OpenSqlConsole(profile.id, formatted, state.documentSchemas[uri]))
                    dismiss()
                }, style = ButtonStyle.PRIMARY)
            }
        }
    }
}
