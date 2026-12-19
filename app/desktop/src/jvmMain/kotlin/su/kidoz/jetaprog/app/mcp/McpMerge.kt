package su.kidoz.jetaprog.app.mcp

import kotlinx.serialization.json.JsonPrimitive
import su.kidoz.jetaprog.app.agent.ReviewHunk
import su.kidoz.jetaprog.app.agent.computeReviewHunks
import java.util.UUID

internal const val MAX_MERGE_CHARS = 3L * MAX_WRITE_PREVIEW

/** A local, single-use comparison. Source contents stay out of diagnostics and serialized settings. */
public class McpMergeReview internal constructor(
    internal val edit: McpEdit,
    internal val redo: Boolean,
    internal val files: List<McpMergeFile>,
    internal val id: String = UUID.randomUUID().toString(),
    internal val submitted: Boolean = false,
) {
    internal val blocks = files.flatMap { it.blocks }
    internal val conflicts = blocks.mapNotNull { it.conflict }.toSet()

    internal fun accepted(results: McpMergeResults): Set<Int> =
        blocks.filter { results.replacement(it) != null }.flatMap { it.parts }.toSet()

    /** Keep the comparison visible for copying a draft if the guarded commit fails. */
    internal fun submittedCopy(): McpMergeReview = McpMergeReview(edit, redo, files, id, submitted = true)
}

/** The two maps must be disjoint. An empty replacement deletes its region. */
internal class McpMergeResults(
    choices: Map<Int, Boolean>,
    custom: Map<Int, String> = emptyMap(),
) {
    private val choices = choices.toMap()
    private val custom = custom.toMap()
    val hasEdits: Boolean get() = custom.isNotEmpty()

    fun error(conflicts: Set<Int>): String? {
        if (choices.size + custom.size != conflicts.size || choices.keys + custom.keys != conflicts) {
            return "Resolve every conflict exactly once."
        }
        if (custom.values.sumOf { it.length.toLong() } > MAX_MERGE_CHARS) {
            return "The edited results exceed the merge review limit."
        }
        if (custom.values.any { !Charsets.UTF_8.newEncoder().canEncode(it) }) {
            return "Check the edited results for invalid Unicode."
        }
        return null
    }

    /** Null leaves this block and its history position unchanged. */
    fun replacement(block: McpMergeBlock): String? {
        if (block.parts.isEmpty()) return null
        val id = block.conflict ?: return block.proposed
        val edited = custom[id]
        if (edited != null) return edited.takeUnless { it == block.current }
        return block.proposed.takeIf { choices[id] == true }
    }
}

internal class McpMergeBlock(
    val line: Int,
    val expected: String,
    val current: String,
    val proposed: String,
    val parts: List<Int>,
    val offset: Int,
) {
    // Each selected operation belongs to exactly one block, even for adjacent deletions.
    val conflict = parts.firstOrNull()?.takeIf { current != expected && proposed != current }
}

internal class McpMergeFile(
    val path: String,
    val relative: String,
    private val disk: String,
    val blocks: List<McpMergeBlock>,
) {
    fun resolve(results: McpMergeResults): ReviewedFileChange {
        val result =
            buildString {
                var cursor = 0
                for (block in blocks) {
                    val replacement = results.replacement(block) ?: continue
                    append(disk, cursor, block.offset)
                    append(replacement)
                    cursor = block.offset + block.current.length
                }
                append(disk, cursor, disk.length)
            }
        return ReviewedFileChange(path, disk, result)
    }
}

private class Replacement(
    val start: Int,
    val end: Int,
    val text: String,
    val part: Int? = null,
)

/** Use the same trimmed table limit for preparing the comparison and previewing its result. */
private fun boundedHunks(
    old: List<String>,
    new: List<String>,
): List<ReviewHunk>? {
    var first = 0
    var last = 0
    val common = minOf(old.size, new.size)
    while (first < common && old[first] == new[first]) first++
    while (last < common - first && old[old.lastIndex - last] == new[new.lastIndex - last]) last++
    val trimmed = first + last
    if ((old.size - trimmed).toLong() * (new.size - trimmed) > MAX_REVIEW_CELLS) return null
    return computeReviewHunks(old, new)
}

/** Compare saved text against the expected version, retaining terminators. */
private fun manualEdits(
    expected: String,
    disk: String,
): List<Replacement> {
    if (expected == disk) return emptyList()
    val limit = "These changes are too large for a safe merge. Review the file manually."
    val old = expected.terminatedLines() ?: error(limit)
    val new = disk.terminatedLines() ?: error(limit)
    val hunks = boundedHunks(old, new) ?: error(limit)
    val offsets = old.runningFold(0) { start, line -> start + line.length }
    return hunks.flatMap { hunk ->
        val i = hunk.oldStart - 1
        if (hunk.oldCount == hunk.newCount) {
            // A choice on one line must not replace a neighboring manual edit.
            hunk.newLines.mapIndexed { n, line -> Replacement(offsets[i + n], offsets[i + n + 1], line) }
        } else {
            listOf(Replacement(offsets[i], offsets[i + hunk.oldCount], hunk.newLines.joinToString("")))
        }
    }
}

/** Translate the original operation offsets to the current partial undo state. */
private fun McpEdit.requestedEdits(
    file: Int,
    original: ReviewedFileChange,
    selected: Set<Int>,
): List<Replacement> =
    buildList {
        var shift = 0
        parts.forEachIndexed { index, part ->
            if (part.file != file) return@forEachIndexed
            val range = part.range
            val start = range.afterStart + shift
            val beforeLength = range.beforeEnd - range.beforeStart
            val afterLength = range.afterEnd - range.afterStart
            val undone = index in restored
            if (undone) shift += beforeLength - afterLength
            if (index in selected) {
                val text =
                    if (undone) {
                        original.after.substring(range.afterStart, range.afterEnd)
                    } else {
                        original.before.substring(range.beforeStart, range.beforeEnd)
                    }
                add(Replacement(start, start + if (undone) beforeLength else afterLength, text, index))
            }
        }
    }

private fun List<Replacement>.render(
    base: String,
    start: Int,
    end: Int,
): String =
    buildString {
        var cursor = start
        for (replacement in this@render) {
            append(base, cursor, replacement.start)
            append(replacement.text)
            cursor = replacement.end
        }
        append(base, cursor, end)
    }

/** Group overlapping replacements in base coordinates. Insertions at the same offset must agree. */
internal fun McpEdit.mergeFile(
    file: Int,
    original: ReviewedFileChange,
    change: ReviewedFileChange,
    disk: String,
    selected: Set<Int>,
): McpMergeFile {
    val base = change.before
    val requested = requestedEdits(file, original, selected)
    check(requested.render(base, 0, base.length) == change.after) { "The edit no longer matches its review." }
    // When identical lines repeat, an independent LCS can attribute an already applied
    // deletion to another occurrence. Use the reviewed coordinates for identical results.
    val saved =
        if (disk == change.after) {
            requested.map { Replacement(it.start, it.end, it.text) }
        } else {
            manualEdits(base, disk)
        }
    val ordered = (saved + requested).sortedWith(compareBy({ it.start }, { it.end }))
    val blocks = mutableListOf<McpMergeBlock>()
    var shift = 0
    var index = 0
    val lines = MergeLineCursor(base)
    while (index < ordered.size) {
        val first = index
        val start = ordered[index].start
        var end = ordered[index++].end
        while (index < ordered.size) {
            val next = ordered[index]
            if (next.start >= end && !(start == end && next.start == start && next.end == start)) break
            end = maxOf(end, next.end)
            index++
        }
        val (local, agent) = ordered.subList(first, index).partition { it.part == null }
        val expected = base.substring(start, end)
        val current = local.render(base, start, end)
        val proposed = agent.render(base, start, end)
        check(disk.startsWith(current, start + shift)) { "The saved text no longer matches the comparison." }
        blocks +=
            McpMergeBlock(lines.at(start), expected, current, proposed, agent.mapNotNull { it.part }, start + shift)
        shift += current.length - expected.length
    }
    return McpMergeFile(change.path, paths[file], disk, blocks)
}

/** One saved file in the final preview. Empty diffs still participate in the batch checks. */
internal class McpMergeDiff(
    val relative: String,
    val lines: List<String>,
    // One-based source line at each display row, with zero for hunk headers.
    private val numbers: List<Int> = emptyList(),
) {
    // A large replacement can contain several lines in one bounded, JSON-escaped row.
    // Skip escaped backslashes so a literal "\n" never advances the source line.
    fun lineNumber(
        row: Int,
        column: Int,
    ): Int? {
        val first = numbers.getOrNull(row)?.takeIf { it > 0 } ?: return null
        val text = lines[row]
        if (text.indexOf('\\') !in 0 until column) return first
        return first +
            escapedBreak
                .findAll(text)
                .takeWhile { it.range.last < column }
                .count { it.value != "\\\\" }
    }

    fun only(prefix: String): McpMergeDiff? {
        val visible = mutableListOf<String>()
        val locations = mutableListOf<Int>()
        var header: String? = null
        lines.forEachIndexed { index, line ->
            if (line.startsWith("@@")) header = line
            if (line.startsWith(prefix)) {
                header?.let {
                    visible += it
                    locations += 0
                    header = null
                }
                visible += line
                locations += numbers.getOrNull(index) ?: 0
            }
        }
        return if (visible.isEmpty()) null else McpMergeDiff(relative, visible, locations)
    }
}

private val escapedBreak = Regex("""\\\\|\\r\\n|\\[rn]""")

// Block and fragment offsets are increasing, so each version needs only one pass.
private class MergeLineCursor(
    private val text: String,
) {
    private var offset = 0
    private var line = 1

    fun at(start: Int): Int {
        while (offset < start) {
            val char = text[offset++]
            if (char == '\n' || (char == '\r' && text.getOrNull(offset) != '\n')) line++
        }
        return line
    }
}

internal fun McpMergeReview.preview(results: McpMergeResults): List<McpMergeDiff> {
    require(results.error(conflicts) == null)
    return files.map { file ->
        val change = file.resolve(results)
        val numbers = mutableListOf<Int>()
        val lines =
            buildList {
                if (change.before == change.after) return@buildList
                val old = change.before.terminatedLines()
                val new = change.after.terminatedLines()
                val hunks = if (old != null && new != null) boundedHunks(old, new) else null
                if (hunks == null || hunks.sumOf { it.previewSize() } > MAX_MERGE_CHARS) {
                    // Long lines and large edits can exceed the preview budget. Show the exact
                    // replacements in saved-file coordinates without building a quadratic table.
                    val saved = MergeLineCursor(change.before)
                    val merged = MergeLineCursor(change.after)
                    var shift = 0
                    for (block in file.blocks) {
                        val replacement = results.replacement(block) ?: continue
                        if (replacement == block.current) continue
                        add("@@ Saved offset ${block.offset} · UTF-16 @@")
                        numbers += 0
                        addFragment("- ", block.current) { numbers += saved.at(block.offset + it) }
                        addFragment("+ ", replacement) { numbers += merged.at(block.offset + shift + it) }
                        shift += replacement.length - block.current.length
                    }
                } else {
                    for (hunk in hunks) {
                        add(hunk.header)
                        numbers += 0
                        hunk.oldLines.forEachIndexed { index, text ->
                            addFragment("- ", text) { numbers += hunk.oldStart + index }
                        }
                        hunk.newLines.forEachIndexed { index, text ->
                            addFragment("+ ", text) { numbers += hunk.newStart + index }
                        }
                    }
                }
            }
        McpMergeDiff(file.relative, lines, numbers)
    }
}

private fun ReviewHunk.previewSize(): Long =
    oldLines.sumOf { it.length.toLong() } + newLines.sumOf { it.length.toLong() }

// Bound each lazy row even for minified files. Preserve surrogate pairs and CRLF across chunks.
private const val PREVIEW_ROW_CHARS = 512

private inline fun MutableList<String>.addFragment(
    prefix: String,
    text: String,
    recordStart: (Int) -> Unit,
) {
    var start = 0
    while (start < text.length) {
        var end = minOf(text.length, start + PREVIEW_ROW_CHARS)
        if (end < text.length && (text[end].isLowSurrogate() || text.startsWith("\r\n", end - 1))) end--
        val marker = if (start == 0) prefix else "$prefix↳ "
        recordStart(start)
        add(marker + JsonPrimitive(text.substring(start, end)))
        start = end
    }
}
