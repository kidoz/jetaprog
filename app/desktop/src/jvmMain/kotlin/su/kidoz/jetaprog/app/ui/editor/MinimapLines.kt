package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.ui.graphics.Color
import su.kidoz.jetaprog.editor.syntax.Token
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.TokenType
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxColor
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxTheme
import kotlin.math.max
import kotlin.math.min

/** A stretch of consecutive characters a minimap line paints in one color, counted in columns from the line's start. */
internal data class MinimapRun(
    val column: Int,
    val length: Int,
    val color: Color,
)

/**
 * A diagnostic as the minimap paints it: its characters take [color], and every line it touches
 * leaves a stripe of it in the gutter.
 *
 * @property start First character offset of the diagnostic.
 * @property end Offset past the diagnostic's last character.
 * @property color Color the diagnostic is painted in.
 * @property rank Importance among overlapping marks; the lowest wins.
 */
internal data class MinimapMark(
    val start: Int,
    val end: Int,
    val color: Color,
    val rank: Int = 0,
)

/** Share of a token's color the minimap paints with, the way the minimap shows text dimmer than the editor. */
private const val FOREGROUND_ALPHA = 0.85f

/**
 * What the minimap paints for each line of a document: its non-whitespace characters, in the
 * colors of their tokens, up to [maxColumn] columns. A line is derived the first time it is
 * drawn and kept while the document stands still.
 *
 * @param text The document.
 * @param tokens Tokens of the document.
 * @param theme Source of the token colors.
 * @param marks Diagnostics painted over the tokens, most important first when they overlap.
 * @param maxColumn Columns that fit the minimap; a longer line is cut off there.
 */
internal class MinimapLines(
    private val text: String,
    tokens: TokenList,
    theme: SyntaxTheme,
    marks: List<MinimapMark>,
    val maxColumn: Int,
) {
    private class LineMark(
        val mark: MinimapMark,
        val firstLine: Int,
        val lastLine: Int,
    )

    private val lineStarts: IntArray = lineStartOffsets(text)
    private val tokens: List<Token> = tokens
    private val tokenColors = TokenType.entries.associateWith { paint(theme.styleFor(it).foreground) }
    private val defaultColor = paint(theme.defaultForeground)

    /** The marks in document order, and for each the last line any mark up to it reaches. */
    private val lineMarks: List<LineMark>
    private val furthestLine: IntArray

    private val runs = HashMap<Int, List<MinimapRun>>()

    init {
        val ordered =
            marks
                .sortedBy { it.start }
                .map { mark ->
                    LineMark(
                        mark,
                        lineOfOffset(mark.start),
                        lineOfOffset((mark.end - 1).coerceAtLeast(mark.start)),
                    )
                }
        var furthest = 0
        furthestLine =
            IntArray(ordered.size) { index ->
                furthest = max(furthest, ordered[index].lastLine)
                furthest
            }
        lineMarks = ordered
    }

    /** Lines in the document, an empty last line after a final newline included. */
    val lineCount: Int get() = lineStarts.size

    /** What to paint for [line]. A line past the document paints as the empty last one. */
    fun runs(line: Int): List<MinimapRun> {
        val within = line.coerceIn(0, lineCount - 1)
        return runs.getOrPut(within) { build(within) }
    }

    /**
     * Color of the most important mark touching any line from [fromLine] up to [toLine], or null
     * when none does.
     */
    fun stripe(
        fromLine: Int,
        toLine: Int,
    ): Color? {
        var best: MinimapMark? = null
        var index = firstTouching(fromLine)
        while (index < lineMarks.size && lineMarks[index].firstLine < toLine) {
            val mark = lineMarks[index].mark
            if (best == null || mark.rank < best.rank) best = mark
            index++
        }
        return best?.color
    }

    private fun build(line: Int): List<MinimapRun> {
        val start = lineStarts[line]
        val end = lineEnd(line)
        val touching = ArrayList<MinimapMark>()
        var index = firstTouching(line)
        while (index < lineMarks.size && lineMarks[index].firstLine <= line) {
            touching += lineMarks[index].mark
            index++
        }
        touching.sortBy { it.rank }

        var tokenIndex = firstTokenAt(start)
        val result = ArrayList<MinimapRun>()
        var runColor: Color? = null
        var runColumn = 0
        var runEnd = 0
        var column = 0
        var offset = start
        while (offset < end && column < maxColumn) {
            val character = text[offset]
            val width = columnWidth(character)
            var color: Color? = null
            if (width > 0 && !character.isWhitespace()) {
                while (tokenIndex < tokens.size && tokens[tokenIndex].end <= offset) tokenIndex++
                val token = tokens.getOrNull(tokenIndex)
                val tokenColor = token?.takeIf { it.start <= offset }?.let { tokenColors.getValue(it.type) }
                color = touching.firstOrNull { offset in it.start until it.end }?.color ?: tokenColor ?: defaultColor
            }
            offset++
            if (color == null || color != runColor || runEnd != column) {
                addRun(result, runColor, runColumn, runEnd)
                runColor = color
                runColumn = column
            }
            runEnd = column + width
            column += width
        }
        addRun(result, runColor, runColumn, runEnd)
        return result
    }

    /** Appends the run ending at [end] unless it is blank or was cut away entirely. */
    private fun addRun(
        result: MutableList<MinimapRun>,
        color: Color?,
        column: Int,
        end: Int,
    ) {
        if (color == null) return
        val length = min(end, maxColumn) - column
        if (length > 0) result += MinimapRun(column, length, color)
    }

    /** First token that may cover [offset]: the first to start at or after it, less any that reaches across it. */
    private fun firstTokenAt(offset: Int): Int {
        var low = 0
        var high = tokens.size
        while (low < high) {
            val middle = (low + high) / 2
            if (tokens[middle].start < offset) low = middle + 1 else high = middle
        }
        var index = low
        while (index > 0 && tokens[index - 1].end > offset) index--
        return index
    }

    /** First mark that touches [line] or a later one. */
    private fun firstTouching(line: Int): Int {
        var low = 0
        var high = lineMarks.size
        while (low < high) {
            val middle = (low + high) / 2
            if (furthestLine[middle] < line) low = middle + 1 else high = middle
        }
        return low
    }

    private fun lineEnd(line: Int): Int = lineStarts.getOrElse(line + 1) { text.length }

    private fun lineOfOffset(offset: Int): Int {
        val found = lineStarts.binarySearch(offset.coerceIn(0, text.length))
        return if (found >= 0) found else -found - 2
    }

    private fun paint(color: SyntaxColor): Color = color.toComposeColor().copy(alpha = FOREGROUND_ALPHA)

    private fun lineStartOffsets(text: String): IntArray {
        var count = 1
        for (character in text) if (character == '\n') count++
        val starts = IntArray(count)
        var index = 1
        for (offset in text.indices) {
            if (text[offset] == '\n') starts[index++] = offset + 1
        }
        return starts
    }
}

/** Columns a character takes in the editor: two for the full-width scripts, none for the low half of a pair. */
private fun columnWidth(character: Char): Int =
    when {
        character.isLowSurrogate() -> 0
        isFullWidth(character) -> 2
        else -> 1
    }

private fun isFullWidth(character: Char): Boolean =
    character.code in 0x1100..0x115F ||
        character.code in 0x2E80..0xA4CF ||
        character.code in 0xAC00..0xD7A3 ||
        character.code in 0xF900..0xFAFF ||
        character.code in 0xFE30..0xFE4F ||
        character.code in 0xFF00..0xFF60 ||
        character.code in 0xFFE0..0xFFE6
