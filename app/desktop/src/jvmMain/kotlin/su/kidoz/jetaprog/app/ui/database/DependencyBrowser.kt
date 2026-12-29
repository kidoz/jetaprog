package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseDialect

@Composable
internal fun ColumnScope.DependencyBrowser(
    state: DatabaseState,
    target: TableStructure,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val profile = target.profile
    val result = target.dependencies
    val ready = profile in state.profiles && !state.isBusy && state.transaction == null
    var direction by remember { mutableStateOf("Both directions") }
    var query by remember { mutableStateOf("") }
    val views = profile.dialect == DatabaseDialect.POSTGRESQL || profile.dialect == DatabaseDialect.MYSQL
    val coverage = if (views) "Foreign keys, triggers and view references" else "Foreign keys and triggers"
    Text("Direct dependencies · $coverage", color = colors.textSecondary)
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        IntelliJDropdown(
            direction,
            listOf("Both directions", "Uses", "Used by"),
            { direction = it },
            Modifier.weight(1f),
            accessibleLabel = "Dependency direction",
        )
        IntelliJTextField(
            query,
            { query = it },
            Modifier.weight(1f),
            placeholder = "Find object",
            inputModifier = Modifier.semantics { contentDescription = "Find dependency" },
        )
        IntelliJButton(
            if (result == null) "Load dependencies" else "Refresh dependencies",
            { dispatch(SqlIntent.Dependencies(target)) },
            enabled = ready,
        )
    }
    if (!ready || state.error != null) {
        Text(
            when {
                state.transaction != null -> "Finish the manual transaction before loading dependencies."
                state.isBusy -> "Loading…"
                else -> state.error ?: "Connection no longer available."
            },
            color = colors.warning,
        )
    }
    if (result == null) return
    val rows =
        result.rows.filter { row ->
            row.size == 5 && (direction == "Both directions" || row[0] == direction) &&
                row.any { it?.contains(query.trim(), true) == true }
        }
    val partial = result.truncated || result.warnings.isNotEmpty()
    val note = if (partial) " · partial metadata" else ""
    Text(
        "Showing ${rows.size} of ${result.rows.size}$note",
        color = if (partial) colors.warning else colors.textSecondary,
    )
    if (rows.isEmpty()) Text("No matching dependencies", color = colors.textSecondary)
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(rows) { row ->
            val owner = state.schemasByProfileId[profile.id]?.singleOrNull { it.name == row[2] }
            val table = owner?.tables?.singleOrNull { it.name == row[3] }
            val label = "${row[2]}.${row[3]}"
            Column(Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.sm.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                    Text("${row[0]} · $label", Modifier.weight(1f), color = colors.textPrimary)
                    if (row[1] != "Trigger") {
                        if (table != null) {
                            IntelliJButton("Open structure", {
                                dispatch(SqlIntent.Browse(listOf(TableStructure(profile, owner, table))))
                            }, Modifier.semantics { contentDescription = "Open $label" }, enabled = ready)
                        } else {
                            Text("Outside loaded objects", color = colors.textMuted)
                        }
                    }
                }
                SelectionContainer {
                    Text("${row[1]} · ${row[4].orEmpty()}", color = colors.textSecondary)
                }
            }
        }
    }
}
