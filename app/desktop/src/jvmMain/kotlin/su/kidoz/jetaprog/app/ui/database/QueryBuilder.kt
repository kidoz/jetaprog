package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.Predicate
import su.kidoz.jetaprog.app.database.QueryField
import su.kidoz.jetaprog.app.database.QueryJoin
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.database.VisualQuery
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.QueryBuilder(
    target: TableStructure,
    available: Boolean,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val tables = target.schema.tables.filter { it.columns.isNotEmpty() }
    val main = target.table.columns.map { it.name }
    if (main.isEmpty() || tables.isEmpty()) {
        Text("Reload objects to choose columns.", color = colors.textSecondary)
        return
    }
    var mode by remember { mutableStateOf("No join") }
    var table by remember { mutableStateOf(tables.firstOrNull { it != target.table } ?: tables.first()) }
    val other = table.columns.map { it.name }
    var left by remember { mutableStateOf(main.first()) }
    var right by remember(table) { mutableStateOf(other.first()) }
    val join = if (mode == "No join") null else QueryJoin(table, left, right, mode == "Left join")
    val fields = main.map { QueryField(it) } + if (join == null) emptyList() else other.map { QueryField(it, true) }
    var limit by remember { mutableStateOf(100) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text("a · ${target.table.name}", Modifier.weight(1f), color = colors.textPrimary, maxLines = 1)
        IntelliJDropdown(
            mode,
            listOf("No join", "Inner join", "Left join"),
            { mode = it },
            Modifier.weight(1f),
            accessibleLabel = "Join type",
        )
        if (join != null) {
            IntelliJDropdown(
                table,
                tables,
                { table = it },
                Modifier.weight(1f),
                itemToString = { "b · ${it.name}" },
                accessibleLabel = "Joined table",
            )
        }
        IntelliJDropdown(
            limit,
            listOf(10, 50, 100, 500, 1000),
            { limit = it },
            Modifier.weight(1f),
            itemToString = { "$it rows" },
            accessibleLabel = "Row limit",
        )
    }
    if (join != null) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            IntelliJDropdown(left, main, {
                left = it
            }, Modifier.weight(1f), itemToString = { "a.$it" }, accessibleLabel = "Left key")
            Text("=", color = colors.textSecondary)
            IntelliJDropdown(right, other, {
                right = it
            }, Modifier.weight(1f), itemToString = { "b.$it" }, accessibleLabel = "Right key")
        }
    }
    key(join?.table) {
        var selected by remember { mutableStateOf(fields.take(1)) }
        var filter by remember { mutableStateOf<QueryField?>(null) }
        var order by remember { mutableStateOf<QueryField?>(null) }
        var desc by remember { mutableStateOf(false) }
        var op by remember { mutableStateOf(Predicate.EQUAL) }
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text("Output · ${selected.size} of ${fields.size}", Modifier.weight(1f), color = colors.textPrimary)
            IntelliJButton("Select all", { selected = fields })
            IntelliJButton("Clear fields", { selected = emptyList() })
        }
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().background(colors.surfaceElevated)) {
            items(fields) { f ->
                IntelliJCheckbox(
                    f in selected,
                    { on -> selected = if (on) selected + f else selected - f },
                    label = f.label,
                )
            }
        }
        Row(horizontalArrangement = space) {
            IntelliJDropdown(
                filter,
                listOf(null) + fields,
                { filter = it },
                Modifier.weight(1f),
                itemToString = { it?.let { "Where ${it.label}" } ?: "No filter" },
                accessibleLabel = "Filter field",
            )
            if (filter != null) {
                val ops = Predicate.entries.filter { it != Predicate.CONTAINS && it != Predicate.PREFIX }
                IntelliJDropdown(
                    op,
                    ops,
                    { op = it },
                    Modifier.weight(1f),
                    itemToString = { it.label + if (it.needsValue) " :value" else "" },
                    accessibleLabel = "Condition",
                )
            }
            IntelliJDropdown(
                order,
                listOf(null) + fields,
                { order = it },
                Modifier.weight(1f),
                itemToString = { it?.let { "Sort by ${it.label}" } ?: "Unsorted" },
                accessibleLabel = "Sort field",
            )
            if (order != null) IntelliJCheckbox(desc, { desc = it }, label = "Descending")
        }
        val sql = VisualQuery(selected, join, filter, op, order, desc, limit).draft(target)
        SelectionContainer {
            Text(
                sql ?: "Choose output columns to build a SELECT.",
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = Dimensions.databaseConnectionListMaxHeight.dp)
                    .verticalScroll(rememberScrollState())
                    .background(colors.surfaceElevated)
                    .padding(Spacing.sm.dp),
                fontFamily = JetaProgFonts.codeFont,
                color = colors.textPrimary,
            )
        }
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            val hint =
                if (filter != null &&
                    op.needsValue
                ) {
                    "Enter :value when running."
                } else {
                    "Review SQL before running."
                }
            Text(hint, Modifier.weight(1f), color = colors.textSecondary)
            IntelliJButton(
                "Open query in console",
                { sql?.let(open) },
                style = ButtonStyle.PRIMARY,
                enabled = available && sql != null,
            )
        }
    }
}
