package su.kidoz.jetaprog.editor.syntax

/**
 * Incrementally tokenizes a document by caching per-line tokens and the
 * lexer state at each line boundary.
 *
 * On every [tokenize] call only the lines that changed — plus any following
 * lines whose entry [LexerState] changed (e.g. after opening a block
 * comment) — are re-lexed; the rest is reused from the cache. This turns the
 * per-keystroke cost from O(document) lexing into O(changed region) lexing
 * plus a compact index over blocks of lines. Shifted coordinates are resolved on access.
 *
 * Instances are not thread-safe; use one per document from a single thread.
 */
public class IncrementalTokenizer(
    private val lexer: Lexer,
) {
    /**
     * A cached line: its exact text (excluding the trailing newline), the
     * offset where it was lexed, its tokens and its outgoing lexer state.
     */
    internal class CachedLine(
        val text: String,
        val start: Int,
        val tokens: List<Token>,
        val endState: LexerState,
    ) {
        // Only line-local, disjoint spans can be searched without revisiting the full list.
        val ordered = tokens.orderedWithin(start, start + text.length)
    }

    private var source = ""
    private var index = IndexedTokens.from(emptyList())
    private val cache: List<CachedLine> get() = index.lines

    /**
     * Tokenizes [content], reusing cached lines where possible.
     */
    public fun tokenize(content: String): TokenList {
        if (cache.isNotEmpty() && source == content) return TokenList(index)
        index = updateSingleLine(content) ?: IndexedTokens.from(updateCache(splitLines(content)))
        source = content
        return TokenList(index)
    }

    /**
     * Drops all cached state, forcing the next [tokenize] to re-lex fully.
     */
    public fun reset() {
        source = ""
        index = IndexedTokens.from(emptyList())
    }

    // Find the last unchanged line boundary. Compare disjoint slices of the
    // document so an edit near EOF doesn't need one string comparison per row.
    private fun changedLine(content: String): Int {
        var low = 0
        var high = cache.size
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            val start = index.start(low)
            if (source.regionMatches(start, content, start, index.start(mid) - start)) low = mid else high = mid
        }
        return low
    }

    private fun updateSingleLine(content: String): IndexedTokens? {
        if (cache.isEmpty()) return null
        val row = changedLine(content)
        val from = index.start(row)
        val end = from + cache[row].text.length
        val nextEnd = end + (content.length - source.length)
        if (nextEnd < from || !source.regionMatches(end, content, nextEnd, source.length - end)) return null
        val replacement = content.substring(from, nextEnd)
        if ('\n' in replacement) return null

        val changed = mutableListOf<CachedLine>()
        var state = cache.getOrNull(row - 1)?.endState ?: LexerState.Initial
        var start = from
        for (i in row until cache.size) {
            val text = if (i == row) replacement else cache[i].text
            val (tokens, next) = lexer.tokenizeLine(text, i, start, state)
            changed.add(CachedLine(text, start, tokens, next))
            if (next == cache[i].endState) break
            state = next
            start += text.length + 1
        }
        return index.replace(row, changed)
    }

    private fun updateCache(newLines: List<String>): List<CachedLine> {
        val oldCache = cache

        // Longest prefix of unchanged lines
        var lineStart = 0
        var prefix = 0
        while (prefix < newLines.size && prefix < oldCache.size && newLines[prefix] == oldCache[prefix].text) {
            lineStart += newLines[prefix].length + 1
            prefix++
        }

        // Longest suffix of unchanged lines, not overlapping the prefix
        var suffix = 0
        while (
            suffix < newLines.size - prefix &&
            suffix < oldCache.size - prefix &&
            newLines[newLines.size - 1 - suffix] == oldCache[oldCache.size - 1 - suffix].text
        ) {
            suffix++
        }

        val result = ArrayList<CachedLine>(newLines.size)
        result.addAll(oldCache.subList(0, prefix))

        var state = oldCache.getOrNull(prefix - 1)?.endState ?: LexerState.Initial
        var index = prefix
        while (index < newLines.size) {
            // Once inside the unchanged suffix, stop re-lexing as soon as the
            // incoming state matches what the cached line was lexed with.
            if (index >= newLines.size - suffix) {
                val oldIndex = index - (newLines.size - oldCache.size)
                val oldEntryState = oldCache.getOrNull(oldIndex - 1)?.endState ?: LexerState.Initial
                if (state == oldEntryState) {
                    result.addAll(oldCache.subList(oldIndex, oldCache.size))
                    return result
                }
            }

            val (tokens, endState) = lexer.tokenizeLine(newLines[index], index, lineStart, state)
            result.add(CachedLine(text = newLines[index], start = lineStart, tokens = tokens, endState = endState))
            lineStart += newLines[index].length + 1
            state = endState
            index++
        }
        return result
    }

    private fun splitLines(content: String): List<String> {
        val lines = ArrayList<String>(cache.size)
        var start = 0
        while (true) {
            val newline = content.indexOf('\n', start)
            val end = if (newline == -1) content.length else newline
            // Typing usually leaves every other line intact. Compare against the buffer
            // directly so those lines need no new strings or backing arrays per keystroke.
            val cached = cache.getOrNull(lines.size)?.text
            if (cached != null && cached.length == end - start &&
                content.regionMatches(start, cached, 0, cached.length)
            ) {
                lines.add(cached)
            } else {
                lines.add(content.substring(start, end))
            }
            if (newline == -1) return lines
            start = newline + 1
        }
    }
}
