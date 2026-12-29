package su.kidoz.jetaprog.app.navigation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal fun navigationDigest(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

@Serializable
internal data class LinkQuery(
    val path: String,
    val kind: String,
    val offset: Int,
    val column: Int = 0,
)

@Serializable
internal data class LinkTarget(
    val path: String,
    val offset: Int,
    val end: Int = 0,
    val role: String = "",
)

@Serializable
internal data class LinkRecord(
    val query: LinkQuery,
    val environment: String,
    /** Null records an absent import candidate. Its creation can change the binding. */
    val inputs: Map<String, String?>,
    val targets: List<LinkTarget>,
)

/** Bounded, project-owned memo of queries. Every hit must pass the caller's snapshot checks. */
internal class NavigationLinks(
    private val scope: CoroutineScope,
    private val location: () -> File,
    private val pause: suspend () -> Unit = {},
) {
    private val file by lazy(location)
    private val io = Mutex()
    private val records = LinkedHashMap<LinkQuery, LinkRecord>(16, 0.75f, true)
    private val readers = mutableMapOf<String, MutableSet<LinkQuery>>()
    private var weight = 0
    private var pending: Job? = null
    private var dirty = false
    private var generation = 0L

    @Volatile
    private var loaded = false

    @Volatile
    var hits = 0L
        private set

    suspend fun prepare() {
        if (loaded) return
        withContext(Dispatchers.IO) {
            io.withLock {
                if (loaded) return@withLock
                val epoch = synchronized(this@NavigationLinks) { generation }
                val entries = read()
                synchronized(this@NavigationLinks) {
                    if (generation == epoch) {
                        for (entry in entries.asReversed()) insert(entry)
                        loaded = true
                    }
                }
            }
        }
    }

    private fun read(): List<LinkRecord> =
        try {
            if (file.length() !in 1L..LIMIT.toLong()) {
                emptyList()
            } else {
                val bytes = file.inputStream().use { it.readNBytes(LIMIT + 1) }
                require(bytes.size in 65..LIMIT)
                val body = bytes.copyOfRange(64, bytes.size)
                require(navigationDigest(body) == bytes.decodeToString(0, 64))
                body
                    .decodeToString()
                    .lineSequence()
                    .filter { it.isNotEmpty() }
                    .take(MAX_QUERIES)
                    .map {
                        Json.decodeFromString<LinkRecord>(it)
                    }.toList()
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }

    @Synchronized
    fun lookup(query: LinkQuery): LinkRecord? = records[query]

    @Synchronized
    fun reused() {
        hits++
    }

    private fun LinkRecord.cost(): Int =
        128 + environment.length + inputs.keys.sumOf { it.length + 96 } + targets.sumOf { it.path.length + 48 }

    private fun drop(query: LinkQuery) {
        val record = records.remove(query) ?: return
        weight -= record.cost()
        for (path in record.inputs.keys) {
            val uses = readers[path] ?: continue
            uses.remove(query)
            if (uses.isEmpty()) readers.remove(path)
        }
    }

    private fun insert(record: LinkRecord): Boolean {
        if (record.inputs.size !in 1..96 || record.targets.size !in 1..500) return false
        if (record.query.path !in record.inputs || record.targets.any { record.inputs[it.path] == null }) return false
        val cost = record.cost()
        if (cost > 65536) return false
        drop(record.query)
        while (records.size >= MAX_QUERIES || weight + cost > LIMIT) drop(records.keys.first())
        records[record.query] = record
        weight += cost
        for (path in record.inputs.keys) readers.getOrPut(path) { mutableSetOf() }.add(record.query)
        return true
    }

    @Synchronized
    fun remember(record: LinkRecord) {
        if (!loaded || !insert(record)) return
        dirty = true
        if (pending?.isActive == true) return
        pending =
            scope.launch(Dispatchers.IO) {
                delay(1500)
                pause()
                flush()
            }
    }

    /** Invalidate only queries that read this revision, including through a re-export or an ancestor. */
    @Synchronized
    fun changed(
        path: String,
        revision: String?,
    ) {
        for (query in readers[path]?.toList().orEmpty()) {
            if (revision == null || records[query]?.inputs?.get(path) != revision) drop(query)
        }
    }

    suspend fun flush() {
        withContext(Dispatchers.IO) {
            io.withLock {
                val (epoch, entries) =
                    synchronized(this@NavigationLinks) {
                        if (!dirty) return@withLock
                        pending = null
                        dirty = false
                        generation to records.values.toList()
                    }
                try {
                    write(epoch, entries)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    synchronized(this@NavigationLinks) {
                        if (generation == epoch) dirty = true
                    }
                    throw cancelled
                } catch (_: IOException) {
                    // A read-only profile still has the in-memory graph.
                }
            }
        }
    }

    private suspend fun write(
        epoch: Long,
        entries: List<LinkRecord>,
    ) {
        val body = java.io.ByteArrayOutputStream()
        for ((i, entry) in entries.asReversed().withIndex()) {
            if (i % 128 == 0) {
                currentCoroutineContext().ensureActive()
                pause()
            }
            val line = Json.encodeToString(entry).encodeToByteArray()
            if (body.size() + line.size + 65 > LIMIT) break
            body.write(line)
            body.write(10)
        }
        val parent = file.parentFile.toPath()
        Files.createDirectories(parent)
        val temp = Files.createTempFile(parent, "links-", ".tmp")
        try {
            Files.newOutputStream(temp).buffered().use {
                it.write(navigationDigest(body.toByteArray()).encodeToByteArray())
                body.writeTo(it)
            }
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                if (generation == epoch) {
                    Files
                        .move(
                            temp,
                            file.toPath(),
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                }
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    @Synchronized
    fun clear() {
        pending?.cancel()
        generation++
        loaded = false
        dirty = false
        weight = 0
        records.clear()
        readers.clear()
    }

    @Synchronized
    fun invalidate() {
        clear()
        file.delete()
    }

    private companion object {
        const val LIMIT = 4 * 1024 * 1024
        const val MAX_QUERIES = 4096
    }
}
