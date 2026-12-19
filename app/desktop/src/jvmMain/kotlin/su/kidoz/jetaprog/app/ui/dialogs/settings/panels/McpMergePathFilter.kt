package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

/** Returns literal spans in the displayed path, or null if the filter excludes the file. */
internal class McpMergePathFilter(
    input: String,
) {
    private val query = input.replace('\\', '/')
    private val pattern =
        if ('*' in query || '?' in query) query.split('/').map { it.codePoints().toArray() } else null

    fun match(path: String): List<IntRange>? {
        val normalized = path.replace('\\', '/')
        val mask = pattern ?: return plain(normalized)
        val start = if (mask.size == 1) normalized.lastIndexOf('/') + 1 else 0
        val parts = normalized.substring(start).split('/')
        val names = parts.map { it.codePoints().toArray() }
        val offsets = parts.runningFold(start) { offset, part -> offset + part.length + 1 }
        val segments =
            align(mask.size, names.size, { mask[it].isGlobStar() }) { token, part ->
                matchName(mask[token], names[part]) != null
            } ?: return null

        return buildList {
            segments.forEachIndexed { token, part ->
                if (part < 0) return@forEachIndexed
                val name = names[part]
                val positions = checkNotNull(matchName(mask[token], name))
                // Wildcards count Unicode code points. Compose styles use UTF-16 offsets.
                val columns = name.runningFold(offsets[part]) { column, point -> column + Character.charCount(point) }
                var index = 0
                while (index < positions.size) {
                    if (mask[token][index] == '*'.code || mask[token][index] == '?'.code) {
                        index++
                        continue
                    }
                    val first = index++
                    while (index < positions.size && mask[token][index] != '*'.code && mask[token][index] != '?'.code) {
                        index++
                    }
                    add(columns[positions[first]] until columns[positions[index - 1] + 1])
                }
            }
        }
    }

    private fun plain(path: String): List<IntRange>? {
        if (query.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var start = path.indexOf(query, ignoreCase = true)
        while (start >= 0) {
            ranges += start until start + query.length
            start = path.indexOf(query, start + query.length, ignoreCase = true)
        }
        return ranges.takeIf { it.isNotEmpty() }
    }

    private fun IntArray.isGlobStar(): Boolean = size == 2 && this[0] == '*'.code && this[1] == '*'.code

    private fun matchName(
        mask: IntArray,
        name: IntArray,
    ): IntArray? =
        align(mask.size, name.size, { mask[it] == '*'.code }) { token, column ->
            val literal = mask[token]
            literal == '?'.code || literal == name[column] || fold(literal) == fold(name[column])
        }

    private fun fold(point: Int): Int = Character.toLowerCase(Character.toUpperCase(point))
}

// The same algorithm handles ** between directories and * inside one name. Retry only
// the most recent star so repeated wildcards cannot cause exponential backtracking.
private inline fun align(
    tokens: Int,
    size: Int,
    star: (Int) -> Boolean,
    matches: (Int, Int) -> Boolean,
): IntArray? {
    val positions = IntArray(tokens) { -1 }
    var token = 0
    var index = 0
    var lastStar = -1
    var restart = 0
    while (index < size) {
        when {
            token < tokens && star(token) -> {
                lastStar = token++
                restart = index
            }

            token < tokens && matches(token, index) -> {
                positions[token++] = index++
            }

            lastStar >= 0 -> {
                token = lastStar + 1
                index = ++restart
            }

            else -> {
                return null
            }
        }
    }
    while (token < tokens && star(token)) token++
    return positions.takeIf { token == tokens }
}
