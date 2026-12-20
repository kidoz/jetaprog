package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.vcs.VcsRevision

internal data class GraphEdge(
    val from: Int,
    val to: Int,
    val color: Int,
)

internal data class GraphRow(
    val node: Int,
    val color: Int,
    val incoming: List<Int>,
    val outgoing: List<GraphEdge>,
    val merge: Boolean,
)

private data class Lane(
    val hash: String,
    val color: Int,
)

/**
 * Each open lane waits for one ancestor. Reuse the node lane for its first parent,
 * fork for additional parents and join an existing lane at a shared ancestor.
 * Only draw actual edges between visible commits, including after filtering.
 */
internal fun gitGraph(commits: List<VcsRevision>): List<GraphRow> {
    val visible = commits.mapTo(hashSetOf()) { it.hash }
    val lanes = mutableListOf<Lane>()
    var nextColor = 0
    return commits.map { commit ->
        val incoming = lanes.map { it.color }
        val node = lanes.indexOfFirst { it.hash == commit.hash }.let { if (it < 0) lanes.size else it }
        val sources = lanes.withIndex().associate { it.value.hash to it.index }
        val color = if (node == lanes.size) nextColor++ else lanes.removeAt(node).color
        val parents = commit.parents.filter { it in visible }
        parents.forEachIndexed { index, hash ->
            val existing = lanes.indexOfFirst { it.hash == hash }
            if (index == 0 && (existing < 0 || existing >= node)) {
                if (existing >= 0) lanes.removeAt(existing)
                lanes.add(node, Lane(hash, color))
            } else if (existing < 0) {
                lanes.add(Lane(hash, nextColor++))
            }
        }
        val outgoing =
            buildList {
                lanes.forEachIndexed { index, lane ->
                    sources[lane.hash]?.let { add(GraphEdge(it, index, incoming[it])) }
                    if (lane.hash in parents) {
                        val edgeColor = if (lane.hash == parents.first()) color else lane.color
                        add(GraphEdge(node, index, edgeColor))
                    }
                }
            }
        GraphRow(node, color, incoming, outgoing, commit.parents.size > 1)
    }
}

@Composable
internal fun CommitGraphCell(
    row: GraphRow,
    laneCount: Int,
) {
    val palette = gitAvatarPalette()
    Canvas(
        Modifier
            .widthIn(max = Dimensions.gitLogDateColumnWidth.dp)
            .width(Dimensions.gitLogGraphLaneWidth.dp * laneCount)
            .fillMaxHeight()
            .semantics { contentDescription = if (row.merge) "Merge commit" else "Commit" },
    ) {
        val stroke = Dimensions.gitLogGraphLineWidth.dp.toPx()
        val radius = Dimensions.gitLogCommitDotSize.dp.toPx() / 2

        fun x(index: Int) = (index + 0.5f) * size.width / laneCount
        row.incoming.forEachIndexed { index, color ->
            drawLine(palette[color % palette.size], Offset(x(index), 0f), Offset(x(index), center.y), stroke)
        }
        row.outgoing.forEach { edge ->
            drawLine(
                palette[edge.color % palette.size],
                Offset(x(edge.from), center.y),
                Offset(x(edge.to), size.height),
                stroke,
            )
        }
        val node = Offset(x(row.node), center.y)
        val color = palette[row.color % palette.size]
        drawCircle(color, radius, node)
        if (row.merge) drawCircle(color, radius + stroke, node, style = Stroke(stroke / 2))
    }
}
