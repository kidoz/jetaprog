package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A session owns the initial walk. Cancelling one search must not cancel another search's data. */
internal class SessionIndex(
    scope: CoroutineScope,
    private val scan: suspend () -> Unit,
    private val update: suspend (String) -> Unit,
) {
    private val lock = Mutex()
    private val local = mutableSetOf<String>()
    private val initial =
        lazy {
            scope.async {
                lock.withLock {
                    scan()
                    local.clear()
                }
            }
        }

    val started: Boolean get() = initial.isInitialized()

    suspend fun prepare(path: String?) {
        if (path == null || started) {
            initial.value.await()
        } else {
            lock.withLock {
                if (path !in local) {
                    update(path)
                    local.add(path)
                }
            }
        }
    }

    /** Ignore changes to unseen files until a query actually needs the whole project. */
    suspend fun changed(path: String) {
        lock.withLock {
            if (started || path in local) update(path)
        }
    }
}
