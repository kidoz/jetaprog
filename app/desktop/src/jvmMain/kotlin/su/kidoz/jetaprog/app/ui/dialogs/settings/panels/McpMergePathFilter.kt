package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

/** Include any matching pattern, then veto matches for any exclusion regardless of order. */
internal class McpMergePathFilter(
    input: String,
) {
    val pattern = input.trim()
    private val includes = mutableListOf<PathPattern>()
    private val excludes = mutableListOf<PathPattern>()

    init {
        for (entry in splitPatterns(pattern.replace('\\', '/'))) {
            val exclude = entry.startsWith('!')
            val query = entry.removePrefix("!").trimStart().removeSurrounding("\"")
            if (query.isEmpty()) continue
            val patterns = if (exclude) excludes else includes
            patterns += PathPattern(query)
        }
    }

    val isEmpty: Boolean get() = includes.isEmpty() && excludes.isEmpty()

    /** Null hides the file. An empty list shows it without highlighting any text. */
    fun match(path: String): List<IntRange>? {
        val normalized = path.replace('\\', '/')
        if (excludes.any { it.match(normalized) != null }) return null
        if (includes.isEmpty()) return emptyList()
        if (includes.size == 1) return includes.first().match(normalized)

        val hits = includes.mapNotNull { it.match(normalized) }
        if (hits.isEmpty()) return null
        if (hits.size == 1) return hits.first()
        // Keep the first visible match independent of input order and style overlapping text once.
        return buildList<IntRange> {
            for (span in hits.flatten().sortedBy { it.first }) {
                val previous = lastOrNull()
                if (previous == null || previous.last < span.first) {
                    add(span)
                } else {
                    this[lastIndex] = previous.first..maxOf(previous.last, span.last)
                }
            }
        }
    }
}

// Quotes protect commas and a leading ! without repurposing Windows path separators.
private fun splitPatterns(input: String): List<String> =
    buildList {
        var start = 0
        var quoted = false
        for ((index, char) in input.withIndex()) {
            if (char == '"') quoted = !quoted
            if (char == ',' && !quoted) {
                add(input.substring(start, index).trim())
                start = index + 1
            }
        }
        add(input.substring(start).trim())
    }

/** Literal matches shared by plain path queries and searches of the saved pattern text. */
internal fun literalFilterMatches(
    text: String,
    query: String,
): List<IntRange> {
    if (query.isEmpty()) return emptyList()
    val ranges = mutableListOf<IntRange>()
    var start = text.indexOf(query, ignoreCase = true)
    while (start >= 0) {
        ranges += start until start + query.length
        start = text.indexOf(query, start + query.length, ignoreCase = true)
    }
    return ranges
}

private class PathPattern(
    private val query: String,
) {
    private val pattern =
        if ('*' in query || '?' in query) query.split('/').map { it.codePoints().toArray() } else null

    fun match(normalized: String): List<IntRange>? {
        val mask = pattern ?: return literalFilterMatches(normalized, query).takeIf { it.isNotEmpty() }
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
