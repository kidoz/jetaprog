package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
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
    private val indexLive: suspend (String, String) -> Unit = { _, _ -> },
    private val dirtyFiles: () -> Map<String, String> = { emptyMap() },
    private val recoverDirectory: suspend (String) -> Unit = {},
) : ResidentIndex {
    private var overlays = emptyMap<String, WeakReference<String>>()
    private val unreadable = ConcurrentHashMap.newKeySet<String>()

    /** I/O failures remain unknown until the next read, without starting an idle polling loop. */
    fun retryOnRead(path: String) {
        unreadable.add(path)
    }

    private val lock = Mutex()
    private var local = mutableSetOf<String>()

    private val prepared = MutableStateFlow(false)
    private var lastUse: TimeMark? = null
        set(value) {
            field = value
            prepared.value = value != null
        }

    // The embedded server can fill the Kotlin index without going through prepare().
    override val residencySignals: List<StateFlow<Boolean>> = listOfNotNull(prepared, externalFiles)

    @Volatile
    private var initial: Deferred<Unit>? = null

    val started: Boolean get() = initial != null

    suspend fun prepare(path: String?) {
        val walk =
            lock.withLock {
                if (initial?.isCancelled == true) initial = null
                if (path != null && !started) {
                    if (path !in local) {
                        update(path)
                        local.add(path)
                    }
                    syncOverlays()
                    lastUse = clock.markNow()
                    return
                }
                lastUse = clock.markNow()
                initial ?: scope
                    .async {
                        lock.withLock {
                            scan()
                            overlays = emptyMap()
                            local = mutableSetOf()
                            lastUse = clock.markNow()
                        }
                    }.also { initial = it }
            }
        walk.await()
        lock.withLock { syncOverlays() }
    }

    /** Synchronize at read time so the first lookup after typing or discarding sees that revision. */
    private suspend fun syncOverlays() {
        // A failed retry may enqueue itself again. Visit each path at most once per lookup.
        for (path in unreadable.toList()) {
            unreadable.remove(path)
            overlays = overlays - path
            if (File(path).isDirectory) {
                if (started) recoverDirectory(path)
            } else {
                update(path)
            }
        }
        val current = dirtyFiles().filterKeys { started || it in local }
        for (path in overlays.keys - current.keys) update(path)
        for ((path, text) in current) {
            if (overlays[path]?.get() !== text) indexLive(path, text)
        }
        overlays = current.mapValues { WeakReference(it.value) }
    }

    /** Route editor/server writes through the same serialization boundary as the shared scan. */
    suspend fun refresh(path: String) {
        lock.withLock {
            update(path)
            overlays = overlays - path
            if (!started) local.add(path)
            lastUse = clock.markNow()
        }
    }

    /** A directory move may arrive without any child events. Keep a file-only session local. */
    suspend fun subtree(
        path: String,
        reconcile: suspend () -> Unit,
    ) {
        lock.withLock {
            fun below(file: String) = file.startsWith("$path/") || file.startsWith("$path\\")
            overlays = overlays.filterKeys { !below(it) }
            if (started) {
                reconcile()
            } else {
                local.filter(::below).forEach { update(it) }
            }
        }
    }

    /** Rebuild only resident data after the watcher lost individual paths, including deletions. */
    suspend fun rescan() {
        while (true) {
            val cleared =
                lock.withLock {
                    if (!resident && !started) return
                    if (started && initial?.isCompleted == false) return@withLock false
                    if (!started && (local.isNotEmpty() || externalFiles?.value != true)) {
                        overlays = emptyMap()
                        local.forEach { update(it) }
                        return
                    }
                    if (clearIfIdle()) {
                        initial = null
                        local.clear()
                        unreadable.clear()
                        overlays = emptyMap()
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
            if (started || path in local) {
                update(path)
                overlays = overlays - path
            }
        }
    }

    /** A pressure check never queues behind a scan or an edit. Reset metadata only after clearing storage. */
    override fun releaseIfIdle(minimumIdle: Duration): Boolean {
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
            unreadable.clear()
            overlays = emptyMap()
            local = mutableSetOf()
            return true
        } finally {
            lock.unlock()
        }
    }
}
