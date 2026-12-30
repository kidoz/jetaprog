package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.TableStructure
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseTable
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
        DiagramCanvas(root, focused, group, selected, positions) { selected = it }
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

private const val FOCUS_NODE = -1
private const val PAN = -2

@Composable
private fun DiagramCanvas(
    root: RelationNode,
    table: DatabaseTable,
    group: List<ForeignLink>,
    selected: Int,
    positions: MutableMap<Int, Offset>,
    select: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val density = LocalDensity.current
    val scale = density.fontScale.coerceAtLeast(1f)
    val margin = Spacing.md.dp
    val row = Dimensions.databaseResultRowHeight.dp * scale
    val fields = table.columns.take(4)
    val rootHeight = row * (1 + fields.size + if (table.columns.size > fields.size) 1 else 0) + margin
    val relatedHeight = row * 2 + margin
    val pitch = relatedHeight + margin
    val total = maxOf(rootHeight, pitch * group.size - margin, row * 7) + margin * 2
    val step = with(density) { Spacing.md.dp.toPx() }

    fun move(
        index: Int,
        by: Offset,
    ) {
        positions[index] = (positions[index] ?: Offset.Zero) + by
    }

    fun Modifier.movable(index: Int): Modifier =
        pointerInput(index, group, root) {
            detectDragGestures { event, drag ->
                event.consume()
                move(index, drag)
            }
        }.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val delta =
                when (event.key) {
                    Key.DirectionLeft -> Offset(-step, 0f)
                    Key.DirectionRight -> Offset(step, 0f)
                    Key.DirectionUp -> Offset(0f, -step)
                    Key.DirectionDown -> Offset(0f, step)
                    else -> return@onPreviewKeyEvent false
                }
            move(index, delta)
            true
        }

    Text(
        "Drag a table to move it or the background to pan. Arrow keys move the focused item.",
        color = colors.textSecondary,
    )
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(total)
            .clipToBounds()
            .background(colors.surface),
    ) {
        val width =
            minOf(
                Dimensions.databaseResultCellMaxWidth.dp,
                (maxWidth - Dimensions.databasePortFieldWidth.dp) / 2,
            )
        val pan = positions[PAN] ?: Offset.Zero

        fun bounds(index: Int): Rect =
            with(density) {
                val main = index == FOCUS_NODE
                val h = if (main) rootHeight else relatedHeight
                val x = if (main) margin else maxWidth - margin - width
                val y = if (main) (total - h) / 2 else (total - pitch * group.size + margin) / 2 + pitch * index
                Rect(Offset(x.toPx(), y.toPx()) + pan + (positions[index] ?: Offset.Zero), Size(width.toPx(), h.toPx()))
            }

        fun Modifier.card(index: Int): Modifier =
            offset {
                val rect = bounds(index)
                IntOffset(rect.left.roundToInt(), rect.top.roundToInt())
            }.size(width, if (index == FOCUS_NODE) rootHeight else relatedHeight)
                .movable(index)

        Canvas(
            Modifier
                .matchParentSize()
                .semantics { contentDescription = "Pan diagram" }
                .movable(PAN)
                .focusOutline()
                .focusable(),
        ) {
            group.indices.sortedBy { it == selected }.forEach { index ->
                val fromRoot = group[index].from == root
                val primary = bounds(FOCUS_NODE)
                val related = bounds(index)
                drawRelationship(
                    if (fromRoot) primary else related,
                    if (fromRoot) related else primary,
                    if (index == selected) colors.accent else colors.textMuted,
                    fromRoot,
                    (index + 1f) / (group.size + 1f) - 0.5f,
                )
            }
        }
        Column(
            Modifier
                .card(FOCUS_NODE)
                .focusOutline()
                .focusable()
                .background(colors.surfaceContainer)
                .border(Spacing.xxs.dp, colors.accent)
                .padding(horizontal = Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp, Alignment.CenterVertically),
        ) {
            Text(
                root.label,
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            for (field in fields) {
                Text(
                    "${field.name}  ${field.typeName}",
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (table.columns.size >
                fields.size
            ) {
                Text("+ ${table.columns.size - fields.size} more", color = colors.textMuted)
            }
        }
        group.forEachIndexed { index, edge ->
            Column(
                Modifier
                    .card(index)
                    .focusOutline()
                    .zIndex(if (index == selected) 1f else 0f)
                    .background(if (index == selected) colors.treeSelectionBackground else colors.surfaceElevated)
                    .clickable { select(index) }
                    .padding(horizontal = Spacing.sm.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(edge.other(root).label, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(edge.name, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun DrawScope.drawRelationship(
    from: Rect,
    to: Rect,
    tint: Color,
    fromRoot: Boolean,
    port: Float,
) {
    val stroke = Dimensions.gitLogGraphLineWidth.dp.toPx()
    val arrow = Spacing.sm.dp.toPx()
    val horizontal = from.right <= to.left || to.right <= from.left
    val sign = if (horizontal) to.center.x - from.center.x else to.center.y - from.center.y
    val direction = (if (horizontal) Offset(1f, 0f) else Offset(0f, 1f)) * (if (sign < 0f) -1f else 1f)
    val primary = if (fromRoot) from else to
    val shift = if (horizontal) Offset(0f, primary.height * port) else Offset(primary.width * port, 0f)
    val source = if (fromRoot) from.center + shift else from.center
    val destination = if (fromRoot) to.center else to.center + shift
    val start = source + direction * ((if (horizontal) from.width else from.height) / 2)
    val end = destination - direction * ((if (horizontal) to.width else to.height) / 2)
    val bend = if (horizontal) Offset((end.x - start.x) / 2, 0f) else Offset(0f, (end.y - start.y) / 2)
    drawLine(tint, start, start + bend, stroke)
    drawLine(tint, start + bend, end - bend, stroke)
    drawLine(tint, end - bend, end, stroke)
    val wing = Offset(direction.y, direction.x) * (arrow / 2)
    drawLine(tint, end, end - direction * arrow + wing, stroke)
    drawLine(tint, end, end - direction * arrow - wing, stroke)
}
