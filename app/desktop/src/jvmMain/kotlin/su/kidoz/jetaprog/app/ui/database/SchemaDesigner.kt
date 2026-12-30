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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.COLUMN_TYPES
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.DesignAction
import su.kidoz.jetaprog.app.database.DesignChange
import su.kidoz.jetaprog.app.database.SchemaDesign
import su.kidoz.jetaprog.app.database.designBlock
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.SchemaDesigner(
    state: DatabaseState,
    design: SchemaDesign,
    naming: MigrationNaming,
    update: (SchemaDesign) -> Unit,
    back: () -> Unit,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val profile = design.source.profile
    val blocked = state.designBlock(design.source)
    var preview by remember { mutableStateOf(false) }
    var field by remember {
        mutableStateOf(
            design.source.field ?: design.table.columns
                .firstOrNull()
                ?.name
                .orEmpty(),
        )
    }
    val selected = design.table.columns.find { it.name == field } ?: design.table.columns.firstOrNull()
    val count = design.steps.size
    Text("Schema designer · ${profile.workspaceName} · ${design.source.schema.name}", color = colors.textPrimary)
    Text("${profile.targetSummary()} · $count staged", color = colors.textSecondary)
    if (blocked != null) Text(blocked, color = colors.warning)
    if (preview) {
        MigrationReview(design, naming, state.migrationProject, blocked == null, { preview = false }, open)
        return
    }
    Row(
        Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = Dimensions.dialogFilePickerListHeight.dp),
        horizontalArrangement = space,
    ) {
        Column(Modifier.weight(1.2f).fillMaxHeight().background(colors.surface)) {
            DesignTable(design, selected?.name) { field = it }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = space,
        ) {
            ChangeInspector(design, selected?.name.orEmpty(), blocked == null) { change ->
                update(design.stage(change))
                if (change.action == DesignAction.COLUMN) field = change.name
                if (change.action == DesignAction.TABLE) field = "id"
            }
        }
    }
    val latest = design.steps.lastOrNull()?.forward
    if (latest == null) {
        Text("Select a field for an index or foreign key. Drafts close with this window.", color = colors.textSecondary)
    } else {
        Text(
            latest,
            Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.sm.dp),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJButton("Back to structure", back)
        IntelliJButton("Undo", { update(design.undo()) }, enabled = count > 0)
        IntelliJButton("Redo", { update(design.redo()) }, enabled = design.canRedo)
        IntelliJButton("Review migration", { preview = true }, style = ButtonStyle.PRIMARY, enabled = count > 0)
    }
}

@Composable
private fun ColumnScope.DesignTable(
    design: SchemaDesign,
    selected: String?,
    select: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val table = design.table
    val origin = if (design.creating) "New table" else "Proposed structure"
    val list = rememberLazyListState()
    LaunchedEffect(table) {
        val index = table.columns.indexOfFirst { it.name == selected }
        if (index >= 0) list.scrollToItem(index)
    }
    Text(
        "$origin · ${table.name}",
        Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.md.dp),
        color = colors.textPrimary,
    )
    val additions =
        remember(
            design,
        ) {
            design.steps
                .filter { it.change.action == DesignAction.COLUMN }
                .map { it.change.name }
                .toSet()
        }
    LazyColumn(Modifier.weight(1f), state = list) {
        items(table.columns) { column ->
            val active = selected == column.name
            val added = design.creating || column.name in additions
            val detail = if (active) colors.textPrimary else colors.textSecondary
            val tint =
                when {
                    active -> colors.selectionBackground
                    added -> colors.diffAddedBackground
                    else -> colors.surface
                }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(tint)
                    .selectable(active, role = Role.RadioButton) { select(column.name) }
                    .padding(Spacing.md.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    if (added) Text("+", color = colors.textPrimary)
                    Text(
                        column.name,
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                    )
                    val flag =
                        when {
                            design.creating && column.ordinal == 1 -> "PK"
                            column.nullable -> "Nullable"
                            else -> "Required"
                        }
                    Text("${column.typeName} · $flag", color = detail)
                }
                for (step in design.steps) {
                    val change = step.change
                    if (change.field != column.name) continue
                    when (change.action) {
                        DesignAction.REFERENCE -> {
                            Text("FK → ${change.parent}.${change.key} · ${change.name}", color = detail)
                        }

                        DesignAction.INDEX -> {
                            Text("Index · ${change.name}", color = detail)
                        }

                        else -> {
                            continue
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeInspector(
    design: SchemaDesign,
    field: String,
    enabled: Boolean,
    stage: (DesignChange) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val actions = DesignAction.entries.filter { it != DesignAction.TABLE || design.steps.isEmpty() }
    var choice by remember { mutableStateOf(DesignAction.COLUMN) }
    val action = choice.takeIf { it in actions } ?: DesignAction.COLUMN
    var name by remember(action) { mutableStateOf("") }
    var type by remember { mutableStateOf(COLUMN_TYPES.first()) }
    IntelliJDropdown(action, actions, { choice = it }, label = "Change", itemToString = { it.title })
    val label =
        when (action) {
            DesignAction.COLUMN -> "Column name"
            DesignAction.TABLE -> "Table name"
            DesignAction.INDEX -> "Index name"
            DesignAction.REFERENCE -> "Constraint name"
        }
    IntelliJTextField(name, { name = it }, label = label)
    var change = DesignChange(action, name, field, type)
    when (action) {
        DesignAction.COLUMN -> {
            IntelliJDropdown(type, COLUMN_TYPES, { type = it }, label = "Data type")
            Text("New columns are nullable.", color = colors.textSecondary)
        }

        DesignAction.TABLE -> {
            Text("Starts with id · bigint primary key. Supply IDs when inserting rows.", color = colors.textSecondary)
        }

        DesignAction.INDEX -> {
            Text("Index on ${design.table.name}.$field", color = colors.textSecondary)
        }

        DesignAction.REFERENCE -> {
            val parents = remember(design, field) { design.parents(field).sortedBy { it.name == design.table.name } }
            var parent by remember(parents) { mutableStateOf(parents.firstOrNull()) }
            var key by remember(parent) { mutableStateOf(parent?.columns?.firstOrNull()) }
            Text("${design.table.name}.$field →", color = colors.accent)
            IntelliJDropdown(parent, parents, { parent = it }, label = "Referenced table", itemToString = {
                it?.name
                    ?: "No match"
            })
            IntelliJDropdown(key, parent?.columns.orEmpty(), { key = it }, label = "Referenced field", itemToString = {
                it?.name
                    ?: "No match"
            })
            change = change.copy(parent = parent?.name.orEmpty(), key = key?.name.orEmpty())
            Text("Verify the target is unique and existing rows match.", color = colors.warning)
        }
    }
    val problem = design.problem(change)
    if (name.isNotEmpty() && problem != null) Text(problem, color = colors.warning)
    IntelliJButton("Stage change", {
        stage(change)
        name = ""
        if (action == DesignAction.TABLE) choice = DesignAction.COLUMN
    }, enabled = enabled && problem == null)
}

@Composable
private fun ColumnScope.MigrationReview(
    design: SchemaDesign,
    naming: MigrationNaming,
    project: String?,
    enabled: Boolean,
    back: () -> Unit,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var reverse by remember { mutableStateOf(false) }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        IntelliJButton(
            "Forward SQL",
            { reverse = false },
            style = if (!reverse) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
        )
        IntelliJButton(
            "Rollback SQL",
            { reverse = true },
            style = if (reverse) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
        )
    }
    val sql = if (reverse) design.reverse else design.forward
    val warning =
        if (reverse) {
            "Only after the entire migration succeeded. Dropping columns or tables deletes their data."
        } else {
            "DDL can lock tables. Check existing indexes, constraints and referenced keys before running."
        }
    Text(warning, color = colors.warning)
    SelectionContainer(Modifier.weight(1f, fill = false)) {
        Text(
            sql,
            Modifier
                .fillMaxWidth()
                .verticalScroll(
                    rememberScrollState(),
                ).background(colors.surface)
                .padding(Spacing.md.dp),
            fontFamily = JetaProgFonts.codeFont,
            color = colors.textPrimary,
        )
    }
    MigrationExport(sql, enabled, naming, reverse, project)
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJButton("Edit plan", back)
        if (!reverse) {
            IntelliJButton("Open migration in console", { open(sql) }, style = ButtonStyle.PRIMARY, enabled = enabled)
        }
    }
}
