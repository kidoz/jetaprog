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
import su.kidoz.jetaprog.editor.navigation.index.IndexedSymbol
import su.kidoz.jetaprog.editor.navigation.index.SymbolExtractor
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A disk cache hit needs the UTF-8 bytes but never needs the decoded source. */
internal sealed interface IndexSource {
    fun bytes(): ByteArray

    fun text(): String

    class Utf8(
        private val data: ByteArray,
    ) : IndexSource {
        override fun bytes() = data

        override fun text() = data.decodeToString(throwOnInvalidSequence = true)
    }

    class Text(
        private val data: String,
    ) : IndexSource {
        override fun bytes() = data.encodeToByteArray()

        override fun text() = data
    }
}

/** Only verified disk reads are persisted. Rebind imports in the current workspace. */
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
    private val omissions = mutableSetOf<String>()

    fun key(
        path: String,
        text: String,
    ): String = key(path, text.encodeToByteArray())

    fun key(
        path: String,
        bytes: ByteArray,
    ): String =
        MessageDigest
            .getInstance("SHA-256")
            .apply {
                update(path.encodeToByteArray())
                update(0.toByte())
                update(bytes)
            }.digest()
            .toHexString()

    fun load(
        key: String,
        path: String,
    ): ScriptFile? = loadRecord(key) { decode(path) }

    fun loadSymbols(
        key: String,
        path: String,
        language: String,
    ): List<IndexedSymbol>? = loadRecord(key) { decodeSymbols(path, language) }

    private inline fun <T> loadRecord(
        key: String,
        decode: ScriptRecordReader.() -> T,
    ): T? =
        try {
            read(key)?.let { ScriptRecordReader(it, names).decode() }
        } catch (_: java.io.IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    @Synchronized
    private fun read(key: String): ByteArray? {
        val zip = archive ?: if (file.length() in 1..BUDGET) ZipFile(file).also { archive = it } else return null
        val entry = zip.getEntry(key) ?: return null
        if (entry.size == 0L && entry.comment == OVERSIZED) omissions.add(key)
        if (entry.size !in 1..MAX_RECORD_BYTES.toLong()) return null
        val bytes = ByteArray(entry.size.toInt())
        zip.getInputStream(entry).use {
            if (it.readNBytes(bytes, 0, bytes.size) != bytes.size || it.read() != -1) return null
        }
        if (CRC32().apply { update(bytes) }.value != entry.crc) return null
        return bytes
    }

    /** Reparse an oversized file, but avoid rewriting the whole archive solely for that miss. */
    @Synchronized
    fun omitted(key: String): Boolean = key in omissions

    @Synchronized
    fun close() {
        try {
            archive?.close()
        } catch (_: java.io.IOException) {
            // Cache failures must never affect navigation.
        }
        archive = null
        omissions.clear()
    }

    @Synchronized
    fun invalidate() {
        close()
        file.delete()
    }

    suspend fun save(
        records: Map<String, ScriptFile>,
        declarations: List<SymbolRecord> = emptyList(),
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

                suspend fun append(
                    key: String,
                    encoded: Boolean,
                ): Boolean {
                    if (++count % 128 == 0) pause()
                    context.ensureActive()
                    val size = if (encoded) data.size() else 0
                    // Reserve space for both headers and the worst case of a deflated record.
                    raw += size
                    if (bytes + size + 1024L > BUDGET || raw > 4 * BUDGET) return false
                    val entry = ZipEntry(key)
                    if (!encoded) entry.comment = OVERSIZED
                    out.putNextEntry(entry)
                    if (encoded) data.writeTo(out)
                    out.closeEntry()
                    bytes += entry.compressedSize + 128L + 2 * key.length
                    return true
                }

                // Give syntax priority. Both groups share one bounded, atomic archive.
                for ((key, record) in records) {
                    if (!append(key, data.encode(record))) return@use
                }
                for (record in declarations) {
                    if (!append(record.key, data.encode(record))) break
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
        const val OVERSIZED = "oversized"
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
    private val declarations = mutableMapOf<String, SymbolRecord>()
    private var pending: Job? = null
    private var graph: ScriptGraph? = null
    private var postings = ScriptPostings()
    val progress = MutableStateFlow<String?>(null)
    private var scanned = 0
    private var hits = 0
    private var complete = false
    private var saved = false
    private var dirty = false

    /** Local navigation before the first walk should not open a project-wide archive. */
    @Synchronized
    fun trackingDeclarations(): Boolean = complete || progress.value != null

    /** Only the built-in, file-local extractors use this path. Change the prefix with their rules. */
    fun extractSymbols(
        path: String,
        content: IndexSource,
        extractor: SymbolExtractor,
    ): SymbolRecord {
        val language = extractor.languageId
        val key = "symbols-v2-$language-" + cache.key(path, content.bytes())
        val previous = synchronized(this) { declarations[path] }
        if (previous?.key == key) return previous
        // A changed file already has a different saved revision. Skip reopening the ZIP on every edit.
        val cached = if (previous == null) cache.loadSymbols(key, path, language) else null
        if (cached != null) return SymbolRecord(key, cached)
        val symbols = extractor.extractSymbols(content.text(), path)
        if (!cache.omitted(key)) synchronized(this) { dirty = true }
        return SymbolRecord(key, symbols)
    }

    @Synchronized
    fun publishSymbols(
        path: String,
        record: SymbolRecord,
    ) {
        if (declarations.put(path, record) !== record) schedule()
    }

    /** Parsing and cache I/O happen before the guarded publication step. */
    fun extract(
        path: String,
        content: IndexSource,
        live: Boolean,
        extractor: ScriptExtractor,
    ): Pair<String?, ScriptFile?> {
        val key =
            if (live ||
                System.getProperty("jetaprog.index.treeSitter") == "false"
            ) {
                null
            } else {
                cache.key(path, content.bytes())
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
        val parsed = extractor.parse(path, content.text(), parsers, retain, if (live) null else cache.names)
        if (key != null && parsed != null && !cache.omitted(key)) synchronized(this) { dirty = true }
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
        if (declarations.remove(path) != null) {
            dirty = true
            schedule()
        }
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
        for (keys in listOf(files.keys, declarations.keys)) {
            keys.filter { it.startsWith("$path/") || it.startsWith("$path\\") }.forEach(::remove)
        }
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
        declarations.clear()
        graph = null
        dirty = false
        cache.close()
    }

    @Synchronized
    fun invalidateCache() {
        pending?.cancel()
        revisions.clear()
        disk.clear()
        declarations.clear()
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
                        disk.values.toMap() to declarations.values.toList()
                    }
                try {
                    cache.save(snapshot.first, snapshot.second, pause)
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
