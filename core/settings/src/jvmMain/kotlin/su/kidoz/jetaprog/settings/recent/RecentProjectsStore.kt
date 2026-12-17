package su.kidoz.jetaprog.settings.recent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import su.kidoz.jetaprog.settings.storage.JvmIdeHome
import java.io.File

/**
 * A single recently-opened project entry, persisted to the IDE-scoped store.
 *
 * @property pinned Keep the project ahead of ordinary history across restarts.
 * @property available Whether the directory was accessible at the last refresh.
 * @property name Display name of the project (its directory name).
 * @property path Absolute path of the project root.
 * @property lastOpenedEpochMillis Wall-clock time the project was last opened, in epoch milliseconds.
 */
@Serializable
public data class RecentProjectEntry(
    val name: String,
    val path: String,
    val lastOpenedEpochMillis: Long,
    val pinned: Boolean = false,
    @Transient val available: Boolean = true,
)

/** Serializable wrapper so the on-disk format can evolve without breaking. */
@Serializable
private data class RecentProjectsFile(
    val projects: List<RecentProjectEntry> = emptyList(),
)

/**
 * IDE-scoped persistence for the Welcome Hub's recent-projects list.
 *
 * Backed by a single JSON file (`config/recent-projects.json`) under the IDE home,
 * mirroring the location convention used by
 * [su.kidoz.jetaprog.settings.storage.JvmSettingsStorage] for IDE-scoped settings.
 */
public class RecentProjectsService(
    private val file: File = File(JvmIdeHome.current(), STORE_PATH),
) {
    private val mutex = Mutex()
    private val _projects = MutableStateFlow<List<RecentProjectEntry>>(emptyList())

    /** Latest history shared by the Welcome Hub and File menu in every window. */
    public val projects: StateFlow<List<RecentProjectEntry>> = _projects.asStateFlow()

    private val json =
        Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

    /** Refreshes folder availability without losing offline or moved projects. */
    public suspend fun load(): List<RecentProjectEntry> = update { read() }

    private fun read(): List<RecentProjectEntry> {
        if (!file.exists()) return emptyList()
        val parsed =
            runCatching { json.decodeFromString<RecentProjectsFile>(file.readText()) }
                .getOrElse { return emptyList() }
        return ordered(parsed.projects).map { it.copy(available = File(it.path).isDirectory) }
    }

    private fun ordered(entries: List<RecentProjectEntry>): List<RecentProjectEntry> {
        val (pins, history) = entries.sortedByDescending { it.lastOpenedEpochMillis }.partition { it.pinned }
        return pins + history
    }

    // Serialize the entire read-modify-write so concurrent opens cannot lose a project.
    private suspend fun update(action: () -> List<RecentProjectEntry>): List<RecentProjectEntry> =
        withContext(Dispatchers.IO) {
            mutex.withLock { action().also { _projects.value = it } }
        }

    /**
     * Records [projectPath] at the front of its group and caps unpinned history at [MAX_RECENT_PROJECTS].
     *
     * @param nowEpochMillis Current wall-clock time in epoch milliseconds.
     */
    public suspend fun push(
        projectPath: String,
        nowEpochMillis: Long,
    ): List<RecentProjectEntry> =
        update {
            val normalized = File(projectPath).absolutePath
            val name = File(normalized).name.ifBlank { normalized }
            val existing = read()
            val pinned = existing.any { it.path == normalized && it.pinned }
            val entry = RecentProjectEntry(name, normalized, nowEpochMillis, pinned, File(normalized).isDirectory)
            val recent = ordered(listOf(entry) + existing.filterNot { it.path == normalized })
            val updated = recent.take(recent.count { it.pinned } + MAX_RECENT_PROJECTS)
            persist(updated)
            updated
        }

    /** Changes pin state without changing the last-opened time or reviving removed entries. */
    public suspend fun setPinned(
        projectPath: String,
        pinned: Boolean,
    ): List<RecentProjectEntry> =
        update {
            val normalized = File(projectPath).absolutePath
            val entries = read().map { if (it.path == normalized) it.copy(pinned = pinned) else it }
            ordered(entries).also(::persist)
        }

    /** Removes the entry with the given [projectPath], if present. */
    public suspend fun remove(projectPath: String): List<RecentProjectEntry> =
        update {
            val normalized = File(projectPath).absolutePath
            val updated = read().filterNot { it.path == normalized }
            persist(updated)
            updated
        }

    private fun persist(projects: List<RecentProjectEntry>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(RecentProjectsFile(projects)))
    }

    private companion object {
        const val STORE_PATH = "config/recent-projects.json"
        const val MAX_RECENT_PROJECTS = 15
    }
}
