package su.kidoz.jetaprog.editor.completion

import su.kidoz.jetaprog.common.completion.CompletionItem
import su.kidoz.jetaprog.common.completion.CompletionStatistics

/**
 * Controller for managing code completion logic.
 *
 * Handles filtering, fuzzy matching, and ranking of completion items.
 *
 * @param statistics When given, items the user accepted before rank higher.
 */
public class CompletionController(
    private val config: CompletionConfig = CompletionConfig(),
    private val statistics: CompletionStatistics? = null,
) {
    /**
     * Check if a character should trigger completion.
     */
    public fun shouldTrigger(char: Char): Boolean = config.enabled && char in config.triggerCharacters

    /**
     * Check if the current prefix should auto-trigger completion.
     */
    public fun shouldAutoTrigger(prefix: String): Boolean =
        config.enabled &&
            prefix.length >= config.minTriggerLength &&
            prefix.all { it.isLetterOrDigit() || it == '_' }

    /**
     * Filter and rank completion items based on typed text.
     *
     * The whole list is ranked, not just the provider's first page, so that a preselected
     * or previously accepted item surfaces even when the provider listed it late.
     *
     * @param items The full list of completion items
     * @param filterText The text typed after triggering completion
     * @return The matching items, ranked; at most [CompletionConfig.maxDisplayItems] of them
     */
    public fun filterItems(
        items: List<CompletionItem>,
        filterText: String,
    ): List<CompletionItem> {
        val matched =
            if (filterText.isEmpty()) {
                items
            } else {
                val lowerFilter = filterText.lowercase()
                items.filter { calculateMatchScore(it, lowerFilter) > 0 }
            }

        return rankItems(matched, filterText).take(config.maxDisplayItems)
    }

    /**
     * Orders every one of [items] for the typed [filterText], dropping and capping none.
     *
     * @param items Completion items a provider already narrowed to what may be shown
     * @param filterText The text typed after triggering completion
     * @return The same items, ranked
     */
    public fun rankItems(
        items: List<CompletionItem>,
        filterText: String,
    ): List<CompletionItem> = CompletionRanker.rank(items, filterText, statistics)

    /**
     * Calculate a match score for an item against the filter text.
     *
     * @return Score > 0 if matches, 0 if no match. Higher is better.
     */
    private fun calculateMatchScore(
        item: CompletionItem,
        lowerFilter: String,
    ): Int {
        val lowerLabel = item.filterText.lowercase()

        // Exact prefix match - highest score
        if (lowerLabel.startsWith(lowerFilter)) {
            return 1000 + (100 - lowerLabel.length)
        }

        // Contains match
        if (lowerLabel.contains(lowerFilter)) {
            return 500 + (100 - lowerLabel.indexOf(lowerFilter))
        }

        // Fuzzy match (camelCase/snake_case aware)
        if (matchesFuzzy(lowerLabel, lowerFilter)) {
            return 100
        }

        // Fuzzy match on label (not filter text)
        if (matchesFuzzy(item.label.lowercase(), lowerFilter)) {
            return 50
        }

        return 0
    }

    /**
     * Simple fuzzy matching that supports camelCase and snake_case patterns.
     *
     * For example: "fmw" matches "fillMaxWidth", "gp" matches "get_property"
     */
    private fun matchesFuzzy(
        text: String,
        pattern: String,
    ): Boolean {
        var patternIdx = 0
        var prevWasSeparator = true

        for (char in text) {
            if (patternIdx >= pattern.length) break

            val isMatchingChar = char.equals(pattern[patternIdx], ignoreCase = true)
            val isCamelCaseBoundary = char.isUpperCase() && prevWasSeparator.not()
            val isWordBoundary = char == '_' || char == '-'

            if (isMatchingChar && (prevWasSeparator || isCamelCaseBoundary || patternIdx == 0)) {
                patternIdx++
            } else if (isMatchingChar) {
                patternIdx++
            }

            prevWasSeparator = isWordBoundary || char.isWhitespace()
        }

        return patternIdx == pattern.length
    }

    /**
     * Get the replacement range for applying a completion.
     *
     * @param content The document content
     * @param cursorOffset The cursor offset in the content
     * @param includeSuffix Whether the part of the word after the caret is replaced too
     * (Tab), or kept (Enter or click)
     * @return The start and end offsets of the word to replace
     */
    public fun getReplacementRange(
        content: String,
        cursorOffset: Int,
        includeSuffix: Boolean = true,
    ): Pair<Int, Int> {
        // Find word start
        var start = cursorOffset
        while (start > 0 && isIdentifierChar(content[start - 1])) {
            start--
        }

        // Find word end
        var end = cursorOffset
        while (includeSuffix && end < content.length && isIdentifierChar(content[end])) {
            end++
        }

        return start to end
    }

    private fun isIdentifierChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_'

    /**
     * Extract the prefix at cursor position for filtering.
     *
     * @param content The document content
     * @param cursorOffset The cursor offset in the content
     * @return The identifier prefix at cursor
     */
    public fun extractPrefix(
        content: String,
        cursorOffset: Int,
    ): String {
        var start = cursorOffset
        while (start > 0 && isIdentifierChar(content[start - 1])) {
            start--
        }
        return content.substring(start, cursorOffset)
    }
}
