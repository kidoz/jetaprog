package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Immutable

/** Visual and semantic role of one line inside a read-only workspace diff or file preview. */
internal enum class PreviewLineKind {
    /** Section headings, git metadata, diff file headers, or truncation notices. */
    META,

    /** Unified diff hunk header (`@@ -a,b +c,d @@`). */
    HUNK,

    /** Line added in the working tree or index (`+`). */
    ADDED,

    /** Line removed from the previous version (`-`). */
    REMOVED,

    /** Unchanged context line inside a unified diff hunk. */
    CONTEXT,

    /** Plain file content line from an untracked file preview. */
    CONTENT,
}

/** One parsed line of a workspace preview with optional one-based current/previous line numbers. */
@Immutable
internal data class PreviewDiffLine(
    val index: Int,
    val text: String,
    val kind: PreviewLineKind,
    val newLine: Int? = null,
    val oldLine: Int? = null,
)

/** Transient UI request that pre-selects a file and line/range in [AgentReviewFeedback]. */
@Immutable
internal data class ReviewAnnotationTarget(
    val path: String,
    val lines: String,
    val requestId: Long,
)

private const val UNTRACKED_HEADER = "Untracked file · current contents"
private val HUNK_HEADER_REGEX = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

/**
 * Parses read-only workspace previews produced by Git diffs or untracked file dumps into
 * typed lines with accurate one-based line numbers.
 */
internal fun parseWorkspacePreviewLines(preview: String): List<PreviewDiffLine> {
    val rawLines = preview.split('\n')
    if (rawLines.firstOrNull() == UNTRACKED_HEADER) {
        return parseUntrackedPreviewLines(rawLines)
    }
    return parseUnifiedDiffPreviewLines(rawLines)
}

private fun parseUntrackedPreviewLines(rawLines: List<String>): List<PreviewDiffLine> {
    val result = mutableListOf<PreviewDiffLine>()
    var contentStart = 1
    result += PreviewDiffLine(index = 0, text = rawLines[0], kind = PreviewLineKind.META)
    if (rawLines.size > 1 && rawLines[1].isEmpty()) {
        result += PreviewDiffLine(index = 1, text = rawLines[1], kind = PreviewLineKind.META)
        contentStart = 2
    }
    var lineNumber = 1
    for (idx in contentStart until rawLines.size) {
        val text = rawLines[idx]
        if (text == "Preview truncated." && idx == rawLines.lastIndex) {
            result += PreviewDiffLine(index = idx, text = text, kind = PreviewLineKind.META)
        } else {
            result += PreviewDiffLine(index = idx, text = text, kind = PreviewLineKind.CONTENT, newLine = lineNumber++)
        }
    }
    return result
}

private fun parseUnifiedDiffPreviewLines(rawLines: List<String>): List<PreviewDiffLine> {
    val result = mutableListOf<PreviewDiffLine>()
    var inHunk = false
    var oldCursor = 0
    var newCursor = 0
    var oldRemaining = 0
    var newRemaining = 0

    for ((idx, line) in rawLines.withIndex()) {
        val hunkMatch = HUNK_HEADER_REGEX.find(line)
        if (hunkMatch != null) {
            oldCursor = hunkMatch.groupValues[1].toInt()
            oldRemaining = hunkMatch.groupValues[2].ifEmpty { "1" }.toInt()
            newCursor = hunkMatch.groupValues[3].toInt()
            newRemaining = hunkMatch.groupValues[4].ifEmpty { "1" }.toInt()
            inHunk = oldRemaining > 0 || newRemaining > 0
            result += PreviewDiffLine(index = idx, text = line, kind = PreviewLineKind.HUNK)
            continue
        }
        if (inHunk) {
            val parsed =
                when {
                    line.startsWith("\\") -> {
                        PreviewDiffLine(index = idx, text = line, kind = PreviewLineKind.META)
                    }

                    line.startsWith("+") && newRemaining > 0 -> {
                        val number = newCursor++
                        newRemaining--
                        PreviewDiffLine(index = idx, text = line, kind = PreviewLineKind.ADDED, newLine = number)
                    }

                    line.startsWith("-") && oldRemaining > 0 -> {
                        val number = oldCursor++
                        oldRemaining--
                        PreviewDiffLine(index = idx, text = line, kind = PreviewLineKind.REMOVED, oldLine = number)
                    }

                    (line.startsWith(" ") || line.isEmpty()) && oldRemaining > 0 && newRemaining > 0 -> {
                        val oldNumber = oldCursor++
                        val newNumber = newCursor++
                        oldRemaining--
                        newRemaining--
                        PreviewDiffLine(
                            index = idx,
                            text = line,
                            kind = PreviewLineKind.CONTEXT,
                            newLine = newNumber,
                            oldLine = oldNumber,
                        )
                    }

                    else -> {
                        inHunk = false
                        classifyOutsideHunk(idx, line)
                    }
                }
            if (oldRemaining == 0 && newRemaining == 0) inHunk = false
            result += parsed
        } else {
            result += classifyOutsideHunk(idx, line)
        }
    }
    return result
}

private fun classifyOutsideHunk(
    index: Int,
    line: String,
): PreviewDiffLine =
    when {
        line.startsWith("+++") || line.startsWith("---") -> {
            PreviewDiffLine(index = index, text = line, kind = PreviewLineKind.META)
        }

        line.startsWith("+") -> {
            PreviewDiffLine(index = index, text = line, kind = PreviewLineKind.ADDED)
        }

        line.startsWith("-") -> {
            PreviewDiffLine(index = index, text = line, kind = PreviewLineKind.REMOVED)
        }

        else -> {
            PreviewDiffLine(index = index, text = line, kind = PreviewLineKind.META)
        }
    }

/** Formats one or two one-based line numbers into a canonical review line spec (`12` or `12-18`). */
internal fun formatReviewLineRange(
    start: Int,
    end: Int = start,
): String {
    val lo = minOf(start, end).coerceAtLeast(1)
    val hi = maxOf(start, end).coerceAtLeast(lo)
    return if (lo == hi) lo.toString() else "$lo-$hi"
}

/** Parses a valid review line spec (`12` or `12-18`) into an inclusive range; null for whole-file or invalid input. */
internal fun parseReviewLineRange(lines: String): IntRange? {
    val trimmed = lines.trim()
    if (trimmed.isEmpty() || !validReviewLines(trimmed)) return null
    val parts = trimmed.split('-')
    val start = parts.first().toIntOrNull() ?: return null
    val end = parts.last().toIntOrNull() ?: return null
    return start..end
}

/** Compares review comment paths across relative and workspace-absolute representations. */
internal fun sameReviewPath(
    first: String,
    second: String,
    workspacePath: String,
): Boolean {
    if (first == second) return true
    val root = workspacePath.replace('\\', '/').trimEnd('/') + "/"
    val normFirst = first.replace('\\', '/').removePrefix(root)
    val normSecond = second.replace('\\', '/').removePrefix(root)
    return normFirst == normSecond
}
