package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList

/** Locate visible tokens without scanning the full lexer output for every page. */
internal class EditorSyntaxTokens(
    private val tokens: TokenList,
) {
    // Layered or stale tokens may overlap or arrive out of order. Preserve their paint order.
    private val ordered =
        run {
            var previousEnd = 0
            for (token in tokens) {
                if (token.start < previousEnd || token.end < token.start) return@run false
                previousEnd = token.end
            }
            true
        }

    fun intersecting(range: IntRange): List<Token> {
        if (range.isEmpty()) return emptyList()
        if (!ordered) return tokens.filter { it.end > range.first && it.start <= range.last }
        val from = lowerBound { it.end > range.first }
        val to = lowerBound { it.start > range.last }
        return tokens.subList(from, to)
    }

    private inline fun lowerBound(matches: (Token) -> Boolean): Int {
        var left = 0
        var right = tokens.size
        while (left < right) {
            val mid = (left + right) ushr 1
            if (matches(tokens[mid])) right = mid else left = mid + 1
        }
        return left
    }
}
