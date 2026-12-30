package su.kidoz.jetaprog.common.text

/** Maps UTF-16 offsets and zero-based positions in one immutable buffer, including mixed line endings. */
public class TextLineIndex(
    private val text: String,
) {
    private val starts: IntArray

    init {
        fun endsLine(i: Int): Boolean = text[i] == '\n' || (text[i] == '\r' && text.getOrNull(i + 1) != '\n')

        starts = IntArray(1 + text.indices.count { endsLine(it) })
        var line = 1
        for (i in text.indices) {
            if (endsLine(i)) starts[line++] = i + 1
        }
    }

    /** Out-of-range lines clamp to the start or end of the buffer. */
    public fun lineStart(line: Int): Int = starts.getOrElse(line) { if (line < 0) 0 else text.length }

    private fun lineEnd(line: Int): Int {
        if (line == starts.lastIndex) return text.length
        val last = starts[line + 1] - 1
        return if (text[last] == '\n' && text.getOrNull(last - 1) == '\r') last - 1 else last
    }

    /** A column beyond the line stops before its separator. */
    public fun offsetAt(position: TextPosition): Int {
        val line = position.line
        if (line >= starts.size) return text.length
        val start = starts[line]
        return start + position.column.coerceAtMost(lineEnd(line) - start)
    }

    /** Both characters of CRLF belong to the preceding line's end position. */
    public fun positionAt(offset: Int): TextPosition {
        val safe = offset.coerceIn(0, text.length)
        val index = starts.binarySearch(safe)
        val line = if (index >= 0) index else -index - 2
        return TextPosition(line, safe.coerceAtMost(lineEnd(line)) - starts[line])
    }
}
