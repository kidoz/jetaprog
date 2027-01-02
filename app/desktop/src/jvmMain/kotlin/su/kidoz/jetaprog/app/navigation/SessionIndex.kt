package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

// Only speculative walks compete for this slot. A direct user request bypasses it.
private val warmup = Mutex()

/** Sample pressure at batch boundaries. Leave cores free for typing and language providers. */
internal class ScanBudget(
    private val speculative: () -> Boolean,
    private val busy: () -> Boolean,
    private val power: suspend () -> Boolean,
    val alreadyPrepared: Set<String> = emptySet(),
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ScanBudget>

    private val cores = Runtime.getRuntime().availableProcessors()
    private val system =
        java.lang.management.ManagementFactory
            .getOperatingSystemMXBean()

    private var battery = false
    private var bytes = 0L

    suspend fun refreshPower() {
        battery = power()
    }

    /** Stop before the next speculative read. A project request can promote the walk while paused. */
    suspend fun beforeRead(size: Long) {
        while (speculative() && (busy() || battery)) {
            delay(100)
            refreshPower()
        }
        bytes += size
        if (bytes >= 1024 * 1024) {
            bytes = 0
            if (speculative() || busy() || battery) delay(8)
        }
    }

    suspend fun checkpoint() {
        refreshPower()
        beforeRead(0)
        when {
            speculative() -> delay(if (loaded() || heapUnderPressure(60)) 20 else 4)
            battery || busy() -> delay(8)
            else -> yield()
        }
    }

    private fun loaded(): Boolean = system.systemLoadAverage > cores * 0.85

    fun workers(): Int =
        when {
            speculative() || busy() || battery || heapUnderPressure(75) || cores < 4 -> 1
            heapUnderPressure(60) || loaded() -> 2
            else -> (cores / 2).coerceAtMost(4)
        }
}

internal typealias PublishFile = suspend (String, suspend () -> Unit) -> Unit

/** The session owns each walk. Cancelling one search must not cancel another search's data. */
internal class SessionIndex(
    private val scope: CoroutineScope,
    private val scan: suspend (PublishFile) -> Unit,
    private val update: suspend (String) -> Unit,
    private val clearIfIdle: () -> Boolean,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val externalFiles: StateFlow<Boolean>? = null,
    private val indexLive: suspend (String, String) -> Unit = { _, _ -> },
    private val dirtyFiles: () -> Map<String, String> = { emptyMap() },
    private val recoverDirectory: suspend (String) -> Unit = {},
    private val dependencies: (List<String>) -> List<String> = { emptyList() },
    private val eligible: suspend (String) -> Boolean = { false },
    private val foregroundBusy: () -> Boolean = { false },
    private val onBattery: suspend () -> Boolean = { false },
) : ResidentIndex {
    private var overlays = emptyMap<String, WeakReference<String>>()
    private val unreadable = ConcurrentHashMap.newKeySet<String>()

    /** I/O failures remain unknown until the next read, without starting an idle polling loop. */
    fun retryOnRead(path: String) {
        unreadable.add(path)
    }

    private val lock = Mutex()
    private var local = ConcurrentHashMap.newKeySet<String>()
    private val replacedDirectories = mutableSetOf<String>()

    private fun protect(path: String) {
        if (initial?.isCompleted == false) local.add(path)
    }

    /** Parse outside this lock. An edit, overlay or deletion wins even if disk I/O finished later. */
    private suspend fun publish(
        path: String,
        commit: suspend () -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        lock.withLock {
            if (path in local || path in overlays) return
            if (replacedDirectories.any { path.startsWith("$it/") || path.startsWith("$it\\") }) return
            commit()
        }
    }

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

    @Volatile
    private var speculative = false

    @Volatile
    private var lastLookup: TimeMark? = null

    private fun navigating(): Boolean = lastLookup?.elapsedNow()?.let { it < 250.milliseconds } == true

    suspend fun warm(busy: () -> Boolean) = warm(emptyList(), busy)

    suspend fun warm(
        priority: List<String>,
        busy: () -> Boolean,
    ) {
        warmup.withLock {
            if (started || busy() || onBattery()) return

            suspend fun ready(): Boolean {
                while (!started && (busy() || navigating() || onBattery())) delay(100)
                return !started
            }
            for (file in priority) {
                if (!ready()) return
                prepare(file, busy)
            }
            var remaining = 12
            for (file in dependencies(priority)) {
                if (!ready()) return
                if (!eligible(file)) continue
                prepare(file, busy)
                if (--remaining == 0) break
            }
            prepare(null, busy)
        }
    }

    suspend fun prepare(path: String?) {
        if (path != null && initial?.isCompleted != true) lastLookup = clock.markNow()
        prepare(path, null)
    }

    private suspend fun prepare(
        path: String?,
        busy: (() -> Boolean)?,
    ) {
        val walk =
            lock.withLock {
                if (initial?.isCancelled == true) {
                    initial = null
                    replacedDirectories.clear()
                }
                if (busy != null && started) return
                if (path != null && initial?.isCompleted != true) {
                    if (path !in local) {
                        update(path)
                        local.add(path)
                    }
                    syncOverlays()
                    lastUse = clock.markNow()
                    return
                }
                speculative = busy != null
                lastUse = clock.markNow()
                initial?.let { return@withLock it }
                val budget =
                    ScanBudget(
                        { speculative },
                        { foregroundBusy() || (speculative && (navigating() || busy?.invoke() == true)) },
                        onBattery,
                        local,
                    )
                scope
                    .async(budget) {
                        budget.refreshPower()
                        var batch = 0
                        scan { file, commit ->
                            if (++batch % 16 == 0) budget.checkpoint()
                            publish(file, commit)
                        }
                        lock.withLock {
                            replacedDirectories.clear()
                            local = ConcurrentHashMap.newKeySet()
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
            protect(path)
            unreadable.remove(path)
            overlays = overlays - path
            if (File(path).isDirectory) {
                if (started) recoverDirectory(path)
            } else {
                update(path)
            }
        }
        val current = dirtyFiles().filterKeys { started || it in local }
        for (path in overlays.keys - current.keys) {
            protect(path)
            update(path)
        }
        for ((path, text) in current) {
            if (overlays[path]?.get() !== text) {
                protect(path)
                indexLive(path, text)
            }
        }
        overlays = current.mapValues { WeakReference(it.value) }
    }

    /** Route editor/server writes through the same serialization boundary as the shared scan. */
    suspend fun refresh(path: String) {
        lock.withLock {
            update(path)
            overlays = overlays - path
            if (initial?.isCompleted != true) local.add(path)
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
                if (initial?.isCompleted == false) replacedDirectories.add(path)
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
                    if (initial?.isCompleted == false) {
                        speculative = false
                        return@withLock false
                    }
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
                protect(path)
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
            local = ConcurrentHashMap.newKeySet()
            return true
        } finally {
            lock.unlock()
        }
    }
}
