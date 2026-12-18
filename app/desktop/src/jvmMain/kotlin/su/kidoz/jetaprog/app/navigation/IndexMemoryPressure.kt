package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val HEAP_LIMIT = 0.80

/** Require sustained heap pressure. A short allocation spike should not trigger another workspace walk. */
internal suspend fun monitorIndexPressure(
    vararg indexes: SessionIndex,
    underPressure: () -> Boolean = ::heapUnderPressure,
) {
    var previous = false
    while (currentCoroutineContext().isActive) {
        delay(10.seconds)
        val high = indexes.any { it.resident } && underPressure()
        if (high && previous) {
            for (index in indexes) index.releaseIfIdle(1.minutes)
        }
        previous = high
    }
}

private fun heapUnderPressure(): Boolean {
    val runtime = Runtime.getRuntime()
    return heapUnderPressure(runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory())
}

internal fun heapUnderPressure(
    used: Long,
    maximum: Long,
): Boolean = maximum > 0 && used >= maximum * HEAP_LIMIT
