package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal interface ResidentIndex {
    val residencySignals: List<StateFlow<Boolean>>
    val resident: Boolean get() = residencySignals.any { it.value }

    fun releaseIfIdle(minimumIdle: Duration): Boolean
}

/** Require sustained heap pressure. A short allocation spike should not trigger another workspace walk. */
internal suspend fun monitorIndexPressure(
    vararg indexes: ResidentIndex,
    idleMinutes: Int = 1,
    heapPercent: Int = 80,
    underPressure: (Int) -> Boolean = ::heapUnderPressure,
) {
    if (idleMinutes <= 0 || indexes.isEmpty()) return
    val signals = indexes.flatMap { it.residencySignals }
    combine(signals) { states -> states.any { it } }
        .distinctUntilChanged()
        .collectLatest { resident ->
            if (!resident) return@collectLatest
            var previous = false
            while (currentCoroutineContext().isActive) {
                delay(10.seconds)
                val high = indexes.any { it.resident } && underPressure(heapPercent)
                if (high && previous) {
                    for (index in indexes) index.releaseIfIdle(idleMinutes.minutes)
                }
                previous = high
            }
        }
}

internal fun heapUnderPressure(percent: Int): Boolean {
    val runtime = Runtime.getRuntime()
    return heapUnderPressure(runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(), percent)
}

internal fun heapUnderPressure(
    used: Long,
    maximum: Long,
    percent: Int = 80,
): Boolean = maximum > 0 && used * 100.0 >= maximum.toDouble() * percent
