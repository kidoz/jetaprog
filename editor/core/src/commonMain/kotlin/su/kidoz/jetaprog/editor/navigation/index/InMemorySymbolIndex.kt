package su.kidoz.jetaprog.editor.navigation.index

import kotlinx.coroutines.ensureActive
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind
import su.kidoz.jetaprog.editor.navigation.SearchScope

/**
 * In-memory implementation of [SymbolIndex].
 *
 * This implementation uses hash maps for O(1) exact lookups and
 * efficient prefix/pattern matching for incremental search.
 *
 * @param prepareRead Populates the requested file or, for a null path, the workspace before a lookup.
 * @param openFilesProvider Returns the currently open file paths; backs the
 *   [SearchScope.OPEN_FILES] scope.
 * @param activeFileProvider Returns the active file path, if any; backs the
 *   [SearchScope.FILE] scope.
 */
public class InMemorySymbolIndex(
    private val openFilesProvider: () -> Set<String> = { emptySet() },
    private val activeFileProvider: () -> String? = { null },
    private val prepareRead: suspend (String?) -> Unit = {},
) : SymbolIndex {
    private val lock = Any()
    private var readers = 0

    // Preparation can suspend. Track the gap between populating a scope and copying out its results.
    private inline fun <T> read(block: () -> T): T {
        synchronized(lock) { readers++ }
        try {
            return block()
        } finally {
            synchronized(lock) { readers-- }
        }
    }

    // Primary storage: file path -> list of symbols
    private var fileToSymbols = mutableMapOf<String, List<IndexedSymbol>>()

    // Secondary index: lowercase name -> list of symbols (for fast name lookup)
    private var nameIndex = mutableMapOf<String, MutableList<IndexedSymbol>>()

    // Listeners for index changes
    private val listeners = mutableListOf<SymbolIndexListener>()

    override val symbolCount: Int
        get() = synchronized(lock) { fileToSymbols.values.sumOf { it.size } }

    override val fileCount: Int
        get() = synchronized(lock) { fileToSymbols.size }

    private suspend fun prepare(scope: SearchScope) {
        when (scope) {
            SearchScope.FILE -> activeFileProvider()?.let { prepareRead(it) }
            SearchScope.OPEN_FILES -> openFilesProvider().forEach { prepareRead(it) }
            else -> prepareRead(null)
        }
    }

    override suspend fun findByName(
        name: String,
        scope: SearchScope,
    ): List<IndexedSymbol> =
        read {
            prepare(scope)
            val lowerName = name.lowercase()
            synchronized(lock) {
                (nameIndex[lowerName]?.toList() ?: emptyList())
                    .filter { it.name.equals(name, ignoreCase = true) }
                    .filter { matchesScope(it, scope) }
            }
        }

    override suspend fun findByPrefix(
        prefix: String,
        scope: SearchScope,
        limit: Int,
    ): List<IndexedSymbol> =
        read {
            if (prefix.isEmpty()) return@read emptyList()

            prepare(scope)
            val lowerPrefix = prefix.lowercase()
            val results = mutableListOf<IndexedSymbol>()

            synchronized(lock) {
                // Search through name index entries that start with the prefix
                for ((key, symbols) in nameIndex) {
                    if (key.startsWith(lowerPrefix)) {
                        for (symbol in symbols.toList()) {
                            if (matchesScope(symbol, scope)) {
                                results.add(symbol)
                                if (results.size >= limit) {
                                    return results
                                }
                            }
                        }
                    }
                }
            }

            results
        }

    override suspend fun findByPattern(
        pattern: String,
        scope: SearchScope,
        limit: Int,
        kinds: Set<NavigationSymbolKind>?,
    ): List<IndexedSymbolMatch> =
        read {
            if (pattern.isEmpty() || limit <= 0) return@read emptyList()

            prepare(scope)
            val matcher = PatternMatcher(pattern)
            val results = mutableListOf<IndexedSymbolMatch>()
            val active = if (scope == SearchScope.FILE) activeFileProvider() else null
            val open = if (scope == SearchScope.OPEN_FILES) openFilesProvider() else null
            // Each list is replaced wholesale. Score a stable snapshot without blocking file publication.
            val snapshot =
                synchronized(lock) {
                    when (scope) {
                        SearchScope.FILE -> listOfNotNull(fileToSymbols[active])
                        SearchScope.OPEN_FILES -> fileToSymbols.filterKeys { it in open.orEmpty() }.values.toList()
                        else -> fileToSymbols.values.toList()
                    }
                }
            val context = kotlinx.coroutines.currentCoroutineContext()
            for (symbols in snapshot) {
                context.ensureActive()
                for (i in symbols.indices) {
                    val symbol = symbols[i]
                    if (kinds != null && symbol.kind !in kinds) continue
                    if (results.size == limit && !matcher.canReach(symbol, results.last().score)) continue
                    val score = matcher.score(symbol.name, symbol.lowerName)
                    if (score < 0) continue
                    if (results.size == limit) {
                        val last = results.last()
                        if (score < last.score || (score == last.score && symbol.name >= last.symbol.name)) continue
                    }
                    val match = IndexedSymbolMatch(symbol, score, emptyList())
                    // Insert after equal names to keep declaration order stable.
                    var index = results.size
                    while (index > 0 && match < results[index - 1]) index--
                    results.add(index, match)
                    if (results.size > limit) results.removeAt(limit)
                }
            }
            results.map { it.copy(matchRanges = checkNotNull(matcher.match(it.symbol.name)).ranges) }
        }

    override suspend fun findByKind(
        kind: NavigationSymbolKind,
        scope: SearchScope,
        limit: Int,
    ): List<IndexedSymbol> =
        read {
            prepare(scope)
            val results = mutableListOf<IndexedSymbol>()

            synchronized(lock) {
                for ((_, symbols) in fileToSymbols) {
                    for (symbol in symbols.toList()) {
                        if (symbol.kind == kind && matchesScope(symbol, scope)) {
                            results.add(symbol)
                            if (results.size >= limit) {
                                return results
                            }
                        }
                    }
                }
            }

            results
        }

    override suspend fun getFileSymbols(filePath: String): List<IndexedSymbol> =
        read {
            prepareRead(filePath)
            synchronized(lock) { fileToSymbols[filePath]?.sortedBy { it.offset }.orEmpty() }
        }

    override suspend fun getIndexedFiles(): List<String> =
        read {
            prepareRead(null)
            synchronized(lock) { fileToSymbols.keys.toList() }
        }

    override fun indexFile(
        filePath: String,
        symbols: List<IndexedSymbol>,
    ) {
        synchronized(lock) {
            // Remove existing symbols for this file first
            removeFileLocked(filePath)

            if (symbols.isEmpty()) return

            // Add to primary storage
            fileToSymbols[filePath] = symbols.toList()

            // Add to name index
            for (symbol in symbols) {
                val lowerName = symbol.lowerName
                nameIndex.getOrPut(lowerName) { mutableListOf() }.add(symbol)
            }

            // Notify listeners
            for (listener in listeners.toList()) {
                listener.onFileIndexed(filePath, symbols.size)
            }
        }
    }

    override fun removeFile(filePath: String) {
        synchronized(lock) {
            removeFileLocked(filePath)
        }
    }

    /** Drop descendants of a removed or replaced directory without preparing the workspace. */
    public fun removeDirectory(path: String) {
        synchronized(lock) {
            fileToSymbols.keys
                .filter {
                    it.startsWith(
                        "$path/",
                    ) || it.startsWith("$path\\")
                }.forEach(::removeFileLocked)
        }
    }

    /** Caller must hold [lock]. */
    private fun removeFileLocked(filePath: String) {
        val symbols = fileToSymbols.remove(filePath) ?: return

        // Remove from name index
        for (symbol in symbols) {
            val lowerName = symbol.lowerName
            nameIndex[lowerName]?.remove(symbol)
            if (nameIndex[lowerName]?.isEmpty() == true) {
                nameIndex.remove(lowerName)
            }
        }

        // Notify listeners
        for (listener in listeners.toList()) {
            listener.onFileRemoved(filePath)
        }
    }

    /** Releases the backing tables only when no lookup is preparing or reading results. */
    public fun clearIfIdle(): Boolean =
        synchronized(lock) {
            if (readers != 0) return false
            clear()
            true
        }

    override fun clear() {
        synchronized(lock) {
            fileToSymbols = mutableMapOf()
            nameIndex = mutableMapOf()

            // Notify listeners
            for (listener in listeners.toList()) {
                listener.onIndexCleared()
            }
        }
    }

    /**
     * Add a listener for index changes.
     */
    public fun addListener(listener: SymbolIndexListener) {
        listeners.add(listener)
    }

    /**
     * Remove a listener.
     */
    public fun removeListener(listener: SymbolIndexListener) {
        listeners.remove(listener)
    }

    private fun matchesScope(
        symbol: IndexedSymbol,
        scope: SearchScope,
    ): Boolean =
        synchronized(lock) {
            when (scope) {
                SearchScope.PROJECT -> true

                SearchScope.ALL_WITH_LIBRARIES -> true

                SearchScope.FILE -> symbol.filePath == activeFileProvider()

                // Single-module project: module scoping degenerates to project.
                SearchScope.MODULE -> true

                SearchScope.OPEN_FILES -> symbol.filePath in openFilesProvider()
            }
        }
}

/**
 * Pattern matching result.
 */
internal data class MatchResult(
    val score: Int,
    val ranges: List<IndexRange>,
)

/**
 * Pattern matcher for symbol search.
 *
 * Supports:
 * - Prefix matching: "MyC" -> "MyClass"
 * - CamelCase matching: "MC" -> "MyClass", "MainController"
 * - Subsequence matching: "mcs" -> "MyClassService"
 * - Case-insensitive matching
 */
internal class PatternMatcher(
    pattern: String,
) {
    private val lowerPattern = pattern.lowercase()
    private val camelPattern = pattern.takeIf { it.all(Char::isUpperCase) }

    fun match(name: String): MatchResult? {
        val ranges = mutableListOf<IndexRange>()
        val score = score(name, name.lowercase(), ranges)
        return if (score < 0) null else MatchResult(score, ranges)
    }

    /** A longer name cannot be exact. Skip it only if even its best score loses. */
    fun canReach(
        symbol: IndexedSymbol,
        minimum: Int,
    ): Boolean =
        symbol.lowerName.length <= lowerPattern.length ||
            maxOf(SCORE_PREFIX, SCORE_SUBSEQUENCE + lowerPattern.length * CONSECUTIVE_BONUS) +
            (MAX_LENGTH_BONUS - symbol.name.length).coerceAtLeast(0) >= minimum

    /** Ranking skips range allocation until the visible page is known. */
    fun score(
        name: String,
        lowerName: String,
        ranges: MutableList<IndexRange>? = null,
    ): Int {
        if (lowerPattern.isEmpty() || lowerName.length < lowerPattern.length) return -1
        val bonus = (MAX_LENGTH_BONUS - name.length).coerceAtLeast(0)
        if (lowerName.startsWith(lowerPattern)) {
            ranges?.add(IndexRange(0, minOf(lowerPattern.length, name.length)))
            return if (lowerName == lowerPattern) SCORE_EXACT else SCORE_PREFIX + bonus
        }
        if (camelPattern != null && subsequence(name, camelPattern, ranges, merge = false)) {
            return SCORE_CAMEL_CASE + bonus
        }
        ranges?.clear()
        if (!subsequence(lowerName, lowerPattern, ranges, merge = true)) return -1
        return SCORE_SUBSEQUENCE + lowerPattern.length * CONSECUTIVE_BONUS + bonus
    }

    private fun subsequence(
        text: String,
        pattern: String,
        ranges: MutableList<IndexRange>?,
        merge: Boolean,
    ): Boolean {
        var next = 0
        var start = -1
        for (c in pattern) {
            val hit = text.indexOf(c, next)
            if (hit < 0) return false
            if (start < 0 || !merge || hit != next) {
                if (start >= 0) ranges?.add(IndexRange(start, next))
                start = hit
            }
            next = hit + 1
        }
        ranges?.add(IndexRange(start, next))
        return true
    }

    private companion object {
        const val SCORE_EXACT = 1000
        const val SCORE_PREFIX = 800
        const val SCORE_CAMEL_CASE = 600
        const val SCORE_SUBSEQUENCE = 400
        const val MAX_LENGTH_BONUS = 50
        const val CONSECUTIVE_BONUS = 5
    }
}
