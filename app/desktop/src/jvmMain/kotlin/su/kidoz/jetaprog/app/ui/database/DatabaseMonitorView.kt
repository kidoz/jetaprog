package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.database.ActivityPoint
import su.kidoz.jetaprog.app.database.ActivitySession
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseMonitor
import su.kidoz.jetaprog.app.database.DatabaseOperation
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.MONITOR_LIMIT
import su.kidoz.jetaprog.app.database.MonitorIntent
import su.kidoz.jetaprog.app.database.blockingChain
import su.kidoz.jetaprog.app.database.needsCredentialReview
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import java.util.Locale

@Composable
internal fun ColumnScope.DatabaseMonitorView(
    state: DatabaseState,
    profile: DatabaseConnectionProfile,
    dispatch: (DatabaseIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val monitor = state.monitor?.takeIf { it.profile == profile }
    val ready = !state.isBusy && state.transaction == null && state.review == null
    val sampling = state.operation == DatabaseOperation.MONITORING
    val manual = profile.needsCredentialReview(state.hasSessionCredential(profile.id))
    var live by remember { mutableStateOf(false) }
    var seconds by remember { mutableStateOf(15) }
    DisposableEffect(profile) { onDispose { dispatch(MonitorIntent.Clear(profile)) } }
    LaunchedEffect(live, seconds, monitor, ready, manual) {
        if (manual || monitor?.issue != null || state.review != null || state.transaction != null) {
            live = false
        } else if (live && ready && monitor != null && monitor.timeline.isNotEmpty()) {
            delay(seconds * 1000L)
            dispatch(MonitorIntent.Sample(profile, monitor, automatic = true))
        }
    }
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJButton(if (sampling) "Sampling…" else "Sample now", {
            dispatch(MonitorIntent.Sample(profile, monitor))
        }, enabled = ready, style = ButtonStyle.PRIMARY)
        IntelliJDropdown(
            seconds,
            listOf(5, 15, 30, 60),
            { seconds = it },
            Modifier.width(Dimensions.databasePortFieldWidth.dp),
            accessibleLabel = "Refresh interval",
            itemToString = { "$it s" },
            enabled = !manual,
        )
        IntelliJButton(if (live) "Pause" else "Start live", {
            live = !live
            if (live) dispatch(MonitorIntent.Sample(profile, monitor))
        }, enabled = live || (ready && !manual && monitor?.issue == null))
        IntelliJButton("Clear samples", {
            live = false
            dispatch(MonitorIntent.Clear(profile))
        }, enabled = !sampling && monitor != null)
    }
    val pg = profile.dialect == DatabaseDialect.POSTGRESQL
    val scope = if (pg) "Database counters" else "Server counters · InnoDB cache"
    val count = monitor?.timeline?.size ?: 0
    val status =
        when {
            state.transaction != null || state.review != null -> "Finish the current operation to sample."
            manual -> "Manual only · each connection requires password approval."
            live -> "Live · every $seconds s"
            else -> "Manual"
        }
    Text("$status   ·   $scope   ·   $count / $MONITOR_LIMIT samples", color = colors.textSecondary)
    if (monitor?.issue != null) {
        Text("Sampling stopped · ${monitor.issue}", color = colors.warning)
    }
    if (monitor == null || monitor.timeline.isEmpty()) {
        Text("Sample visible sessions and lock waits without reading SQL text.", color = colors.textPrimary)
        Text("Rates need two samples. Live refresh ends when you leave Monitor.", color = colors.textSecondary)
        return
    }
    val last = monitor.timeline.last()
    if (monitor.issue != null) Text("Last successful sample · ${last.time}", color = colors.warning)
    MonitorChart(monitor.timeline, pg)
    val idle = monitor.sessions.count { it.idleTransaction }
    val details =
        listOfNotNull(
            last.elapsed?.let { "Last ${it.decimal()} s" },
            last.deadlocks?.takeIf { it == 0L }?.let { "Deadlocks $it" },
            last.rollbacks?.let { "Rollbacks $it" },
            last.temporary?.let { if (pg) "Temp bytes $it" else "Disk temp tables $it" },
            if (pg && idle == 0) "Idle in transaction 0" else null,
        )
    if (last.reset) {
        Text("Counters reset · collecting a new baseline.", color = colors.warning)
    } else if (details.isNotEmpty()) {
        Text(details.joinToString("   ·   "), color = colors.textSecondary)
    }
    val alerts =
        listOfNotNull(
            last.deadlocks?.takeIf { it > 0 }?.let { "New deadlocks $it" },
            if (idle > 0) "Idle in transaction $idle" else null,
            if (pg && last.waiting > 0) "Inspect Blocking chains to trace lock waits." else null,
        )
    if (alerts.isNotEmpty()) Text(alerts.joinToString("   ·   "), color = colors.warning)
    if (monitor.partial) Text("Partial session data · counts cover visible rows only.", color = colors.warning)
    MonitorDetails(monitor, pg)
}

private fun Double.decimal() = String.format(Locale.ROOT, "%.1f", this)

private enum class Trend {
    ACTIVE,
    WAITS,
    RATE,
    CACHE,
    ;

    fun label(pg: Boolean): String =
        when (this) {
            ACTIVE -> "Active"
            WAITS -> "Lock waits"
            RATE -> if (pg) "Transactions/s" else "Questions/s"
            CACHE -> "Cache hit"
        }

    fun value(point: ActivityPoint): Double? =
        when (this) {
            ACTIVE -> point.active.toDouble()
            WAITS -> point.waiting.toDouble()
            RATE -> point.rate
            CACHE -> point.hitPercent
        }

    fun display(point: ActivityPoint): String =
        when (this) {
            ACTIVE -> point.active.toString()
            WAITS -> point.waiting.toString()
            RATE -> point.rate?.decimal() ?: "—"
            CACHE -> point.hitPercent?.let { "${it.decimal()}%" } ?: "—"
        }
}

@Composable
private fun MonitorChart(
    timeline: List<ActivityPoint>,
    pg: Boolean,
) {
    val colors = LocalIntelliJColors.current
    var trend by remember { mutableStateOf(Trend.ACTIVE) }
    val last = timeline.last()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        for (metric in Trend.entries) {
            val active = trend == metric
            val fill = if (active) colors.selectionBackground else colors.surfaceElevated
            Column(
                Modifier
                    .weight(1f)
                    .background(fill)
                    .selectable(active, role = Role.Tab) { trend = metric }
                    .padding(Spacing.sm.dp),
            ) {
                Text(metric.label(pg), color = if (active) colors.textPrimary else colors.textSecondary)
                Text(metric.display(last), color = colors.textPrimary)
            }
        }
    }
    val points = timeline.map(trend::value)
    val ceiling = if (trend == Trend.CACHE) 100.0 else (points.filterNotNull().maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    val summary = "${trend.label(pg)} · ${timeline.size} samples · latest ${trend.display(last)}"
    val duration = (last.nanos - timeline.first().nanos).coerceAtLeast(1)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(Dimensions.databaseCellInspectorHeight.dp)
            .background(colors.surface)
            .padding(Spacing.sm.dp)
            .semantics { contentDescription = summary },
    ) {
        val stroke = Dimensions.selectionAccentWidth.dp.toPx()
        for (line in 0..2) {
            val y = size.height * line / 2f
            drawLine(colors.border, Offset(0f, y), Offset(size.width, y))
        }
        var previous: Offset? = null
        for ((i, value) in points.withIndex()) {
            if (value == null) {
                previous = null
                continue
            }
            val x = size.width * (timeline[i].nanos - timeline.first().nanos).toFloat() / duration
            val y = size.height * (1 - value / ceiling).toFloat()
            val position = Offset(x, y)
            previous?.let { drawLine(colors.accent, it, position, stroke) }
            drawCircle(colors.accent, if (i == points.lastIndex) stroke * 2 else stroke, position)
            previous = position
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(timeline.first().time, color = colors.textSecondary)
        val range =
            when {
                points.all { it == null } -> "No interval data yet"
                timeline.size == 1 -> "Take another sample to see the trend"
                else -> "${trend.label(pg)} · 0 to ${ceiling.decimal()}"
            }
        Text(range, color = colors.textSecondary)
        Text(last.time, color = colors.textSecondary)
    }
}

@Composable
private fun ColumnScope.MonitorDetails(
    monitor: DatabaseMonitor,
    pg: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val filters =
        buildList {
            add("All sessions")
            add("Lock waits")
            if (pg) add("Blocking chains")
            add("Slow activity")
            if (pg) add("Idle in transaction")
            add("Sample history")
        }
    var filter by remember { mutableStateOf(filters.first()) }
    var threshold by remember { mutableStateOf(30) }
    val rows =
        monitor.sessions.filter {
            when (filter) {
                "Lock waits", "Blocking chains" -> it.waiting
                "Slow activity" -> it.slow(threshold)
                "Idle in transaction" -> it.idleTransaction
                else -> true
            }
        }
    val history = filter == "Sample history"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJDropdown(filter, filters, { filter = it }, Modifier.weight(1f), accessibleLabel = "Monitor details")
        if (filter == "Slow activity") {
            IntelliJDropdown(
                threshold,
                listOf(5, 15, 30, 60, 300),
                { threshold = it },
                Modifier.width(Dimensions.databasePortFieldWidth.dp),
                accessibleLabel = "Slow threshold",
                itemToString = { "≥ $it s" },
            )
        }
        if (!history) Text("${rows.size} of ${monitor.sessions.size} · current database", color = colors.textSecondary)
    }
    val list =
        Modifier
            .fillMaxWidth()
            .weight(
                1f,
                fill = false,
            ).heightIn(max = Dimensions.databaseConnectionListHeight.dp)
    if (history) {
        LazyColumn(list) {
            items(monitor.timeline.asReversed()) { sample ->
                val values = Trend.entries.joinToString("   ·   ") { "${it.label(pg)} ${it.display(sample)}" }
                Text("${sample.time}   $values", Modifier.padding(Spacing.sm.dp), color = colors.textPrimary)
            }
        }
    } else if (rows.isEmpty()) {
        Text("No matching sessions in this sample.", color = colors.textSecondary)
    } else if (filter == "Blocking chains") {
        val index = monitor.sessions.associateBy { it.id }
        Text("Waiting session → blocker · terminal session state and transaction age", color = colors.textSecondary)
        LazyColumn(list) {
            items(rows, key = { it.id }) { session ->
                Text(session.blockingChain(index), Modifier.padding(Spacing.sm.dp), color = colors.textPrimary)
            }
        }
    } else {
        val blockers = monitor.sessions.flatMap { it.blockers }.toSet()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("Session", Modifier.width(Dimensions.databasePortFieldWidth.dp), color = colors.textSecondary)
            Text(if (pg) "State" else "Command", Modifier.weight(1f), color = colors.textSecondary)
            Text("Details", Modifier.weight(2f), color = colors.textSecondary)
            Text(
                "Elapsed",
                Modifier.width(Dimensions.databasePortFieldWidth.dp),
                color = colors.textSecondary,
                textAlign = TextAlign.End,
            )
        }
        LazyColumn(list) {
            items(rows, key = { it.id }) { session ->
                SessionLine(session, session.id in blockers, threshold)
            }
        }
    }
}

@Composable
private fun SessionLine(
    session: ActivitySession,
    blocking: Boolean,
    threshold: Int,
) {
    val colors = LocalIntelliJColors.current
    val alert = session.waiting || blocking || session.slow(threshold) || session.idleTransaction
    val details =
        listOfNotNull(
            if (session.slow(threshold)) "Slow" else null,
            session.event.takeIf { it.isNotBlank() },
            if (blocking) "Blocking" else null,
            if (session.blockers.isNotEmpty()) "Blocked by ${session.blockers.joinToString()}" else null,
            session.transactionSeconds?.let { "Transaction $it s" },
        )
    Row(
        Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("#${session.id}", Modifier.width(Dimensions.databasePortFieldWidth.dp), color = colors.textPrimary)
        Text(session.state, Modifier.weight(1f), color = if (alert) colors.warning else colors.textPrimary)
        Text(details.joinToString(" · "), Modifier.weight(2f), color = colors.textSecondary)
        Text(
            session.seconds?.let { "$it s" } ?: "—",
            Modifier.width(Dimensions.databasePortFieldWidth.dp),
            color = colors.textPrimary,
            textAlign = TextAlign.End,
        )
    }
}
