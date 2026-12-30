package su.kidoz.jetaprog.plugins.kotlin.analysis

/** PSI uses LF and omits the leading BOM. All public analyzer offsets refer to the original UTF-16 buffer. */
internal class KotlinSource(
    original: String,
) {
    private val bomLength = if (original.startsWith('\uFEFF')) 1 else 0
    private val collapsed = mutableListOf<Int>()

    val text: String =
        if ('\r' !in original) {
            original.substring(bomLength)
        } else {
            buildString(original.length) {
                var index = bomLength
                while (index < original.length) {
                    val char = original[index++]
                    if (char == '\r') {
                        if (original.getOrNull(index) == '\n') {
                            collapsed.add(length)
                            index++
                        }
                        append('\n')
                    } else {
                        append(char)
                    }
                }
            }
        }

    fun originalOffset(offset: Int): Int {
        // Only pairs strictly before this offset contribute an extra character.
        val index = collapsed.binarySearch(offset)
        return bomLength + offset + if (index >= 0) index else -index - 1
    }

    fun normalizedOffset(offset: Int): Int {
        if (offset <= bomLength) return 0
        val raw = offset - bomLength
        // The removed CR of pair i was at collapsed[i] + i after the BOM.
        // Counting it before the LF maps both halves of a pair to the same line end.
        var low = 0
        var high = collapsed.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (collapsed[mid] + mid < raw) low = mid + 1 else high = mid
        }
        return raw - low
    }
}
