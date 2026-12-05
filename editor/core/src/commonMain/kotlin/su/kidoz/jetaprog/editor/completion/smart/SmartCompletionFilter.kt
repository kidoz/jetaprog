package su.kidoz.jetaprog.editor.completion.smart

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionStatistics
import su.kidoz.jetaprog.common.completion.CompletionTypeExtractor
import su.kidoz.jetaprog.editor.completion.CompletionRanker

/**
 * Narrows a completion list to the items whose type fits the position being completed.
 *
 * This runs *after* the normal providers, so the language server still sources and ranks
 * the candidates and smart mode only decides which of them survive. Sourcing separately
 * would throw away the server's semantic knowledge, which is the thing worth keeping.
 */
public object SmartCompletionFilter {
    /**
     * Filters [items] to those compatible with [context], best match first.
     *
     * The type score leads. Items that tie on it follow the ranking every completion list
     * gets: the server's own order, then how well the name matches the typed prefix, then
     * what was accepted before.
     *
     * Returns the input unchanged when no expected type could be inferred, or when nothing
     * matches — an empty popup is worse than an unfiltered one.
     *
     * @param prefix The text typed at the caret.
     * @param statistics When given, items accepted before rank higher among equals.
     * @return The surviving items, and whether any narrowing actually happened.
     */
    public fun apply(
        items: List<CompletionItem>,
        context: ExpectedTypeContext,
        prefix: String = "",
        statistics: CompletionStatistics? = null,
    ): SmartFilterResult {
        val expected = context.expectedType ?: return SmartFilterResult(items, narrowed = false)

        val scored =
            items.mapNotNull { item ->
                val type = typeOf(item) ?: return@mapNotNull null
                val score = context.compatibilityScore(type)
                if (score > 0 || context.isCompatible(type)) item to score else null
            }

        if (scored.isEmpty()) return SmartFilterResult(items, narrowed = false)

        val byRank =
            CompletionRanker.rank(
                scored.map { it.first },
                prefix,
                statistics,
                expectedTypeName = expected.name,
            )
        val rank = HashMap<CompletionItem, Int>(scored.size)
        byRank.forEachIndexed { index, item -> rank[item] = index }

        val ranked =
            scored
                .sortedWith(
                    compareByDescending<Pair<CompletionItem, Int>> { it.second }
                        .thenBy { rank[it.first] ?: scored.size },
                ).map { it.first }

        return SmartFilterResult(ranked, narrowed = true, expectedTypeName = expected.name)
    }

    /**
     * The type an item would contribute if accepted.
     *
     * Prefers explicit [CompletionItem.returnTypeName] / [CompletionItem.typeText] when
     * provided, and falls back to parsing language-server [CompletionItem.detail] strings.
     */
    private fun typeOf(item: CompletionItem): TypeInfo? {
        val raw =
            item.returnTypeName?.takeIf { it.isNotBlank() }
                ?: item.typeText?.takeIf { it.isNotBlank() }
                ?: CompletionTypeExtractor.extractFromDetail(item.detail)
                ?: return null

        val cleaned =
            raw
                .trim()
                .removePrefix("const ")
                .trim()
        if (cleaned.isEmpty()) return null
        return TypeInfo.parse(cleaned)
    }
}

/**
 * Outcome of a smart-completion narrowing pass.
 *
 * @property items The items to show.
 * @property narrowed Whether the list was actually filtered by type.
 * @property expectedTypeName The inferred type, for display in the popup.
 */
public data class SmartFilterResult(
    val items: List<CompletionItem>,
    val narrowed: Boolean,
    val expectedTypeName: String? = null,
)
