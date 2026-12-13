package su.kidoz.jetaprog.editor.completion

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionSorter
import su.kidoz.jetaprog.common.completion.CompletionStatistics
import su.kidoz.jetaprog.common.completion.WeighingContext

/**
 * The one ordering every completion list goes through, so that basic and smart completion
 * rank alike: a server's own ranking leads, then how well a name matches the typed prefix,
 * then what the user accepted before, then deprecation, length and name.
 *
 * With nothing typed, names that tie keep the order their provider gave them.
 *
 * @see CompletionSorter.defaultSorter
 */
internal object CompletionRanker {
    /**
     * Orders [items] for the typed [prefix].
     *
     * @param statistics When given, items accepted before rank higher.
     * @param expectedTypeName The type smart completion narrowed to, when known.
     */
    fun rank(
        items: List<CompletionItem>,
        prefix: String,
        statistics: CompletionStatistics?,
        expectedTypeName: String? = null,
        limit: Int = items.size,
    ): List<CompletionItem> =
        CompletionSorter
            .defaultSorter(statistics)
            .top(items, WeighingContext(prefix = prefix, expectedTypeName = expectedTypeName), limit)
}
