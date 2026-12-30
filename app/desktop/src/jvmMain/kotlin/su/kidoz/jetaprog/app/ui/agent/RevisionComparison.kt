package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.computeReviewHunks
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.NavigationPopupPosition
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.panels.DiffNavigation
import su.kidoz.jetaprog.app.ui.panels.DiffReview
import su.kidoz.jetaprog.app.ui.panels.SideBySideDiffColumns
import su.kidoz.jetaprog.app.ui.panels.parseUnifiedDiff
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** The hunk engine allocates an LCS table. Bound both its dimensions and its total area. */
internal fun RevisionPair.preparePatch(): String? {
    if (before.text.length > 512 * 1024 || after.text.length > 512 * 1024) return null

    fun lines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        return text.removeSuffix("\n").removeSuffix("\r").lines()
    }
    val old = lines(before.text)
    val new = lines(after.text)
    if (maxOf(old.size, new.size) > 20000) return null
    val shorter = minOf(old.size, new.size)
    var head = 0
    var tail = 0
    while (head < shorter && old[head] == new[head]) head++
    while (head + tail < shorter && old[old.lastIndex - tail] == new[new.lastIndex - tail]) tail++
    if ((old.size - head - tail).toLong() * (new.size - head - tail) > 1_000_000) return null
    return comparisonPatch(old, new)
}

internal fun RevisionPair.prepareComparison(): DiffReview? {
    val (left, right) = parseUnifiedDiff(preparePatch() ?: return null)
    return DiffReview(left, right)
}

private const val CONTEXT_LINES = 3

/** Include surrounding lines once even when two edits share overlapping context. */
private fun comparisonPatch(
    old: List<String>,
    new: List<String>,
): String =
    buildString {
        val hunks = computeReviewHunks(old, new)
        var end = 0
        for ((index, hunk) in hunks.withIndex()) {
            val start = hunk.oldStart - 1
            val from = maxOf(end, start - CONTEXT_LINES)
            if (index == 0 || from > end) {
                val newStart = hunk.newStart - (start - from)
                var last = hunk
                var next = index + 1
                while (next < hunks.size &&
                    hunks[next].oldStart - last.oldStart - last.oldCount <= CONTEXT_LINES * 2
                ) {
                    last = hunks[next++]
                }
                val tail = minOf(CONTEXT_LINES, old.size - (last.oldStart - 1 + last.oldCount))
                val oldCount = last.oldStart - 1 + last.oldCount + tail - from
                val newCount = last.newStart + last.newCount + tail - newStart
                appendLine("@@ -${from + 1},$oldCount +$newStart,$newCount @@")
            }
            for (i in from until start) appendLine(" ${old[i]}")
            hunk.oldLines.forEach { appendLine("-$it") }
            hunk.newLines.forEach { appendLine("+$it") }
            val after = start + hunk.oldCount
            val next = hunks.getOrNull(index + 1)?.oldStart?.minus(1) ?: old.size
            end = minOf(next, after + CONTEXT_LINES)
            for (i in after until end) appendLine(" ${old[i]}")
        }
    }

@Composable
internal fun RevisionComparison(
    path: String,
    pairs: List<RevisionPair>,
    onClose: () -> Unit,
) {
    var selected by remember(path) { mutableStateOf(pairs.first().label) }
    val pair = pairs.firstOrNull { it.label == selected } ?: pairs.first()
    val colors = LocalIntelliJColors.current
    Popup(NavigationPopupPosition, onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
        DialogContainer(Modifier.width(Dimensions.dialogSettingsWidth.dp).height(Dimensions.popupSearchHeight.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    path,
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                IconActionButton(Icons.Default.Close, "Close comparison", onClose)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                for (choice in pairs) {
                    IntelliJButton(
                        choice.label,
                        { selected = choice.label },
                        style = if (choice == pair) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                    )
                }
            }
            key(pair) { ComparisonBody(path, pair) }
        }
    }
}

@Composable
internal fun ComparisonBody(
    path: String,
    pair: RevisionPair,
    afterTitle: String = "Latest revision",
    sourceLabel: String? = null,
    snapshot: DiffReview? = null,
) {
    val colors = LocalIntelliJColors.current
    val initial = (snapshot != null) to snapshot
    val prepared by produceState(initial, pair, snapshot) {
        if (snapshot == null) value = true to withContext(Dispatchers.Default) { pair.prepareComparison() }
    }
    val review = prepared.second
    val notice =
        when {
            !prepared.first -> "Preparing comparison…"
            review == null -> "Revision too large to compare here. Open the file to inspect it."
            pair.before.text == pair.after.text -> "No changes between these revisions."
            review.old.isEmpty() -> "Only line endings changed."
            else -> null
        }
    if (notice != null || review == null) {
        Text(notice.orEmpty(), color = colors.textSecondary, modifier = Modifier.padding(vertical = Spacing.md.dp))
        return
    }
    val list = rememberLazyListState()
    val nav = remember(review) { DiffNavigation(list, review.blocks) }
    val scope = rememberCoroutineScope()
    val source = if (pair.before.reported || pair.after.reported) "Includes agent-reported text" else "Recorded edits"
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${sourceLabel ?: source} · Read-only",
            Modifier.weight(1f),
            color = colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        Text(coloredDiffCountText(review.additions, review.deletions), style = MaterialTheme.typography.labelMedium)
        if (review.blocks.size > 1) {
            IconActionButton(Icons.Default.ChevronLeft, "Previous difference", { scope.launch { nav.move(-1) } })
            IconActionButton(Icons.Default.ChevronRight, "Next difference", { scope.launch { nav.move(1) } })
        }
    }
    SideBySideDiffColumns(review, null, path.substringAfterLast('.', ""), pair.label, afterTitle, list)
}

@Composable
internal fun RevisionActions(
    path: String,
    pairs: List<RevisionPair>,
    changedSinceReview: Boolean,
) {
    var open by remember(path) { mutableStateOf(false) }
    val colors = LocalIntelliJColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (pairs.changedAfterFeedback()) {
            Text("Changed after feedback", color = colors.accent, style = MaterialTheme.typography.labelMedium)
        } else if (changedSinceReview) {
            Text("Revised", color = colors.accent, style = MaterialTheme.typography.labelMedium)
        }
        if (pairs.isNotEmpty()) IntelliJButton("Compare revisions", { open = true })
    }
    if (open && pairs.isNotEmpty()) RevisionComparison(path, pairs) { open = false }
}
