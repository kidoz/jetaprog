package su.kidoz.jetaprog.app.agent

/**
 * One reviewable hunk derived exclusively from IDE-observed full-file snapshots.
 *
 * Agent-supplied diff fragments are never used as restoration contents, so these hunks are computed
 * from the [pending] and [after] snapshots that the IDE itself captured around agent writes.
 *
 * @property index Stable position of this hunk within the file's hunk list.
 * @property oldStart One-based line in the pending (pre-edit) content where the hunk starts.
 * @property oldCount Number of lines the hunk replaces in the pending content.
 * @property newStart One-based line in the current (`after`) content where the hunk starts.
 * @property newCount Number of lines the hunk occupies in the current content.
 * @property oldLines The pending lines this hunk replaced; what a revert restores.
 * @property newLines The current lines; what a keep accepts.
 */
internal data class ReviewHunk(
    val index: Int,
    val oldStart: Int,
    val oldCount: Int,
    val newStart: Int,
    val newCount: Int,
    val oldLines: List<String>,
    val newLines: List<String>,
) {
    /** Unified-diff style header, for example `@@ -10,3 +10,4 @@`. */
    val header: String
        get() = "@@ -$oldStart${countSuffix(oldCount)} +$newStart${countSuffix(newCount)} @@"
}

private fun countSuffix(count: Int): String = if (count == 1) "" else ",$count"

/** Computes non-overlapping change hunks between [oldLines] and [newLines] using a line-level LCS diff. */
internal fun computeReviewHunks(
    oldLines: List<String>,
    newLines: List<String>,
): List<ReviewHunk> {
    val changes = diffLineChanges(oldLines, newLines)
    if (changes.isEmpty()) return emptyList()
    // The walker emits one maximal run per contiguous change, so each change is its own hunk.
    // Only runs separated purely by an unchanged gap are distinct hunks; touching runs (which can
    // only arise across the trimmed prefix/suffix boundary) are folded together defensively.
    val hunks = mutableListOf<ReviewHunk>()
    var runStart = 0
    for (idx in 1..changes.size) {
        val gapBefore = idx == changes.size || changes[idx].oldStart > changes[idx - 1].oldEnd
        if (gapBefore) {
            val run = changes.subList(runStart, idx)
            val oldStart = run.first().oldStart
            val oldEnd = run.last().oldEnd
            val newStart = run.first().newStart
            val newEnd = run.last().newEnd
            hunks +=
                ReviewHunk(
                    index = hunks.size,
                    oldStart = oldStart + 1,
                    oldCount = oldEnd - oldStart,
                    oldLines = oldLines.subList(oldStart, oldEnd),
                    newStart = newStart + 1,
                    newCount = newEnd - newStart,
                    newLines = newLines.subList(newStart, newEnd),
                )
            runStart = idx
        }
    }
    return hunks
}

private data class LineChange(
    val oldStart: Int,
    val oldEnd: Int,
    val newStart: Int,
    val newEnd: Int,
)

/**
 * Walks the LCS table and coalesces maximal delete/insert runs into [LineChange]s.
 *
 * Indices are zero-based half-open ranges over the full inputs.
 */
private fun diffLineChanges(
    oldLines: List<String>,
    newLines: List<String>,
): List<LineChange> {
    val n = oldLines.size
    val m = newLines.size
    if (n == 0 && m == 0) return emptyList()
    if (n == 0) return listOf(LineChange(0, 0, 0, m))
    if (m == 0) return listOf(LineChange(0, n, 0, 0))

    // Trim the common prefix and suffix so the quadratic table stays small for typical edits.
    var prefix = 0
    while (prefix < n && prefix < m && oldLines[prefix] == newLines[prefix]) prefix++
    var suffix = 0
    while (suffix < n - prefix && suffix < m - prefix && oldLines[n - 1 - suffix] == newLines[m - 1 - suffix]) suffix++
    val a = oldLines.subList(prefix, n - suffix)
    val b = newLines.subList(prefix, m - suffix)
    if (a.isEmpty() && b.isEmpty()) return emptyList()

    // lcs[i][j] is the length of the longest common subsequence of a[i..] and b[j..].
    val len = a.size
    val wid = b.size
    val lcs = Array(len + 1) { IntArray(wid + 1) }
    for (i in len - 1 downTo 0) {
        for (j in wid - 1 downTo 0) {
            lcs[i][j] =
                if (a[i] == b[j]) {
                    lcs[i + 1][j + 1] + 1
                } else {
                    maxOf(lcs[i + 1][j], lcs[i][j + 1])
                }
        }
    }

    // Walk forward collecting one open run of deletions and insertions at a time. A run is
    // emitted whenever the walk reaches a line common to both sides (or runs out of input).
    val changes = mutableListOf<LineChange>()
    var i = 0
    var j = 0
    var runOldStart = -1
    var runNewStart = -1

    fun emitRun() {
        if (runOldStart >= 0 || runNewStart >= 0) {
            changes +=
                LineChange(
                    oldStart = if (runOldStart >= 0) runOldStart else i,
                    oldEnd = i,
                    newStart = if (runNewStart >= 0) runNewStart else j,
                    newEnd = j,
                )
            runOldStart = -1
            runNewStart = -1
        }
    }
    while (i < len || j < wid) {
        when {
            i < len && j < wid && a[i] == b[j] -> {
                emitRun()
                i++
                j++
            }

            j == wid || (i < len && lcs[i + 1][j] >= lcs[i][j + 1]) -> {
                if (runOldStart < 0) runOldStart = i
                i++
            }

            else -> {
                if (runNewStart < 0) runNewStart = j
                j++
            }
        }
    }
    emitRun()
    return changes.map { change ->
        LineChange(
            oldStart = prefix + change.oldStart,
            oldEnd = prefix + change.oldEnd,
            newStart = prefix + change.newStart,
            newEnd = prefix + change.newEnd,
        )
    }
}

/** Splits [content] into lines, dropping only a single trailing line terminator. */
internal fun snapshotLines(content: String): List<String> {
    if (content.isEmpty()) return emptyList()
    val normalized = content.replace("\r\n", "\n")
    val hasTrailingNewline = normalized.endsWith("\n")
    val body = if (hasTrailingNewline) normalized.dropLast(1) else normalized
    val lines = if (body.isEmpty()) emptyList() else body.split('\n')
    return lines
}

/** Rejoins [lines], restoring the trailing newline convention of [original]. */
internal fun joinSnapshotLines(
    lines: List<String>,
    original: String,
): String {
    if (lines.isEmpty()) return ""
    val joined = lines.joinToString("\n")
    val normalized = original.replace("\r\n", "\n")
    return if (normalized.endsWith("\n")) "$joined\n" else joined
}

/**
 * Replaces the lines `[start, start + count)` of [lines] with [replacement].
 *
 * Returns null when the range does not describe the expected [expectedCount] lines, guarding against
 * a stale hunk index being applied to content that has since moved.
 */
internal fun replaceHunkLines(
    lines: List<String>,
    start: Int,
    count: Int,
    expectedCount: Int,
    replacement: List<String>,
): List<String>? {
    if (count != expectedCount) return null
    if (start < 0 || start + count > lines.size) return null
    return lines.take(start) + replacement + lines.drop(start + count)
}
