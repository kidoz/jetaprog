package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    private val externalFiles: StateFlow<Boolean>? = null,
) {
    private val lock = Mutex()
    private var local = mutableSetOf<String>()

    private val prepared = MutableStateFlow(false)
    private var lastUse: TimeMark? = null
        set(value) {
            field = value
            prepared.value = value != null
        }

    // The embedded server can fill the Kotlin index without going through prepare().
    val residencySignals: List<StateFlow<Boolean>> = listOfNotNull(prepared, externalFiles)

    @Volatile
    private var initial: Deferred<Unit>? = null

    val started: Boolean get() = initial != null

    val resident: Boolean get() = residencySignals.any { it.value }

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

    /** Rebuild only resident data after the watcher lost individual paths, including deletions. */
    suspend fun rescan() {
        while (true) {
            val cleared =
                lock.withLock {
                    if (!resident && !started) return
                    if (started && initial?.isCompleted == false) return@withLock false
                    if (!started && externalFiles?.value != true) {
                        local.forEach { update(it) }
                        return
                    }
                    if (clearIfIdle()) {
                        initial = null
                        local.clear()
                        lastUse = null
                        true
                    } else {
                        false
                    }
                }
            if (cleared) {
                prepare(null)
                return
            }
            delay(50)
        }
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
                if (externalFiles?.value == true) lastUse = clock.markNow()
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
