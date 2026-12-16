package su.kidoz.jetaprog.editor.editing

/**
 * Whole source lines touched by a selection, or the caret line for an empty selection.
 * A selection ending at column zero excludes that last line. Offsets are in [text].
 */
public class SelectedLines(
    internal val text: String,
    anchor: Int,
    caret: Int,
) {
    internal val anchor = anchor.coerceIn(0, text.length)
    internal val caret = caret.coerceIn(0, text.length)
    private val breaks = charArrayOf('\r', '\n')

    /** First offset of the first affected line. */
    public val start: Int = lineStart(minOf(this.anchor, this.caret))

    private val last = maxOf(this.anchor, this.caret) - if (this.anchor == this.caret) 0 else 1
    private val separator = text.indexOfAny(breaks, last)

    /** Exclusive end, including the last affected line's separator when present. */
    public val end: Int =
        when {
            separator < 0 -> text.length
            text.startsWith("\r\n", separator) -> separator + 2
            else -> separator + 1
        }

    private fun lineStart(offset: Int): Int {
        val before = if (text.startsWith("\r\n", offset - 1)) offset - 2 else offset - 1
        return text.lastIndexOfAny(breaks, before) + 1
    }

    private val previousEnd: Int
        get() = start - if (text.startsWith("\r\n", start - 2)) 2 else 1

    /** All offsets exchanged by a move, including the neighboring line, or null at a boundary. */
    public fun moveRange(up: Boolean): IntRange? =
        when {
            start == text.length -> null
            up && start > 0 -> lineStart(previousEnd) until end
            !up && end < text.length -> start until SelectedLines(text, end, end).end
            else -> null
        }

    /** Delete the block, keeping the caret on the surviving line at column zero. */
    public fun delete(): EditResult {
        if (separator >= 0 || start == 0) return EditResult(text.removeRange(start, end), start)
        return EditResult(text.take(previousEnd), lineStart(previousEnd))
    }

    /** Duplicate the exact block and move the original directed selection onto the copy. */
    public fun duplicate(): EditResult {
        val block = text.substring(start, end)
        val insertion = if (separator >= 0) block else lastSeparator() + block
        return EditResult(
            text.replaceRange(end, end, insertion),
            anchor + insertion.length,
            caret + insertion.length,
        )
    }

    private fun lastSeparator(): String {
        val previous = text.lastIndexOfAny(breaks)
        return when {
            previous < 0 -> "\n"
            text.startsWith("\r\n", previous - 1) -> "\r\n"
            else -> text[previous].toString()
        }
    }
}
