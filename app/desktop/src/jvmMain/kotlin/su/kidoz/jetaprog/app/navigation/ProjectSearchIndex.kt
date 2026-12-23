package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import su.kidoz.jetaprog.editor.search.ProjectTextIndex
import su.kidoz.jetaprog.platform.filesystem.ContainedFileWalker
import su.kidoz.jetaprog.platform.filesystem.FileEntry
import su.kidoz.jetaprog.platform.filesystem.FileSystem
import su.kidoz.jetaprog.platform.filesystem.FileSystemEvent
import su.kidoz.jetaprog.platform.filesystem.FileSystemEventType
import su.kidoz.jetaprog.platform.filesystem.ScanExclusions
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** One immutable traversal order for file navigation and reference discovery in a watched project. */
internal class ProjectSearchIndex(
    private val fileSystem: FileSystem,
    private val root: String,
) : ResidentIndex {
    private val lock = Any()
    private val loading = Mutex()
    private var generation = 0L
    private var inventory: List<FileEntry>? = null
    private var lastUse: TimeMark? = null
    private val active = MutableStateFlow(false)
    override val residencySignals = listOf(active)
    val text = ProjectTextIndex(onAccess = ::touch)

    private fun touch() {
        synchronized(lock) {
            lastUse = TimeSource.Monotonic.markNow()
            active.value = true
        }
    }

    suspend fun files(): List<FileEntry> =
        loading.withLock {
            touch()
            val revision =
                synchronized(lock) {
                    inventory?.let { return@withLock it }
                    generation
                }
            val entries = mutableListOf<FileEntry>()
            var cacheable = true
            val walker =
                ContainedFileWalker(fileSystem, onFailure = { cacheable = false }, onListing = { path, list ->
                    if (path != root && list.any { it.name == "pyvenv.cfg" }) cacheable = false
                })
            walker.walk(root, onDirectory = { dir ->
                val visit = !dir.isHidden && !ScanExclusions.skipDirectory(root, dir, FILE_EXCLUSIONS)
                // The project watcher deliberately omits some trees accepted by Go to File.
                if (visit && (dir.isSymbolicLink || ScanExclusions.skipDirectory(root, dir))) cacheable = false
                visit
            }) { entry ->
                currentCoroutineContext().ensureActive()
                if (entry.isSymbolicLink) cacheable = false
                entries.add(entry)
                true
            }
            synchronized(lock) {
                if (cacheable && generation == revision) inventory = entries
            }
            entries
        }

    /** Membership and text coverage must change before the observer debounces a rescan. */
    fun onEvent(event: FileSystemEvent) {
        val membershipChanged = event.type != FileSystemEventType.MODIFIED
        if (event.type == FileSystemEventType.RESCAN || fileSystem.fileName(event.path) == "pyvenv.cfg") {
            clear()
        } else if (membershipChanged || !event.isDirectory) {
            invalidate(event.path, membershipChanged, event.isDirectory)
        }
    }

    fun invalidate(
        path: String,
        membershipChanged: Boolean,
        directory: Boolean = false,
    ) {
        if (directory) text.invalidateDirectory(path) else text.invalidate(path)
        if (membershipChanged) {
            synchronized(lock) {
                generation++
                inventory = null
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            inventory = null
            lastUse = null
            active.value = false
            text.clear()
        }
    }

    override fun releaseIfIdle(minimumIdle: Duration): Boolean =
        synchronized(lock) {
            val idle = lastUse?.elapsedNow() ?: return false
            if (idle < minimumIdle || loading.isLocked) return false
            clear()
            true
        }

    private companion object {
        val FILE_EXCLUSIONS =
            setOf("node_modules", ".git", ".gradle", "build", "out", ".idea", "target", "__pycache__", ".venv", "venv")
    }
}
