package su.kidoz.jetaprog.app.database

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.database.DatabaseActivity
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseQueryResult
import su.kidoz.jetaprog.database.DatabaseSslMode
import java.time.LocalTime
import java.time.temporal.ChronoUnit

internal const val MONITOR_LIMIT = 60

internal data class ServerCounters(
    val work: Long?,
    val reads: Long?,
    val requests: Long?,
    val deadlocks: Long?,
    val temporary: Long?,
    val rollbacks: Long? = null,
    val reset: String? = null,
    val uptime: Long? = null,
    val sinceFlush: Long? = null,
) {
    fun restarted(old: ServerCounters): Boolean {
        fun decreased(
            value: Long?,
            previous: Long?,
        ) = value != null && previous != null && value < previous
        return reset != old.reset || decreased(uptime, old.uptime) || decreased(sinceFlush, old.sinceFlush) ||
            decreased(work, old.work) || decreased(reads, old.reads) || decreased(requests, old.requests) ||
            decreased(temporary, old.temporary) || decreased(deadlocks, old.deadlocks) ||
            decreased(rollbacks, old.rollbacks)
    }
}

internal fun DatabaseQueryResult.serverCounters(postgres: Boolean): ServerCounters {
    check(!truncated && warnings.isEmpty()) { "Incomplete activity counters." }
    if (postgres) {
        val row = rows.singleOrNull()
        check(row?.size == 7) { "No statistics for this database." }
        val values = checkNotNull(row)

        fun number(i: Int) = values[i]?.toLongOrNull()
        return ServerCounters(number(0), number(1), number(2), number(3), number(4), number(5), values[6])
    }
    val fields = rows.associate { it[0].orEmpty().lowercase() to it[1]?.toLongOrNull() }
    return ServerCounters(
        fields["questions"],
        fields["innodb_buffer_pool_reads"],
        fields["innodb_buffer_pool_read_requests"],
        fields["innodb_deadlocks"],
        fields["created_tmp_disk_tables"],
        uptime = fields["uptime"],
        sinceFlush = fields["uptime_since_flush_status"],
    )
}

internal data class ActivitySession(
    val id: String,
    val state: String,
    val event: String,
    val seconds: Long?,
    val transactionSeconds: Long?,
    val blockers: List<String>,
    val active: Boolean,
    val waiting: Boolean,
) {
    val idleTransaction = state.startsWith("idle in transaction")

    fun slow(threshold: Int) = active && seconds != null && seconds >= threshold
}

internal fun activitySession(
    row: List<String?>,
    postgres: Boolean,
): ActivitySession {
    val state = row[1].orEmpty()
    val waitState = row[2].orEmpty()
    val waiting =
        if (postgres) {
            waitState == "Lock"
        } else {
            waitState.equals("Locked", true) ||
                (waitState.startsWith("Waiting", true) && waitState.contains("lock", true))
        }
    val event = if (postgres) listOfNotNull(row[2], row[3]).joinToString(" · ") else row[2].orEmpty()
    val active = if (postgres) state == "active" else state.isNotEmpty() && !state.equals("Sleep", true)

    fun age(index: Int) = row.getOrNull(index)?.toLongOrNull()?.coerceAtLeast(0)
    return ActivitySession(
        checkNotNull(row[0]),
        state.ifBlank { "Restricted" },
        event,
        age(if (postgres) 4 else 3),
        age(5),
        row
            .getOrNull(6)
            ?.split(',')
            .orEmpty()
            .filter { it.isNotBlank() }
            .distinct(),
        active,
        waiting,
    )
}

/** Follow only unambiguous edges. Branches expose every immediate blocker without guessing a root. */
internal fun ActivitySession.blockingChain(sessions: Map<String, ActivitySession>): String {
    val visited = mutableSetOf<String>()
    var current = this
    val path = mutableListOf("#$id")
    while (current.waiting) {
        if (!visited.add(current.id)) return path.joinToString(" → ") + " · cycle"
        val owner = current.blockers.singleOrNull()
        if (owner == null) {
            val names = current.blockers.joinToString { "#$it" }
            return path.joinToString(" → ") + if (names.isEmpty()) " · blocker unavailable" else " → $names"
        }
        if (owner == "0") return path.joinToString(" → ") + " → prepared transaction"
        path.add("#$owner")
        current = sessions[owner] ?: return path.joinToString(" → ") + " · outside sample"
    }
    val age = current.transactionSeconds?.let { " · transaction $it s" }.orEmpty()
    return path.joinToString(" → ") + " · ${current.state}$age"
}

internal data class ActivityPoint(
    val time: String,
    val nanos: Long,
    val counters: ServerCounters,
    val active: Int,
    val waiting: Int,
    val rate: Double? = null,
    val hitPercent: Double? = null,
    val deadlocks: Long? = null,
    val temporary: Long? = null,
    val rollbacks: Long? = null,
    val elapsed: Double? = null,
    val reset: Boolean = false,
) {
    fun comparedWith(previous: ActivityPoint?): ActivityPoint {
        if (previous == null) return this
        val old = previous.counters
        val duration = (nanos - previous.nanos) / 1_000_000_000.0
        if (duration <= 0 || counters.restarted(old)) return copy(reset = true)

        fun difference(
            value: Long?,
            prior: Long?,
        ): Long? = if (value == null || prior == null) null else value - prior
        val requests = difference(counters.requests, old.requests)
        val reads = difference(counters.reads, old.reads)
        val hits =
            if (requests != null && requests > 0 && reads != null && reads in 0..requests) {
                (requests - reads) * 100.0 / requests
            } else {
                null
            }
        return copy(
            rate = difference(counters.work, old.work)?.div(duration),
            hitPercent = hits,
            deadlocks = difference(counters.deadlocks, old.deadlocks),
            temporary = difference(counters.temporary, old.temporary),
            rollbacks = difference(counters.rollbacks, old.rollbacks),
            elapsed = duration,
        )
    }
}

/** A bounded, dialog-local timeline. Only the newest sample retains individual session details. */
@Immutable
public class DatabaseMonitor internal constructor(
    internal val profile: DatabaseConnectionProfile,
    internal val timeline: List<ActivityPoint> = emptyList(),
    internal val sessions: List<ActivitySession> = emptyList(),
    internal val partial: Boolean = false,
    internal val issue: String? = null,
) {
    internal fun append(activity: DatabaseActivity): DatabaseMonitor {
        val pg = profile.dialect == DatabaseDialect.POSTGRESQL
        val counters = activity.counters.serverCounters(pg)
        val entries = activity.sessions.rows.map { activitySession(it, pg) }
        val point =
            ActivityPoint(
                LocalTime.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                System.nanoTime(),
                counters,
                entries.count { it.active },
                entries.count { it.waiting },
            ).comparedWith(timeline.lastOrNull())
        return DatabaseMonitor(
            profile,
            (timeline + point).takeLast(MONITOR_LIMIT),
            entries,
            activity.sessions.truncated || activity.sessions.warnings.isNotEmpty() ||
                entries.any { it.state == "Restricted" },
        )
    }

    internal fun failed(message: String): DatabaseMonitor =
        DatabaseMonitor(profile, timeline, sessions, partial, message)
}

internal fun DatabaseConnectionProfile.needsCredentialReview(hasPassword: Boolean): Boolean =
    hasPassword && sslMode != DatabaseSslMode.VERIFY_FULL &&
        host.lowercase() !in setOf("localhost", "127.0.0.1", "::1", "[::1]")

internal sealed interface MonitorIntent : DatabaseIntent {
    data class Sample(
        val profile: DatabaseConnectionProfile,
        val previous: DatabaseMonitor?,
        val automatic: Boolean = false,
    ) : MonitorIntent

    data class Clear(
        val profile: DatabaseConnectionProfile,
    ) : MonitorIntent
}
