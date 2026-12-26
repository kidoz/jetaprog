package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ReviewProgress(
    done: Int,
    total: Int,
) {
    val colors = LocalIntelliJColors.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("$done of $total reviewed", color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
        LinearProgressIndicator(
            progress = { done.toFloat() / total },
            modifier = Modifier.weight(1f),
            color = if (done == total) colors.success else colors.accent,
            trackColor = colors.divider,
        )
    }
}

private enum class ReviewFilter(
    val label: String,
) {
    ALL("All files"),
    PENDING("Since review"),
    FEEDBACK("After feedback"),
}

/** Find the next unresolved row when the selected file is settled, wrapping after the last row. */
internal fun nextReviewIndex(
    files: List<ReviewFile>,
    candidates: List<ReviewFile>,
    path: String?,
): Int {
    if (path == null) return 0
    val position = files.indexOfFirst { it.key == path }
    if (position < 0) return 0
    val remaining = files.drop(position).mapTo(mutableSetOf()) { it.key }
    return candidates.indexOfFirst { it.key in remaining }.coerceAtLeast(0)
}

/** Keep the pending order stable while navigating. A decision advances to the next surviving file. */
@Composable
internal fun reviewNavigator(
    files: List<ReviewFile>,
    target: String?,
    comparisons: Map<String, List<RevisionPair>>,
): List<ReviewFile> {
    if (files.isEmpty()) return emptyList()
    val pending = files.filter { it.pendingBlockIds.isNotEmpty() }
    val feedback = pending.filter { comparisons[it.key].orEmpty().changedAfterFeedback() }
    var selected by remember(target) { mutableStateOf(ReviewFilter.ALL) }
    var focus by remember(target, pending.isEmpty()) { mutableStateOf<String?>(null) }
    val filter =
        when {
            pending.isEmpty() -> ReviewFilter.ALL
            selected == ReviewFilter.FEEDBACK && feedback.isEmpty() -> ReviewFilter.PENDING
            else -> selected
        }
    val candidates = if (filter == ReviewFilter.FEEDBACK) feedback else pending
    val current = nextReviewIndex(files, candidates, focus ?: target)
    val focused = focus != null && candidates.isNotEmpty()

    fun move(step: Int) {
        val next = (current + step + candidates.size) % candidates.size
        focus = candidates[next].key
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        ReviewProgress(files.size - pending.size, files.size)
        if (pending.isNotEmpty() && (files.size > 1 || feedback.isNotEmpty())) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                for (option in ReviewFilter.entries) {
                    if (option == ReviewFilter.FEEDBACK && feedback.isEmpty()) continue
                    val count =
                        when (option) {
                            ReviewFilter.ALL -> files.size
                            ReviewFilter.PENDING -> pending.size
                            ReviewFilter.FEEDBACK -> feedback.size
                        }
                    IntelliJButton("${option.label} $count", {
                        selected = option
                        focus = null
                    }, style = if (option == filter && !focused) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY)
                }
                if (candidates.size > 1 || focused) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconActionButton(
                            Icons.Default.ChevronLeft,
                            "Previous unreviewed file",
                            { move(-1) },
                            enabled = candidates.size > 1,
                        )
                        Text(
                            "${current + 1} / ${candidates.size}",
                            color = LocalIntelliJColors.current.textSecondary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        IconActionButton(
                            Icons.Default.ChevronRight,
                            "Next unreviewed file",
                            { move(1) },
                            enabled = candidates.size > 1,
                        )
                    }
                }
            }
        }
    }
    if (focused) return listOf(candidates[current])
    if (filter != ReviewFilter.ALL) return candidates
    return files.sortedWith(compareBy<ReviewFile> { it.pendingBlockIds.isEmpty() }.thenBy { it.key != target })
}
