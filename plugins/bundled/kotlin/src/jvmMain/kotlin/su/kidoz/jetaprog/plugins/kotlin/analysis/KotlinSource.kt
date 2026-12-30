package su.kidoz.jetaprog.plugins.kotlin.analysis

/** PSI expects LF. Keep the positions of collapsed CRLF pairs so diagnostics still index the editor buffer. */
internal class KotlinSource(
    original: String,
) {
    private val collapsed = mutableListOf<Int>()

    val text: String =
        if ('\r' !in original) {
            original
        } else {
            buildString(original.length) {
                var index = 0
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
        return offset + if (index >= 0) index else -index - 1
    }
}
