package su.kidoz.jetaprog.common.completion

/**
 * Context provided to weighers for evaluating completion items.
 *
 * Contains information about the current completion session,
 * including the prefix, position, and document context.
 */
public data class WeighingContext(
    /**
     * The current prefix being typed by the user.
     */
    val prefix: String,
    /**
     * The language ID of the document.
     */
    val languageId: String = "",
    /**
     * The file path of the document.
     */
    val filePath: String = "",
    /**
     * The line number where completion was triggered (0-based).
     */
    val line: Int = 0,
    /**
     * The column where completion was triggered (0-based).
     */
    val column: Int = 0,
    /**
     * The mode of completion (basic, smart, statement).
     */
    val completionMode: CompletionMode = CompletionMode.Basic,
    /**
     * The expected type at the completion position, if known.
     */
    val expectedTypeName: String? = null,
)

/**
 * Completion modes, following IntelliJ's CompletionType.
 */
public enum class CompletionMode {
    /**
     * Basic completion -- all visible identifiers.
     */
    Basic,

    /**
     * Smart completion -- filtered by expected type.
     */
    Smart,

    /**
     * Statement completion -- completes the current statement.
     */
    Statement,
}

/**
 * A weigher that evaluates completion items and returns a comparable score.
 *
 * Weighers are organized in a pipeline (chain). Items are compared by the
 * first weigher; if equal, the second weigher breaks the tie, and so on.
 *
 * Lower values are "better" (sorted first) unless [isNegated] is true.
 *
 * Inspired by IntelliJ's `LookupElementWeigher`.
 */
public abstract class CompletionWeigher(
    /**
     * Unique identifier for this weigher, used for positioning in the pipeline.
     */
    public val id: String,
    /**
     * If true, the sort order is inverted (higher values sorted first).
     */
    public val isNegated: Boolean = false,
    /**
     * If true, the weigher is re-evaluated when the prefix changes.
     */
    public val isPrefixDependent: Boolean = false,
) {
    /**
     * Evaluates a completion item and returns a comparable weight.
     *
     * @param item The completion item to evaluate
     * @param context The weighing context
     * @return A comparable value representing the item's weight
     */
    public abstract fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*>
}

/**
 * A completion sorter that maintains an ordered pipeline of weighers.
 *
 * Items are compared by the first weigher in the pipeline. If equal,
 * the next weigher breaks the tie, and so on. This produces a total
 * ordering of completion items; items that tie all the way keep their incoming order.
 *
 * The sorter is immutable -- modification methods return new instances.
 *
 * Inspired by IntelliJ's `CompletionSorterImpl`.
 */
public class CompletionSorter private constructor(
    private val weighers: List<CompletionWeigher>,
) {
    /**
     * Returns a new sorter with additional weighers inserted before the named anchor.
     *
     * @param anchorId The ID of the weigher to insert before
     * @param newWeighers The weighers to insert
     * @return A new sorter with the weighers inserted
     */
    public fun weighBefore(
        anchorId: String,
        vararg newWeighers: CompletionWeigher,
    ): CompletionSorter {
        val index = weighers.indexOfFirst { it.id == anchorId }
        if (index < 0) return CompletionSorter(weighers + newWeighers.toList())
        val result = weighers.toMutableList()
        result.addAll(index, newWeighers.toList())
        return CompletionSorter(result)
    }

    /**
     * Returns a new sorter with additional weighers inserted after the named anchor.
     *
     * @param anchorId The ID of the weigher to insert after
     * @param newWeighers The weighers to insert
     * @return A new sorter with the weighers inserted
     */
    public fun weighAfter(
        anchorId: String,
        vararg newWeighers: CompletionWeigher,
    ): CompletionSorter {
        val index = weighers.indexOfFirst { it.id == anchorId }
        if (index < 0) return CompletionSorter(weighers + newWeighers.toList())
        val result = weighers.toMutableList()
        result.addAll(index + 1, newWeighers.toList())
        return CompletionSorter(result)
    }

    /**
     * Returns a new sorter with an additional weigher appended at the end.
     *
     * @param weigher The weigher to append
     * @return A new sorter with the weigher appended
     */
    public fun weigh(weigher: CompletionWeigher): CompletionSorter = CompletionSorter(weighers + weigher)

    /**
     * Sorts completion items according to the weigher pipeline.
     *
     * @param items The items to sort
     * @param context The weighing context
     * @return A new list sorted by the pipeline
     */
    public fun sort(
        items: List<CompletionItem>,
        context: WeighingContext,
    ): List<CompletionItem> = top(items, context, items.size)

    /**
     * Returns the first [limit] results of [sort] in the same stable order.
     * Every provider item competes for a slot, including late preselected items.
     */
    public fun top(
        items: List<CompletionItem>,
        context: WeighingContext,
        limit: Int,
    ): List<CompletionItem> {
        require(limit >= 0)
        if (limit == 0) return emptyList()
        if (items.size <= 1 || weighers.isEmpty()) return items.take(limit)

        // Every weight is computed once, up front. Comparing slots keeps the sort cheap
        // for a long list, where a lookup per comparison would hash whole items.
        val weights: List<List<Comparable<*>>> =
            weighers.map { weigher ->
                items.map { item -> weigher.weigh(item, context) }
            }

        if (limit >= items.size) {
            return items.indices.sortedWith { a, b -> compareAt(weights, a, b) }.map(items::get)
        }

        // Keep the worst retained item at the root of a max heap. The input
        // index breaks ties because the heap itself does not preserve order.
        fun compare(
            a: Int,
            b: Int,
        ): Int {
            val order = compareAt(weights, a, b)
            return if (order != 0) order else a.compareTo(b)
        }

        val best = IntArray(limit) { it }

        fun siftDown(start: Int) {
            var parent = start
            while (parent < limit / 2) {
                val left = parent * 2 + 1
                val right = left + 1
                val child = if (right < limit && compare(best[right], best[left]) > 0) right else left
                if (compare(best[parent], best[child]) >= 0) break
                val saved = best[parent]
                best[parent] = best[child]
                best[child] = saved
                parent = child
            }
        }

        for (i in limit / 2 - 1 downTo 0) siftDown(i)
        for (i in limit until items.size) {
            if (compare(i, best[0]) < 0) {
                best[0] = i
                siftDown(0)
            }
        }
        return best.sortedWith(::compare).map(items::get)
    }

    /**
     * Returns the list of weighers in this pipeline.
     */
    public fun getWeighers(): List<CompletionWeigher> = weighers.toList()

    @Suppress("UNCHECKED_CAST")
    private fun compareAt(
        weights: List<List<Comparable<*>>>,
        a: Int,
        b: Int,
    ): Int {
        for (i in weighers.indices) {
            val cmp = (weights[i][a] as Comparable<Any>).compareTo(weights[i][b] as Any)
            if (cmp != 0) return if (weighers[i].isNegated) -cmp else cmp
        }
        return 0
    }

    public companion object {
        /**
         * Creates an empty sorter with no weighers.
         */
        public fun empty(): CompletionSorter = CompletionSorter(emptyList())

        /**
         * Creates the default sorter pipeline with the standard weighers.
         *
         * Each weigher breaks the ties of the ones before it, in this order: `preselect`,
         * `priority`, `serverRank`, `startMatch`, `prefix`, `statistics` (when [statistics]
         * is given), `expectedType`, `proximity`, `deprecation`, `length`, `label`.
         *
         * @param statistics When given, items accepted before rank higher.
         */
        public fun defaultSorter(statistics: CompletionStatistics? = null): CompletionSorter {
            val sorter =
                CompletionSorter(
                    listOf(
                        PreselectWeigher(),
                        PriorityWeigher(),
                        ServerRankWeigher(),
                        PreferStartMatchWeigher(),
                        PrefixMatchingWeigher(),
                        PreferExactTypeWeigher(),
                        ProximityWeigher(),
                        DeprecationWeigher(),
                        LengthWeigher(),
                        LabelWeigher(),
                    ),
                )
            return if (statistics == null) sorter else sorter.weighAfter("prefix", statistics.createWeigher())
        }
    }
}

// ============================================================================
// Built-in Weighers
// ============================================================================

/**
 * Keeps an item a server flagged as [CompletionItem.preselect] ahead of the rest.
 */
public class PreselectWeigher : CompletionWeigher("preselect", isNegated = true) {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> = item.preselect
}

/**
 * Weighs by explicit priority (higher priority = sorted first).
 */
public class PriorityWeigher : CompletionWeigher("priority", isNegated = true) {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> = item.priority
}

/**
 * Keeps the order a language server reported in [CompletionItem.sortText].
 *
 * That ranking is semantic - the server knows the types in scope - so where it exists
 * it must win. Items without one (in-process providers) follow the server-ranked ones
 * and keep their own order, rather than being sorted by label against the server's keys.
 */
public class ServerRankWeigher : CompletionWeigher("serverRank") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> = item.sortText ?: UNRANKED

    private companion object {
        /** Sorts after every rank a server sends. */
        const val UNRANKED = "\uFFFF"
    }
}

/**
 * Prefers items where the match starts at the beginning of the label.
 */
public class PreferStartMatchWeigher : CompletionWeigher("startMatch") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> {
        if (context.prefix.isEmpty()) return 0
        val label = item.filterText.ifEmpty { item.label }
        return if (label.startsWith(context.prefix, ignoreCase = true)) 0 else 1
    }
}

/**
 * Weighs by prefix matching quality (exact > prefix > contains > scattered).
 *
 * A name containing the typed text as one stretch outranks one that only spells it
 * out across camel humps, which is how completion always told them apart.
 */
public class PrefixMatchingWeigher : CompletionWeigher("prefix") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> {
        if (context.prefix.isEmpty()) return 0
        val label = item.filterText.ifEmpty { item.label }
        val prefix = context.prefix
        return when {
            label.equals(prefix, ignoreCase = true) -> 0

            // exact match
            label.startsWith(prefix, ignoreCase = true) -> 1

            // prefix match
            label.contains(prefix, ignoreCase = true) -> 2

            // contains match
            matchesScattered(label, prefix) -> 3

            // letters of the prefix in order, with gaps
            else -> 4 // no match
        }
    }

    private fun matchesScattered(
        label: String,
        prefix: String,
    ): Boolean {
        var pi = 0
        for (ch in label) {
            if (pi < prefix.length && ch.equals(prefix[pi], ignoreCase = true)) {
                pi++
            }
        }
        return pi == prefix.length
    }
}

/**
 * Prefers items matching the expected type (for smart completion).
 */
public class PreferExactTypeWeigher : CompletionWeigher("expectedType") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> {
        val expected = context.expectedTypeName ?: return 1
        val returnType = item.returnTypeName ?: return 2
        return when {
            returnType == expected -> 0

            // exact type match
            else -> 1 // not matching
        }
    }
}

/**
 * Prefers items from closer scopes (local > member > inherited > global).
 */
public class ProximityWeigher : CompletionWeigher("proximity") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> =
        when (item.source) {
            CompletionSource.LocalIndex -> 0
            CompletionSource.Plugin -> 1
            CompletionSource.Keywords -> 2
            CompletionSource.Lsp -> 3
            CompletionSource.Templates -> 4
            CompletionSource.PostfixTemplates -> 5
            CompletionSource.FilePaths -> 6
            CompletionSource.Unknown -> 7
        }
}

/**
 * Penalizes deprecated items.
 */
public class DeprecationWeigher : CompletionWeigher("deprecation") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> = if ("deprecated" in item.tags) 1 else 0
}

/**
 * Prefers shorter names when all else is equal.
 *
 * Only breaks ties once something was typed. With no prefix, items that tie keep the
 * order their provider gave them.
 */
public class LengthWeigher : CompletionWeigher("length") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> =
        if (context.prefix.isEmpty()) {
            0
        } else {
            item.label.length
        }
}

/**
 * Orders equal items by name, once something was typed; see [LengthWeigher] for why an
 * empty prefix leaves the order alone.
 */
public class LabelWeigher : CompletionWeigher("label") {
    override fun weigh(
        item: CompletionItem,
        context: WeighingContext,
    ): Comparable<*> =
        if (context.prefix.isEmpty()) {
            ""
        } else {
            item.label
        }
}
