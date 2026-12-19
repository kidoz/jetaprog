package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import su.kidoz.jetaprog.app.agent.computeReviewHunks

internal data class FileEdit(
    val startLine: Int,
    val deleteCount: Int,
    val text: String,
    val continued: Boolean = false,
) {
    fun json(): JsonObject =
        buildJsonObject {
            put("startLine", startLine)
            put("deleteCount", deleteCount)
            put("text", text)
            if (continued) put("continued", true)
        }
}

private const val MAX_TABLE_CELLS = 262_144
private const val MAX_TABLE_LINES = 1024
private const val TOTAL_CELLS = 2_000_000

/** Match line fingerprints and send only replacement text, in reverse order against the original file. */
internal fun fileEdits(
    before: List<String>,
    after: List<String>,
    text: List<String>,
    checkActive: () -> Unit,
): List<FileEdit> {
    val edits = mutableListOf<FileEdit>()
    var budget = TOTAL_CELLS

    fun replace(
        start: Int,
        end: Int,
        from: Int,
        until: Int,
    ) {
        if (start == end && from == until) return
        edits += FileEdit(start + 1, end - start, text.subList(from, until).joinToString(""))
    }

    fun diff(
        start: Int,
        end: Int,
        from: Int,
        until: Int,
        anchor: Boolean,
    ) {
        checkActive()
        var i = start
        var j = from
        while (i < end && j < until && before[i] == after[j]) {
            i++
            j++
        }
        var a = end
        var b = until
        while (a > i && b > j && before[a - 1] == after[b - 1]) {
            a--
            b--
        }
        val n = a - i
        val m = b - j
        if (n == 0 || m == 0) {
            replace(i, a, j, b)
        } else if (maxOf(n, m) <= MAX_TABLE_LINES && n * m <= minOf(budget, MAX_TABLE_CELLS)) {
            budget -= n * m
            for (hunk in computeReviewHunks(before.subList(i, a), after.subList(j, b))) {
                val old = i + hunk.oldStart - 1
                val new = j + hunk.newStart - 1
                replace(old, old + hunk.oldCount, new, new + hunk.newCount)
            }
        } else if (anchor) {
            // Partition large regions on matching lines, with at most one level of recursion.
            val positions = mutableMapOf<String, Int>()
            for (y in j until b) {
                val key = after[y]
                positions[key] = if (key in positions) -1 else y
            }
            for (x in i until a) {
                val y = positions[before[x]] ?: continue
                if (y < j) continue
                diff(i, x, j, y, false)
                i = x + 1
                j = y + 1
            }
            diff(i, a, j, b, false)
        } else {
            // A rewrite with no unique anchors still has useful unchanged runs at equal offsets.
            for (offset in 0 until minOf(n, m)) {
                val x = a - n + offset
                val y = b - m + offset
                if (before[x] == after[y]) {
                    replace(i, x, j, y)
                    i = x + 1
                    j = y + 1
                }
            }
            replace(i, a, j, b)
        }
    }

    diff(0, before.size, 0, after.size, true)
    return edits.asReversed()
}

internal data class EditPage(
    val parts: List<FileEdit>,
    val next: String?,
)

internal fun editPage(
    edits: List<FileEdit>,
    cursor: String?,
    binding: String,
    compact: Boolean,
): EditPage? {
    var index = cursor?.substringBefore(':')?.toIntOrNull() ?: 0
    var offset = cursor?.substringAfter(':')?.substringBefore(':')?.toIntOrNull() ?: 0

    fun position(): String = "$index:$offset:" + sourceSha256("$binding:$index:$offset")
    if (cursor != null) {
        if (cursor != position() || index !in edits.indices || (index == 0 && offset == 0)) return null
        val text = edits[index].text
        if (offset != 0 && (offset !in text.indices || text[offset].isLowSurrogate())) return null
    }
    val parts = mutableListOf<FileEdit>()
    val limit = if (compact) COMPACT_ROWS else PAGE_ROWS
    var remaining = if (compact) COMPACT_BYTES else PREVIEW_BYTES
    while (index < edits.size && parts.size < limit && remaining >= 4) {
        val edit = edits[index]
        val chunk = edit.text.fileChunk(offset, remaining)
        offset += chunk.length
        val continued = offset < edit.text.length
        parts += edit.copy(text = chunk, continued = continued)
        if (continued) break
        remaining -= chunk.encodeToByteArray().size
        offset = 0
        index++
    }
    return EditPage(parts, if (index < edits.size) position() else null)
}
