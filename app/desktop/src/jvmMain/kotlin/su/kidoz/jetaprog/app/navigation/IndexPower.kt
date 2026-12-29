package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.platform.runningOnBattery
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Only running scans and cache writers sample power. No timer for dormant projects. */
internal class IndexPower(
    private val clock: TimeSource = TimeSource.Monotonic,
    private val probe: () -> Boolean = ::runningOnBattery,
) {
    private val lock = Mutex()
    private var measured: TimeMark? = null
    private var battery = false

    suspend fun onBattery(): Boolean =
        lock.withLock {
            if (measured?.elapsedNow()?.let { it < 30.seconds } != true) {
                battery = withContext(Dispatchers.IO) { probe() }
                measured = clock.markNow()
            }
            battery
        }
}
