package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.series
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.math.roundToLong

private enum class SortMetric(
    val label: String,
) {
    TOTAL("Total time"),
    SLOWEST("Peak time"),
    COUNT("Run count"),
    SLOWDOWN("Slowdowns"),
}

@Composable
internal fun ColumnScope.QueryProfileView(
    state: DatabaseState,
    profileId: String,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var metric by remember { mutableStateOf(SortMetric.TOTAL) }
    val series =
        remember(state.measurements, profileId, metric) {
            val groups = state.measurements.series(profileId)
            when (metric) {
                SortMetric.TOTAL -> groups
                SortMetric.SLOWEST -> groups.sortedByDescending { it.peak }
                SortMetric.COUNT -> groups.sortedByDescending { it.samples.size }
                SortMetric.SLOWDOWN -> groups.sortedByDescending { it.slowdown }
            }
        }
    if (series.isEmpty()) {
        Text("Run SQL on this connection to see timings here.", color = colors.textPrimary)
        Text("The profiler uses recent successful runs. Opening it does not execute SQL.", color = colors.textSecondary)
        return
    }
    var selected by remember(profileId, metric) { mutableStateOf(series.first().latest.group) }
    val active = series.firstOrNull { it.latest.group == selected } ?: series.first()
    val maximum = series.maxOf { it.total }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        val count = series.sumOf { it.samples.size }
        val total = series.sumOf { it.total }
        Text("Runs · $count     Total · $total ms", Modifier.weight(1f), color = colors.textPrimary)
        IntelliJDropdown(
            metric,
            SortMetric.entries,
            { metric = it },
            Modifier.width(Dimensions.databaseProfilePickerWidth.dp),
            itemToString = { it.label },
            accessibleLabel = "Sort profile",
        )
        IntelliJButton("Clear timings", { dispatch(SqlIntent.ClearMeasurements(profileId)) })
    }
    val compare = metric == SortMetric.SLOWDOWN
    val scale = if (compare) series.maxOf { it.slowdown } else maximum
    val caption =
        if (compare) {
            "Flagged when the latest three-run median doubles and rises by at least 100 ms versus the previous three."
        } else {
            "Last 100 successful SQL runs across this project · grouped by text, scope, limit and transaction mode"
        }
    Text(caption, color = colors.textSecondary)
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(series, key = { it.latest.group }) { group ->
            val sample = group.latest
            val sql =
                state.history
                    .firstOrNull { it.id == sample.sequence }
                    ?.choice
                    ?.sql
            val tint = if (group == active) colors.treeSelectionBackground else colors.surfaceElevated
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(tint)
                    .clickable { selected = sample.group }
                    .padding(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "#${sample.sequence} · ${sample.operation}",
                        Modifier.width(Dimensions.databasePortFieldWidth.dp),
                        color = colors.textPrimary,
                    )
                    Text(
                        sql?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: "Outside statement history",
                        Modifier.weight(1f),
                        fontFamily = JetaProgFonts.codeFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (group == active) colors.textPrimary else colors.textSecondary,
                    )
                    if (group.slowdown > 0) {
                        Text(
                            "+${group.slowdown} ms",
                            color =
                                if (group ==
                                    active
                                ) {
                                    colors.textPrimary
                                } else {
                                    colors.warning
                                },
                        )
                    }
                    Text("${group.samples.size}×  ·  ${group.total} ms", color = colors.textPrimary)
                }
                Box(
                    Modifier
                        .fillMaxWidth(
                            (if (compare) group.slowdown else group.total).toFloat() / scale.coerceAtLeast(1),
                        ).height(Spacing.xs.dp)
                        .background(colors.accent),
                )
            }
        }
    }
    val latest = active.latest
    Text("Run #${latest.sequence} · ${latest.schema ?: "Default scope"} · ${latest.time}", color = colors.textPrimary)
    Text(
        "Mean ${active.average.roundToLong()} ms     P95 ${active.p95} ms     Peak ${active.peak} ms",
        color = colors.textPrimary,
    )
    if (active.previousMedian != null) {
        val summary = "Median · previous 3  ${active.previousMedian} ms    latest 3  ${active.recentMedian} ms"
        Text(summary, color = if (active.slowdown > 0) colors.warning else colors.textSecondary)
    } else if (compare) {
        Text("Six runs needed to compare medians.", color = colors.textSecondary)
    }
    Text("Recent samples · driver time and rows returned or affected", color = colors.textSecondary)
    LazyColumn(Modifier.weight(1f, fill = false)) {
        items(active.samples.take(10), key = { it.sequence }) { sample ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = space,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("#${sample.sequence} · ${sample.time}", color = colors.textSecondary)
                Box(Modifier.weight(1f)) {
                    Box(
                        Modifier
                            .fillMaxWidth(sample.millis.toFloat() / active.peak.coerceAtLeast(1))
                            .height(Spacing.sm.dp)
                            .background(colors.accent),
                    )
                }
                Text("${sample.millis} ms", color = colors.textPrimary)
                val suffix = if (sample.truncated) "+" else ""
                Text(
                    "Rows · ${sample.rows}$suffix",
                    Modifier.width(Dimensions.databasePortFieldWidth.dp),
                    color = colors.textSecondary,
                )
            }
        }
    }
}
