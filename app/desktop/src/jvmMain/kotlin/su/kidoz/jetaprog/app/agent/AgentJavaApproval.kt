package su.kidoz.jetaprog.app.agent

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import su.kidoz.jetaprog.app.build.java.JavaAgentValidation
import su.kidoz.jetaprog.app.build.java.validateAgentJava
import su.kidoz.jetaprog.app.ui.agent.JavaFixDiff
import su.kidoz.jetaprog.app.ui.agent.JavaFixPreview
import su.kidoz.jetaprog.editor.quickfix.applyReplacements
import su.kidoz.jetaprog.plugins.api.services.LanguageLevel

/** Private draft for a single pending request. Never put full source in the transcript. */
internal class AgentJavaApproval(
    val path: String,
    val source: String,
    val level: LanguageLevel,
    val report: JavaAgentValidation,
    // Permission-only requests cannot substitute content and have no IDE write baseline.
    val baseline: FileSnapshot?,
) {
    var job: Job? = null
    var candidate: JavaFixCandidate? = null
    var approved: String? = null

    fun clearPreview() {
        job?.cancel()
        job = null
        candidate = null
    }
}

/** Keep the complete replacement private and expose only the affected lines to the UI. */
internal data class JavaFixCandidate(
    val preview: JavaFixPreview,
    val updated: String? = null,
)

/**
 * Work from right to left so earlier locations still address the original source.
 * Each compiler check sees every already accepted change. Skip nested edits that
 * would touch an accepted range, including insertions at the same boundary.
 */
internal suspend fun prepareJavaFixes(
    checking: JavaFixPreview,
    source: String,
    level: LanguageLevel,
    locations: Map<Int, String>,
): JavaFixCandidate {
    var updated = source
    var boundary = Int.MAX_VALUE
    val groups = mutableListOf<ChangedLines>()
    for ((offset, location) in locations.entries.sortedByDescending { it.key }) {
        currentCoroutineContext().ensureActive()
        if (offset >= boundary) continue
        val report = validateAgentJava(checking.path, updated, level, fixOffset = offset)
        val fix = report.fix ?: continue
        val first = fix.edits.minOf { it.startOffset }
        val last = fix.edits.maxOf { it.endOffset }
        if (last >= boundary) continue
        val next = applyReplacements(updated, fix.edits)
        val start = source.lastIndexOf('\n', first - 1) + 1
        val end = source.indexOf('\n', last).let { if (it < 0) source.length else it }
        val delta = next.length - updated.length
        val label = "$location · ${fix.title}"
        // Two edits on one line must show the final text only once.
        val right = groups.lastOrNull()
        if (right != null && end >= right.start) {
            groups[groups.lastIndex] = ChangedLines(start, right.end, delta + right.delta, listOf(label) + right.labels)
        } else {
            groups += ChangedLines(start, end, delta, listOf(label))
        }
        boundary = first
        updated = next
    }
    if (groups.isEmpty()) {
        val target = locations.values.singleOrNull()?.let { "at $it" } ?: "for the selected findings"
        return JavaFixCandidate(checking.copy(title = "No verified fix $target. Review manually."))
    }
    val diffs =
        previewLines(source, updated, groups.asReversed())
            ?: return JavaFixCandidate(
                checking.copy(title = "Change too large to preview. Review fewer findings at once."),
            )
    val count = diffs.sumOf { it.labels.size }
    val title =
        when {
            checking.selectedOffsets.isEmpty() -> diffs.single().labels.single()
            count == locations.size -> if (count == 1) "1 verified fix" else "$count verified fixes"
            else -> "$count of ${locations.size} selected fixes verified together"
        }
    return JavaFixCandidate(checking.copy(title = title, diffs = diffs), updated)
}

private data class ChangedLines(
    val start: Int,
    val end: Int,
    val delta: Int,
    val labels: List<String>,
)

// Omit unchanged gaps, even for findings thousands of lines apart. Never truncate a change.
private fun previewLines(
    before: String,
    after: String,
    groups: List<ChangedLines>,
): List<JavaFixDiff>? {
    var shift = 0
    var available = MAX_PREVIEW_CHARS
    return groups.map { group ->
        available -= group.end - group.start + maxOf(group.delta, 0)
        if (available < 0) return null
        val start = group.start + shift
        shift += group.delta
        JavaFixDiff(
            before.substring(group.start, group.end).trimEnd('\r'),
            after.substring(start, group.end + shift).trimEnd('\r'),
            group.labels,
        )
    }
}

private const val MAX_PREVIEW_CHARS = 8192
