package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult
import kotlin.math.roundToInt

internal data class RelationNode(
    val schema: String,
    val name: String,
) {
    val label: String get() = "$schema.$name"
}

internal data class ForeignLink(
    val from: RelationNode,
    val to: RelationNode,
    val name: String,
    val definition: String,
) {
    fun other(root: RelationNode): RelationNode = if (from == root) to else from
}

internal fun foreignLinks(result: DatabaseQueryResult): List<ForeignLink> =
    result.rows.mapNotNull { row ->
        if (row.size != 6 || row.any { it == null }) return@mapNotNull null
        val values = row.filterNotNull()
        ForeignLink(RelationNode(values[0], values[1]), RelationNode(values[2], values[3]), values[4], values[5])
    }

private const val PAGE_SIZE = 3

@Composable
internal fun ColumnScope.SchemaDiagram(
    state: DatabaseState,
    target: TableStructure,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val profile = target.profile
    val result = target.diagram
    val current =
        state.schemasByProfileId[profile.id]?.singleOrNull {
            it.name == target.schema.name && it.catalog == target.schema.catalog
        }
    val ready = current != null && profile in state.profiles && state.transaction == null && !state.isBusy
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        IntelliJButton(
            if (result == null) "Load links" else "Refresh links",
            { dispatch(SqlIntent.Describe(target, diagram = true)) },
            enabled = ready,
        )
        val message =
            when {
                state.transaction != null -> "Finish the manual transaction to load links."
                profile !in state.profiles || current == null -> "Reload the schema and reopen the diagram."
                state.isBusy -> "Database busy…"
                result == null -> state.error ?: "Read foreign keys touching ${target.schema.name}."
                result.rows.size == 1 -> "1 foreign key · arrow points to the referenced table"
                result.truncated -> "Partial diagram · first ${result.rows.size} foreign keys"
                else -> "${result.rows.size} foreign keys · arrows point to referenced tables"
            }
        Text(
            message,
            Modifier.weight(1f),
            color = if (result?.truncated == true) colors.warning else colors.textSecondary,
        )
    }
    if (result == null || current == null) return
    val links = remember(result) { foreignLinks(result) }
    val nodes = remember(current) { current.tables.map { RelationNode(current.name, it.name) } }
    val start = RelationNode(current.name, target.table.name)
    if (start !in nodes) {
        Text("The original table is no longer loaded.", color = colors.warning)
        return
    }
    var root by remember(start, nodes) { mutableStateOf(start) }
    val local = remember(root, links) { links.filter { it.from == root || it.to == root } }
    var page by remember(root, local) { mutableStateOf(0) }
    val group = local.drop(page * PAGE_SIZE).take(PAGE_SIZE)
    var selected by remember(group, root) { mutableStateOf(0) }
    val positions = remember(group, root) { mutableStateMapOf<Int, Offset>() }

    fun Modifier.movable(index: Int): Modifier =
        offset {
            val delta = positions[index] ?: Offset.Zero
            IntOffset(delta.x.roundToInt(), delta.y.roundToInt())
        }.pointerInput(group, root) {
            val margin = Spacing.lg.dp.toPx()
            val reach = Dimensions.databasePortFieldWidth.dp.toPx() / 3
            detectDragGestures { event, drag ->
                event.consume()
                val next = (positions[index] ?: Offset.Zero) + drag
                val left = if (index < 0) -margin else -reach
                val right = if (index < 0) reach else margin
                positions[index] = Offset(next.x.coerceIn(left, right), next.y.coerceIn(-margin, margin))
            }
        }

    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = space) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            IntelliJDropdown(
                root,
                nodes,
                { root = it },
                Modifier.weight(1f),
                itemToString = { it.label },
                accessibleLabel = "Focus table",
            )
            IntelliJButton("Reset layout", { positions.clear() }, enabled = positions.isNotEmpty())
            IntelliJButton("Reset focus", { root = start }, enabled = root != start)
            if (local.size > PAGE_SIZE) {
                IntelliJButton("Previous", { page-- }, enabled = page > 0)
                Text("${page + 1} / ${(local.size + PAGE_SIZE - 1) / PAGE_SIZE}", color = colors.textSecondary)
                IntelliJButton("Next", { page++ }, enabled = (page + 1) * PAGE_SIZE < local.size)
            }
        }
        if (group.isEmpty()) {
            Text("No loaded foreign keys touch ${root.label}.", color = colors.textSecondary)
            return@Column
        }
        val focused = current.tables.first { it.name == root.name }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.lg.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(vertical = Spacing.lg.dp)
                    .movable(-1)
                    .background(colors.surfaceContainer)
                    .border(Spacing.xxs.dp, colors.accent)
                    .padding(Spacing.sm.dp),
                verticalArrangement = space,
            ) {
                Text(root.label, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                for (field in focused.columns.take(4)) {
                    Text(
                        "${field.name}  ${field.typeName}",
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (focused.columns.size > 4) Text("+ ${focused.columns.size - 4} more", color = colors.textMuted)
            }
            val height = Dimensions.databaseConnectionRowHeight + Spacing.lg * 3
            Canvas(Modifier.width(Dimensions.databasePortFieldWidth.dp).height((height * group.size).dp)) {
                val stroke = Dimensions.gitLogGraphLineWidth.dp.toPx()
                val arrow = Spacing.sm.dp.toPx()
                group.indices.sortedBy { it == selected }.forEach { index ->
                    val edge = group[index]
                    val y = size.height * (index + 0.5f) / group.size
                    val tint = if (index == selected) colors.accent else colors.textMuted
                    val out = edge.from == root
                    val left = Offset(0f, center.y) + (positions[-1] ?: Offset.Zero)
                    val right = Offset(size.width, y) + (positions[index] ?: Offset.Zero)
                    val elbow = Offset(center.x, right.y)
                    val split = Offset(center.x, left.y)
                    drawLine(tint, left, split, stroke)
                    drawLine(tint, split, elbow, stroke)
                    drawLine(tint, elbow, right, stroke)
                    val tip = if (out) right else elbow
                    val dx = if (out) -arrow else arrow
                    drawLine(tint, tip, tip + Offset(dx, arrow / 2), stroke)
                    drawLine(tint, tip, tip + Offset(dx, -arrow / 2), stroke)
                }
            }
            Column(Modifier.weight(1f)) {
                group.forEachIndexed { i, edge ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(height.dp)
                            .padding(vertical = Spacing.lg.dp)
                            .movable(i)
                            .background(if (i == selected) colors.treeSelectionBackground else colors.surfaceElevated)
                            .clickable { selected = i }
                            .padding(horizontal = Spacing.sm.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            edge.other(root).label,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(edge.name, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        val edge = group[selected]
        val other = edge.other(root)
        Text("${edge.from.label} → ${edge.to.label} · ${edge.name}", color = colors.textPrimary)
        SelectionContainer {
            Text(edge.definition, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
        }
        val owner = state.schemasByProfileId[profile.id]?.singleOrNull { it.name == other.schema }
        val related = owner?.tables?.singleOrNull { it.name == other.name }
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            IntelliJButton("Focus related", { root = other }, enabled = other in nodes && other != root)
            IntelliJButton("Open structure", {
                if (owner != null && related != null) {
                    dispatch(SqlIntent.Browse(listOf(TableStructure(profile, owner, related))))
                }
            }, enabled = related != null)
            if (related == null) Text("Outside loaded scope", color = colors.textMuted)
        }
    }
}
