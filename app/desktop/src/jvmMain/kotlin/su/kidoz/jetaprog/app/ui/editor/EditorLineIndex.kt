package su.kidoz.jetaprog.app.ui.editor

import su.kidoz.jetaprog.common.text.TextPosition

/** Shared by the editor and minimap for the lifetime of one immutable buffer. */
internal class EditorLineIndex(
    val text: String,
) {
    private val starts: IntArray
    val lineCount: Int get() = starts.size

    // The gutter follows String.lines(), while editor positions advance only on LF.
    val displayLineCount: Int

    init {
        var count = 1
        var bareReturns = 0
        for (i in text.indices) {
            when (text[i]) {
                '\n' -> count++
                '\r' -> if (text.getOrNull(i + 1) != '\n') bareReturns++
            }
        }
        displayLineCount = count + bareReturns
        starts = IntArray(count)
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') starts[line++] = i + 1
        }
    }

    fun start(line: Int): Int = starts.getOrElse(line) { text.length }

    fun lineOfOffset(offset: Int): Int {
        val found = starts.binarySearch(offset.coerceIn(0, text.length))
        return if (found >= 0) found else -found - 2
    }

    private fun end(line: Int): Int {
        if (line == starts.lastIndex) return text.length
        val newline = starts[line + 1] - 1
        return if (newline > starts[line] && text[newline - 1] == '\r') newline - 1 else newline
    }

    fun offset(position: TextPosition): Int {
        if (displayLineCount != lineCount) return positionToOffset(text, position)
        val line = position.line.coerceAtLeast(0)
        if (line >= lineCount) return text.length
        val first = starts[line]
        return first + position.column.coerceIn(0, end(line) - first)
    }

    fun position(offset: Int): TextPosition {
        if (displayLineCount != lineCount) return offsetToPosition(text, offset)
        val line = lineOfOffset(offset)
        return TextPosition(line, offset.coerceIn(starts[line], end(line)) - starts[line])
    }
}
