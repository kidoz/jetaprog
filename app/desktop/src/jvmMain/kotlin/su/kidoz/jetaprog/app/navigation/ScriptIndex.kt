package su.kidoz.jetaprog.app.navigation

import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Only syntax from verified disk reads is persisted. Rebind imports in the current workspace. */
internal class ScriptCache(
    private val location: () -> File,
) {
    private val file by lazy(location)

    @Volatile
    var names = ScriptNames()
        private set

    fun releaseNames() {
        names = ScriptNames()
    }

    private var archive: ZipFile? = null

    fun key(
        path: String,
        text: String,
    ): String =
        MessageDigest
            .getInstance("SHA-256")
            .apply {
                update(path.encodeToByteArray())
                update(0.toByte())
                update(text.encodeToByteArray())
            }.digest()
            .toHexString()

    fun load(
        key: String,
        path: String,
    ): ScriptFile? =
        try {
            read(key)?.let { ScriptRecordReader(it, names).decode(path) }
        } catch (_: java.io.IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    @Synchronized
    private fun read(key: String): ByteArray? {
        val zip = archive ?: if (file.length() in 1..BUDGET) ZipFile(file).also { archive = it } else return null
        val entry = zip.getEntry(key) ?: return null
        if (entry.size !in 1..MAX_RECORD_BYTES.toLong()) return null
        val bytes = ByteArray(entry.size.toInt())
        zip.getInputStream(entry).use {
            if (it.readNBytes(bytes, 0, bytes.size) != bytes.size || it.read() != -1) return null
        }
        if (CRC32().apply { update(bytes) }.value != entry.crc) return null
        return bytes
    }

    @Synchronized
    fun close() {
        try {
            archive?.close()
        } catch (_: java.io.IOException) {
            // Cache failures must never affect navigation.
        }
        archive = null
    }

    @Synchronized
    fun invalidate() {
        close()
        file.delete()
    }

    suspend fun save(
        records: Map<String, ScriptFile>,
        pause: suspend () -> Unit = {},
    ) {
        val context = currentCoroutineContext()
        Files.createDirectories(file.parentFile.toPath())
        val temp = Files.createTempFile(file.parentFile.toPath(), "syntax-", ".tmp")
        try {
            ZipOutputStream(Files.newOutputStream(temp).buffered()).use { out ->
                var bytes = 0L
                var raw = 0L
                val data = ScriptRecordWriter()
                var count = 0
                for ((key, record) in records) {
                    if (++count % 128 == 0) pause()
                    context.ensureActive()
                    if (!data.encode(record)) continue
                    // Reserve space for both headers and the worst case of a deflated record.
                    raw += data.size()
                    if (bytes + data.size() + 1024L > BUDGET || raw > 4 * BUDGET) break
                    val entry = ZipEntry(key)
                    out.putNextEntry(entry)
                    data.writeTo(out)
                    out.closeEntry()
                    bytes += entry.compressedSize + 256L
                }
            }
            context.ensureActive()
            synchronized(this) {
                context.ensureActive()
                close()
                Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private companion object {
        const val BUDGET = 16L * 1024 * 1024
    }
}

internal class ScriptIndex(
    private val scope: CoroutineScope,
    private val cache: ScriptCache,
    private val links: NavigationLinks? = null,
    private val pause: suspend () -> Unit = {},
) {
    private val parsers = ScriptParsers()

    // Publish immutable snapshots without copying unaffected files or their disk revisions.
    private val files = persistentMapOf<String, ScriptFile>().builder()
    private val revisions = persistentMapOf<String, String>().builder()
    private val disk = mutableMapOf<String, Pair<String, ScriptFile>>()
    private var pending: Job? = null
    private var graph: ScriptGraph? = null
    private var postings = ScriptPostings()
    val progress = MutableStateFlow<String?>(null)
    private var scanned = 0
    private var hits = 0
    private var complete = false
    private var saved = false
    private var dirty = false

    /** Parsing and cache I/O happen before the guarded publication step. */
    fun extract(
        path: String,
        content: String,
        live: Boolean,
        extractor: ScriptExtractor,
    ): Pair<String?, ScriptFile?> {
        val key =
            if (live ||
                System.getProperty("jetaprog.index.treeSitter") == "false"
            ) {
                null
            } else {
                cache.key(path, content)
            }
        val hit =
            key?.let { id ->
                synchronized(this) { disk[path]?.takeIf { it.first == id }?.second } ?: cache.load(id, path)
            }
        synchronized(this) {
            if (progress.value != null && !live) {
                if (hit != null) hits++
                if (++scanned % 128 == 0) progress.value = "Indexing $scanned scripts · $hits cached"
            }
        }
        if (hit != null) return key to hit
        val retain = live || synchronized(this) { path in files }
        val parsed = extractor.parse(path, content, parsers, retain, if (live) null else cache.names)
        if (key != null && parsed != null) synchronized(this) { dirty = true }
        return key to parsed
    }

    @Synchronized
    fun publish(
        path: String,
        key: String?,
        data: ScriptFile?,
    ) {
        if (data == null) {
            remove(path)
            return
        }
        val previous = files.put(path, data)
        if (previous === data && key != null && disk[path]?.first == key) return
        if (links != null) {
            if (key == null) revisions.remove(path) else revisions[path] = key
        }
        postings.replace(path, previous, data)
        links?.changed(path, key)
        graph = null
        if (key != null) {
            disk[path] = key to data
            schedule()
        }
    }

    @Synchronized
    fun remove(path: String) {
        parsers.forget(path)
        val previous = files.remove(path) ?: return
        revisions.remove(path)
        postings.replace(path, previous, null)
        links?.changed(path, null)
        graph = null
        if (disk.remove(path) != null) {
            dirty = true
            schedule()
        }
    }

    @Synchronized
    fun removeDirectory(path: String) {
        files.keys.filter { it.startsWith("$path/") || it.startsWith("$path\\") }.forEach(::remove)
    }

    @Synchronized
    fun clear() {
        pending?.cancel()
        complete = false
        parsers.close()
        cache.releaseNames()
        files.clear()
        postings = ScriptPostings()
        links?.clear()
        revisions.clear()
        disk.clear()
        graph = null
        dirty = false
        cache.close()
    }

    @Synchronized
    fun invalidateCache() {
        pending?.cancel()
        revisions.clear()
        disk.clear()
        cache.invalidate()
        links?.invalidate()
        graph = null
    }

    @Synchronized
    fun scanning(
        value: Boolean,
        success: Boolean = true,
    ) {
        if (value) {
            scanned = 0
            hits = 0
            progress.value = "Indexing symbols…"
        } else {
            progress.value = null
        }
        complete = !value && success
        if (value) pending?.cancel() else cache.close()
        schedule()
    }

    private fun schedule() {
        if (!complete || !dirty) return
        pending?.cancel()
        val wait = if (saved) 30000L else 1500L
        pending =
            scope.launch(Dispatchers.IO) {
                delay(wait)
                pause()
                val snapshot =
                    synchronized(this@ScriptIndex) {
                        if (!complete) return@launch
                        dirty = false
                        saved = true
                        disk.values.toMap()
                    }
                try {
                    cache.save(snapshot, pause)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: java.io.IOException) {
                    // A read-only profile still has a working memory index.
                }
            }
    }

    @Synchronized
    fun settingsChanged() {
        postings = ScriptPostings()
        graph = null
    }

    @Synchronized
    fun snapshot(root: String): ScriptGraph {
        graph?.let { return it }
        return ScriptGraph(root, files.build(), postings, links, revisions.build()).also { graph = it }
    }
}
