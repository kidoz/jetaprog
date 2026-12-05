package su.kidoz.jetaprog.common.completion

/**
 * Tracks completion item selection statistics for relevance-based ranking.
 *
 * Records how often and how recently each completion item was accepted, enabling
 * completion to prioritize frequently and recently used items. Similar to IntelliJ's
 * `StatisticsManager`.
 *
 * Entries are keyed by [CompletionItem.usageKey] across one project. At most [MAX_ENTRIES]
 * items are kept, the least recently used being dropped first, so a history saved with the
 * workspace stays small. The class is not thread-safe: confine one instance to the thread
 * that ranks and accepts items.
 *
 * @param now Supplies the current time in milliseconds since the epoch, so that the
 *   recency of a selection can be tested against a fixed clock.
 */
public class CompletionStatistics(
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    /**
     * Entry for a single completion item's statistics.
     */
    public data class StatEntry(
        /**
         * Number of times this item was selected.
         */
        val count: Int = 0,
        /**
         * Timestamp of the last selection (milliseconds since epoch).
         */
        val lastUsed: Long = 0,
    )

    private val stats = HashMap<String, StatEntry>()

    /**
     * Records that a completion item was selected.
     *
     * @param itemKey The item's [CompletionItem.usageKey].
     */
    public fun recordSelection(itemKey: String) {
        val existing = stats[itemKey] ?: StatEntry()
        stats[itemKey] = existing.copy(count = existing.count + 1, lastUsed = now())
        dropLeastRecentlyUsed()
    }

    /**
     * Gets the statistics for a completion item.
     *
     * @param itemKey The item key
     * @return The statistics entry, or null if no data
     */
    public fun getStats(itemKey: String): StatEntry? = stats[itemKey]

    /**
     * Computes a relevance score for an item based on usage statistics.
     *
     * The score combines frequency (how often selected) and recency
     * (how recently selected), with recency having a decay factor. An item accepted
     * at least once always outscores one that never was.
     *
     * @param itemKey The item key
     * @return A score from 0 (never used) to higher values (frequently/recently used)
     */
    public fun computeScore(itemKey: String): Int {
        val entry = getStats(itemKey) ?: return 0
        val ageMs = now() - entry.lastUsed

        // Frequency component (capped at 50)
        val frequencyScore = (entry.count * FREQUENCY_WEIGHT).coerceAtMost(MAX_FREQUENCY_SCORE)

        // Recency component: decays in steps over the first day
        val recencyScore =
            when {
                ageMs < RECENT_THRESHOLD_MS -> RECENT_SCORE

                // Used in last 5 minutes
                ageMs < MEDIUM_THRESHOLD_MS -> MEDIUM_SCORE

                // Used in last hour
                ageMs < OLD_THRESHOLD_MS -> OLD_SCORE

                // Used today
                else -> 0
            }

        return frequencyScore + recencyScore
    }

    /**
     * Creates a [CompletionWeigher] that uses these statistics for sorting.
     *
     * @return A weigher that ranks frequently and recently selected items first
     */
    public fun createWeigher(): CompletionWeigher = StatisticsWeigher(this)

    /**
     * The recorded entries, most recently used first, to be saved with the workspace.
     */
    public fun snapshot(): Map<String, StatEntry> =
        stats.entries
            .sortedByDescending { it.value.lastUsed }
            .associate { it.key to it.value }

    /**
     * Replaces the recorded entries with [entries] restored from a saved workspace, keeping
     * at most [MAX_ENTRIES] of the most recent ones.
     */
    public fun restore(entries: Map<String, StatEntry>) {
        stats.clear()
        entries.entries
            .sortedByDescending { it.value.lastUsed }
            .take(MAX_ENTRIES)
            .forEach { stats[it.key] = it.value }
    }

    /**
     * Clears all statistics.
     */
    public fun clear() {
        stats.clear()
    }

    /**
     * Returns the number of tracked items.
     */
    public val size: Int get() = stats.size

    private fun dropLeastRecentlyUsed() {
        if (stats.size <= MAX_ENTRIES) return
        val oldest = stats.entries.minByOrNull { it.value.lastUsed } ?: return
        stats.remove(oldest.key)
    }

    /**
     * The most items a history keeps.
     */
    public companion object {
        public const val MAX_ENTRIES: Int = 200

        private const val FREQUENCY_WEIGHT = 5
        private const val MAX_FREQUENCY_SCORE = 50
        private const val RECENT_THRESHOLD_MS = 5 * 60 * 1000L // 5 minutes
        private const val MEDIUM_THRESHOLD_MS = 60 * 60 * 1000L // 1 hour
        private const val OLD_THRESHOLD_MS = 24 * 60 * 60 * 1000L // 24 hours
        private const val RECENT_SCORE = 30
        private const val MEDIUM_SCORE = 15
        private const val OLD_SCORE = 5
    }
}

/**
 * The key completion statistics are recorded under: an item's label with its kind, so
 * that a property and a function sharing a name are told apart.
 */
public fun CompletionItem.usageKey(): String = "$label:$kind"

/**
 * A [CompletionWeigher] that uses [CompletionStatistics] for sorting.
 *
 * Items that were recently and frequently selected are ranked higher.
 * Negated so higher scores sort first.
 */
public class StatisticsWeigher(
    private val statistics: CompletionStatistics,
) : CompletionWeigher("statistics", isNegated = true) {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> = statistics.computeScore(item.usageKey())
}
