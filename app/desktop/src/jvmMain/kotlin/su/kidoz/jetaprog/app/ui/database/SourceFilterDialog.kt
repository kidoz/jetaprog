package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.FilterTerm
import su.kidoz.jetaprog.app.database.Predicate
import su.kidoz.jetaprog.app.database.SOURCE_TERMS
import su.kidoz.jetaprog.app.database.SourceFilter
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.scopeLabel
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun SourceFilterDialog(
    state: DatabaseState,
    target: TableStructure,
    initial: SourceFilter?,
    dispatch: (DatabaseIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val columns = remember(target) { target.table.columns.map { it.name } }
    var terms by remember(target) { mutableStateOf(initial?.terms.orEmpty()) }
    var any by remember(target) { mutableStateOf(initial?.matchAny == true) }
    var sort by remember(target) { mutableStateOf(initial?.sort) }
    var descending by remember(target) { mutableStateOf(initial?.descending == true) }
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val limit = minOf(state.rowLimit, 100)
    val profile = target.profile
    val filter = SourceFilter(terms, any, sort, descending)
    val ready = terms.isNotEmpty() || sort != null
    val valid =
        terms.all { it.column in columns } && sort?.let { it in columns } != false &&
            columns.distinct().size == columns.size
    val issue =
        when {
            state.transaction != null -> "Finish the manual transaction before running this preview."
            state.loads[profile.id]?.stale == true || !valid -> "Refresh the table and review the columns."
            columns.isEmpty() -> "Load columns before filtering."
            !ready -> "Add a condition or choose a sort column."
            else -> null
        }
    IntelliJDialog(onDismissRequest = dismiss, minWidth = Dimensions.databaseConnectionDialogMinWidth.dp) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = space) {
            Text("Filter at source · ${target.target}", color = colors.textPrimary)
            Text("${profile.name} · ${profile.scopeLabel()}", color = colors.textSecondary)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                    IntelliJButton("Add condition", {
                        terms = terms + FilterTerm(columns.first())
                    }, enabled = terms.size < SOURCE_TERMS && columns.isNotEmpty())
                    if (terms.size > 1) {
                        IntelliJDropdown(
                            any,
                            listOf(false, true),
                            { any = it },
                            Modifier.weight(1f),
                            itemToString = { if (it) "Match any · OR" else "Match all · AND" },
                            accessibleLabel = "Combine conditions",
                        )
                    }
                }
                terms.forEachIndexed { index, term ->
                    fun update(next: FilterTerm) {
                        terms = terms.toMutableList().apply { set(index, next) }
                    }
                    val position = index + 1
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = space,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IntelliJDropdown(
                            term.column,
                            columns,
                            { update(term.copy(column = it)) },
                            Modifier.weight(1f),
                            accessibleLabel = "Column $position",
                        )
                        IntelliJDropdown(
                            term.operator,
                            Predicate.entries,
                            { update(term.copy(operator = it)) },
                            Modifier.weight(1f),
                            itemToString = { it.label },
                            accessibleLabel = "Operator $position",
                        )
                        IntelliJTextField(
                            term.value,
                            { update(term.copy(value = it)) },
                            modifier = Modifier.weight(1f),
                            inputModifier = Modifier.semantics { contentDescription = "Value $position" },
                            placeholder = if (term.operator.needsValue) "Empty string" else "No value",
                            enabled = term.operator.needsValue,
                        )
                        ToolWindowButton(
                            Icons.Default.Close,
                            { terms = terms.filterIndexed { i, _ -> i != index } },
                            "Remove condition $position",
                        )
                    }
                }
                Row(horizontalArrangement = space, verticalAlignment = Alignment.Bottom) {
                    IntelliJDropdown(
                        sort,
                        listOf<String?>(null) + columns,
                        { sort = it },
                        Modifier.weight(1f),
                        label = "Sort by",
                        itemToString = { it ?: "Unsorted" },
                    )
                    IntelliJDropdown(
                        descending,
                        listOf(false, true),
                        { descending = it },
                        Modifier.weight(1f),
                        label = "Direction",
                        enabled = sort != null,
                        itemToString = { if (it) "Descending" else "Ascending" },
                    )
                }
                if (issue != null) {
                    Text(issue, color = colors.textSecondary)
                } else {
                    SelectionContainer {
                        Text(
                            filter.command(target, limit).sql,
                            fontFamily = JetaProgFonts.codeFont,
                            color = colors.textPrimary,
                        )
                    }
                    Text(
                        "The database applies these settings before returning up to $limit rows.",
                        color = colors.textSecondary,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = space,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton("Reset", {
                    terms = emptyList()
                    sort = null
                    any = false
                    descending = false
                })
                Text("Read-only preview", color = colors.textSecondary, modifier = Modifier.weight(1f))
                IntelliJButton("Cancel", dismiss)
                IntelliJButton("Run preview", {
                    dispatch(SqlIntent.FilterTable(target, filter, limit))
                    dismiss()
                }, style = ButtonStyle.PRIMARY, enabled = issue == null && !state.isBusy && state.review == null)
            }
        }
    }
}
