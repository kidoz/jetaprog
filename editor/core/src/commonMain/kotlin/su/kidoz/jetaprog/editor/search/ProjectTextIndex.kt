package su.kidoz.jetaprog.editor.search

import su.kidoz.jetaprog.platform.filesystem.FileEntry

/**
 * Project-local negative filter for literal searches. Each file has a bounded bit set of hashed
 * trigrams. Collisions only cause extra reads. Positive results always go through [TextSearchMatcher].
 * The owner must invalidate paths on writes and clear the index if watcher coverage is lost.
 */
public class ProjectTextIndex(
    private val byteBudget: Int = 32 * 1024 * 1024,
    private val onAccess: () -> Unit = {},
) {
    private val lock = Any()
    private var generation = 0L
    private var bytes = 0
    private var files = mutableMapOf<String, Filter>()

    /** Discard a single file, also preventing any outstanding scan from publishing its old content. */
    public fun invalidate(path: String) {
        synchronized(lock) {
            generation++
            bytes -= files.remove(path)?.bytes ?: 0
        }
    }

    /** Remove entries beneath a moved directory, preserving similarly named siblings. */
    public fun invalidateDirectory(path: String) {
        synchronized(lock) {
            generation++
            val iterator = files.iterator()
            while (iterator.hasNext()) {
                val (name, filter) = iterator.next()
                if (name.startsWith("$path/") || name.startsWith("$path\\")) {
                    bytes -= filter.bytes
                    iterator.remove()
                }
            }
        }
    }

    /** Release all filters after a tree change, explicit rebuild or memory pressure. */
    public fun clear() {
        synchronized(lock) {
            generation++
            files = mutableMapOf()
            bytes = 0
        }
    }

    internal fun begin(query: TextSearchQuery): Lookup? {
        val text = query.query
        if (query.regex || text.length < 3 || (!query.caseSensitive && text.any { it.code > 127 })) return null
        onAccess()
        val keys = IntArray(minOf(text.length - 2, 64)) { hash(text, it) }
        return Lookup(synchronized(lock) { generation }, keys, query.caseSensitive)
    }

    internal inner class Lookup(
        private val revision: Long,
        private val keys: IntArray,
        private val caseSensitive: Boolean,
    ) {
        // A null filter means the file must be read. An empty result means it was ruled out.
        suspend fun read(
            entry: FileEntry,
            load: suspend () -> String?,
        ): String? {
            val filter = synchronized(lock) { files[entry.path] }
            if (filter != null && filter.size == entry.size && filter.modified == entry.lastModified) {
                if ((caseSensitive || filter.ascii) && !keys.all { filter.contains(it) }) return null
                return load()
            }
            val content = load() ?: return null
            // Avoid hashing and allocating for every remaining file after reaching the budget.
            val skip =
                synchronized(lock) {
                    revision != generation || (filter == null && bytes + cost(content) > byteBudget)
                }
            if (skip) return content
            val next = Filter(entry.size, entry.lastModified, content)
            synchronized(lock) {
                if (revision == generation) {
                    bytes -= files.remove(entry.path)?.bytes ?: 0
                    if (bytes + next.bytes <= byteBudget) {
                        files[entry.path] = next
                        bytes += next.bytes
                    }
                }
            }
            return content
        }
    }

    private class Filter(
        val size: Long,
        val modified: Long,
        text: String,
    ) {
        // Between 256 B and 8 KiB per file. Cap the number of small entries as well as payload.
        private val words = LongArray(wordCount(text))
        val bytes = cost(text)
        val ascii = text.all { it.code <= 127 }

        init {
            for (i in 0 until text.length - 2) {
                val key = hash(text, i)
                val word = (key ushr 6) and words.lastIndex
                words[word] = words[word] or (1L shl (key and 63))
            }
        }

        fun contains(key: Int): Boolean = (words[(key ushr 6) and words.lastIndex] and (1L shl (key and 63))) != 0L
    }

    private companion object {
        // Roughly one byte per character, rounded to power-of-two arrays for bit masking.
        fun wordCount(text: String): Int = (text.length / 8).coerceIn(32, 1024).takeHighestOneBit()

        fun cost(text: String): Int = wordCount(text) * Long.SIZE_BYTES + 128

        // Fold ASCII in both modes. Case-sensitive matching may do extra verification, never less.
        fun fold(c: Char): Int = if (c in 'A'..'Z') c.code + 32 else c.code

        fun hash(
            text: String,
            offset: Int,
        ): Int {
            val value = (fold(text[offset]) * 257 + fold(text[offset + 1])) * 257 + fold(text[offset + 2])
            val mixed = value * -1640531527
            return mixed xor (mixed ushr 16)
        }
    }
}
