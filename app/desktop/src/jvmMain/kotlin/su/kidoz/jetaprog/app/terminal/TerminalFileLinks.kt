package su.kidoz.jetaprog.app.terminal

import su.kidoz.jetaprog.common.text.TextPosition

/** Ranges are UTF-16 offsets in the original rows, independent of ANSI style runs and filtering. */
internal data class TerminalFileHit(
    val path: String,
    val position: TextPosition?,
    val directory: String?,
    val spans: List<Span>,
    val search: Boolean,
) {
    data class Span(
        val id: Long,
        val line: TerminalStyledLine,
        val range: IntRange,
    )

    fun current(rows: TerminalRows): Boolean =
        spans.all {
            val index = it.id - rows.firstLine
            index in 0L until rows.source.size.toLong() && rows.source[index.toInt()] == it.line
        }
}

private val token = Regex("""`[^`]+`|"[^"]+"|'[^']+'|[^\s`"'()<>\[\]{}]+""")
private val location = Regex(""":([1-9]\d*)(?::([1-9]\d*))?$""")
private val drive = Regex("""^[a-zA-Z]:[\\/]""")
private val patchStart = Regex("""^\s*• (?:Added|Edited|Deleted) \S+[\\/]\S*[-_./\\]$""")
private val patchEnd = Regex("""^\S+ \(\+\d+ -\d+\)$""")

internal fun TerminalRows.fileAt(
    index: Int,
    offset: Int,
): TerminalFileHit? {
    if (index !in 0 until size) return null
    val id = lineId(index)
    val row = (id - firstLine).toInt()
    val line = source[row]
    if (offset !in line.plainText.indices) return null
    line.explicitLink(offset)?.let { (url, range) ->
        if (!url.startsWith("file:", ignoreCase = true)) return null
        return terminalFile(url, line.directory, listOf(TerminalFileHit.Span(id, line, range)))
    }

    // Codex can position a continuation explicitly instead of letting the emulator wrap it.
    // Only join the specific patch header shape, or rows known to be soft-wrapped.
    var first = row
    var last = row
    while (first > 0 && continues(first)) {
        if (row - first >= MAX_CONTINUATIONS) return null
        first--
    }
    while (last < source.lastIndex && continues(last + 1)) {
        if (last - first >= MAX_CONTINUATIONS) return null
        last++
    }
    if (first == 0 && source[first].wrapped) return null
    val text = (first..last).joinToString("") { source[it].plainText }
    val point = (first until row).sumOf { source[it].plainText.length } + offset
    val match = token.findAll(text).firstOrNull { point in it.range } ?: return null
    val raw = match.value.trimEnd(',', ';', '.', '!', '?')
    val quoted = raw.firstOrNull() in listOf('`', '"', '\'')
    val path = if (quoted) raw.drop(1).dropLast(1) else raw
    val start = match.range.first + if (quoted) 1 else 0
    if (point !in start until start + path.length) return null
    var base = 0
    val spans = mutableListOf<TerminalFileHit.Span>()
    for (i in first..last) {
        val part = source[i]
        val end = base + part.plainText.length
        val range = (maxOf(start, base) - base) until (minOf(start + path.length, end) - base)
        if (!range.isEmpty()) {
            if (part.overlapsLink(range) || part.directory != line.directory) return null
            spans += TerminalFileHit.Span(firstLine + i, part, range)
        }
        base = end
    }
    return terminalFile(path, line.directory, spans)
}

private const val MAX_CONTINUATIONS = 8

private fun TerminalRows.continues(row: Int): Boolean =
    source[row].wrapped || (patchStart.matches(source[row - 1].plainText) && patchEnd.matches(source[row].plainText))

private fun TerminalStyledLine.explicitLink(offset: Int): Pair<String, IntRange>? {
    var start = 0
    for (i in segments.indices) {
        val segment = segments[i]
        val end = start + segment.text.length
        if (offset < end) {
            val url = segment.hyperlink ?: return null
            var from = start
            var to = end
            for (j in i - 1 downTo 0) {
                if (segments[j].hyperlink != url) break
                from -= segments[j].text.length
            }
            for (j in i + 1 until segments.size) {
                if (segments[j].hyperlink != url) break
                to += segments[j].text.length
            }
            return url to (from until to)
        }
        start = end
    }
    return null
}

private fun TerminalStyledLine.overlapsLink(range: IntRange): Boolean {
    var start = 0
    for (segment in segments) {
        val end = start + segment.text.length
        if (segment.hyperlink != null && start <= range.last && end > range.first) return true
        start = end
    }
    return false
}

private fun terminalFile(
    text: String,
    directory: String?,
    spans: List<TerminalFileHit.Span>,
): TerminalFileHit? {
    if (text.startsWith("file:", ignoreCase = true)) return TerminalFileHit(text, null, directory, spans, false)
    val suffix = location.find(text)
    val position =
        suffix?.let {
            val line = it.groupValues[1].toIntOrNull() ?: return null
            val column = it.groups[2]?.let { group -> group.value.toIntOrNull() ?: return null } ?: 1
            TextPosition(line - 1, column - 1)
        }
    val path = text.substring(0, suffix?.range?.first ?: text.length)
    if (':' in drive.replaceFirst(path, "") || path.isBlank() || path.endsWith('/') || path.endsWith('\\')) return null
    val search = '/' !in path && '\\' !in path
    if (search && ('.' !in path || path.endsWith('.') || '@' in path)) return null
    return TerminalFileHit(path, position, directory, spans, search)
}
