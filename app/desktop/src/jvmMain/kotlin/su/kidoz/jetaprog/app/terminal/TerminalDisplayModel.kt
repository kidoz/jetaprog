package su.kidoz.jetaprog.app.terminal

import su.kidoz.jetaprog.app.OutputHistory

/**
 * RGB color used by a terminal cell style.
 *
 * Components use the inclusive `0..255` range.
 */
public data class TerminalColor(
    val red: Int,
    val green: Int,
    val blue: Int,
)

/**
 * Visual attributes applied to terminal cells.
 */
public data class TerminalCellStyle(
    val foreground: TerminalColor? = null,
    val background: TerminalColor? = null,
    val isBold: Boolean = false,
    val isDim: Boolean = false,
    val isItalic: Boolean = false,
    val isUnderlined: Boolean = false,
    val isInverse: Boolean = false,
    val isStrikethrough: Boolean = false,
)

/**
 * Consecutive terminal cells that share styling and hyperlink metadata.
 */
public data class TerminalStyledSegment(
    val text: String,
    val cellStart: Int,
    val cellWidth: Int,
    val style: TerminalCellStyle,
    val hyperlink: String? = null,
)

/**
 * Render-ready terminal row with its plain-text representation.
 */
public data class TerminalStyledLine(
    val plainText: String,
    val segments: List<TerminalStyledSegment>,
    /** Shell directory at the time of writing, retaining the authority of OSC 7 file URIs. */
    val directory: String? = null,
    /** True when a printable character overflowed the preceding grid row. */
    val wrapped: Boolean = false,
)

/** A snapshot shares immutable scrollback and materializes plain text only on demand. */
internal class TerminalLines(
    val history: OutputHistory<TerminalStyledLine>,
    private val screen: List<TerminalStyledLine>,
) : AbstractList<TerminalStyledLine>(),
    RandomAccess {
    override val size: Int = history.size + screen.size

    override fun get(index: Int): TerminalStyledLine =
        if (index < history.size) history[index] else screen[index - history.size]

    val plainText: List<String> = PlainText(this)

    // StateFlow compares each new tab with the previous one. In-place updates share
    // all history, so only the editable rows can differ. Keep normal List equality.
    override fun equals(other: Any?): Boolean =
        if (other is TerminalLines && history === other.history) screen == other.screen else super.equals(other)

    override fun hashCode(): Int = super.hashCode()

    private class PlainText(
        val frame: TerminalLines,
    ) : AbstractList<String>(),
        RandomAccess {
        override val size: Int get() = frame.size

        override fun get(index: Int): String = frame[index].plainText

        override fun equals(other: Any?): Boolean {
            if (other !is PlainText || frame.history !== other.frame.history) return super.equals(other)
            return size == other.size && (frame.history.size until size).all { this[it] == other[it] }
        }

        override fun hashCode(): Int = super.hashCode()
    }
}

/** The original line numbers survive filtering and eviction, including repeated identical text. */
internal class TerminalRows(
    val source: List<TerminalStyledLine>,
    val matches: IntArray? = null,
    val size: Int = source.size,
) {
    val firstLine = (source as? TerminalLines)?.history?.firstLine ?: 0L

    operator fun get(index: Int): TerminalStyledLine = source[matches?.get(index) ?: index]

    fun lineId(index: Int): Long = firstLine + (matches?.get(index) ?: index)
}

/**
 * Each panel owns a filter for its current query. Reuse matches only for overlapping
 * immutable history. The cursor and any other editable screen rows are always rescanned.
 */
internal class TerminalRowFilter(
    private val query: String,
) {
    private var previous: TerminalRows? = null

    fun apply(lines: List<TerminalStyledLine>): TerminalRows {
        if (query.isEmpty()) return TerminalRows(lines)
        val old = previous
        if (old?.source === lines) return old
        val history = (lines as? TerminalLines)?.history
        val prior = (old?.source as? TerminalLines)?.history
        val matches = IntArray(lines.size)
        var count = 0
        var start = 0
        if (history != null && prior != null && history.isNotEmpty()) {
            val dropped = history.firstLine - prior.firstLine
            if (dropped in 0L until prior.size.toLong() && history.first() === prior[dropped.toInt()]) {
                start = prior.size - dropped.toInt()
                for (i in 0 until old.size) {
                    val index = requireNotNull(old.matches)[i] - dropped.toInt()
                    if (index >= start) break
                    if (index >= 0) matches[count++] = index
                }
            }
        }
        for (index in start until lines.size) {
            if (lines[index].plainText.contains(query, ignoreCase = true)) matches[count++] = index
        }
        return TerminalRows(lines, matches, count).also { previous = it }
    }
}
