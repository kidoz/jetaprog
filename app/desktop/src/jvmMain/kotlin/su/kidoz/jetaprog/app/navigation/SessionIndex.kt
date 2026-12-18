package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The session owns each walk. Cancelling one search must not cancel another search's data. */
internal class SessionIndex(
    private val scope: CoroutineScope,
    private val scan: suspend () -> Unit,
    private val update: suspend (String) -> Unit,
    private val clearIfIdle: () -> Boolean,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val hasExternalFiles: () -> Boolean = { false },
) {
    private val lock = Mutex()
    private var local = mutableSetOf<String>()

    @Volatile
    private var lastUse: TimeMark? = null

    @Volatile
    private var initial: Deferred<Unit>? = null

    val started: Boolean get() = initial != null

    val resident: Boolean get() = lastUse != null || hasExternalFiles()

    suspend fun prepare(path: String?) {
        val walk =
            lock.withLock {
                if (path != null && !started) {
                    if (path !in local) {
                        update(path)
                        local.add(path)
                    }
                    lastUse = clock.markNow()
                    return
                }
                lastUse = clock.markNow()
                initial ?: scope
                    .async {
                        lock.withLock {
                            scan()
                            local = mutableSetOf()
                            lastUse = clock.markNow()
                        }
                    }.also { initial = it }
            }
        walk.await()
    }

    /** Ignore changes to unseen files until a query actually needs the whole project. */
    suspend fun changed(path: String) {
        lock.withLock {
            if (started || path in local) update(path)
        }
    }

    /** A pressure check never queues behind a scan or an edit. Reset metadata only after clearing storage. */
    fun releaseIfIdle(minimumIdle: Duration): Boolean {
        if (!lock.tryLock()) return false
        try {
            val last = lastUse
            if (last == null) {
                // A direct write by the embedded server also gets a grace period.
                if (hasExternalFiles()) lastUse = clock.markNow()
                return false
            }
            if (initial?.isCompleted == false || last.elapsedNow() < minimumIdle) return false
            if (!clearIfIdle()) return false
            initial = null
            lastUse = null
            local = mutableSetOf()
            return true
        } finally {
            lock.unlock()
        }
    }
}
